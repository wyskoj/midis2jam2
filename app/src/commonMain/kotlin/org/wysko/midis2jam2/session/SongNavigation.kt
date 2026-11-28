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

/**
 * Where a song is in its run, and how to move to another song, as the song's managers see it (its
 * [PerformanceManager][org.wysko.midis2jam2.manager.PerformanceManager] hands it out). A request may be made from
 * anywhere, an input handler of one of the song's managers included: it takes effect between frames, since it tears
 * the song down.
 */
interface SongNavigation {
    /** The current song's place among the songs that loaded, counting from 0. */
    val position: Int

    /** How many songs loaded. */
    val songCount: Int

    /**
     * Moves to the next song whose band can be built, or finishes the run if there is none: from the last song, that is
     * the end of the run, as playing it out would be.
     */
    fun next()

    /**
     * Moves to the previous song whose band can be built; from the first, or if none before this one can be built, it
     * plays this song again from the start.
     */
    fun previous()

    /** A run of one song that goes nowhere: for a performance made outside a session. */
    object None : SongNavigation {
        override val position: Int = 0
        override val songCount: Int = 1

        override fun next() = Unit

        override fun previous() = Unit
    }
}
