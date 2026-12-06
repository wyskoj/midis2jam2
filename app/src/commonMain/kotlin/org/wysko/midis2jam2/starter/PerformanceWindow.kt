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

import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.WindowMode
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.configuration.Resolution

/**
 * The window a performance opens: how it occupies the screen ([mode], never a mode this platform can't honour), and its
 * [size], or `null` to leave it at jME's default.
 */
internal data class PerformanceWindow(val mode: WindowMode, val size: Resolution?)

/**
 * The window to open for [config], on a screen of [screen] (`null` if it couldn't be measured), the one place this is
 * decided. A recording ([videoSize] given) always opens a decorated window the size of its video, whatever the window
 * mode setting says: the video's frame buffer and cameras are that size (#469). Otherwise the window mode is honoured as
 * [onPlatform] allows, filling the screen or, windowed, sized per the resolution settings.
 */
internal fun performanceWindow(
    config: PerformanceConfig,
    isWindows: Boolean,
    screen: Resolution?,
    videoSize: Resolution? = null,
): PerformanceWindow {
    if (videoSize != null) return PerformanceWindow(WindowMode.Windowed, videoSize)
    val graphics = config.settings.graphicsSettings
    return when (val mode = graphics.windowMode.onPlatform(isWindows)) {
        WindowMode.Fullscreen, WindowMode.BorderlessFullscreen -> PerformanceWindow(mode, screen)
        WindowMode.Windowed -> with(graphics.resolutionSettings) {
            PerformanceWindow(
                mode,
                if (isUseDefaultResolution) screen?.let(::preferredResolution)
                else Resolution(resolutionWidth, resolutionHeight),
            )
        }
    }
}

/**
 * This window mode as the platform can honour it: borderless fullscreen is Windows-only (see `applyBorderlessWindow`),
 * so elsewhere it is real fullscreen.
 */
internal fun WindowMode.onPlatform(isWindows: Boolean): WindowMode =
    if (this == WindowMode.BorderlessFullscreen && !isWindows) WindowMode.Fullscreen else this

internal fun preferredResolution(screenResolution: Resolution): Resolution =
    with(screenResolution) {
        Resolution((width * 0.95).toInt(), (height * 0.85).toInt())
    }
