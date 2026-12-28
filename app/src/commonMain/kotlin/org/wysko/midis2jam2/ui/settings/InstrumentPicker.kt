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

package org.wysko.midis2jam2.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import midis2jam2.app.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Look
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Looks

/** How much of the window's height the picker takes up when it is a sheet. */
private const val SHEET_HEIGHT = 0.86f

private const val COMPACT_COLUMNS = 3

/** Keeps what is left of a fling at the end of the list from throwing the sheet upward. */
private object KeepUpwardFling : NestedScrollConnection {
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.y < 0f) available else Velocity.Zero
}

/**
 * Chooses the instrument that appears for [sound]: a dialog, or in a compact layout a bottom sheet.
 *
 * It stays open after a choice, so the user can see what they chose and change their mind.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InstrumentPicker(sound: Sound, selected: Look, onSelect: (Look) -> Unit, onDismiss: () -> Unit) {
    if (LocalSettingsCompact.current) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            // With the top inset, the sheet changes height as it nears the status bar, and never settles.
            contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
        ) {
            PickerContent(sound, selected, onSelect, onDismiss, Modifier.fillMaxHeight(SHEET_HEIGHT))
        }
    } else {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.padding(24.dp).sizeIn(maxWidth = 820.dp, maxHeight = 680.dp),
            ) {
                PickerContent(sound, selected, onSelect, onDismiss, Modifier.fillMaxSize().padding(top = 16.dp))
            }
        }
    }
}

@Composable
private fun PickerContent(
    sound: Sound,
    selected: Look,
    onSelect: (Look) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalSettingsCompact.current
    val margin = if (compact) 16.dp else 24.dp
    var query by rememberSaveable { mutableStateOf("") }
    val nameOf = lookNames()
    val sections = remember(sound, query, nameOf) { findLooks(sound, query, nameOf) }

    Column(modifier) {
        Row(Modifier.padding(start = margin, end = margin - 8.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1f).align(Alignment.CenterVertically)) {
                Text("${sound.number}  ${sound.name}", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(Res.string.settings_instruments_assignments_pick),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(painterResource(Res.drawable.close), contentDescription = stringResource(Res.string.close))
            }
        }
        SearchField(
            query = query,
            onQueryChange = { query = it },
            label = stringResource(Res.string.settings_instruments_assignments_pick_search),
            modifier = Modifier.fillMaxWidth().padding(start = margin, end = margin, bottom = 16.dp),
        )
        if (sections.isEmpty()) {
            NothingFound(stringResource(Res.string.settings_instruments_assignments_no_looks))
        }
        LazyVerticalGrid(
            modifier = Modifier.nestedScroll(KeepUpwardFling),
            columns = if (compact) GridCells.Fixed(COMPACT_COLUMNS) else GridCells.Adaptive(136.dp),
            contentPadding = PaddingValues(start = margin, end = margin, bottom = margin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            sections.forEachIndexed { index, section ->
                item(key = section.heading.toString(), span = { GridItemSpan(maxLineSpan) }) {
                    SettingsSectionTitle(title(section.heading), Modifier.padding(top = if (index > 0) 16.dp else 0.dp))
                }
                items(section.looks, key = { it.id }) { look ->
                    LookTile(look, nameOf(look), isSelected = look == selected, onClick = { onSelect(look) })
                }
            }
        }
    }
}

@Composable
private fun title(heading: LookSection.Heading): String = when (heading) {
    LookSection.Heading.Default -> stringResource(Res.string.settings_instruments_assignments_default)
    is LookSection.Heading.Group -> heading.group.title
    LookSection.Heading.NoInstrument -> stringResource(Res.string.settings_instruments_assignments_no_instrument)
}

@Composable
private fun LookTile(look: Look, name: String, isSelected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) colors.secondaryContainer else Color.Transparent)
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            LookThumbnail(look, Modifier.fillMaxWidth())
            if (isSelected) {
                Icon(
                    painterResource(Res.drawable.check_circle),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .background(colors.surface, CircleShape)
                        .size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val textColor = if (isSelected) colors.onSecondaryContainer else colors.onSurface
            Text(name, style = MaterialTheme.typography.labelMedium, color = textColor)
            if (isSelected && look.id in Looks.LASERS) {
                Text(
                    text = stringResource(
                        Res.string.settings_instruments_assignments_laser_note,
                        Looks.MOST_LASER_NOTES,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = textColor,
                )
            }
        }
    }
}
