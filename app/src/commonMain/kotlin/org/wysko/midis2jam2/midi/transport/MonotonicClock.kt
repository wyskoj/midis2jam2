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

import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * A clock that only ever moves forward, at the rate of real time, whatever happens to the time of day: the
 * [LiveTransport] times the song by it, so changing the system's time can't make the music jump or stall.
 */
fun interface MonotonicClock {
    /** The time now, from some fixed but arbitrary origin. */
    fun now(): Duration

    companion object {
        /** The system's monotonic clock (`System.nanoTime` on the JVM). */
        val System: MonotonicClock = object : MonotonicClock {
            private val origin = TimeSource.Monotonic.markNow()

            override fun now(): Duration = origin.elapsedNow()
        }
    }
}
