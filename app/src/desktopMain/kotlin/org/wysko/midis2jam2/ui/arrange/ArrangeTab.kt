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

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.koin.koinScreenModel
import cafe.adriel.voyager.navigator.tab.Tab
import cafe.adriel.voyager.navigator.tab.TabOptions
import midis2jam2.app.generated.resources.Res
import midis2jam2.app.generated.resources.arrange_description
import midis2jam2.app.generated.resources.arrange_start
import midis2jam2.app.generated.resources.arrange_title
import midis2jam2.app.generated.resources.arrangement_choose
import midis2jam2.app.generated.resources.tab_arrange
import org.jetbrains.compose.resources.stringResource
import org.wysko.midis2jam2.midi.search.MIDI_FILE_EXTENSIONS
import org.wysko.midis2jam2.ui.home.MidiFileSelector
import org.wysko.midis2jam2.util.FileDragAndDrop

object ArrangeTab : Tab {
    override val options: TabOptions
        @Composable
        get() = TabOptions(
            index = 0u,
            title = stringResource(Res.string.tab_arrange),
            icon = null,
        )

    @Composable
    override fun Content() {
        val model = koinScreenModel<ArrangeTabModel>()
        val midiFile by model.midiFile.collectAsState()
        val isStartEnabled by model.isStartEnabled.collectAsState(initial = false)
        val isLoading by model.isLoading.collectAsState()
        val midiFilePicker = model.midiFilePicker()
        val arrangementNames by model.arrangementNames.collectAsState()
        val arrangement by model.arrangement.collectAsState()
        var isNewArrangementOpen by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) { model.refreshArrangements() }

        if (isNewArrangementOpen) {
            NewArrangementDialog(
                problemWith = model::problemWith,
                onCreate = {
                    model.createArrangement(it)
                    isNewArrangementOpen = false
                },
                onDismiss = { isNewArrangementOpen = false },
            )
        }

        val dragAndDropTarget = remember {
            FileDragAndDrop {
                if (MIDI_FILE_EXTENSIONS.contains(it.extension.lowercase())) model.setMidiFile(it)
            }
        }

        Scaffold(
            modifier = Modifier.dragAndDropTarget(
                shouldStartDragAndDrop = { true },
                target = dragAndDropTarget,
            )
        ) { _ ->
            Box(Modifier.fillMaxSize()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center).widthIn(max = 512.dp).padding(horizontal = 16.dp),
                ) {
                    Text(stringResource(Res.string.arrange_title), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        stringResource(Res.string.arrange_description),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    ArrangementSelector(
                        names = arrangementNames,
                        selected = arrangement,
                        emptyLabel = stringResource(Res.string.arrangement_choose),
                        modifier = Modifier.fillMaxWidth(),
                        onNew = { isNewArrangementOpen = true },
                    ) { name -> name?.let(model::setArrangement) }
                    MidiFileSelector(
                        selectedMidiFile = midiFile?.name ?: "",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        midiFilePicker.launch()
                    }
                    Button(
                        onClick = model::startArranging,
                        enabled = isStartEnabled && !isLoading,
                        modifier = Modifier.width(192.dp).height(56.dp),
                        // Loading, it can't be pressed, but it is busy, not unavailable: it keeps its colours.
                        colors = if (isLoading) {
                            ButtonDefaults.buttonColors(
                                disabledContainerColor = MaterialTheme.colorScheme.primary,
                                disabledContentColor = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                color = LocalContentColor.current,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Text(stringResource(Res.string.arrange_start), fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }
}
