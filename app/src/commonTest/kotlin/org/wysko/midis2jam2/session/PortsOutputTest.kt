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

package org.wysko.midis2jam2.session

import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/**
 * An output on several MIDI ports that fails to open one of them doesn't leave the ones it already opened behind: a
 * run that can't start must not keep a synthesizer (and its soundbank) open.
 */
class PortsOutputTest {

    @Test
    fun `a device that can't be opened closes the devices opened before it`() {
        val first = RecordingMidiDevice("First")
        val second = RecordingMidiDevice("Second").apply { failsToOpen = true }
        val output = PortsOutput(TransportDriver.FrameStepped) { MidiPorts(listOf(first, second)) }

        assertFailsWith<IllegalStateException> { output.open(portCount = 2) }

        assertFalse(first.isOpen, "The device opened first should not be left open")
        assertEquals(1, first.closeCount, "The device opened first should be closed once")
        assertEquals(0, second.closeCount, "The device that never opened has nothing to close")
    }
}
