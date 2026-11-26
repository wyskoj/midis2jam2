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

import org.wysko.kmidi.midi.StandardMidiFile
import org.wysko.kmidi.midi.TimeBasedSequence.Companion.toTimeBasedSequence
import org.wysko.kmidi.midi.builder.smf
import org.wysko.midis2jam2.midi.trimSilence
import org.wysko.midis2jam2.testing.FRAME
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.SONG_TPQ
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.song
import org.wysko.midis2jam2.testing.stepFrames
import org.wysko.midis2jam2.testing.stepUntil
import org.wysko.midis2jam2.testing.transportOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Playing a song straight through on the transport, stepped frame by frame.
 *
 * The transport is the performance's only clock: the band is drawn at its position, and the music is sent from it. If
 * an event went out a step early or late, or during the intro, the music and the band would come apart.
 */
class TransportPlaybackTest {

    @Test
    fun `the position starts at the start of the intro and moves by exactly the time stepped`() {
        val transport = transportOn(song { track { channel(0) { note(60, duration = 1.quarter) } } }, RecordingMidiDevice())

        assertEquals((-2).seconds, transport.position, "The performance starts with the 2 s intro")

        transport.step(250.milliseconds)
        assertEquals((-1.75).seconds, transport.position)

        transport.stepFrames(60)
        assertEquals((-1.75).seconds + FRAME * 60, transport.position, "Frames add up without drifting")
    }

    @Test
    fun `the first event is sent exactly when the position reaches 0, and nothing during the intro`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            song { track { channel(0) { note(60, duration = 1.quarter, velocity = 100, absoluteTime = 0) } } },
            device,
        )

        repeat(3) { transport.step(0.5.seconds) }
        assertEquals(emptyList(), device.sent, "Nothing should be sent during the intro, before 0")

        transport.step(0.5.seconds)
        assertEquals(
            listOf(RecordingMidiDevice.Sent(Duration.ZERO, "noteOn ch=0 note=60 velocity=100")),
            device.sent,
            "The first note should be sent in the step that reaches 0",
        )
    }

    @Test
    fun `every event is sent in the step that reaches its time, never earlier`() {
        val sequence = song {
            track {
                channel(0) {
                    note(60, duration = 1.quarter, absoluteTime = 0)
                    note(62, duration = 1.eighth)
                    note(64, duration = 1.quarter, absoluteTime = 3.quarter)
                    controller(7, 90, absoluteTime = 5.quarter + 7)
                }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)

        transport.stepUntil(sequence.duration + 1.seconds)

        val due = mapOf(
            "noteOn ch=0 note=60 velocity=100" to 0.seconds,
            "noteOff ch=0 note=60" to 0.5.seconds,
            "noteOn ch=0 note=62 velocity=100" to 0.5.seconds,
            "noteOff ch=0 note=62" to 0.75.seconds,
            "noteOn ch=0 note=64 velocity=100" to 1.5.seconds,
            "noteOff ch=0 note=64" to 2.seconds,
            "controlChange ch=0 controller=7 value=90" to sequence.getTimeAtTick(5 * SONG_TPQ + 7),
        )
        assertEquals(due.keys.toList(), device.messages, "Every event should be sent once, in time order")
        device.sent.forEach { (position, message) ->
            val time = due.getValue(message)
            assertTrue(position >= time, "\"$message\" is due at $time but was sent early, at $position")
            assertTrue(position < time + FRAME, "\"$message\" is due at $time but was sent a step late, at $position")
        }
    }

    @Test
    fun `events at the same tick are sent in file order`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            song {
                track {
                    sysex(GS_RESET, absoluteTime = 0)
                    channel(1) { controller(7, 50, absoluteTime = 0) }
                }
                track {
                    channel(0) {
                        program(40, absoluteTime = 0)
                        note(60, duration = 1.quarter, absoluteTime = 0)
                    }
                }
            },
            device,
        )

        transport.stepUntil(Duration.ZERO)

        assertEquals(
            listOf(
                "data 41 10 42 12 40 0 7f 0 41",
                "controlChange ch=1 controller=7 value=50",
                "programChange ch=0 program=40",
                "noteOn ch=0 note=60 velocity=100",
            ),
            device.messages,
            "Events on one tick should go out in track order, then in the order they are in their track",
        )
    }

    @Test
    fun `each event is sent to its port's device`() {
        val first = RecordingMidiDevice("first")
        val second = RecordingMidiDevice("second")
        val transport = transportOn(
            song {
                track {
                    midiPort(0, absoluteTime = 0)
                    channel(0) {
                        program(0, absoluteTime = 0)
                        note(60, duration = 1.quarter, absoluteTime = 0)
                    }
                }
                track {
                    midiPort(1, absoluteTime = 0)
                    channel(0) {
                        program(40, absoluteTime = 0)
                        note(64, duration = 1.quarter, absoluteTime = 0)
                    }
                }
            },
            first,
            second,
        )

        transport.stepUntil(Duration.ZERO)

        assertEquals(listOf("programChange ch=0 program=0", "noteOn ch=0 note=60 velocity=100"), first.messages)
        assertEquals(listOf("programChange ch=0 program=40", "noteOn ch=0 note=64 velocity=100"), second.messages)
    }

    @Test
    fun `nothing is sent after the last event, and the position runs on through the outro to the end`() {
        val sequence = song { track { channel(0) { note(60, duration = 1.quarter, absoluteTime = 0) } } }
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)
        val end = sequence.duration + 3.seconds

        transport.stepUntil(sequence.duration)
        val sentBySongEnd = device.sent
        assertFalse(transport.isFinished, "The outro is still to play")

        transport.stepUntil(end - FRAME)
        assertFalse(transport.isFinished, "The outro lasts 3 s after the song")
        assertEquals(sentBySongEnd, device.sent, "Nothing more should be sent during the outro")

        transport.stepFrames(2)
        assertTrue(transport.isFinished, "The transport should report the end at the song's duration + 3 s")
        assertEquals(end, transport.position, "The position should stop at the end")
        assertEquals(sentBySongEnd, device.sent, "Nothing more should be sent at the end")
    }

    @Test
    fun `the transport says when its next event is due, and that none is after the last`() {
        val sequence = song {
            track {
                channel(0) {
                    program(40, absoluteTime = 0)
                    note(60, duration = 1.quarter, absoluteTime = 1.quarter)
                }
                lyric("la", absoluteTime = 4.quarter)
            }
        }
        val transport = transportOn(sequence, RecordingMidiDevice())

        assertEquals(Duration.ZERO, transport.nextEventDue, "The program change at 0 is first")
        transport.stepUntil(Duration.ZERO)
        assertEquals(0.5.seconds, transport.nextEventDue, "Then the note on")
        transport.stepUntil(0.5.seconds)
        assertEquals(1.seconds, transport.nextEventDue, "Then the note off")
        transport.stepUntil(1.seconds)
        assertNull(transport.nextEventDue, "Nothing is sent after the last note off (a lyric isn't sent to a device)")
    }

    @Test
    @Spec("playback.trim-silence.keeps-setup-messages")
    fun `a trimmed song's setup is all sent at the start, in order, before the first note`() {
        val file = smf {
            format = StandardMidiFile.Header.Format.Format1
            division = tpq(SONG_TPQ)
            track {
                sysex(GS_RESET, absoluteTime = 0)
                channel(0) { controller(7, 50, absoluteTime = 300) }
            }
            track {
                channel(0) {
                    controller(7, 100, absoluteTime = 100)
                    program(40, absoluteTime = 200)
                    note(60, duration = 1.quarter, absoluteTime = 8.quarter)
                }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(file.trimSilence().toTimeBasedSequence(), device)

        transport.step(2.seconds)

        assertEquals(
            listOf(
                RecordingMidiDevice.Sent(Duration.ZERO, "data 41 10 42 12 40 0 7f 0 41"),
                RecordingMidiDevice.Sent(Duration.ZERO, "controlChange ch=0 controller=7 value=100"),
                RecordingMidiDevice.Sent(Duration.ZERO, "programChange ch=0 program=40"),
                RecordingMidiDevice.Sent(Duration.ZERO, "controlChange ch=0 controller=7 value=50"),
                RecordingMidiDevice.Sent(Duration.ZERO, "noteOn ch=0 note=60 velocity=100"),
            ),
            device.sent,
            "The setup from the trimmed silence should all go out at 0, in the file's order, before the first note",
        )
    }

    @Test
    fun `the band is on the transport's position unless a visual offset holds it back`() {
        val transport = transportOn(song { track { channel(0) { note(60, duration = 1.quarter) } } }, RecordingMidiDevice())
        transport.stepUntil(Duration.ZERO)

        assertEquals(Duration.ZERO, transport.visualOffset, "There is no visual offset by default")
        assertEquals(transport.position, transport.bandPosition)

        transport.visualOffset = 150.milliseconds
        transport.stepFrames(10)
        assertEquals(transport.position - 150.milliseconds, transport.bandPosition, "The band should lag by the offset")
    }

    @Test
    fun `the transport opens every device it plays on, and closes them when it is closed`() {
        val first = RecordingMidiDevice("first")
        val second = RecordingMidiDevice("second")
        val transport = transportOn(song { track { channel(0) { note(60, duration = 1.quarter) } } }, first, second)

        assertTrue(first.isOpen && second.isOpen, "The transport should open its devices, ready to play")

        transport.close()
        assertFalse(first.isOpen || second.isOpen, "Closing the transport should close its devices")
    }

    private companion object {
        /** A GS reset, as kmidi's builder stores it: without the F0 and F7. */
        val GS_RESET = byteArrayOf(0x41, 0x10, 0x42, 0x12, 0x40, 0x00, 0x7F, 0x00, 0x41)
    }
}
