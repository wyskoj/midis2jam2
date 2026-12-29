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

@file:OptIn(ExperimentalMaterial3Api::class)

package org.wysko.midis2jam2.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import midis2jam2.app.generated.resources.Res
import midis2jam2.app.generated.resources.arrangement_none
import midis2jam2.app.generated.resources.midi_device
import midis2jam2.app.generated.resources.midi_file
import midis2jam2.app.generated.resources.repeat
import midis2jam2.app.generated.resources.repeat_on
import midis2jam2.app.generated.resources.soundbank
import midis2jam2.app.generated.resources.soundbank_default
import midis2jam2.app.generated.resources.soundbank_default_named
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.wysko.midis2jam2.domain.BackgroundWarning
import org.wysko.midis2jam2.domain.BuiltInSynthesizerListing
import org.wysko.midis2jam2.domain.HomeScreenModel
import org.wysko.midis2jam2.midi.search.MIDI_FILE_EXTENSIONS
import org.wysko.midis2jam2.ui.arrange.ArrangementSelector
import org.wysko.midis2jam2.ui.common.component.BackgroundWarningDialog
import org.wysko.midis2jam2.ui.settings.rememberOpenBackgroundSettings
import org.wysko.midis2jam2.ui.common.component.Midis2jam2Logo
import org.wysko.midis2jam2.ui.common.component.PlayButtonContent
import org.wysko.midis2jam2.ui.common.navigation.NavigationModel
import org.wysko.midis2jam2.ui.history.HistoryScreenButton
import org.wysko.midis2jam2.ui.home.log.LogScreenButton
import org.wysko.midis2jam2.util.FileDragAndDrop
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal actual fun HomeScreenLayout() {
    val model = koinInject<HomeScreenModel>()
    val navigationModel = koinInject<NavigationModel>()
    val applyHomeScreenMidiFile = navigationModel.applyHomeScreenMidiFile.collectAsState()
    val scope = rememberCoroutineScope()
    var flicker by remember { mutableStateOf(false) }
    val navigator = LocalNavigator.currentOrThrow
    var isBackgroundWarningDialogOpen by remember { mutableStateOf(false) }
    val backgroundWarning = model.backgroundWarning.collectAsState(initial = null)
    var capturedBackgroundWarning by remember { mutableStateOf<BackgroundWarning?>(null) }

    LaunchedEffect(Unit) {
        model.loadState()
    }

    val selectedMidiDevice = model.selectedMidiDevice.collectAsState()
    val selectedSoundbank = model.selectedSoundbank.collectAsState()
    val isLooping = model.isLooping.collectAsState()
    val selectedArrangement = model.selectedArrangement.collectAsState()
    val arrangements = model.arrangements.collectAsState()

    LaunchedEffect(
        selectedMidiDevice.value,
        selectedSoundbank.value,
        isLooping.value,
        selectedArrangement.value,
    ) {
        model.saveState()
    }

    LaunchedEffect(applyHomeScreenMidiFile) {
        applyHomeScreenMidiFile.value?.let { file ->
            scope.launch {
                delay(100.milliseconds)
                model.setMidiFile(PlatformFile(file))
                navigationModel.clearApplyHomeScreenMidiFile()
                flicker = true
                delay(200.milliseconds)
                flicker = false
            }
        }
    }

    val dragAndDropTarget = remember {
        FileDragAndDrop {
            if (MIDI_FILE_EXTENSIONS.contains(it.extension.lowercase())) {
                model.setMidiFile(PlatformFile(it))
            }
        }
    }

    // Only the built-in synthesizers play soundbanks; an external device has its own sounds.
    val isSoundbankSelectVisible = selectedMidiDevice.value is BuiltInSynthesizerListing

    val openBackgroundSettings = rememberOpenBackgroundSettings()
    if (isBackgroundWarningDialogOpen) {
        capturedBackgroundWarning?.let {
            BackgroundWarningDialog(
                onOpenSettings = openBackgroundSettings,
                onConfirm = {
                    isBackgroundWarningDialogOpen = false
                    model.startApplication()
                },
                onDismiss = {
                    isBackgroundWarningDialogOpen = false
                }
            )
        }
    }

    Scaffold(
        modifier = Modifier.dragAndDropTarget(
            shouldStartDragAndDrop = { true },
            target = dragAndDropTarget,
        )
    ) { _ ->
        Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            Row(
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HistoryScreenButton(navigator)
                LogScreenButton(navigator)
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.widthIn(max = 512.dp).padding(horizontal = 16.dp).fillMaxHeight()
                    .align(Alignment.Center)
            ) {
                item {
                    Midis2jam2Logo()
                }
                item {
                    MidiFilePicker(model, flicker)
                }
                item {
                    MidiDeviceSelector(model)
                }
                item {
                    SoundbankSelector(model, isSoundbankSelectVisible)
                }
                if (arrangements.value.isNotEmpty()) {
                    item {
                        ArrangementSelector(
                            names = arrangements.value,
                            selected = selectedArrangement.value,
                            emptyLabel = stringResource(Res.string.arrangement_none),
                            noneLabel = stringResource(Res.string.arrangement_none),
                            modifier = Modifier.fillMaxWidth(),
                            onSelect = model::setSelectedArrangement,
                        )
                    }
                }
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayButton(model) {
                            val warning = backgroundWarning.value
                            if (warning != null) {
                                capturedBackgroundWarning = warning
                                isBackgroundWarningDialogOpen = true
                            } else {
                                model.startApplication()
                            }
                        }
                        LoopButton(model)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SoundbankSelector(
    model: HomeScreenModel,
    isVisible: Boolean,
) {
    val selectedSoundbank = model.selectedSoundbank.collectAsState()
    val soundbanks = model.soundbanks.collectAsState(initial = emptyList())
    val selectedMidiDevice = model.selectedMidiDevice.collectAsState()

    AnimatedVisibility(
        visible = isVisible,
        enter = expandVertically(),
        exit = shrinkVertically(),
    ) {
        SoundbankSelectorImpl(
            soundbanks = soundbanks.value,
            selectedSoundbank = selectedSoundbank.value,
            defaultSoundbankName = (selectedMidiDevice.value as? BuiltInSynthesizerListing)
                ?.synthesizer?.defaultSoundbankName,
        ) { soundbank ->
            model.setSelectedSoundbank(soundbank)
        }
    }
}

@Composable
internal fun MidiDeviceSelector(
    model: HomeScreenModel,
) {
    val selectedMidiDevice = model.selectedMidiDevice.collectAsState()
    val midiDevices = model.getMidiDevices()

    var isExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    ExposedDropdownMenuBox(
        expanded = isExpanded,
        onExpandedChange = { },
    ) {
        TextFieldDefaults.DecorationBox(
            selectedMidiDevice.value.name,
            innerTextField = {
                Text(selectedMidiDevice.value.name, modifier = Modifier.fillMaxWidth())
            },
            enabled = true,
            singleLine = true,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactionSource,
            label = { Text(stringResource(Res.string.midi_device)) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(
                    expanded = isExpanded
                )
            },
            container = {
                TextFieldDefaults.Container(
                    enabled = true,
                    isError = false,
                    interactionSource = interactionSource,
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).clickable {
                        isExpanded = !isExpanded
                    }
                )
            }
        )
        ExposedDropdownMenu(
            expanded = isExpanded,
            onDismissRequest = { isExpanded = false },
        ) {
            midiDevices.forEach { deviceInfo ->
                DropdownMenuItem(
                    text = { Text(deviceInfo.name) },
                    onClick = {
                        model.setMidiDevice(deviceInfo)
                        isExpanded = false
                    }
                )
            }
        }
    }
}

@Composable
internal fun MidiFilePicker(
    model: HomeScreenModel,
    flicker: Boolean = false,
) {
    val selectedMidiFile = model.selectedMidiFile.collectAsState()
    val midiFilePicker = model.midiFilePicker(null)
    val flickerSize by animateFloatAsState(if (flicker) 1.05f else 1f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
    ) {
        MidiFileSelector(
            selectedMidiFile = selectedMidiFile.value?.name ?: "",
            modifier = Modifier.weight(1f).scale(flickerSize)
        ) {
            midiFilePicker.launch()
        }
    }
}

@Composable
fun PlayButton(
    model: HomeScreenModel,
    onClick: () -> Unit,
) {
    val isEnabled = model.isPlayButtonEnabled.collectAsState(false)
    val isLoading = model.isPlayButtonLoading.collectAsState(false)
    Button(
        onClick = onClick,
        modifier = Modifier.width(192.dp).height(56.dp),
        enabled = isEnabled.value && !isLoading.value,
        // Loading, it can't be pressed, but it is busy, not unavailable: it keeps its colours.
        colors = if (isLoading.value) {
            ButtonDefaults.buttonColors(
                disabledContainerColor = MaterialTheme.colorScheme.primary,
                disabledContentColor = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            ButtonDefaults.buttonColors()
        },
    ) {
        PlayButtonContent(isLoading.value, fontSize = 16.sp)
    }
}

@Composable
fun LoopButton(model: HomeScreenModel) {
    val isLooping = model.isLooping.collectAsState()
    IconToggleButton(
        checked = isLooping.value,
        onCheckedChange = { model.setLooping(it) }
    ) {
        val drawable = when (isLooping.value) {
            true -> Res.drawable.repeat_on
            false -> Res.drawable.repeat
        }
        Icon(painterResource(drawable), null)
    }
}

@Composable
internal fun SoundbankSelectorImpl(
    soundbanks: List<PlatformFile>,
    selectedSoundbank: PlatformFile? = null,
    modifier: Modifier = Modifier,
    /** What plays when no soundbank is chosen, if it has a name to show (FluidSynth's GeneralUser GS). */
    defaultSoundbankName: String? = null,
    onSelectSoundbank: (PlatformFile?) -> Unit,
) {
    var isExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val defaultLabel = defaultSoundbankName?.let { stringResource(Res.string.soundbank_default_named, it) }
        ?: stringResource(Res.string.soundbank_default)
    val selectedSoundbankName = selectedSoundbank?.name ?: defaultLabel
    ExposedDropdownMenuBox(
        expanded = isExpanded,
        onExpandedChange = { },
        modifier = Modifier.then(modifier),
    ) {
        TextFieldDefaults.DecorationBox(
            selectedSoundbankName,
            innerTextField = {
                Text(selectedSoundbankName, modifier = Modifier.fillMaxWidth())
            },
            enabled = true,
            singleLine = true,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactionSource,
            label = { Text(stringResource(Res.string.soundbank)) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(
                    expanded = isExpanded
                )
            },
            container = {
                TextFieldDefaults.Container(
                    enabled = true,
                    isError = false,
                    interactionSource = interactionSource,
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).clickable {
                        isExpanded = !isExpanded
                    }
                )
            }
        )
        ExposedDropdownMenu(
            expanded = isExpanded,
            onDismissRequest = { isExpanded = false },
        ) {
            (listOf<PlatformFile?>(null) + soundbanks).forEach { soundbank ->
                DropdownMenuItem(
                    text = { Text(soundbank?.name ?: defaultLabel) },
                    onClick = {
                        onSelectSoundbank(soundbank)
                        isExpanded = false
                    }
                )
            }
        }
    }
}

@Composable
internal fun MidiFileSelector(
    selectedMidiFile: String? = null,
    modifier: Modifier = Modifier,
    onOpenMidiFilePicker: () -> Unit = {},
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.clickable {
            onOpenMidiFilePicker()
        }.then(modifier)
    ) {
        TextFieldDefaults.DecorationBox(
            selectedMidiFile ?: "",
            innerTextField = {
                Text(selectedMidiFile ?: "", Modifier.fillMaxWidth())
            },
            enabled = true,
            singleLine = true,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactionSource,
            label = { Text(stringResource(Res.string.midi_file)) },
        )
    }
}
