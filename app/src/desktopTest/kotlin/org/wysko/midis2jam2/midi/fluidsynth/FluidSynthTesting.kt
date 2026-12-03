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

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The app's FluidSynth, for tests that need the real library. Skips the test (rather than failing it) on a platform
 * with no library bundled: a Mac until its library is committed, an arm64 machine.
 */
internal fun fluidSynthOrSkip(): FluidSynthApi {
    assumeTrue(FluidSynthLibrary.isAvailable, "No FluidSynth library is bundled for this platform")
    return FluidSynthLibrary.load()
}

/** A sample louder than this is sound: well above silence, well below a note played softly. */
internal const val AUDIBLE: Int = 300

/** The first frame of interleaved stereo [samples] louder than [AUDIBLE] at or after [from], or null. */
internal fun firstAudibleFrame(samples: ShortArray, from: Int = 0): Int? {
    for (i in from * 2 until samples.size) if (abs(samples[i].toInt()) > AUDIBLE) return i / 2
    return null
}

/** The level of frames [from] until [until] of interleaved stereo [samples], in dB below full scale. */
internal fun levelDb(samples: ShortArray, from: Int = 0, until: Int = samples.size / 2): Double {
    var sum = 0.0
    for (i in from * 2 until until * 2) sum += samples[i].toDouble() * samples[i]
    val rms = sqrt(sum / ((until - from) * 2).coerceAtLeast(1)) / Short.MAX_VALUE
    return 20 * log10(rms.coerceAtLeast(1e-9))
}

/** Renders [frames] frames from [engine], [chunk] at a time. */
internal fun FluidSynthEngine.renderFor(frames: Int, chunk: Int = 1024): ShortArray {
    val out = ShortArray(frames * 2)
    val buffer = ShortArray(chunk * 2)
    var done = 0
    while (done < frames) {
        val length = minOf(chunk, frames - done)
        render(buffer, length)
        buffer.copyInto(out, done * 2, 0, length * 2)
        done += length
    }
    return out
}
