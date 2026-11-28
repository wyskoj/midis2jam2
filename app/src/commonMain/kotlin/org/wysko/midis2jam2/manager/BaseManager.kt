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

import com.jme3.app.Application
import com.jme3.app.SimpleApplication
import com.jme3.app.state.BaseAppState

/**
 * One concern of a running performance, attached to the engine as an app state.
 *
 * **Teardown contract.** A manager, and every sub-state it attaches (the camera plugins, for instance), leaves things
 * as it found them when it is detached and cleaned up:
 *
 * - the children of the root node and of the GUI node,
 * - the input mappings, and the listeners on them,
 * - the viewport processors and post-processing filters,
 * - the attached app states.
 *
 * Whatever a manager adds in `initialize` (or `onEnable`), it removes in `cleanup` (or `onDisable`). A manager's
 * sub-states may be cleaned up a frame after the manager itself, because the engine initialises and cleans up a state
 * attached from within another's `initialize` on the following update. A song's managers are replaced by the next
 * song's, so one that forgets leaves something of every song it has played (`SongSwapTeardownTest` enforces this).
 *
 * A manager is made with the song's [PerformanceManager] and finds its siblings through it, never by asking the engine
 * for an app state: the performance holds a reference to each manager the others need.
 */
abstract class BaseManager(
    /** The song's performance, which a manager reaches its siblings and the song's helpers through. */
    protected val context: PerformanceManager,
) : BaseAppState() {
    override fun initialize(app: Application): Unit = Unit

    override fun cleanup(app: Application?): Unit = Unit
    override fun onEnable(): Unit = Unit
    override fun onDisable(): Unit = Unit

    /**
     * The song has played to the end of its outro. Told once, on the render thread, before the song is torn down; a
     * song torn down before its end (the performance closed, or an error) isn't told, and is only cleaned up.
     */
    open fun songFinished(): Unit = Unit

    protected val app: SimpleApplication
        get() = context.app
}