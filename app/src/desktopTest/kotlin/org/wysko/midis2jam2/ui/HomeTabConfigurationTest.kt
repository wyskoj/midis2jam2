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

package org.wysko.midis2jam2.ui

import org.wysko.midis2jam2.testing.withCamera
import com.russhwolf.settings.PropertiesSettings
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.wysko.midis2jam2.domain.BuiltInSynthesizer
import org.wysko.midis2jam2.domain.HomeTabMigration
import org.wysko.midis2jam2.domain.MidiService
import org.wysko.midis2jam2.domain.platformHomeTabMigrations
import org.wysko.midis2jam2.domain.HomeTabPersistentState
import org.wysko.midis2jam2.domain.PreferenceBackedHomeTabPersistor
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.PreferenceBackedSettingsRepository
import org.wysko.midis2jam2.domain.settings.SettingsRepository
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.configuration.PerformanceConfigFactory
import org.wysko.midis2jam2.testing.Spec
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the home tab hands to a performance when Play is pressed.
 *
 * The chosen soundbank and MIDI device are picked on the home screen but consumed much later,
 * by the synthesizer, so the handover is where the choice can quietly go missing.
 */
class HomeTabConfigurationTest {

    @Test
    @Spec("soundbanks.select-on-home")
    fun `the soundbank chosen on the home tab reaches the performance`() {
        val service = configurationService(
            HomeTabPersistentState(midiDevice = "Gervill", soundbank = "/music/orchestra.sf2")
        )

        val config = service.create(isLooping = false)

        assertEquals(
            "/music/orchestra.sf2",
            config.soundbank,
            "The soundbank picked on the home tab did not reach the performance"
        )
    }

    @Test
    fun `choosing no soundbank leaves the performance with none`() {
        val service = configurationService(HomeTabPersistentState(midiDevice = "Gervill", soundbank = null))

        assertEquals(null, service.create(isLooping = false).soundbank)
    }

    @Test
    fun `the device chosen on the home tab reaches the performance`() {
        val service = configurationService(HomeTabPersistentState(midiDevice = "Some External Device"))

        assertEquals("Some External Device", service.create(isLooping = false).midiDevice)
    }

    @Test
    fun `the home tab choices survive a restart`() {
        val store = PropertiesSettings(Properties())

        PreferenceBackedHomeTabPersistor(store)
            .save(HomeTabPersistentState(midiDevice = "Gervill", soundbank = "/music/piano.sf2"))

        val afterRestart = PreferenceBackedHomeTabPersistor(store).load()

        assertEquals("Gervill", afterRestart.midiDevice)
        assertEquals("/music/piano.sf2", afterRestart.soundbank)
    }

    @Test
    @Spec("midi.devices.desktop.fluidsynth-default")
    fun `FluidSynth is listed first and is what a fresh install plays, with Gervill still listed`() {
        assumeTrue(BuiltInSynthesizer.FluidSynth.isAvailable, "No FluidSynth library is bundled for this platform")
        val devices = MidiService().getMidiDevices().map { it.name }

        assertEquals("FluidSynth", devices.first(), "FluidSynth should head the list of MIDI devices: $devices")
        assertEquals(1, devices.count { it == "Gervill" }, "Gervill should be listed, once: $devices")
        assertEquals("FluidSynth", PerformanceConfig().midiDevice, "A fresh install should play through FluidSynth")
        assertEquals(
            "FluidSynth",
            configurationService(HomeTabPersistentState()).create(isLooping = false).midiDevice,
            "With nothing chosen on the home tab yet, a performance should play through FluidSynth",
        )
    }

    @Test
    @Spec("midi.devices.desktop.gervill-migrated-once")
    fun `a Gervill saved by an earlier version becomes FluidSynth once, and choosing Gervill again sticks`() {
        assumeTrue(BuiltInSynthesizer.FluidSynth.isAvailable, "No FluidSynth library is bundled for this platform")
        val store = PropertiesSettings(Properties())
        // As an earlier version saved it: the state, with no record of having been through any changes.
        store.putString("home_tab_state", "{\"midiDevice\":\"Gervill\",\"soundbank\":\"/music/piano.sf2\"}")

        val upgraded = PreferenceBackedHomeTabPersistor(store, platformHomeTabMigrations).load()

        assertEquals("FluidSynth", upgraded.midiDevice, "A saved Gervill should move to FluidSynth")
        assertEquals("/music/piano.sf2", upgraded.soundbank, "The soundbank should be kept")
        assertEquals(
            "FluidSynth",
            PreferenceBackedHomeTabPersistor(store, platformHomeTabMigrations).load().midiDevice,
            "The move should have been saved, for every reader of the home tab's state",
        )

        PreferenceBackedHomeTabPersistor(store, platformHomeTabMigrations).save(upgraded.copy(midiDevice = "Gervill"))

        assertEquals(
            "Gervill",
            PreferenceBackedHomeTabPersistor(store, platformHomeTabMigrations).load().midiDevice,
            "Gervill chosen after the move is the user's choice, and should stay",
        )
    }

    @Test
    fun `an external device saved by an earlier version is left as it was`() {
        val store = PropertiesSettings(Properties())
        store.putString("home_tab_state", "{\"midiDevice\":\"Roland SC-88\",\"soundbank\":null}")

        assertEquals("Roland SC-88", PreferenceBackedHomeTabPersistor(store, platformHomeTabMigrations).load().midiDevice)
    }

    @Test
    fun `a change that can't be made yet is tried again at the next load, even after the state is saved unchanged`() {
        val store = PropertiesSettings(Properties())
        store.putString("home_tab_state", "{\"midiDevice\":\"Old\",\"soundbank\":null}")
        var possible = false
        val migrations = listOf(
            HomeTabMigration { state -> if (possible) state.copy(midiDevice = "New") else null },
        )

        val loaded = PreferenceBackedHomeTabPersistor(store, migrations).load()
        assertEquals("Old", loaded.midiDevice, "The change can't be made yet, so the state should be as saved")
        // The home tab saves its state as soon as it opens, before the user has chosen anything.
        PreferenceBackedHomeTabPersistor(store, migrations).save(loaded)
        possible = true
        assertEquals(
            "New",
            PreferenceBackedHomeTabPersistor(store, migrations).load().midiDevice,
            "Saving the state unchanged isn't a choice, so the change should still be due once it can be made",
        )
    }

    @Test
    fun `a change that can't be made yet is dropped once the user chooses something else`() {
        val store = PropertiesSettings(Properties())
        store.putString("home_tab_state", "{\"midiDevice\":\"Old\",\"soundbank\":null}")
        var possible = false
        val migrations = listOf(
            HomeTabMigration { state -> if (possible) state.copy(midiDevice = "New") else null },
        )

        val loaded = PreferenceBackedHomeTabPersistor(store, migrations).load()
        PreferenceBackedHomeTabPersistor(store, migrations).save(loaded.copy(midiDevice = "Chosen"))
        possible = true
        assertEquals(
            "Chosen",
            PreferenceBackedHomeTabPersistor(store, migrations).load().midiDevice,
            "A device the user chose should stay, not be changed by a migration that was waiting",
        )
    }

    @Test
    fun `the settings in force are handed to the performance alongside the home choices`() {
        val settings = AppSettings().withCamera { copy(defaultFieldOfView = 55f) }
        val service = configurationService(HomeTabPersistentState(midiDevice = "Gervill"), settings)

        val config = service.create(isLooping = false)

        assertEquals(55f, config.settings.cameraSettings.defaultFieldOfView)
        assertEquals("Gervill", config.midiDevice, "A performance needs the home tab's choices as well as the settings")
    }

    @Test
    fun `looping is whatever the caller asks for`() {
        val service = configurationService(HomeTabPersistentState())

        assertTrue(service.create(isLooping = true).isLooping)
        assertEquals(false, service.create(isLooping = false).isLooping)
    }

    private companion object {

        fun configurationService(
            state: HomeTabPersistentState,
            settings: AppSettings = AppSettings(),
        ): PerformanceConfigFactory {
            val store = PropertiesSettings(Properties())
            val persistor = PreferenceBackedHomeTabPersistor(store).apply { save(state) }
            val arrangements = ArrangementLibrary(kotlin.io.path.createTempDirectory("arrangements").toFile())
            return PerformanceConfigFactory(inMemorySettings(settings), persistor, arrangements)
        }

        fun inMemorySettings(settings: AppSettings): SettingsRepository {
            val repository = PreferenceBackedSettingsRepository(PropertiesSettings(Properties()))
            return object : SettingsRepository {
                override val appSettings: StateFlow<AppSettings> = MutableStateFlow(settings)
                override suspend fun update(transform: (AppSettings) -> AppSettings) {
                    repository.update(transform)
                }
            }
        }
    }
}
