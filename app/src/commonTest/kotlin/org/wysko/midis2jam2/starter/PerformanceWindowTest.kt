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

import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.ResolutionSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.WindowMode
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.configuration.Resolution
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Protects [performanceWindow], the one place the performance window's mode and size are decided.
 *
 * A recording draws into a frame buffer the size of its video, so its window must be that size too. The recorder used
 * to override the window mode setting when the window was set up, but the borderless step read the setting again once
 * the window was open, and stretched the recording's window over the screen (#469). Here a recording gets a decorated
 * window the video's size whatever the setting (scaled down to the screen, keeping its shape, when it doesn't fit),
 * while a performance still gets the window its settings ask for.
 */
class PerformanceWindowTest {
    private val screen = Resolution(2560, 1440)
    private val video = Resolution(1280, 720)

    private fun config(mode: WindowMode, resolution: ResolutionSettings = ResolutionSettings()) =
        PerformanceConfig(
            settings = AppSettings(graphicsSettings = GraphicsSettings(windowMode = mode, resolutionSettings = resolution))
        )

    @Test
    @Spec("record.window.ignores-window-mode")
    fun `a recording's window is decorated and the video's size, whatever the window mode`() {
        for (mode in WindowMode.entries) for (isWindows in listOf(true, false)) {
            assertEquals(
                PerformanceWindow(WindowMode.Windowed, video),
                performanceWindow(config(mode), isWindows, screen, video),
                "A recording's window should be a decorated window the video's size, but with the window mode $mode " +
                    "(on Windows: $isWindows) it wasn't.",
            )
        }
    }

    @Test
    @Spec("record.size.any-screen")
    fun `a video bigger than the screen gets a window of its shape that fits`() {
        val room = preferredResolution(screen) // 2432 x 1224
        for (video in listOf(Resolution(3840, 2160), Resolution(1440, 2560), Resolution(7680, 1080))) {
            val window = assertNotNull(performanceWindow(config(WindowMode.Windowed), true, screen, video).size)
            assertTrue(
                window.width <= room.width && window.height <= room.height,
                "A ${video.width}x${video.height} video's window should fit in $room, but was $window",
            )
            assertEquals(
                video.width.toDouble() / video.height,
                window.width.toDouble() / window.height,
                absoluteTolerance = 0.05,
                message = "A ${video.width}x${video.height} video's window should keep its shape, but was $window",
            )
        }
    }

    @Test
    fun `a recording's window is the video's size whenever that fits, and on an unmeasured screen`() {
        assertEquals(Resolution(1920, 1080), previewWindowSize(Resolution(1920, 1080), screen))
        assertEquals(Resolution(3840, 2160), previewWindowSize(Resolution(3840, 2160), screen = null))
    }

    @Test
    fun `borderless fullscreen covers the screen on Windows, and is real fullscreen elsewhere`() {
        assertEquals(
            PerformanceWindow(WindowMode.BorderlessFullscreen, screen),
            performanceWindow(config(WindowMode.BorderlessFullscreen), isWindows = true, screen),
        )
        assertEquals(
            PerformanceWindow(WindowMode.Fullscreen, screen),
            performanceWindow(config(WindowMode.BorderlessFullscreen), isWindows = false, screen),
        )
    }

    @Test
    fun `fullscreen covers the screen`() {
        for (isWindows in listOf(true, false)) {
            assertEquals(
                PerformanceWindow(WindowMode.Fullscreen, screen),
                performanceWindow(config(WindowMode.Fullscreen), isWindows, screen),
            )
        }
    }

    @Test
    fun `a window is the chosen resolution, or a share of the screen by default`() {
        assertEquals(
            PerformanceWindow(WindowMode.Windowed, Resolution(800, 600)),
            performanceWindow(
                config(WindowMode.Windowed, ResolutionSettings(isUseDefaultResolution = false, 800, 600)),
                isWindows = true,
                screen,
            ),
        )
        assertEquals(
            PerformanceWindow(WindowMode.Windowed, preferredResolution(screen)),
            performanceWindow(config(WindowMode.Windowed), isWindows = true, screen),
        )
    }

    @Test
    fun `an unmeasured screen leaves the size to the engine`() {
        assertEquals(
            PerformanceWindow(WindowMode.Fullscreen, null),
            performanceWindow(config(WindowMode.Fullscreen), isWindows = true, screen = null),
        )
        assertEquals(
            PerformanceWindow(WindowMode.Windowed, null),
            performanceWindow(config(WindowMode.Windowed), isWindows = true, screen = null),
        )
    }
}
