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

import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Remembers what the home tab was last set to, so it comes back that way. */
interface HomeTabPersistor {
    @Suppress("unused")
    fun save(state: HomeTabPersistentState)
    fun load(): HomeTabPersistentState
}

@Serializable
data class HomeTabPersistentState(
    val midiDevice: String = "",
    val soundbank: String? = null,
    val arrangement: String? = null,
)

/**
 * A change to saved home tab state, made once, the first time a state saved before it is loaded: when what a default
 * means changes, say. Returns the state changed (or as it was, if the change doesn't apply to it), or null if the
 * change can't be made yet, in which case it is tried again at the next load.
 */
fun interface HomeTabMigration {
    fun migrate(state: HomeTabPersistentState): HomeTabPersistentState?
}

/** The [HomeTabMigration]s this platform has, oldest first. Add to the end; never reorder or remove. */
expect val platformHomeTabMigrations: List<HomeTabMigration>

/**
 * Keeps the home tab's state as one JSON document in a key-value store.
 *
 * Beside it is kept how many of [migrations] the state has been through. Loading a state saved before some of them
 * puts it through the rest, in order, and saves the result, so every reader of the state (the home tab, the command
 * line, the renderer process) sees it changed, and only once. Saving a changed state marks it as through them all: a
 * choice the user makes afterwards is theirs, and stays. Saving the state as it is stored changes nothing, so a change
 * that couldn't be made yet stays due (the home tab saves its state as soon as it opens, before anyone chooses
 * anything). A fresh install has nothing to change.
 */
class PreferenceBackedHomeTabPersistor(
    private val settings: Settings,
    private val migrations: List<HomeTabMigration> = emptyList(),
) : HomeTabPersistor {

    override fun save(state: HomeTabPersistentState) {
        val stored = settings.getStringOrNull(KEY)?.let { json.decodeFromString<HomeTabPersistentState>(it) }
        if (state == stored) return
        settings.putString(KEY, json.encodeToString(state))
        settings.putInt(REVISION_KEY, migrations.size)
    }

    override fun load(): HomeTabPersistentState {
        val stored = settings.getStringOrNull(KEY) ?: return json.decodeFromString(defaultStateJson)
        var state = json.decodeFromString<HomeTabPersistentState>(stored)
        val revision = settings.getInt(REVISION_KEY, 0)
        var reached = revision
        for (migration in migrations.drop(revision)) {
            state = migration.migrate(state) ?: break
            reached++
        }
        if (reached != revision) {
            settings.putString(KEY, json.encodeToString(state))
            settings.putInt(REVISION_KEY, reached)
        }
        return state
    }

    private companion object {
        const val KEY = "home_tab_state"

        /** How many of the migrations the saved state has been through. */
        const val REVISION_KEY = "home_tab_state_revision"

        val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        val defaultStateJson: String = json.encodeToString(HomeTabPersistentState())
    }
}
