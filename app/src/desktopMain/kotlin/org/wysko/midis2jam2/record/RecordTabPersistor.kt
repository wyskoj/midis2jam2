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

package org.wysko.midis2jam2.record

import com.russhwolf.settings.PreferencesSettings
import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.prefs.Preferences

/**
 * The recording choices last made, which the record tab and the `--record` command line start from.
 *
 * @property width The video's width, which with [height] may be any size [RecordOptions] allows, not only a preset.
 * @property resolution How the size was saved before any size could be recorded: read from old saved state (and turned
 * into [width] and [height] by [RecordTabPersistor.load]), never written.
 * @property arrangement The arrangement to record with, by name, or `null` for none.
 */
@Serializable
data class RecordTabState(
    val width: Int = VideoResolution.FullHd.width,
    val height: Int = VideoResolution.FullHd.height,
    val fps: Int = 60,
    val quality: VideoQuality = VideoQuality.High,
    val encoder: VideoEncoderType = VideoEncoderType.Automatic,
    val soundbank: String? = null,
    val resolution: VideoResolution? = null,
    val arrangement: String? = null,
)

/** Keeps the record tab's choices as one JSON document in a key-value store. */
class RecordTabPersistor(private val settings: Settings) {
    fun save(state: RecordTabState) {
        settings.putString(KEY, json.encodeToString(state.copy(resolution = null)))
    }

    /**
     * The choices last saved, with a size saved as a preset (before any size could be recorded) as its dimensions, and
     * a size that can't be recorded as the default.
     */
    fun load(): RecordTabState = runCatching {
        val state = json.decodeFromString<RecordTabState>(settings.getString(KEY, defaultStateJson))
        val sized = when (val preset = state.resolution) {
            null -> state
            else -> state.copy(width = preset.width, height = preset.height, resolution = null)
        }
        when {
            RecordOptions.isValidDimension(sized.width) && RecordOptions.isValidDimension(sized.height) -> sized
            else -> sized.copy(width = RecordTabState().width, height = RecordTabState().height)
        }
    }.getOrDefault(RecordTabState())

    companion object {
        private const val KEY = "record_tab_state"

        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        private val defaultStateJson: String = json.encodeToString(RecordTabState())

        /** The store in the user's Java preferences, next to the home tab's. */
        fun forUser(): RecordTabPersistor =
            RecordTabPersistor(PreferencesSettings(Preferences.userRoot().node("org/wysko/midis2jam2")))
    }
}
