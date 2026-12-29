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

import org.wysko.midis2jam2.instrument.family.percussion.drumset.DrumSet
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Arrange mode, as the Arrange tab opens it: the song's whole band stands on stage at once, and nothing plays.
 */
class ArrangeModeTest {

    @Test
    fun `every instrument of the song is on stage at once, and the song never plays`() {
        HeadlessPerformance.start(
            MidiFixtures.theWholeBand(),
            isArranging = true,
            ticksInstruments = true,
            fixedStepFps = FPS,
        ).use { performance ->
            val startedAt = performance.onEngineThread { performance.performance.time }

            // Long enough that a played song would be well into its first notes.
            performance.awaitFrames(FPS * 3)

            performance.onEngineThread {
                assertFalse(performance.transport.isPlaying, "The transport should never be started")
                assertEquals(startedAt, performance.performance.time, "The band should stay where it started")

                val band = performance.performance.instruments
                assertTrue(band.size > 1, "The fixture should have a band of several instruments, not $band")
                // Only one drum set is shown at a time, as when the song plays.
                val hidden = band.filter { it !is DrumSet && !it.isVisible }
                assertEquals(emptyList(), hidden, "Every instrument should be on stage")
            }
            assertTrue(
                performance.output.messages.none { it.startsWith("noteOn") },
                "No note should be played, but the output was sent ${performance.output.messages}",
            )
        }
    }

    private companion object {
        const val FPS = 60
    }
}
