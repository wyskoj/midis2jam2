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

package org.wysko.midis2jam2.renderer

import kotlinx.serialization.Serializable
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig

@Serializable
data class RendererBundle(
    val midiFiles: List<String>,
    val config: PerformanceConfig,
    /** Set to record the (single) MIDI file to video instead of playing it. */
    val recordOptions: RecordOptions? = null,
    /** Set to arrange the stage for the (single) MIDI file instead of playing it. */
    val isArranging: Boolean = false,
)
