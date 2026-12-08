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

import com.jme3.system.AppSettings
import org.wysko.midis2jam2.starter.configuration.Resolution

internal actual fun AppSettings.applyIcons() = Unit // Not needed on Android
internal actual fun getScreenResolution(): Resolution? = null // Not needed on Android
internal actual fun connectedMonitors(): List<Monitor> = emptyList() // The app fills the device's one screen
internal actual fun isDisplayChoiceSupported(): Boolean = false
internal actual fun fullscreenRefreshRate(monitor: Monitor, size: Resolution): Int = monitor.refreshRate
