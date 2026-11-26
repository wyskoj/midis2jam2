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

package org.wysko.midis2jam2.performance

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.domain.GervillMidiDevice
import org.wysko.midis2jam2.starter.MidiPackage
import org.wysko.midis2jam2.testing.FRAME
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.transportOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Playing a file whose tracks are spread over more than one MIDI port (issue #227).
 *
 * Each port has 16 channels of its own, so a piano on channel 1 of port 1 and an alto sax on channel 1 of port 2 have
 * to reach different synthesizers to both be heard. Played on one, the last program change wins, and the piano part
 * sounds like a saxophone.
 *
 * The transport's catch-up (see `TransportCatchUpTest`) is what sends each channel's state to its port's device, so
 * these tests seek part way through the file and look at which program each device is left with.
 */
class MultiPortPlaybackTest {

    private val piano = 0
    private val altoSax = 65

    @Test
    @Spec("midi.ports.playback.gervill")
    fun `each MIDI port's channels reach a device of their own`() {
        val first = RecordingMidiDevice("Port 1")
        val second = RecordingMidiDevice("Port 2")

        seekPartWay(MidiFixtures.twoPorts(first = piano, second = altoSax), first, second)

        assertEquals("programChange ch=0 program=$piano", first.programChanges().last(), "Port 1's device")
        assertEquals("programChange ch=0 program=$altoSax", second.programChanges().last(), "Port 2's device")
        assertTrue(
            first.programChanges().none { it.endsWith("program=$altoSax") },
            "Port 1's device should never be told about port 2's program",
        )
    }

    @Test
    @Spec("midi.ports.playback.external")
    fun `a single device plays every MIDI port on its own 16 channels`() {
        val device = RecordingMidiDevice()

        seekPartWay(MidiFixtures.twoPorts(first = piano, second = altoSax), device)

        assertEquals(
            "programChange ch=0 program=$altoSax",
            device.programChanges().last(),
            "Both ports' channel 1 is the device's channel 1, so the last program change on either is in effect",
        )
    }

    @Test
    @Spec("midi.ports.playback.gervill")
    fun `Gervill plays each MIDI port on a synthesizer of its own`() {
        val ports = MidiPackage.gervillPorts(portCount = 3)

        assertEquals(3, ports.distinctDevices.size, "Three ports need three synthesizers, got ${ports.devices}")
        assertSame(GervillMidiDevice.instance, ports[0], "The first port plays on the app's own Gervill")
        assertTrue(ports.devices.all { it is GervillMidiDevice })
    }

    /** Plays [file] on [devices] (port `n` on device `n % size`) from part way through, which catches each up. */
    private fun seekPartWay(file: TimeBasedSequence, vararg devices: RecordingMidiDevice) {
        val transport = transportOn(file, *devices)
        transport.step(FRAME)
        transport.seek(1.seconds)
        transport.step(FRAME)
        transport.close()
    }

    private fun RecordingMidiDevice.programChanges() = messages.filter { it.startsWith("programChange") }
}
