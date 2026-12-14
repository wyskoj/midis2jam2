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

package org.wysko.midis2jam2.manager

import com.jme3.app.Application
import org.wysko.midis2jam2.arrange.ArrangementGhosts

/**
 * Applies the config's saved arrangement. Done here rather than at band build because drum set visibility needs the
 * managers to exist. Hidden instruments are already left out of the band, except while arranging, when they're shown
 * see-through.
 */
class ArrangementManager(context: PerformanceManager) : BaseManager(context) {
    private val ghosts = ArrangementGhosts()

    override fun initialize(app: Application) {
        val instruments = context.config.arrangement.instruments
        if (instruments.isEmpty()) return
        context.instruments.forEach { instrument ->
            instruments[instrument.arrangementKey]?.let { staging ->
                staging.placement?.let { instrument.arrangeAt(it.toTransform()) }
                instrument.arrangementHidden = staging.hidden == true
            }
        }
    }

    override fun update(tpf: Float) {
        if (!context.config.isArranging) return
        context.instruments.forEach { ghosts.update(it.arrangement, it.arrangementHidden) }
    }
}
