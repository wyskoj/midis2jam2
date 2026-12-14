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

package org.wysko.midis2jam2.di

import org.koin.core.module.Module
import org.koin.dsl.module
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import org.wysko.midis2jam2.domain.ApplicationService
import org.wysko.midis2jam2.domain.BackgroundImageRepository
import org.wysko.midis2jam2.domain.ErrorLogService
import org.wysko.midis2jam2.domain.HomeTabPersistor
import org.wysko.midis2jam2.domain.PreferenceBackedHomeTabPersistor
import org.wysko.midis2jam2.domain.StoreName
import org.wysko.midis2jam2.domain.platformHomeTabMigrations
import org.wysko.midis2jam2.domain.platformSettings
import org.wysko.midis2jam2.domain.PlaybackHistoryPersistor
import org.wysko.midis2jam2.domain.createPlaybackHistoryPersistor
import org.wysko.midis2jam2.domain.PlaybackHistoryStore
import org.wysko.midis2jam2.domain.settings.SettingsRepository
import org.wysko.midis2jam2.domain.settings.PreferenceBackedSettingsRepository
import org.wysko.midis2jam2.starter.configuration.PerformanceConfigFactory

val applicationModule: Module = module {
    single<ApplicationService> { ApplicationService() }
    single<PerformanceConfigFactory> { PerformanceConfigFactory(get(), get(), get()) }
    single<ArrangementLibrary> { ArrangementLibrary.forUser() }
    single<BackgroundImageRepository> { BackgroundImageRepository() }
    single<SettingsRepository> { PreferenceBackedSettingsRepository(platformSettings(StoreName.AppSettings)) }
    single<HomeTabPersistor> {
        PreferenceBackedHomeTabPersistor(platformSettings(StoreName.HomeTab), platformHomeTabMigrations)
    }
    single<PlaybackHistoryPersistor> { createPlaybackHistoryPersistor() }
    single<PlaybackHistoryStore> { PlaybackHistoryStore(get()) }
    single<ErrorLogService> { ErrorLogService() }
}
