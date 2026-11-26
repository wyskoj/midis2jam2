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

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.domain.settings.AppSettings.PlaybackSettings.MidiSpecificationResetSettings.MidiSpecification
import org.wysko.midis2jam2.manager.OUTRO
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
import kotlin.time.Duration.Companion.seconds

/**
 * Seeking on the transport, and the catch-up that brings the synth to the state it would have had playing from the
 * start to the target.
 *
 * The band is drawn at the transport's position, so a seek has to land the music and the band together: the position
 * holds at the target while the catch-up goes out, then both move on. And the synth has to sound as if it had played
 * there, whichever way the seek went: in the old engine, overlapping seeks corrupted each other, seeking to 0 restored
 * nothing, and seeking back kept instruments the song only switches to later.
 */
class TransportSeekTest {

    @Test
    fun `right after a seek the position reads as the target and the transport settles until the catch-up is sent`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(minuteOfNotes(), device)
        transport.stepUntil(2.seconds)

        transport.seek(10.seconds)
        assertEquals(10.seconds, transport.position, "The position should read as the target at once")
        assertTrue(transport.isSettling, "The transport should report settling until the catch-up has been sent")

        transport.step(FRAME)
        assertFalse(transport.isSettling, "With no reset to wait for, the catch-up should be out in one step")
        assertEquals(10.seconds, transport.position, "The position should be at the target as the catch-up goes out")

        transport.step(FRAME)
        assertEquals(10.seconds + FRAME, transport.position, "Once settled, the position should move with time again")
    }

    @Test
    @Spec("playback.seek.restores-synth-state")
    fun `with the reset on, the catch-up sends the reset, waits 50 ms holding the position, then the effects, then the programs`() {
        val sequence = song {
            track {
                channel(0) {
                    controller(0, 8, absoluteTime = 0)
                    program(40, absoluteTime = 0)
                    repeat(60) { note(60, duration = 1.quarter, absoluteTime = (it * 2).quarter) }
                }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard, isReverbOn = false),
            ),
        )
        transport.stepUntil(2.seconds)
        device.clear()

        transport.seek(10.seconds)
        transport.step(FRAME) // starts the catch-up: the wait counts from here
        transport.step(FRAME)
        transport.step(FRAME)
        assertTrue(transport.isSettling, "The transport should still be settling during the reset's 50 ms wait")
        assertEquals(10.seconds, transport.position, "The position should hold at the target while the catch-up waits")
        assertEquals(silencing + GS_RESET, device.messages, "Only the silencing and the reset before the wait ends")

        transport.step(FRAME)
        assertFalse(transport.isSettling, "The catch-up should be out once the wait has passed")
        assertTrue(transport.position < 10.seconds + FRAME, "The position should move only by the time after the wait")
        assertEquals(
            silencing + GS_RESET + reverbOff + "controlChange ch=0 controller=0 value=8" + "programChange ch=0 program=40" +
                "noteOn ch=0 note=60 velocity=100",
            device.messages,
            "The catch-up should silence, reset, wait, send the effects, then the bank and program at the target, " +
                "and then the note due at the target",
        )
    }

    @Test
    @Spec("playback.seek.restores-synth-state")
    fun `with the reset off, each channel the file uses gets its defaults, and no reset is sent`() {
        val sequence = song {
            track {
                channel(0) { note(60, duration = 1.quarter, absoluteTime = 0) }
                channel(3) { note(64, duration = 1.quarter, absoluteTime = 40.quarter) }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(isChorusOn = false),
            ),
        )
        transport.stepUntil(2.seconds)
        device.clear()

        transport.seek(5.seconds)
        transport.step(FRAME)

        assertEquals(
            silencing + defaults(0) + defaults(3) + chorusOff,
            device.messages,
            "Channels 0 and 3 (the ones the file uses) should get Reset All Controllers, bank 0, program 0 and pitch " +
                "bend centred, then the effects, and no reset message",
        )
    }

    @Test
    fun `seeks before the catch-up starts collapse into one, for the last target, and add up`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(minuteOfNotes(), device)
        transport.stepUntil(2.seconds)
        transport.pause()
        val start = transport.position
        device.clear()

        repeat(3) { transport.seek(transport.position + 10.seconds) }
        transport.step(FRAME)

        assertEquals(start + 30.seconds, transport.position, "Three +10 s seeks should land 30 s on")
        assertEquals(silencing + defaults(0), device.messages, "Only one catch-up should be sent, for the last target")
    }

    @Test
    @Spec("playback.seek.while-paused")
    fun `seeking while paused sends the catch-up, waiting for the reset, and stays paused at the target`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            minuteOfNotes(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard),
            ),
        )
        transport.stepUntil(2.seconds)
        transport.pause()
        device.clear()

        transport.seek(20.seconds)
        transport.stepFrames(10)

        assertFalse(transport.isSettling, "The catch-up should be out, even while paused")
        assertFalse(transport.isPlaying, "Seeking while paused should stay paused")
        assertEquals(20.seconds, transport.position, "The position should stay at the target while paused")
        assertEquals(silencing + GS_RESET, device.messages, "The catch-up should be sent, and no notes while paused")
    }

    @Test
    @Spec("playback.seek.resumes")
    fun `seeking during the intro lands at the target, and events are sent at their due positions from there on`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(minuteOfNotes(), device)
        transport.step(0.5.seconds)
        device.clear()

        transport.seek(5.5.seconds)
        transport.step(FRAME)
        assertEquals(5.5.seconds, transport.position, "The seek should land at the target, with no intro left")
        device.clear()
        transport.stepUntil(8.seconds)

        val due = listOf(
            "noteOn ch=0 note=60 velocity=100" to 6.seconds,
            "noteOff ch=0 note=60" to 6.5.seconds,
            "noteOn ch=0 note=60 velocity=100" to 7.seconds,
            "noteOff ch=0 note=60" to 7.5.seconds,
            "noteOn ch=0 note=60 velocity=100" to 8.seconds,
        )
        assertEquals(due.map { it.first }, device.messages, "Every event from the target on should be sent once")
        device.sent.zip(due).forEach { (sent, expected) ->
            val (message, time) = expected
            assertTrue(sent.position >= time, "\"$message\" is due at $time but was sent early, at ${sent.position}")
            assertTrue(sent.position < time + FRAME, "\"$message\" is due at $time but was sent late, at ${sent.position}")
        }
    }

    @Test
    @Spec("playback.seek.restores-synth-state")
    fun `seeking to 0 applies the setup at the first tick before the first note, and resets what is set later`() {
        val sequence = song {
            track {
                channel(0) {
                    program(40, absoluteTime = 0)
                    note(60, duration = 1.quarter, absoluteTime = 0)
                    program(50, absoluteTime = 8.quarter)
                    note(62, duration = 1.quarter, absoluteTime = 8.quarter)
                }
                channel(1) { program(30, absoluteTime = 8.quarter) }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)
        transport.stepUntil(4.5.seconds)
        device.clear()

        transport.seek(0.seconds)
        transport.step(FRAME)

        assertEquals(
            silencing + defaults(0) + defaults(1) + "programChange ch=0 program=40" + "noteOn ch=0 note=60 velocity=100",
            device.messages,
            "Both channels should go back to program 0, then channel 0 should get its first-tick program 40 before " +
                "its first note; nothing set later (program 50, channel 1's program 30) should linger",
        )
    }

    @Test
    @Spec("playback.seek.restores-synth-state")
    fun `seeking back before a channel's first program change leaves it on program 0`() {
        val sequence = song {
            track {
                channel(0) {
                    note(60, duration = 1.quarter, absoluteTime = 0)
                    program(40, absoluteTime = 20.quarter)
                    note(60, duration = 1.quarter, absoluteTime = 20.quarter)
                }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralMidi),
            ),
        )
        transport.stepUntil(11.seconds)
        device.clear()

        transport.seek(5.seconds)
        transport.stepFrames(10)

        assertFalse(
            device.messages.any { it.startsWith("programChange") },
            "The reset puts channel 0 on program 0; program 40, set only at 10 s, shouldn't come back at 5 s",
        )
    }

    @Test
    fun `seeking past the end silences the synth, sends nothing more, and the outro plays out to the end`() {
        val sequence = minuteOfNotes()
        val device = RecordingMidiDevice()
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(isReverbOn = false),
            ),
        )
        transport.stepUntil(2.seconds)
        device.clear()

        transport.seek(sequence.duration + 1.seconds)
        transport.step(FRAME)
        assertFalse(transport.isSettling, "There is nothing to catch up to past the end")
        transport.stepUntil(sequence.duration + 3.seconds)

        assertEquals(silencing, device.messages, "Only the silencing should be sent after seeking past the end")
        assertTrue(transport.isFinished, "The outro should play out to the end")
    }

    @Test
    fun `seeking past the end of the outro lands at the end of the song, so the whole outro still plays out`() {
        val sequence = minuteOfNotes()
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)
        transport.stepUntil(2.seconds)
        device.clear()

        transport.seek(sequence.duration + OUTRO + 10.seconds)
        assertEquals(sequence.duration, transport.position, "A seek past the end of the outro should land at its start")
        transport.step(FRAME)
        assertFalse(transport.isFinished, "The outro should play out, not be skipped")
        transport.stepUntil(sequence.duration + OUTRO - FRAME)
        assertFalse(transport.isFinished, "The outro should play out for all of its $OUTRO")
        transport.stepFrames(2)

        assertTrue(transport.isFinished, "The outro should end once it has played out")
        assertEquals(silencing, device.messages, "Only the silencing should be sent after seeking past the end")
    }

    @Test
    fun `seeking into the outro lands where it is`() {
        val sequence = minuteOfNotes()
        val transport = transportOn(sequence, RecordingMidiDevice())
        transport.stepUntil(2.seconds)

        transport.seek(sequence.duration + 2.seconds)

        assertEquals(sequence.duration + 2.seconds, transport.position, "A seek into the outro should land there")
    }

    @Test
    fun `a seek during a catch-up starts it again for the new target`() {
        val sequence = song {
            track {
                channel(0) {
                    program(10, absoluteTime = 0)
                    program(20, absoluteTime = 20.quarter)
                    note(60, duration = 1.quarter, absoluteTime = 100.quarter)
                }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard),
            ),
        )
        transport.stepUntil(1.seconds)
        device.clear()

        transport.seek(5.seconds)
        transport.stepFrames(2)
        transport.seek(15.seconds)
        transport.stepFrames(10)

        assertEquals(
            silencing + GS_RESET + silencing + GS_RESET + "programChange ch=0 program=20",
            device.messages,
            "The first catch-up should be dropped mid-wait, and only the second one finished",
        )
        assertFalse(transport.isSettling, "The second catch-up should be out")
    }

    @Test
    fun `in a two-port file each port's programs are caught up on its own device`() {
        val first = RecordingMidiDevice("First")
        val second = RecordingMidiDevice("Second")
        val transport = transportOn(twoPortPrograms(), first, second)
        transport.stepUntil(2.seconds)
        first.clear()
        second.clear()

        transport.seek(5.seconds)
        transport.step(FRAME)

        assertEquals(silencing + defaults(0) + "programChange ch=0 program=10", first.messages, "Port 0's catch-up")
        assertEquals(silencing + defaults(0) + "programChange ch=0 program=20", second.messages, "Port 1's catch-up")
    }

    @Test
    fun `two ports played on one device share its channels, so the last change on either is in effect`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(twoPortPrograms(), device)
        transport.stepUntil(2.seconds)
        device.clear()

        transport.seek(5.seconds)
        transport.step(FRAME)

        assertEquals(
            silencing + defaults(0) + "programChange ch=0 program=20",
            device.messages,
            "Port 1's program 20 came after port 0's program 10 on the same channel of the same device, so it wins",
        )
    }

    /** Port 0 sets channel 0 to program 10 at the start; port 1 sets its channel 0 to program 20 a beat later. */
    private fun twoPortPrograms(): TimeBasedSequence = song {
        track {
            midiPort(0, absoluteTime = 0)
            channel(0) {
                program(10, absoluteTime = 0)
                note(60, duration = 1.quarter, absoluteTime = 40.quarter)
            }
        }
        track {
            midiPort(1, absoluteTime = 0)
            channel(0) {
                program(20, absoluteTime = 1.quarter)
                note(60, duration = 1.quarter, absoluteTime = 40.quarter)
            }
        }
    }

    /** A note on channel 0 at the start of every second, for a minute. */
    private fun minuteOfNotes(): TimeBasedSequence = song {
        track { channel(0) { repeat(60) { note(60, duration = 1.quarter, absoluteTime = (it * 2).quarter) } } }
    }

    private companion object {
        const val GS_RESET = "data f0 41 10 42 12 40 0 7f 0 41 f7"

        /** What a seek sends first to each device, as pausing does: sustain off and All Sound Off, on every channel. */
        val silencing: List<String> = (0 until 16).flatMap {
            listOf("controlChange ch=$it controller=64 value=0", "controlChange ch=$it controller=120 value=0")
        }

        val reverbOff: List<String> = (0 until 16).map { "controlChange ch=$it controller=91 value=0" }

        val chorusOff: List<String> = (0 until 16).map { "controlChange ch=$it controller=93 value=0" }

        /** With the reset off: Reset All Controllers, bank select 0, program 0 and pitch bend centred. */
        fun defaults(channel: Int): List<String> = listOf(
            "controlChange ch=$channel controller=121 value=0",
            "controlChange ch=$channel controller=0 value=0",
            "controlChange ch=$channel controller=32 value=0",
            "programChange ch=$channel program=0",
            "pitchBend ch=$channel pitch=8192",
        )
    }
}
