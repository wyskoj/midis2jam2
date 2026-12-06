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

package org.wysko.midis2jam2.starter

import ch.qos.logback.core.util.EnvUtil.isWindows
import com.jme3.app.SimpleApplication
import com.jme3.system.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.WindowMode
import org.wysko.midis2jam2.starter.configuration.*

/**
 * Sets the app up to open the [window][performanceWindow] for [config] (at [videoSize] if it is recording a video of
 * that size) and returns that window, for the steps that can only be taken once it is open.
 */
internal fun SimpleApplication.applyConfigurations(config: PerformanceConfig, videoSize: Resolution? = null): PerformanceWindow {
    val window = performanceWindow(config, isWindows(), screenResolution(), videoSize)
    setSettings(
        AppSettings(false).apply {
            copyFrom(DEFAULT_JME_SETTINGS)
            isFullscreen = window.mode == WindowMode.Fullscreen
            window.size?.let {
                width = it.width
                height = it.height
            }
            setUseJoysticks(config.settings.controlsSettings.isGamepadEnabled)
        }
    )
    setDisplayStatView(false)
    setDisplayFps(false)
    isPauseOnLostFocus = false
    isShowSettings = false
    return window
}

internal fun screenResolution(): Resolution? = getScreenResolution()

private val DEFAULT_JME_SETTINGS = AppSettings(true).apply {
    frameRate = -1
    applyScreenFrequency()
    isVSync = true
    isResizable = false
    isGammaCorrection = false
    applyIcons()
    title = "midis2jam2"
    audioRenderer = null
    centerWindow = true
}

internal expect fun AppSettings.applyIcons()
internal expect fun AppSettings.applyScreenFrequency()
internal expect fun getScreenResolution(): Resolution?
