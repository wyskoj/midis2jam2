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

import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/**
 * A song on several MIDI ports adds several synthesizers' audio together, which can go past full scale even though
 * each limits its own. [PeakLimiter] keeps the sum in range without touching audio that is already within it.
 */
class PeakLimiterTest {
    private fun tone(frames: Int, amplitude: Double) =
        FloatArray(frames * 2) { (amplitude * sin(it / 2 * 0.05)).toFloat() }

    @Test
    fun `audio within full scale passes through unchanged`() {
        val audio = tone(10_000, 0.8)
        val original = audio.copyOf()

        PeakLimiter(48_000).process(audio, 10_000)

        assertContentEquals(original, audio)
    }

    @Test
    fun `audio past full scale is brought within it`() {
        val audio = tone(10_000, 1.8)

        PeakLimiter(48_000).process(audio, 10_000)

        assertTrue(audio.all { abs(it) <= 1f }, "Peak was ${audio.maxOf { abs(it) }}")
    }

    @Test
    fun `after a loud moment, the level comes back`() {
        val audio = tone(2_000, 1.8) + tone(48_000, 0.5)
        val quietPart = tone(48_000, 0.5)

        PeakLimiter(48_000).process(audio, 50_000)

        // A second after the loud part, the quiet part is at (almost) its own level again.
        val end = audio.copyOfRange(audio.size - 2_000, audio.size)
        val expected = quietPart.copyOfRange(quietPart.size - 2_000, quietPart.size)
        assertTrue(end.indices.all { abs(end[it] - expected[it]) < 0.001f })
    }
}
