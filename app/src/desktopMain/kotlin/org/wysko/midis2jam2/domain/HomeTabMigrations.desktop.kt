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

package org.wysko.midis2jam2.domain

/** The desktop home tab's changes, oldest first (see [HomeTabMigration]). */
actual val platformHomeTabMigrations: List<HomeTabMigration> = listOf(
    // FluidSynth took over from Gervill as the default. Gervill was first in the list, which saved it whether chosen
    // or not, so a Gervill saved before then moves to FluidSynth, once. Where there's no FluidSynth yet, it waits.
    HomeTabMigration { state ->
        when {
            state.midiDevice != BuiltInSynthesizer.Gervill.deviceName -> state
            !BuiltInSynthesizer.FluidSynth.isAvailable -> null
            else -> state.copy(midiDevice = BuiltInSynthesizer.FluidSynth.deviceName)
        }
    },
)
