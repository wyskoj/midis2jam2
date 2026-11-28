/*
 * Copyright (C) 2025 Jacob Wysko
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

package org.wysko.midis2jam2.manager

import org.wysko.midis2jam2.instrument.algorithmic.Collector
import kotlin.time.Duration

/**
 * The collector registry of one song: every [Collector] its band and displays read the song through, so that they can
 * all be moved to a new time together when the playback seeks or loops.
 *
 * One is made for each song and held by its [PerformanceManager] ([PerformanceManager.collectors]); collectors join it
 * with [registerCollector].
 */
class CollectorsManager {
    private val collectors: MutableList<Collector<*>> = mutableListOf()

    /** Adds [collector], to be moved with the others from now on. */
    fun register(collector: Collector<*>) {
        collectors += collector
    }

    /** Moves every collector to [time]. */
    fun seek(time: Duration) {
        collectors.forEach { it.seek(time) }
    }

    companion object {
        /** Adds [collector] to this performance's [collectors][PerformanceManager.collectors]. */
        fun PerformanceManager.registerCollector(collector: Collector<*>) {
            this.collectors.register(collector)
        }
    }
}