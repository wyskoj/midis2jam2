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

package org.wysko.midis2jam2.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.wysko.midis2jam2.renderer.RendererMessage

/**
 * The app's one run, as Play sees it: whether a performance or a recording [isRunning] (so nothing else can start), and
 * whether a performance [isLoading] (its songs being read, its output opened, its window and first band made), from
 * [play] until its first song starts. A run in this process reports to it through its listener ([songStarted],
 * [ended]); one in the renderer child through its messages ([rendererMessage]), and the child exiting.
 *
 * The two change in an order that never shows Play as neither ready nor loading in between.
 */
internal class PerformanceRun {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean>
        get() = _isRunning

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean>
        get() = _isLoading

    /** A performance was asked for: it runs, and loads until its first song starts. */
    fun play() {
        _isLoading.value = true
        _isRunning.value = true
    }

    /** A recording was asked for: it runs, but never loads, having progress of its own. */
    fun record() {
        _isRunning.value = true
    }

    /** A song started, so the run has loaded. A song that couldn't be played doesn't count: the next one may. */
    fun songStarted() {
        _isLoading.value = false
    }

    /** The run has ended, whether or not a song ever started: the app is free to play again. */
    fun ended() {
        _isRunning.value = false
        _isLoading.value = false
    }

    /** What a renderer child's [message] means for the run: a song started, or the run ended. */
    fun rendererMessage(message: RendererMessage) {
        when (message.type) {
            RendererMessage.TRACK_START -> songStarted()
            RendererMessage.FINISH -> ended()
        }
    }
}
