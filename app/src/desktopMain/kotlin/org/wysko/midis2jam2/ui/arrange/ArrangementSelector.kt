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

@file:OptIn(ExperimentalMaterial3Api::class)

package org.wysko.midis2jam2.ui.arrange

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.VisualTransformation
import midis2jam2.app.generated.resources.Res
import midis2jam2.app.generated.resources.arrangement
import midis2jam2.app.generated.resources.arrangement_name_exists
import midis2jam2.app.generated.resources.arrangement_name_invalid
import midis2jam2.app.generated.resources.arrangement_new
import midis2jam2.app.generated.resources.arrangement_new_cancel
import midis2jam2.app.generated.resources.arrangement_new_create
import midis2jam2.app.generated.resources.arrangement_new_name
import midis2jam2.app.generated.resources.arrangement_new_title
import org.jetbrains.compose.resources.stringResource
import org.wysko.midis2jam2.arrange.ArrangementNameProblem

/**
 * @param noneLabel Adds a first item that selects `null`.
 * @param onNew Adds a "New arrangement…" item.
 */
@Composable
internal fun ArrangementSelector(
    names: List<String>,
    selected: String?,
    emptyLabel: String,
    modifier: Modifier = Modifier,
    noneLabel: String? = null,
    onNew: (() -> Unit)? = null,
    onSelect: (String?) -> Unit,
) {
    var isExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shown = selected ?: noneLabel ?: emptyLabel
    ExposedDropdownMenuBox(
        expanded = isExpanded,
        onExpandedChange = { },
        modifier = modifier,
    ) {
        TextFieldDefaults.DecorationBox(
            shown,
            innerTextField = { Text(shown, modifier = Modifier.fillMaxWidth()) },
            enabled = true,
            singleLine = true,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactionSource,
            label = { Text(stringResource(Res.string.arrangement)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isExpanded) },
            container = {
                TextFieldDefaults.Container(
                    enabled = true,
                    isError = false,
                    interactionSource = interactionSource,
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).clickable {
                        isExpanded = !isExpanded
                    },
                )
            },
        )
        ExposedDropdownMenu(
            expanded = isExpanded,
            onDismissRequest = { isExpanded = false },
        ) {
            val choices = if (noneLabel != null) listOf(null) + names else names
            choices.forEach { name ->
                DropdownMenuItem(
                    text = { Text(name ?: noneLabel.orEmpty()) },
                    onClick = {
                        onSelect(name)
                        isExpanded = false
                    },
                )
            }
            if (onNew != null) {
                if (choices.isNotEmpty()) HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.arrangement_new), color = MaterialTheme.colorScheme.primary) },
                    onClick = {
                        isExpanded = false
                        onNew()
                    },
                )
            }
        }
    }
}

@Composable
internal fun NewArrangementDialog(
    problemWith: (String) -> ArrangementNameProblem?,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val problem = problemWith(name)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.arrangement_new_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(Res.string.arrangement_new_name)) },
                singleLine = true,
                // Blank isn't shown as an error.
                isError = problem != null && problem != ArrangementNameProblem.Blank,
                supportingText = {
                    when (problem) {
                        ArrangementNameProblem.AlreadyExists -> Text(stringResource(Res.string.arrangement_name_exists))
                        ArrangementNameProblem.InvalidCharacters -> Text(stringResource(Res.string.arrangement_name_invalid))
                        ArrangementNameProblem.Blank, null -> Unit
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name) }, enabled = problem == null) {
                Text(stringResource(Res.string.arrangement_new_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.arrangement_new_cancel)) }
        },
    )
}
