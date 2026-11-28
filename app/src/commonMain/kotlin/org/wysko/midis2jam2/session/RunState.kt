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

import kotlin.reflect.KClass

/**
 * State that outlives a song: what a run keeps from one song to the next (the HUD's hidden flag, say), made when first
 * asked for and the same one for every song of the run, however it is moved between songs. It is gone when the run is.
 * Every song's [PerformanceManager][org.wysko.midis2jam2.manager.PerformanceManager] reaches the run's as `run`.
 *
 * Use it on the render thread.
 */
class RunState {
    private val states = mutableMapOf<KClass<*>, Any>()

    /** The run's state of type [T], made with [create] the first time it is asked for. */
    inline fun <reified T : Any> getOrPut(noinline create: () -> T): T = getOrPut(T::class, create)

    /** The run's state of class [type], made with [create] the first time it is asked for. */
    fun <T : Any> getOrPut(type: KClass<T>, create: () -> T): T {
        @Suppress("UNCHECKED_CAST")
        return states.getOrPut(type, create) as T
    }
}
