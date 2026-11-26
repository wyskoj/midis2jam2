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

package org.wysko.midis2jam2.midi.transport

import org.wysko.midis2jam2.domain.settings.AppSettings.PlaybackSettings.MidiSpecificationResetSettings.MidiSpecification
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.testing.FRAME
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.song
import org.wysko.midis2jam2.testing.stepFrames
import org.wysko.midis2jam2.testing.stepUntil
import org.wysko.midis2jam2.testing.transportOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Pausing and resuming the transport.
 *
 * Pausing has to freeze the whole timeline, intro included, and make the synth go quiet at once (a held sustain pedal
 * or a reverb tail would otherwise ring on); resuming has to carry on as if nothing had happened. If the position
 * crept while paused, or resuming restarted anything, the music would drift away from the band for the rest of the song.
 */
class TransportPauseTest {

    /** What pausing sends to each device: sustain off and All Sound Off, on every channel. */
    private val silencing: Set<String> = (0..15).flatMap {
        listOf("controlChange ch=$it controller=64 value=0", "controlChange ch=$it controller=120 value=0")
    }.toSet()

    @Test
    @Spec("playback.pause.silences-everything")
    fun `while paused the position does not move however much time is stepped, and only the silencing is sent`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            song { track { channel(0) { note(60, duration = 1.quarter, absoluteTime = 0) } } },
            device,
        )
        transport.stepUntil(0.2.seconds)
        device.clear()

        transport.pause()
        val paused = transport.position
        val silence = device.messages
        transport.stepFrames(600)
        transport.step(30.seconds)

        assertFalse(transport.isPlaying, "The transport should report that it is paused")
        assertEquals(paused, transport.position, "The position should not move while paused")
        assertEquals(silence, device.messages, "Nothing but the silencing should be sent while paused")
    }

    @Test
    @Spec("playback.pause.silences-everything")
    fun `pausing sends sustain off and all sound off on all 16 channels of each device in use`() {
        val first = RecordingMidiDevice("First")
        val second = RecordingMidiDevice("Second")
        val sequence = song {
            track {
                midiPort(0, absoluteTime = 0)
                channel(0) { note(60, duration = 1.quarter, absoluteTime = 0) }
            }
            track {
                midiPort(1, absoluteTime = 0)
                channel(0) { note(62, duration = 1.quarter, absoluteTime = 0) }
            }
        }
        val transport = transportOn(sequence, first, second)
        transport.stepUntil(0.1.seconds)
        first.clear()
        second.clear()

        transport.pause()

        listOf(first, second).forEach { device ->
            assertEquals(silencing, device.messages.toSet(), "${device.name} should be silenced on every channel")
            assertEquals(32, device.messages.size, "${device.name} should be silenced once, not repeatedly")
        }
    }

    @Test
    fun `resuming continues from the paused position and every later event is sent at its due position`() {
        val sequence = song {
            track {
                channel(0) {
                    note(60, duration = 1.quarter, absoluteTime = 0)
                    note(62, duration = 1.quarter, absoluteTime = 2.quarter)
                    note(64, duration = 1.quarter, absoluteTime = 4.quarter)
                }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)
        transport.stepUntil(0.7.seconds)
        val paused = transport.position
        transport.pause()
        transport.step(10.seconds)
        device.clear()

        transport.play()
        assertTrue(transport.isPlaying, "The transport should report that it is playing")
        assertEquals(paused, transport.position, "Resuming should carry on from the paused position")
        transport.stepUntil(sequence.duration + 1.seconds)

        val due = mapOf(
            "noteOn ch=0 note=62 velocity=100" to 1.seconds,
            "noteOff ch=0 note=62" to 1.5.seconds,
            "noteOn ch=0 note=64 velocity=100" to 2.seconds,
            "noteOff ch=0 note=64" to 2.5.seconds,
        )
        assertEquals(due.keys.toList(), device.messages, "Every later event should be sent once, in order")
        device.sent.forEach { (position, message) ->
            val time = due.getValue(message)
            assertTrue(position >= time, "\"$message\" is due at $time but was sent early, at $position")
            assertTrue(position < time + FRAME, "\"$message\" is due at $time but was sent a step late, at $position")
        }
    }

    @Test
    @Spec("playback.pause.during-intro-stays-in-sync")
    fun `pausing and resuming during the intro still sends the first event exactly when the position reaches 0`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            song { track { channel(0) { note(60, duration = 1.quarter, velocity = 100, absoluteTime = 0) } } },
            device,
        )

        transport.step(0.5.seconds)
        transport.pause()
        transport.step(5.seconds)
        transport.play()
        transport.step(0.5.seconds)
        transport.pause()
        transport.play()
        device.clear()
        transport.step(0.5.seconds)
        assertEquals(emptyList(), device.sent, "Nothing should be sent before the position reaches 0")

        transport.step(0.5.seconds)
        assertEquals(
            listOf(RecordingMidiDevice.Sent(Duration.ZERO, "noteOn ch=0 note=60 velocity=100")),
            device.sent,
            "The first note should be sent in the step that reaches 0, however the intro was paused",
        )
    }

    @Test
    fun `resuming puts the sustain pedal back down only where it was down at that position`() {
        val sequence = song {
            track {
                channel(0) {
                    controller(64, 127, absoluteTime = 0)
                    controller(64, 0, absoluteTime = 1.quarter)
                }
                channel(1) { controller(64, 127, absoluteTime = 0) }
                channel(2) {
                    controller(64, 127, absoluteTime = 0)
                    controller(64, 0, absoluteTime = 1.quarter)
                    controller(64, 127, absoluteTime = 2.quarter)
                }
                channel(3) { controller(64, 127, absoluteTime = 8.quarter) }
                channel(4) { note(60, duration = 8.quarter, absoluteTime = 0) }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)
        transport.stepUntil(1.2.seconds)
        transport.pause()
        device.clear()

        transport.play()

        assertEquals(
            listOf("controlChange ch=1 controller=64 value=127", "controlChange ch=2 controller=64 value=127"),
            device.messages,
            "Only the pedals down at 1.2 s should be put back: channel 1 (never lifted) and channel 2 (pressed " +
                "again at 1 s), not channel 0 (lifted at 0.5 s) or channel 3 (not pressed until 4 s)",
        )
    }

    @Test
    fun `resuming leaves the sustain pedal up where Reset All Controllers or a reset SysEx let it up`() {
        val sequence = song {
            track {
                midiPort(0, absoluteTime = 0)
                channel(0) {
                    controller(64, 127, absoluteTime = 0)
                    controller(121, 0, absoluteTime = 1.quarter)
                }
            }
            track {
                midiPort(1, absoluteTime = 0)
                channel(0) { controller(64, 127, absoluteTime = 0) }
                val gsReset = intArrayOf(0xF0, 0x41, 0x10, 0x42, 0x12, 0x40, 0x00, 0x7F, 0x00, 0x41, 0xF7)
                sysex(gsReset.map { it.toByte() }.toByteArray(), absoluteTime = 1.quarter)
            }
            track {
                midiPort(0, absoluteTime = 0)
                channel(5) {
                    controller(64, 127, absoluteTime = 0)
                    note(60, duration = 8.quarter, absoluteTime = 0)
                }
            }
        }
        val first = RecordingMidiDevice("First")
        val second = RecordingMidiDevice("Second")
        val transport = transportOn(sequence, first, second)
        transport.stepUntil(1.2.seconds)
        transport.pause()
        first.clear()
        second.clear()

        transport.play()

        assertEquals(
            listOf("controlChange ch=5 controller=64 value=127"),
            first.messages,
            "On the first device, Reset All Controllers let channel 0's pedal up at 0.5 s, so only channel 5's " +
                "should be put back down",
        )
        assertEquals(
            emptyList(),
            second.messages,
            "On the second device, the GS reset at 0.5 s let channel 0's pedal up, so nothing should be put back down",
        )
    }

    @Test
    @Spec("playback.pause.during-intro-stays-in-sync")
    fun `a transport made paused holds at the start of its intro until played, then plays the whole intro`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            song { track { channel(0) { note(60, duration = 1.quarter, velocity = 100, absoluteTime = 0) } } },
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard, isReverbOn = false),
                startsPaused = true,
            ),
        )

        transport.step(10.seconds)
        assertFalse(transport.isPlaying, "A transport made paused should report that it is paused")
        assertEquals(-INTRO, transport.position, "While paused it should hold at the start of the intro")
        assertEquals(listOf(GS_RESET), device.messages, "Only the reset should go out before it is played")

        transport.play()
        transport.step(2.seconds)

        assertEquals(Duration.ZERO, transport.position, "Once played, it should move through the whole intro")
        assertEquals(
            listOf(GS_RESET) + (0..15).map { "controlChange ch=$it controller=91 value=0" } +
                "noteOn ch=0 note=60 velocity=100",
            device.messages,
            "Once played, the preparation should finish and the song start, as for a transport made playing",
        )
    }

    @Test
    @Spec("playback.play-pause")
    fun `toggling switches between playing and paused`() {
        val transport = transportOn(song { track { channel(0) { note(60, duration = 1.quarter) } } }, RecordingMidiDevice())
        assertTrue(transport.isPlaying, "A new transport should be playing")

        transport.togglePlayPause()
        assertFalse(transport.isPlaying, "Toggling while playing should pause")

        transport.togglePlayPause()
        assertTrue(transport.isPlaying, "Toggling while paused should play")
    }

    @Test
    fun `after many pause and resume cycles events are still sent at their due positions`() {
        val sequence = song { track { channel(0) { note(60, duration = 1.quarter, absoluteTime = 20.quarter) } } }
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)

        repeat(500) {
            transport.step(FRAME)
            transport.pause()
            transport.step(FRAME)
            transport.play()
        }
        device.clear()
        transport.stepUntil(11.seconds)

        val noteOn = device.sent.single { it.message.startsWith("noteOn") }
        assertTrue(noteOn.position >= 10.seconds, "The note is due at 10 s but was sent early, at ${noteOn.position}")
        assertTrue(noteOn.position < 10.seconds + FRAME, "The note is due at 10 s but was sent late, at ${noteOn.position}")
    }

    private companion object {
        const val GS_RESET = "data f0 41 10 42 12 40 0 7f 0 41 f7"
    }
}
