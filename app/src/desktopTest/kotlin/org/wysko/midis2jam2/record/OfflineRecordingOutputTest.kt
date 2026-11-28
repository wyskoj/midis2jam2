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

package org.wysko.midis2jam2.record

import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.testing.MidiFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * A recording's output, which the session opens and makes its transport on: the offline synthesizer that renders the
 * audio, sized for the song's MIDI ports, and a transport that only keeps the time, a frame at a time, as the video's
 * frames go by. A transport that made sound, or kept the wall clock's time, would put the audio out of step.
 */
class OfflineRecordingOutputTest {

    @Test
    fun `opening it makes the synthesizer for every MIDI port, and a frame-stepped transport that starts paused`() {
        val output = OfflineRecordingOutput(soundbank = null, preparation = DevicePreparationSettings())
        val open = output.open(portCount = 2)
        try {
            assertEquals(2, output.synthesizer.ports.size, "The synthesizer should play each of the song's MIDI ports")

            val transport = open.makeTransport(MidiFixtures.singleProgram(0), TransportOptions(startsPaused = true))
            assertIs<FrameSteppedTransport>(transport, "A recording's transport should move a frame at a time")
            assertFalse(transport.isPlaying, "The transport should start paused, as the session asks")
            transport.close()
        } finally {
            output.synthesizer.close()
        }
    }

    @Test
    fun `closing the run's transport closes the synthesizer`() {
        val output = OfflineRecordingOutput(soundbank = null, preparation = DevicePreparationSettings())
        val transport = output.open(portCount = 1)
            .makeTransport(MidiFixtures.singleProgram(0), TransportOptions(startsPaused = true))
        try {
            transport.close()

            assertFalse(
                output.synthesizer.isOpen,
                "The session only closes the run's transport, and closing it should close the synthesizer too",
            )
        } finally {
            output.synthesizer.close()
        }
    }

    @Test
    fun `closing the output before its transport is made closes the synthesizer`() {
        val output = OfflineRecordingOutput(soundbank = null, preparation = DevicePreparationSettings())

        output.open(portCount = 1).close()

        assertFalse(output.synthesizer.isOpen, "A run ended before its transport was made should close the synthesizer")
    }
}
