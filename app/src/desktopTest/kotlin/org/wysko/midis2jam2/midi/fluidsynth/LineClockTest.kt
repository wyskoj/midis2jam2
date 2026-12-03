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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Live FluidSynth times every message by [LineClock]: which frame the device will be playing at a given moment. It
 * must read through the device's coarse, late position reports to the true timeline, and follow the timeline when an
 * underrun moves it, without mistaking a few late reports for one. Synthetic device positions, no audio.
 */
class LineClockTest {
    private val rate = 48_000
    private val nanosPerFrame = 1e9 / rate

    /** A device whose stream started at [origin]: at [nanos] it has played this many frames, reported [lag] late. */
    private fun position(nanos: Long, origin: Long, lag: Long = 0) = ((nanos - lag - origin) / nanosPerFrame).toLong()

    /** Writes every 2.7 ms (128 frames) from [from] for [millis], reporting positions [lag] late (varying). */
    private fun LineClock.feed(from: Long, millis: Int, origin: Long, lag: (Int) -> Long = { 0 }): Long {
        var now = from
        var write = 0
        while (now < from + millis * 1_000_000L) {
            record(now, position(now, origin, lag(write)))
            now += (128 * nanosPerFrame).toLong()
            write++
        }
        return now
    }

    @Test
    fun `it doesn't answer until it has a second of positions`() {
        val clock = LineClock(rate)
        val now = clock.feed(0, 500, origin = 0)

        assertNull(clock.frameHeardAt(now))
        val later = clock.feed(now, 600, origin = 0)
        assertNotNull(clock.frameHeardAt(later))
    }

    @Test
    fun `it finds the true timeline under late, coarse position reports`() {
        val clock = LineClock(rate)
        // Positions come late by 0 to 10 ms, varying, as a device reporting coarsely does.
        val now = clock.feed(0, 2000, origin = 1_000_000_000L) { write -> (write % 4) * 2_500_000L }

        val heard = assertNotNull(clock.frameHeardAt(now + 100_000_000L))
        val expected = position(now + 100_000_000L, origin = 1_000_000_000L)
        assertTrue(abs(heard - expected) <= 2, "Expected frame $expected, got $heard")
    }

    @Test
    fun `after an underrun moves the stream later, it follows the new timeline`() {
        val clock = LineClock(rate)
        var now = clock.feed(0, 2000, origin = 0)
        // An underrun: the device waited 300 ms, so every frame is heard 300 ms later from here on.
        now = clock.feed(now, 1000, origin = 300_000_000L)

        val heard = assertNotNull(clock.frameHeardAt(now))
        assertTrue(abs(heard - position(now, origin = 300_000_000L)) <= 2, "Should follow the stream 300 ms later")
        assertEquals(1, clock.jumps)
    }

    @Test
    fun `a moment of late reports isn't taken for an underrun`() {
        val clock = LineClock(rate)
        var now = clock.feed(0, 2000, origin = 0)
        // 50 ms of reports 30 ms late, then back to normal.
        now = clock.feed(now, 50, origin = 0) { 30_000_000L }
        now = clock.feed(now, 500, origin = 0)

        assertEquals(0, clock.jumps)
        val heard = assertNotNull(clock.frameHeardAt(now))
        assertTrue(abs(heard - position(now, origin = 0)) <= 2)
    }
}
