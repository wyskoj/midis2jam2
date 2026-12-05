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
import kotlin.math.exp
import kotlin.math.max

/**
 * Keeps interleaved stereo audio within full scale by turning it down where it would go over, and back up gradually
 * after.
 *
 * Each FluidSynth limits its own output, but a song on several MIDI ports is several synthesizers added together, and
 * the sum can still go over. This catches that: it turns down at once (no look-ahead) and comes back up with a
 * [releaseMillis] time constant, which is gentler than clipping. Audio that stays within full scale passes unchanged.
 */
internal class PeakLimiter(sampleRate: Int, releaseMillis: Double = 100.0) {
    private val release = exp(-1.0 / (sampleRate * releaseMillis / MILLIS_PER_SECOND))
    private var gain = 1.0

    /** Limits the first [frames] frames of [audio] in place. */
    fun process(audio: FloatArray, frames: Int) {
        for (frame in 0 until frames) {
            val left = frame * 2
            val peak = max(abs(audio[left]), abs(audio[left + 1])).toDouble()
            val allowed = if (peak > CEILING) CEILING / peak else 1.0
            gain = if (allowed < gain) allowed else allowed - (allowed - gain) * release
            if (gain < 1.0) {
                audio[left] = (audio[left] * gain).toFloat()
                audio[left + 1] = (audio[left + 1] * gain).toFloat()
            }
        }
    }

    private companion object {
        /** Just under full scale, as FluidSynth's own limiter aims. */
        const val CEILING = 0.9999
        const val MILLIS_PER_SECOND = 1000.0
    }
}
