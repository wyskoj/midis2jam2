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

package org.wysko.midis2jam2.ui.arrange

import androidx.compose.runtime.Composable
import cafe.adriel.voyager.core.model.ScreenModel
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.PickerResultLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.path
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import org.wysko.midis2jam2.arrange.ArrangementNameProblem
import org.wysko.midis2jam2.domain.ApplicationService
import org.wysko.midis2jam2.midi.search.MIDI_FILE_EXTENSIONS
import java.io.File

class ArrangeTabModel(
    private val applicationService: ApplicationService,
    private val arrangements: ArrangementLibrary,
) : ScreenModel {
    private val _midiFile = MutableStateFlow<File?>(null)

    val arrangementNames: StateFlow<List<String>>
        get() = arrangements.names

    private val _arrangement = MutableStateFlow<String?>(null)

    val arrangement: StateFlow<String?>
        get() = _arrangement

    /** The MIDI file whose band is shown, once one is chosen. */
    val midiFile: StateFlow<File?>
        get() = _midiFile

    val isStartEnabled: Flow<Boolean> =
        combine(_arrangement, _midiFile, applicationService.isApplicationRunning) { arrangement, file, isRunning ->
            arrangement != null && file != null && !isRunning
        }

    /** The stage has been asked for and isn't shown yet. */
    val isLoading: StateFlow<Boolean>
        get() = applicationService.isLoading

    fun setMidiFile(file: File) {
        _midiFile.value = file
    }

    fun setArrangement(name: String) {
        _arrangement.value = name
    }

    fun refreshArrangements() {
        arrangements.refresh()
        if (_arrangement.value !in arrangements.names.value) _arrangement.value = null
    }

    fun problemWith(name: String): ArrangementNameProblem? = arrangements.problemWith(name)

    fun createArrangement(name: String) {
        _arrangement.value = arrangements.create(name)
    }

    fun startArranging() {
        applicationService.startArranging(
            checkNotNull(_arrangement.value) { "No arrangement chosen." },
            checkNotNull(_midiFile.value) { "No MIDI file chosen." },
        )
    }

    @Composable
    fun midiFilePicker(): PickerResultLauncher = rememberFilePickerLauncher(
        mode = FileKitMode.Single,
        type = FileKitType.File(MIDI_FILE_EXTENSIONS),
        dialogSettings = FileKitDialogSettings(title = "Select MIDI file"),
    ) { file ->
        file?.let { setMidiFile(File(it.path)) }
    }
}
