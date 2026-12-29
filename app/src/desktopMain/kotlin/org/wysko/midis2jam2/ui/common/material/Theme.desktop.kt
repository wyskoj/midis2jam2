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

package org.wysko.midis2jam2.ui.common.material

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skiko.SystemTheme
import org.jetbrains.skiko.currentSystemTheme
import org.koin.compose.koinInject
import org.wysko.midis2jam2.domain.settings.AppTheme
import org.wysko.midis2jam2.ui.settings.SettingsModel
import kotlin.time.Duration.Companion.seconds

private val SYSTEM_THEME_POLL_INTERVAL = 1.seconds

@Composable
actual fun AppTheme(
    content: @Composable () -> Unit,
) {
    val settingsModel = koinInject<SettingsModel>()
    val settings = settingsModel.appSettings.collectAsState()

    val darkTheme = when (settings.value.generalSettings.theme) {
        AppTheme.DARK -> true
        AppTheme.LIGHT -> false
        AppTheme.SYSTEM_DEFAULT -> isSystemInDarkThemeLive()
    }
    val colorScheme = if (darkTheme) darkScheme else lightScheme

    val typography = appTypography()
    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        content = content
    )
}

/**
 * Whether the system uses a dark theme, updated while the app is open.
 *
 * On desktop, Compose's `isSystemInDarkTheme` reads the system theme once per run, so this polls it instead.
 */
@Composable
private fun isSystemInDarkThemeLive(): Boolean {
    val isDark by produceState(initialValue = currentSystemTheme == SystemTheme.DARK) {
        while (true) {
            delay(SYSTEM_THEME_POLL_INTERVAL)
            value = withContext(Dispatchers.IO) { currentSystemTheme } == SystemTheme.DARK
        }
    }
    return isDark
}
