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

/**
 * Which frame of an audio stream is heard when, worked out from the sound device's own clock.
 *
 * As audio is written, [record] is given the time (in `System.nanoTime` nanoseconds) and the device's frame position:
 * how many frames it has played. Each pair puts the stream's start, its *origin*, at `time - position / rate`. The
 * device reports its position coarsely and late, never early, so the earliest origin among the recent pairs is the
 * truest; [frameHeardAt] uses it.
 *
 * An underrun (the device ran out of audio and waited) moves the whole stream later for good. When the recent origins
 * have all been well later than the one in use for a while, the clock takes the new timeline: it forgets the older
 * pairs. Until it has a second's worth of pairs it doesn't answer.
 */
internal class LineClock(
    framesPerSecond: Int,
    private val window: Int = 400,
    private val warmUpNanos: Long = 1_000_000_000L,
    /**
     * How much later than the origin in use recent origins must be to count as a new timeline. Underruns move it by
     * hundreds of milliseconds; the device's coarse positions only by a few.
     */
    private val jumpNanos: Long = 20_000_000L,
    /** How many pairs in a row must be that much later: 64 writes of 128 frames is about 170 ms. */
    private val jumpPairs: Int = 64,
) {
    private val nanosPerFrame = 1e9 / framesPerSecond
    private val origins = DoubleArray(window)
    private var count = 0
    private var next = 0
    private var firstNanos = Long.MIN_VALUE
    private var lastNanos = Long.MIN_VALUE
    private var laterInARow = 0

    init {
        require(window >= jumpPairs) { "The window must hold at least the $jumpPairs pairs a new timeline is seen by" }
    }

    /** How many times the clock has moved to a new timeline, for diagnostics. */
    var jumps: Int = 0
        private set

    /** Notes that the device had played [framePosition] frames at [nanos]. */
    @Synchronized
    fun record(nanos: Long, framePosition: Long) {
        val origin = nanos - framePosition * nanosPerFrame
        if (count > 0 && origin > earliest() + jumpNanos) {
            laterInARow++
            if (laterInARow >= jumpPairs) moveToNewTimeline()
        } else {
            laterInARow = 0
        }
        if (firstNanos == Long.MIN_VALUE) firstNanos = nanos
        lastNanos = nanos
        origins[next] = origin
        next = (next + 1) % window
        if (count < window) count++
    }

    /** The frame heard at [nanos], or null until the clock has a second's worth of the device's positions. */
    @Synchronized
    fun frameHeardAt(nanos: Long): Long? {
        if (count == 0 || lastNanos - firstNanos < warmUpNanos) return null
        return ((nanos - earliest()) / nanosPerFrame).toLong()
    }

    /**
     * Keeps only the pairs on the new timeline: the ones before the pair being recorded that were later in a row (the
     * pair being recorded is added after).
     */
    private fun moveToNewTimeline() {
        val keep = jumpPairs - 1
        val kept = DoubleArray(keep) { origins[Math.floorMod(next - keep + it, window)] }
        kept.copyInto(origins)
        count = keep
        next = keep % window
        laterInARow = 0
        jumps++
    }

    private fun earliest(): Double {
        var min = Double.MAX_VALUE
        for (i in 0 until count) if (origins[i] < min) min = origins[i]
        return min
    }
}
