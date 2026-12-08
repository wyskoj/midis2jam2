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
 * [size], or `null` to leave it at jME's default, and the [monitor] it opens on (`null` for wherever jME puts it).
 */
internal data class PerformanceWindow(val mode: WindowMode, val size: Resolution?, val monitor: Monitor? = null) {
    /**
     * Whether this window opens on a monitor jME can't put it on by itself: any but the primary one, which jME's own
     * placement and fullscreen use.
     */
    val isOnOtherMonitor: Boolean get() = monitor != null && !monitor.isPrimary
}

/**
 * Where a window of [size] goes to be centred on [monitor], in desktop coordinates. A window as big as the monitor
 * (borderless, or fullscreen before it takes the monitor over) sits at the monitor's corner.
 */
internal fun centredOn(monitor: Monitor, size: Resolution): Pair<Int, Int> =
    monitor.x + ((monitor.width - size.width) / 2).coerceAtLeast(0) to
        monitor.y + ((monitor.height - size.height) / 2).coerceAtLeast(0)

/**
 * The window to open for [config], on a screen of [screen] (`null` if it couldn't be measured), the one place this is
 * decided. A recording ([videoSize] given) always opens a decorated window, whatever the window mode setting says
 * (#469): the video's size, or if that doesn't fit on the screen, the video's shape shrunk to fit ([previewWindowSize]).
 * The video itself is drawn off-screen at its own size, so only the preview is smaller. Otherwise the window mode is
 * honoured as [onPlatform] allows, filling the screen or, windowed, sized per the resolution settings.
 */
internal fun performanceWindow(
    config: PerformanceConfig,
    isWindows: Boolean,
    screen: Resolution?,
    videoSize: Resolution? = null,
): PerformanceWindow {
    if (videoSize != null) return PerformanceWindow(WindowMode.Windowed, previewWindowSize(videoSize, screen))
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

/**
 * The size of a recording's preview window: [video]'s size if it fits in the share of the [screen] a window gets
 * ([preferredResolution], which leaves room for the title bar and taskbar), else the same shape scaled down to fit it.
 * With the screen unmeasured, the video's size.
 */
internal fun previewWindowSize(video: Resolution, screen: Resolution?): Resolution {
    val room = screen?.let(::preferredResolution) ?: return video
    if (video.width <= room.width && video.height <= room.height) return video
    val scale = minOf(room.width.toDouble() / video.width, room.height.toDouble() / video.height)
    return Resolution((video.width * scale).toInt().coerceAtLeast(1), (video.height * scale).toInt().coerceAtLeast(1))
}

internal fun preferredResolution(screenResolution: Resolution): Resolution =
    with(screenResolution) {
        Resolution((width * 0.95).toInt(), (height * 0.85).toInt())
    }
