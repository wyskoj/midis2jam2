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

import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.PlaybackSettings.MidiSpecificationResetSettings.MidiSpecification
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.testing.FRAME
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.song
import org.wysko.midis2jam2.testing.stepFrames
import org.wysko.midis2jam2.testing.stepUntil
import org.wysko.midis2jam2.testing.transportOn
import org.wysko.midis2jam2.testing.withMidiSpecificationReset
import org.wysko.midis2jam2.testing.withSynthesizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Device preparation: what the transport says to the synth before a song plays, so it starts from a known state with
 * the effects the user chose.
 *
 * The order matters. The specification reset restores the synth's default effect levels, so the effects have to come
 * after it; and some hardware synths drop whatever arrives just after a GS/XG reset, so nothing may follow it for about
 * 50 ms. Preparation runs at startup, on every loop and on every song swap, and each must respect the settings.
 */
class TransportDevicePreparationTest {

    @Test
    @Spec("mididevice.spec-reset.sent-on-start")
    fun `with the reset on, the reset goes out at the start, then nothing for 50 ms, then the effects`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            oneNoteSong(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(
                    reset = MidiSpecification.GeneralStandard,
                    isReverbOn = false,
                ),
            ),
        )

        assertEquals(
            listOf(RecordingMidiDevice.Sent((-2).seconds, GS_RESET)),
            device.sent,
            "The reset should go out as soon as the transport is ready, at the start of the intro",
        )

        transport.stepFrames(10)

        assertEquals(listOf(GS_RESET) + reverbOff(), device.messages, "The reset, then reverb off on every channel")
        device.sent.drop(1).forEach { (position, message) ->
            assertTrue(
                position >= (-2).seconds + 50.milliseconds,
                "\"$message\" was sent at $position, within 50 ms of the reset; a hardware synth could drop it",
            )
            assertTrue(position < (-2).seconds + 50.milliseconds + FRAME, "\"$message\" should follow the wait at once")
        }
    }

    @Test
    fun `with the reset off, no reset is sent and the effects go out at once, with no wait`() {
        val device = RecordingMidiDevice()
        transportOn(
            oneNoteSong(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = null, isReverbOn = false),
            ),
        )

        assertEquals(
            reverbOff().map { RecordingMidiDevice.Sent((-2).seconds, it) },
            device.sent,
            "With the reset off there is nothing to wait for: reverb off should go out at the start, and nothing else",
        )
    }

    @Test
    fun `each specification sends its own reset`() {
        val sent = MidiSpecification.entries.associateWith { specification ->
            val device = RecordingMidiDevice()
            transportOn(
                oneNoteSong(),
                device,
                options = TransportOptions(
                    preparation = DevicePreparationSettings(reset = specification),
                ),
            )
            device.messages.single()
        }

        assertEquals(
            mapOf(
                MidiSpecification.GeneralMidi to "data f0 7e 7f 9 1 f7",
                MidiSpecification.ExtendedGeneral to "data f0 43 10 4c 0 0 7e 0 f7",
                MidiSpecification.GeneralStandard to GS_RESET,
            ),
            sent,
            "Each specification should send its own reset message, once",
        )
    }

    @Test
    fun `turning chorus off sets it to 0 on every channel, and reverb left on gets nothing`() {
        val device = RecordingMidiDevice()
        transportOn(
            oneNoteSong(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(isReverbOn = true, isChorusOn = false),
            ),
        )

        assertEquals(chorusOff(), device.messages, "Only chorus should be turned off, on every channel")
    }

    @Test
    @Spec("synth.effects-sent-as-control-change")
    fun `turning both effects off turns off both on every channel`() {
        val device = RecordingMidiDevice()
        transportOn(
            oneNoteSong(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(isReverbOn = false, isChorusOn = false),
            ),
        )

        assertEquals(reverbOff() + chorusOff(), device.messages, "Both effects off means a message per effect per channel")
    }

    @Test
    fun `leaving both effects on and the reset off sends nothing, so the soundbank and the file decide`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(song { track { lyric("la", absoluteTime = 0) } }, device)

        transport.stepFrames(10)

        assertEquals(emptyList(), device.messages, "Preparation that has nothing to change should send nothing")
    }

    @Test
    fun `each device is prepared once, however many ports it plays`() {
        val first = RecordingMidiDevice("first")
        val second = RecordingMidiDevice("second")
        val transport = transportOn(
            oneNoteSong(),
            first,
            second,
            first,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard, isReverbOn = false),
            ),
        )

        transport.stepFrames(10)

        assertEquals(listOf(GS_RESET) + reverbOff(), first.messages, "A device on two ports should be prepared once")
        assertEquals(listOf(GS_RESET) + reverbOff(), second.messages, "Every distinct device should be prepared")
    }

    @Test
    fun `the song's first events wait until preparation is done`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            oneNoteSong(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralMidi, isChorusOn = false),
            ),
        )

        transport.step(2.seconds)

        assertEquals(
            listOf("data f0 7e 7f 9 1 f7") + chorusOff() + "noteOn ch=0 note=60 velocity=100",
            device.messages,
            "Even when one step covers the whole intro, the reset, then the effects, then the song",
        )
    }

    @Test
    @Spec("playback.loop.prepares-devices")
    fun `on a loop the position goes back to the start of the intro and preparation runs again exactly as at startup`() {
        val device = RecordingMidiDevice()
        val sequence = oneNoteSong()
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard, isReverbOn = false),
                isLooping = true,
            ),
        )
        val firstPass = listOf(GS_RESET) + reverbOff() + "noteOn ch=0 note=60 velocity=100" + "noteOff ch=0 note=60"

        stepUntilLooped(transport)
        assertEquals((-2).seconds, transport.position, "A loop should start again at the start of the intro")
        assertEquals(false, transport.isFinished, "A looping transport never finishes")
        assertEquals(firstPass + GS_RESET, device.messages, "The loop should send the reset at once")
        val loopReset = device.sent.last()
        assertEquals((-2).seconds, loopReset.position)

        transport.stepUntil(Duration.ZERO)
        assertEquals(firstPass + firstPass.dropLast(1), device.messages, "Then the effects, then the song again")
        device.sent.drop(firstPass.size + 1).take(16).forEach { (position, message) ->
            assertTrue(position >= (-2).seconds + 50.milliseconds, "\"$message\" at $position is inside the reset wait")
        }
    }

    @Test
    @Spec("playback.loop.prepares-devices")
    fun `with the reset off and an effect disabled, every loop respects both`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            oneNoteSong(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = null, isChorusOn = false),
                isLooping = true,
            ),
        )

        repeat(3) { stepUntilLooped(transport) }

        val pass = chorusOff() + "noteOn ch=0 note=60 velocity=100" + "noteOff ch=0 note=60"
        assertEquals(
            pass + pass + pass + chorusOff(),
            device.messages,
            "Each loop should turn chorus off again, and never send a reset the user turned off",
        )
    }

    @Test
    fun `without looping the transport stops at the end and prepares nothing more`() {
        val device = RecordingMidiDevice()
        val sequence = oneNoteSong()
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(isReverbOn = false),
            ),
        )

        transport.stepUntil(sequence.duration + 3.seconds)
        transport.stepFrames(10)

        assertTrue(transport.isFinished)
        assertEquals(reverbOff() + "noteOn ch=0 note=60 velocity=100" + "noteOff ch=0 note=60", device.messages)
    }

    @Test
    @Spec("playback.queue.next-starts-at-intro")
    fun `swapping the song starts the new one at the intro, after preparation, with none of the old one`() {
        val device = RecordingMidiDevice()
        val first = song {
            track {
                channel(0) {
                    note(60, duration = 1.quarter, absoluteTime = 0)
                    note(62, duration = 1.quarter, absoluteTime = 8.quarter)
                }
            }
        }
        val second = song { track { channel(1) { note(70, duration = 2.quarter, absoluteTime = 1.quarter) } } }
        val transport = transportOn(
            first,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralMidi, isReverbOn = false),
            ),
        )
        transport.stepUntil(1.seconds)
        device.clear()

        transport.swapSong(second)

        assertEquals((-2).seconds, transport.position, "The new song should start at the start of its intro")
        assertEquals(second.duration, transport.duration, "The duration should be the new song's")
        assertEquals(listOf("data f0 7e 7f 9 1 f7"), device.messages, "The swap should send the reset at once")

        transport.stepUntil(second.duration + 3.seconds)
        assertEquals(
            listOf("data f0 7e 7f 9 1 f7") + reverbOff() + "noteOn ch=1 note=70 velocity=100" + "noteOff ch=1 note=70",
            device.messages,
            "Only the new song's events should be sent, after the preparation",
        )
        val noteOff = device.sent.first { it.message.startsWith("noteOff") }.position
        assertTrue(
            noteOff >= 1.5.seconds && noteOff < 1.5.seconds + FRAME,
            "The new song's note off is due at 1.5 s on its own timeline, but was sent at $noteOff",
        )
        assertTrue(transport.isFinished, "The new song ends at its own duration + 3 s")
    }

    @Test
    fun `the user's settings say how to prepare the devices`() {
        assertEquals(
            DevicePreparationSettings(reset = null, isReverbOn = true, isChorusOn = true),
            DevicePreparationSettings.from(AppSettings()),
            "By default nothing is reset and both effects are left on",
        )
        assertEquals(
            DevicePreparationSettings(reset = MidiSpecification.ExtendedGeneral, isReverbOn = false, isChorusOn = true),
            DevicePreparationSettings.from(
                AppSettings()
                    .withMidiSpecificationReset {
                        copy(isSendSpecificationResetMessage = true, midiSpecification = MidiSpecification.ExtendedGeneral)
                    }
                    .withSynthesizer { copy(isUseReverb = false) },
            ),
        )
        assertEquals(
            null,
            DevicePreparationSettings.from(
                AppSettings().withMidiSpecificationReset {
                    copy(isSendSpecificationResetMessage = false, midiSpecification = MidiSpecification.GeneralStandard)
                },
            ).reset,
            "A specification chosen with the reset off sends no reset",
        )
    }

    @Test
    fun `devices that time each message themselves get the same preparation, all at once`() {
        val first = RecordingMidiDevice("First")
        val second = RecordingMidiDevice("Second")

        MidiPorts(listOf(first, second, first)).prepareAtOnce(
            DevicePreparationSettings(reset = MidiSpecification.GeneralStandard, isReverbOn = false, isChorusOn = false),
        )

        listOf(first, second).forEach { device ->
            assertEquals(
                listOf(GS_RESET) + reverbOff() + chorusOff(),
                device.messages,
                "${device.name} should get the reset, then the effects, once, with nothing to wait for",
            )
        }
    }

    /** Steps frames until the position jumps back: the transport has looped. */
    private fun stepUntilLooped(transport: FrameSteppedTransport) {
        repeat(MAX_FRAMES) {
            val before = transport.position
            transport.step(FRAME)
            if (transport.position < before) return
        }
        fail("The transport didn't loop within $MAX_FRAMES frames; it is at ${transport.position}")
    }

    /** A song with one note, at 0, half a second long. */
    private fun oneNoteSong() =song { track { channel(0) { note(60, duration = 1.quarter, absoluteTime = 0) } } }

    private fun reverbOff() = (0 until 16).map { "controlChange ch=$it controller=91 value=0" }

    private fun chorusOff() = (0 until 16).map { "controlChange ch=$it controller=93 value=0" }

    private companion object {
        const val MAX_FRAMES = 60 * 60

        const val GS_RESET = "data f0 41 10 42 12 40 0 7f 0 41 f7"
    }
}
