/*
 * Copyright (C) 2026 Jacob Wysko
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see https://www.gnu.org/licenses/.
 */

package org.wysko.midis2jam2.midi.fluidsynth

import org.junit.jupiter.api.io.TempDir
import org.wysko.midis2jam2.session.SoundbankLoadException
import org.wysko.midis2jam2.testing.Spec
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The engine under both live playback and recordings, on the real FluidSynth: a message plays at exactly the frame
 * it is stamped for, each MIDI port has a synthesizer of its own, the effects really switch off, and closing it is
 * safe whatever else is going on. Rendering is driven by the test, so there is no device and no clock.
 */
class FluidSynthEngineTest {
    private val api = fluidSynthOrSkip()
    private val generalUser: File = BundledSoundfont.file()

    /** The frame the next message is stamped for. */
    private var stamp = 0L

    private fun engine(ports: Int = 1, settings: FluidSynthSettings = FluidSynthSettings(), soundbank: File? = generalUser) =
        FluidSynthEngine(api, ports, soundbank, settings) { stamp }

    @Test
    fun `with nothing playing, it is silent`() = engine().use { engine ->
        assertNull(firstAudibleFrame(engine.renderFor(24_000)))
    }

    @Test
    fun `a message plays at the frame it is stamped for, whatever the render lengths`() = engine().use { engine ->
        stamp = 12_345
        engine.ports[0].sendNoteOnMessage(0, 60, 110)

        // Renders of odd lengths, so the note falls inside one, not on a boundary.
        val audio = engine.renderFor(24_000, chunk = 1_000)

        val onset = assertNotNull(firstAudibleFrame(audio), "The note should sound")
        // FluidSynth starts a note at its next 64-frame block, and the piano takes a moment to get loud.
        assertTrue(onset in 12_345..12_345 + 64 + 300, "Stamped for frame 12345, heard from $onset")
    }

    @Test
    fun `a message stamped earlier than one sent before it still plays after it`() = engine().use { engine ->
        stamp = 10_000
        engine.ports[0].sendNoteOnMessage(0, 60, 110)
        stamp = 2_000
        engine.ports[0].sendNoteOnMessage(0, 64, 110)

        val audio = engine.renderFor(24_000, chunk = 1_000)

        assertNull(
            firstAudibleFrame(audio.copyOfRange(0, 10_000 * 2)),
            "The second note was sent after the first, so it can't play before it (frame 10000)",
        )
        assertNotNull(firstAudibleFrame(audio, from = 10_000), "Both notes should start at frame 10000")
    }

    @Test
    fun `a message for audio already rendered plays at once, and is counted as late`() = engine().use { engine ->
        engine.renderFor(10_000)
        stamp = 5_000
        engine.ports[0].sendNoteOnMessage(0, 60, 110)

        val audio = engine.renderFor(5_000)

        assertNotNull(firstAudibleFrame(audio))
        assertEquals(1, engine.lateMessages.get())
    }

    @Test
    @Spec("midi.ports.playback.fluidsynth")
    fun `each MIDI port is a synthesizer of its own, with channel 10 playing drums`() = engine(ports = 3).use { engine ->
        (0 until 3).forEach { port ->
            assertEquals(128, engine.program(port, 9).first, "Channel 10 of port ${port + 1} should be a drum kit")
        }

        // A GS reset, then "use part 2 (channel 2) for the rhythm part", on port 2 alone.
        engine.ports[1].sendData(bytes(0xF0, 0x41, 0x10, 0x42, 0x12, 0x40, 0x00, 0x7F, 0x00, 0x41, 0xF7))
        engine.ports[1].sendData(bytes(0xF0, 0x41, 0x10, 0x42, 0x12, 0x40, 0x12, 0x15, 0x01, 0x18, 0xF7))
        engine.renderFor(1_000)

        assertEquals(128, engine.program(1, 1).first, "Channel 2 of port 2 should be a drum kit now")
        assertEquals(0, engine.program(0, 1).first, "Port 1's channel 2 should be untouched")
        assertEquals(0, engine.program(2, 1).first, "Port 3's channel 2 should be untouched")
    }

    @Test
    fun `a GM reset on one port resets that port's synthesizer alone`() = engine(ports = 2).use { engine ->
        engine.ports.devices.forEach { it.sendProgramChangeMessage(0, STRINGS) }
        engine.renderFor(1_000)

        engine.ports[1].sendData(bytes(0xF0, 0x7E, 0x7F, 0x09, 0x01, 0xF7))
        engine.renderFor(1_000)

        assertEquals(0, engine.program(1, 0).second, "Port 2's channel 1 should be back to the piano after its reset")
        assertEquals(STRINGS, engine.program(0, 0).second, "Port 1 wasn't reset, so it should still play strings")
    }

    @Test
    fun `FluidSynth is sent a system exclusive message without its F0 and F7, and says whether it knew it`() {
        assertEquals(
            bytes(0x7E, 0x7F, 0x09, 0x01).toList(),
            sysexPayload(bytes(0xF0, 0x7E, 0x7F, 0x09, 0x01, 0xF7)).toList(),
            "FluidSynth takes the message without its F0 and F7",
        )
        assertEquals(bytes(0x7E, 0x7F).toList(), sysexPayload(bytes(0x7E, 0x7F)).toList(), "A bare payload is as it is")

        FluidSynth(api, null, FluidSynthSettings()).use { synth ->
            assertTrue(synth.systemExclusive(bytes(0xF0, 0x7E, 0x7F, 0x09, 0x01, 0xF7)), "A GM reset should be known")
            assertFalse(
                synth.systemExclusive(bytes(0xF0, 0x7D, 0x01, 0x02, 0xF7)),
                "A non-commercial message means nothing to FluidSynth, so it should say it didn't handle it",
            )
        }
    }

    @Test
    @Spec("synth.fluidsynth.effects-off")
    fun `turning reverb off silences it, even for presets that send to it themselves`() {
        // GeneralUser GS's woodblock sends to the reverb from its preset, so a control change of 0 isn't enough.
        fun tail(reverb: Boolean) = engine(settings = FluidSynthSettings(reverb = reverb, chorus = false)).use { engine ->
            engine.ports[0].sendProgramChangeMessage(0, WOODBLOCK)
            engine.ports[0].sendControlChangeMessage(0, REVERB_SEND, 0)
            engine.ports[0].sendNoteOnMessage(0, 72, 120)
            engine.renderFor(4_800)
            engine.ports[0].sendControlChangeMessage(0, ALL_SOUND_OFF, 0)
            // Once the note itself is gone, anything left is the reverb.
            levelDb(engine.renderFor(48_000), from = 4_800)
        }

        val with = tail(reverb = true)
        val without = tail(reverb = false)
        assertTrue(with > without + 20, "With reverb on, the tail was $with dB; off, $without dB")
    }

    @Test
    fun `a soundbank that can't be read is reported by name`(@TempDir folder: File) {
        val broken = File(folder, "broken.sf2").apply { writeText("not a soundbank") }

        val failure = assertFailsWith<SoundbankLoadException> { engine(ports = 2, soundbank = broken) }

        assertEquals("broken.sf2", failure.soundbank)
    }

    @Test
    fun `after closing, messages are ignored, renders are silent, and closing again does nothing`() {
        val engine = engine(ports = 2)
        engine.close()

        engine.ports[0].sendNoteOnMessage(0, 60, 110)
        assertNull(firstAudibleFrame(engine.renderFor(10_000)))
        engine.close()
        engine.ports.close()
    }

    @Test
    fun `closing while another thread renders is safe`() {
        repeat(20) {
            val engine = engine(ports = 2)
            engine.ports[0].sendNoteOnMessage(0, 60, 110)
            val rendering = CountDownLatch(1)
            val renderer = thread {
                val buffer = ShortArray(256)
                rendering.countDown()
                repeat(2_000) { engine.render(buffer, 128) }
            }
            rendering.await()
            engine.close()
            renderer.join()
        }
    }

    @Test
    fun `a busy song on two ports stays within full scale`() = engine(ports = 2).use { engine ->
        (0 until 2).forEach { port ->
            (0 until 16).filter { it != 9 }.forEach { channel ->
                listOf(48, 52, 55, 60, 64, 67).forEach { engine.ports[port].sendNoteOnMessage(channel, it, 127) }
            }
        }

        val audio = engine.renderFor(48_000)

        val peak = audio.maxOf { kotlin.math.abs(it.toInt()) }
        assertNotEquals(0, peak)
        assertTrue(peak < Short.MAX_VALUE, "The mix should be limited, not clipped: peak $peak")
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private companion object {
        const val STRINGS = 48
        const val WOODBLOCK = 115
        const val REVERB_SEND = 91
        const val ALL_SOUND_OFF = 120
    }
}
