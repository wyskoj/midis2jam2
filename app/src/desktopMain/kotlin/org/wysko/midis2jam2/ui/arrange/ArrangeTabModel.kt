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
import org.wysko.midis2jam2.domain.ApplicationService
import org.wysko.midis2jam2.midi.search.MIDI_FILE_EXTENSIONS
import java.io.File

/**
 * The arrange tab: pick a MIDI file, and open the stage with every instrument of it on at once, for the user to look
 * around (see [ApplicationService.startArranging]).
 */
class ArrangeTabModel(private val applicationService: ApplicationService) : ScreenModel {
    private val _midiFile = MutableStateFlow<File?>(null)

    /** The MIDI file whose band is shown, once one is chosen. */
    val midiFile: StateFlow<File?>
        get() = _midiFile

    /** The stage can be opened: a file is chosen, and nothing else is running. */
    val isStartEnabled: Flow<Boolean> = _midiFile.combine(applicationService.isApplicationRunning) { file, isRunning ->
        file != null && !isRunning
    }

    /** The stage has been asked for and isn't shown yet. */
    val isLoading: StateFlow<Boolean>
        get() = applicationService.isLoading

    fun setMidiFile(file: File) {
        _midiFile.value = file
    }

    /** Opens the stage for the chosen file. */
    fun startArranging() {
        applicationService.startArranging(checkNotNull(_midiFile.value) { "No MIDI file chosen." })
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
