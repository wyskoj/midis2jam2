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
import org.wysko.kmidi.midi.builder.TrackBuilder
import org.wysko.midis2jam2.testing.FRAME
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.SONG_TPQ
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.song
import org.wysko.midis2jam2.testing.transportOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What a seek's catch-up restores: everything the file set before the target, so the synth sounds as if it had played
 * from the start, sent as the fewest messages in a fixed order (SysEx, bank and program, RPN/NRPN, controllers, pitch
 * bend, channel pressure, poly pressure).
 *
 * The old engine skipped SysEx (GS/XG part setup was lost), sent data entry before its RPN select (bend ranges were
 * lost), replayed controllers without regard to Reset All Controllers (expression jumped to full), and flooded every
 * port with 2,048 poly-pressure messages on each seek.
 */
@Spec("playback.seek.restores-synth-state")
class TransportCatchUpTest {

    @Test
    fun `the SysEx before the target is sent again in file order, before the programs`() {
        val sequence = song {
            track {
                sysex(GS_RESET_BYTES, absoluteTime = 0)
                sysex(DRUM_PART_ON_CHANNEL_11, absoluteTime = 1)
                channel(0) { program(40, absoluteTime = 2) }
                sysex(LATER_SYSEX, absoluteTime = 40.quarter)
                endOfSong()
            }
        }

        assertEquals(
            prelude(0) + "data f0 41 10 42 12 40 0 7f 0 41 f7" + "data f0 41 10 42 12 40 1a 15 2 f f7" +
                "programChange ch=0 program=40",
            catchUpTo(5.seconds, sequence),
            "The GS reset and the drum-part SysEx should go out again, in file order, before channel 0's program; " +
                "SysEx after the target shouldn't",
        )
    }

    @Test
    fun `each RPN and NRPN parameter is restored as its select followed by its data entry`() {
        val sequence = song {
            track {
                channel(0) {
                    // Pitch-bend range: 12 semitones.
                    controller(101, 0, absoluteTime = 0)
                    controller(100, 0, absoluteTime = 0)
                    controller(6, 12, absoluteTime = 0)
                    controller(38, 0, absoluteTime = 0)
                    // Fine tuning, then the selection is parked on null, as files usually do.
                    controller(101, 0, absoluteTime = 1)
                    controller(100, 1, absoluteTime = 1)
                    controller(6, 72, absoluteTime = 1)
                    controller(101, 127, absoluteTime = 2)
                    controller(100, 127, absoluteTime = 2)
                    // A GS NRPN (vibrato rate).
                    controller(99, 1, absoluteTime = 3)
                    controller(98, 8, absoluteTime = 3)
                    controller(6, 80, absoluteTime = 3)
                    // The bend range changes again later: the latest value before the target counts.
                    controller(101, 0, absoluteTime = 4)
                    controller(100, 0, absoluteTime = 4)
                    controller(6, 7, absoluteTime = 4)
                    controller(101, 127, absoluteTime = 5)
                    controller(100, 127, absoluteTime = 5)
                }
                endOfSong()
            }
        }

        assertEquals(
            prelude(0) +
                "controlChange ch=0 controller=101 value=0" + "controlChange ch=0 controller=100 value=0" +
                "controlChange ch=0 controller=6 value=7" + "controlChange ch=0 controller=38 value=0" +
                "controlChange ch=0 controller=101 value=0" + "controlChange ch=0 controller=100 value=1" +
                "controlChange ch=0 controller=6 value=72" +
                "controlChange ch=0 controller=99 value=1" + "controlChange ch=0 controller=98 value=8" +
                "controlChange ch=0 controller=6 value=80" +
                "controlChange ch=0 controller=101 value=127" + "controlChange ch=0 controller=100 value=127",
            catchUpTo(5.seconds, sequence),
            "Each parameter (bend range, fine tuning, the NRPN) should be selected and then given its latest value, " +
                "and the selection left where the file left it (null), with no select or data entry sent again as a " +
                "plain controller",
        )
    }

    @Test
    fun `volume, expression, pan, modulation and the sustain pedal are each at their value at the target`() {
        val sequence = song {
            track {
                channel(2) {
                    controller(7, 90, absoluteTime = 0)
                    controller(11, 100, absoluteTime = 0)
                    controller(10, 20, absoluteTime = 0)
                    controller(1, 30, absoluteTime = 0)
                    controller(64, 127, absoluteTime = 0)
                    controller(7, 70, absoluteTime = 4.quarter)
                    controller(1, 0, absoluteTime = 4.quarter)
                    controller(11, 50, absoluteTime = 20.quarter)
                }
                endOfSong()
            }
        }

        assertEquals(
            prelude(2) + "controlChange ch=2 controller=7 value=70" + "controlChange ch=2 controller=11 value=100" +
                "controlChange ch=2 controller=10 value=20" + "controlChange ch=2 controller=1 value=0" +
                "controlChange ch=2 controller=64 value=127",
            catchUpTo(5.seconds, sequence),
            "Each controller should be sent once, at its last value before the target (in the order the file first " +
                "set them); expression's change at 10 s comes after the target",
        )
    }

    @Test
    fun `after Reset All Controllers, the controllers it resets are at the values the file set after it`() {
        val sequence = song {
            track {
                channel(0) {
                    controller(7, 90, absoluteTime = 0)
                    controller(11, 40, absoluteTime = 0)
                    controller(1, 64, absoluteTime = 0)
                    controller(64, 127, absoluteTime = 0)
                    pitch(0.5, absoluteTime = 0)
                    channelPressure(30, absoluteTime = 0)
                    controller(121, 0, absoluteTime = 1.quarter)
                    controller(11, 100, absoluteTime = 2.quarter)
                }
                endOfSong()
            }
        }

        assertEquals(
            prelude(0) + "controlChange ch=0 controller=7 value=90" + "controlChange ch=0 controller=11 value=100",
            catchUpTo(5.seconds, sequence),
            "Reset All Controllers resets expression, modulation, the pedals, pitch bend and pressure but not volume, " +
                "so after a seek volume should still be 90, expression the file's later 100 (not 127, nor the 40 " +
                "before the reset), and nothing else sent",
        )
    }

    @Test
    fun `bank select, data entry, parameter selects and channel mode messages aren't sent again as controllers`() {
        val sequence = song {
            track {
                channel(0) {
                    controller(0, 1, absoluteTime = 0)
                    controller(32, 2, absoluteTime = 0)
                    controller(6, 12, absoluteTime = 0) // no parameter selected: does nothing
                    controller(96, 0, absoluteTime = 0)
                    controller(123, 0, absoluteTime = 0)
                    controller(126, 1, absoluteTime = 0)
                    controller(127, 0, absoluteTime = 0)
                }
                endOfSong()
            }
        }

        assertEquals(
            prelude(0) + "controlChange ch=0 controller=0 value=1" + "controlChange ch=0 controller=32 value=2",
            catchUpTo(5.seconds, sequence),
            "Only the bank select should be sent (in its own step); data entry with nothing selected, data " +
                "increment and the channel mode messages shouldn't be replayed",
        )
    }

    @Test
    fun `the catch-up is sent in order - SysEx, bank and program, parameters, controllers, bend, channel then poly pressure`() {
        val sequence = song {
            track {
                // In the file, each kind comes in the reverse of the catch-up's order (bank select, as ever, just
                // before its program).
                channel(0) {
                    keyPressure(60, 50, absoluteTime = 0)
                    channelPressure(40, absoluteTime = 1)
                    pitch(0.5, absoluteTime = 2)
                    controller(7, 100, absoluteTime = 3)
                    controller(101, 0, absoluteTime = 4)
                    controller(100, 0, absoluteTime = 4)
                    controller(6, 2, absoluteTime = 4)
                    controller(0, 8, absoluteTime = 5)
                    program(19, absoluteTime = 6)
                }
                sysex(DRUM_PART_ON_CHANNEL_11, absoluteTime = 7)
                endOfSong()
            }
        }

        assertEquals(
            prelude(0) + "data f0 41 10 42 12 40 1a 15 2 f f7" + "controlChange ch=0 controller=0 value=8" +
                "programChange ch=0 program=19" + "controlChange ch=0 controller=101 value=0" +
                "controlChange ch=0 controller=100 value=0" + "controlChange ch=0 controller=6 value=2" +
                "controlChange ch=0 controller=7 value=100" + "pitchBend ch=0 pitch=12288" +
                "channelPressure ch=0 pressure=40" + "polyphonicPressure ch=0 note=60 pressure=50",
            catchUpTo(5.seconds, sequence),
            "The catch-up should go: SysEx, bank and program, RPN/NRPN, controllers, pitch bend, channel pressure, " +
                "poly pressure",
        )
    }

    @Test
    fun `poly pressure is sent only for the keys that had it, at their last value`() {
        val sequence = song {
            track {
                channel(1) {
                    keyPressure(60, 50, absoluteTime = 0)
                    keyPressure(64, 20, absoluteTime = 0)
                    keyPressure(60, 70, absoluteTime = 1)
                }
                endOfSong()
            }
        }

        assertEquals(
            prelude(1) + "polyphonicPressure ch=1 note=60 pressure=70" + "polyphonicPressure ch=1 note=64 pressure=20",
            catchUpTo(5.seconds, sequence),
            "Only keys 60 and 64 had pressure, so only they should get it again, not every key of every channel",
        )
    }

    @Test
    fun `a seek sends nothing for state the file never set, beyond the defaults`() {
        val sequence = song {
            track {
                channel(0) { repeat(8) { note(60 + it, duration = 1.quarter, absoluteTime = it.quarter) } }
                endOfSong()
            }
        }

        assertEquals(
            prelude(0),
            catchUpTo(5.seconds, sequence),
            "A file of notes alone sets no state, so only the silencing and the defaults should be sent: no poly " +
                "pressure, bend, pressure or controllers",
        )
    }

    @Test
    fun `with reverb off, the file's own reverb level is sent after the effects turn it off`() {
        val sequence = song {
            track {
                channel(0) { controller(91, 60, absoluteTime = 0) }
                endOfSong()
            }
        }

        assertEquals(
            prelude(0) + (0 until 16).map { "controlChange ch=$it controller=91 value=0" } +
                "controlChange ch=0 controller=91 value=60",
            catchUpTo(5.seconds, sequence, DevicePreparationSettings(isReverbOn = false)),
            "Reverb off sends CC91 = 0 on every channel, then the file's own CC91 = 60 goes out, as in normal playback",
        )
    }

    @Test
    fun `the program sounds from the bank selected when it was set, though the file selects another bank later`() {
        val sequence = song {
            track {
                channel(0) {
                    controller(0, 8, absoluteTime = 0)
                    program(40, absoluteTime = 0)
                    controller(0, 0, absoluteTime = 1.quarter) // takes effect only at the next program change
                    program(41, absoluteTime = 20.quarter)
                }
                endOfSong()
            }
        }

        assertEquals(
            prelude(0) + "controlChange ch=0 controller=0 value=8" + "programChange ch=0 program=40" +
                "controlChange ch=0 controller=0 value=0",
            catchUpTo(5.seconds, sequence),
            "Program 40 was chosen from bank 8, so it should be restored from bank 8; then the later bank select 0 " +
                "should be sent too, ready for program 41",
        )
    }

    @Test
    fun `each device is caught up on its own, and ports sharing a device take the last change on either`() {
        val sequence = song {
            track {
                midiPort(0, absoluteTime = 0)
                sysex(GS_RESET_BYTES, absoluteTime = 0)
                channel(0) { controller(7, 50, absoluteTime = 0) }
            }
            track {
                midiPort(1, absoluteTime = 0)
                channel(0) { controller(7, 80, absoluteTime = 1.quarter) }
            }
            track {
                midiPort(2, absoluteTime = 0)
                channel(0) { controller(7, 30, absoluteTime = 2.quarter) }
                endOfSong()
            }
        }
        val first = RecordingMidiDevice("First")
        val second = RecordingMidiDevice("Second")
        val transport = transportOn(sequence, first, second) // ports 0 and 2 play on the first device
        transport.step(FRAME)
        first.clear()
        second.clear()

        transport.seek(5.seconds)
        transport.step(FRAME)
        while (transport.isSettling) transport.step(FRAME)

        assertEquals(
            silencing + defaults(0) + defaults(15) + "data f0 41 10 42 12 40 0 7f 0 41 f7" +
                "controlChange ch=0 controller=7 value=30",
            first.messages,
            "The first device plays ports 0 and 2, so it should get port 0's SysEx, and the volume port 2 set after " +
                "port 0's (the last change on either)",
        )
        assertEquals(
            silencing + defaults(0) + "controlChange ch=0 controller=7 value=80",
            second.messages,
            "The second device plays port 1, so it should get only port 1's volume",
        )
    }

    @Test
    fun `after the file's own reset SysEx, the rest of the catch-up waits as after any reset, with the position held`() {
        val resets = mapOf(
            GM_SYSTEM_ON to "data f0 7e 7f 9 1 f7",
            GM2_SYSTEM_ON to "data f0 7e 7f 9 3 f7",
            GS_RESET_BYTES to "data f0 41 10 42 12 40 0 7f 0 41 f7",
            XG_SYSTEM_ON to "data f0 43 10 4c 0 0 7e 0 f7",
        )
        resets.forEach { (reset, sent) ->
            val sequence = song {
                track {
                    sysex(reset, absoluteTime = 0)
                    channel(0) { program(40, absoluteTime = 1) }
                    endOfSong()
                }
            }
            val device = RecordingMidiDevice()
            val transport = transportOn(sequence, device)
            transport.step(FRAME)
            device.clear()

            transport.seek(5.seconds)
            transport.step(FRAME)
            assertEquals(
                prelude(0) + sent,
                device.messages,
                "After the file's reset ($sent), nothing more should be sent until the wait after a reset has passed",
            )
            transport.step(RESET_WAIT - 1.milliseconds)
            assertEquals(prelude(0) + sent, device.messages, "The wait after $sent should last $RESET_WAIT")
            assertEquals(5.seconds, transport.position, "The position should hold at the target during the wait")
            assertTrue(transport.isSettling, "The seek should still be settling during the wait after $sent")

            transport.step(1.milliseconds)
            assertEquals(
                prelude(0) + sent + "programChange ch=0 program=40",
                device.messages,
                "Once $RESET_WAIT has passed after $sent, the state set after it should go out",
            )
            assertEquals(5.seconds, transport.position, "The position should move on only once the catch-up is out")
            assertFalse(transport.isSettling, "The seek should have settled")
        }
    }

    @Test
    fun `a reset SysEx in the file clears what was set before it on that device`() {
        val sequence = song {
            track {
                channel(0) {
                    program(40, absoluteTime = 0)
                    controller(7, 100, absoluteTime = 0)
                }
                sysex(DRUM_PART_ON_CHANNEL_11, absoluteTime = 0)
                sysex(GS_RESET_BYTES, absoluteTime = 1.quarter)
                channel(1) { program(20, absoluteTime = 2.quarter) }
                endOfSong()
            }
        }

        assertEquals(
            prelude(0, 1) + "data f0 41 10 42 12 40 0 7f 0 41 f7" + "programChange ch=1 program=20",
            catchUpTo(5.seconds, sequence),
            "The GS reset at 0.5 s puts the synth back to its defaults, so the program, the volume and the drum part " +
                "set before it shouldn't come back after a seek past it; only what came after the reset should",
        )
    }

    /**
     * Sends the catch-up for a seek to [target] in [sequence] on one device, letting any wait in it pass, and returns
     * what the device got.
     */
    private fun catchUpTo(
        target: Duration,
        sequence: TimeBasedSequence,
        preparation: DevicePreparationSettings = DevicePreparationSettings(),
    ): List<String> {
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device, options = TransportOptions(preparation = preparation))
        transport.step(FRAME)
        device.clear()
        transport.seek(target)
        transport.step(FRAME)
        while (transport.isSettling) transport.step(FRAME)
        return device.messages
    }

    /** A note at 30 s on channel 15, so the song is long enough to seek in and has nothing due near the targets. */
    private fun TrackBuilder.endOfSong() = channel(15) { note(60, duration = SONG_TPQ, absoluteTime = 60 * SONG_TPQ) }

    private companion object {
        val GS_RESET_BYTES = bytes(0xF0, 0x41, 0x10, 0x42, 0x12, 0x40, 0x00, 0x7F, 0x00, 0x41, 0xF7)
        val DRUM_PART_ON_CHANNEL_11 = bytes(0xF0, 0x41, 0x10, 0x42, 0x12, 0x40, 0x1A, 0x15, 0x02, 0x0F, 0xF7)
        val LATER_SYSEX = bytes(0xF0, 0x41, 0x10, 0x42, 0x12, 0x40, 0x11, 0x15, 0x02, 0x18, 0xF7)
        val GM_SYSTEM_ON = bytes(0xF0, 0x7E, 0x7F, 0x09, 0x01, 0xF7)
        val GM2_SYSTEM_ON = bytes(0xF0, 0x7E, 0x7F, 0x09, 0x03, 0xF7)
        val XG_SYSTEM_ON = bytes(0xF0, 0x43, 0x10, 0x4C, 0x00, 0x00, 0x7E, 0x00, 0xF7)

        fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        /** What a seek sends first to each device, as pausing does: sustain off and All Sound Off, on every channel. */
        val silencing: List<String> = (0 until 16).flatMap {
            listOf("controlChange ch=$it controller=64 value=0", "controlChange ch=$it controller=120 value=0")
        }

        /**
         * What every catch-up here starts with (the reset off, the effects on, so none are sent): the silencing, then
         * the defaults for [channels] and channel 15 (where [endOfSong] plays).
         */
        fun prelude(vararg channels: Int): List<String> = silencing + (channels.toList() + 15).flatMap { defaults(it) }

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
