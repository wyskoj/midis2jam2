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

package org.wysko.midis2jam2.starter

import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.DisplayChoice
import org.wysko.midis2jam2.starter.configuration.Resolution

/**
 * A connected monitor: where it sits on the desktop ([x], [y]) and its current [width] and [height], all in physical
 * pixels (what GLFW uses, whatever the monitor's scaling), its current [refreshRate], whether it is the [isPrimary]
 * one, and its [number] as the system counts it, from 1.
 */
data class Monitor(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Int,
    val isPrimary: Boolean,
    val number: Int,
) {
    val size: Resolution get() = Resolution(width, height)

    /** This monitor, as the setting remembers it. */
    fun toChoice(): DisplayChoice = DisplayChoice(x, y, width, height)
}

/**
 * The monitor [choice] names, or `null` if it isn't connected. A monitor at the same place and size is it; failing
 * that, one at the same place whose resolution has since changed.
 */
fun List<Monitor>.find(choice: DisplayChoice): Monitor? =
    firstOrNull { it.toChoice() == choice } ?: firstOrNull { it.x == choice.x && it.y == choice.y }

/**
 * The monitor a performance opens on for [choice]: the monitor it names if connected, else the primary one (so a
 * remembered monitor that's been unplugged falls back without changing the setting). `null` if none can be seen.
 */
fun List<Monitor>.choose(choice: DisplayChoice?): Monitor? =
    choice?.let(::find) ?: firstOrNull { it.isPrimary } ?: firstOrNull()

/** The monitors connected now, or none where they can't be seen (Android, a headless process). */
internal expect fun connectedMonitors(): List<Monitor>

/**
 * Whether a performance can be opened on a monitor other than the primary one. Not on macOS, whose LWJGL 2 backend
 * always uses the primary monitor.
 */
internal expect fun isDisplayChoiceSupported(): Boolean

/** The highest refresh rate [monitor] offers at [size], for fullscreen; its current rate if it has none at that size. */
internal expect fun fullscreenRefreshRate(monitor: Monitor, size: Resolution): Int
