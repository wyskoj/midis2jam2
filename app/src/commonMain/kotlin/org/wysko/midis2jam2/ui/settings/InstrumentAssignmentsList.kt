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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.koin.koinScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import midis2jam2.app.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Look
import org.wysko.midis2jam2.ui.BasicDeviceScaffold

/** Opens the list of instrument assignments, which goes beside the categories if there is room. */
internal val LocalOpenInstrumentAssignments = staticCompositionLocalOf<() -> Unit> { {} }

/** As wide as the cards on a settings page. */
private val ListMaxWidth = 616.dp

/** The row that opens the list of instrument assignments. */
@Composable
internal fun InstrumentAssignmentsRow(settings: State<AppSettings>) {
    val changed = changedCount(settings.value.instrumentSettings.instrumentAssignments)
    SettingsNavRow(
        title = stringResource(Res.string.settings_instruments_assignments),
        description = stringResource(Res.string.settings_instruments_assignments_description),
        icon = Res.drawable.piano,
        value = if (changed == 0) {
            stringResource(Res.string.settings_instruments_assignments_default)
        } else {
            stringResource(Res.string.settings_instruments_assignments_changed, changed)
        },
        onClick = LocalOpenInstrumentAssignments.current,
    )
}

/** The list of instrument assignments as its own screen, in a narrow window. */
internal object InstrumentAssignmentsScreen : Screen {
    override val key: ScreenKey = "instrument-assignments"

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val model = koinScreenModel<SettingsModel>()

        BasicDeviceScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(Res.string.settings_instruments_assignments)) },
                    navigationIcon = { BackButton(onClick = { navigator.pop() }) },
                )
            }
        ) {
            CompositionLocalProvider(LocalSettingsCompact provides true) {
                InstrumentAssignmentsList(model)
            }
        }
    }
}

@Composable
internal fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            painter = painterResource(Res.drawable.arrow_back),
            contentDescription = stringResource(Res.string.back),
        )
    }
}

/**
 * Every General MIDI sound with the instrument that appears for it. Choosing a sound opens the [InstrumentPicker].
 *
 * @param onBack Leaves the list. When given, the list has its own heading, with a back button.
 */
@Composable
internal fun InstrumentAssignmentsList(model: SettingsModel, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val settings by model.appSettings.collectAsState()
    val assignments = settings.instrumentSettings.instrumentAssignments
    val changed = changedCount(assignments)

    var query by rememberSaveable { mutableStateOf("") }
    var isChangedOnly by rememberSaveable { mutableStateOf(false) }
    var pickingProgram by rememberSaveable { mutableStateOf<Int?>(null) }

    val nameOf = lookNames()
    val families = remember(query, isChangedOnly, assignments, nameOf) {
        findSounds(query, assignments, isChangedOnly, nameOf)
    }
    val compact = LocalSettingsCompact.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = if (compact) 16.dp else 32.dp,
            vertical = if (compact) 8.dp else 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        if (onBack != null) item(key = "heading") { ListHeading(onBack) }
        item(key = "filters") {
            FlowRow(
                modifier = Modifier.widthIn(max = ListMaxWidth),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    label = stringResource(Res.string.settings_instruments_assignments_search),
                    modifier = Modifier.weight(1f).widthIn(min = 260.dp),
                )
                FilterChip(
                    selected = isChangedOnly,
                    onClick = { isChangedOnly = !isChangedOnly },
                    label = { Text(stringResource(Res.string.settings_instruments_assignments_filter, changed)) },
                )
                if (changed > 0) {
                    TextButton(
                        onClick = {
                            model.resetInstrumentAssignments()
                            isChangedOnly = false
                        },
                    ) {
                        Text(stringResource(Res.string.settings_instruments_assignments_reset_all))
                    }
                }
            }
        }
        if (families.isEmpty()) {
            item(key = "empty") {
                NothingFound(
                    stringResource(
                        if (isChangedOnly && query.isBlank()) Res.string.settings_instruments_assignments_none_changed
                        else Res.string.settings_instruments_assignments_no_sounds
                    ),
                    Modifier.widthIn(max = ListMaxWidth),
                )
            }
        }
        items(families, key = { it.name }) { family ->
            Column(
                modifier = Modifier.widthIn(max = ListMaxWidth),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsSectionTitle(family.name)
                SettingsCard {
                    family.sounds.forEachIndexed { index, sound ->
                        if (index > 0) HorizontalDivider(color = settingsDividerColor())
                        SoundRow(
                            sound = sound,
                            chosen = sound.chosenIn(assignments),
                            nameOf = nameOf,
                            onClick = { pickingProgram = sound.program },
                            onReset = { model.setInstrumentAssignment(sound.program, null) },
                        )
                    }
                }
            }
        }
    }

    pickingProgram?.let { program ->
        val sound = soundFamilies.flatMap { it.sounds }[program]
        InstrumentPicker(
            sound = sound,
            selected = sound.chosenIn(assignments) ?: sound.default,
            onSelect = { model.setInstrumentAssignment(program, it.id.takeIf { _ -> it != sound.default }) },
            onDismiss = { pickingProgram = null },
        )
    }
}

@Composable
private fun ListHeading(onBack: () -> Unit) {
    Row(
        // Lines the arrow, rather than the empty edge of its button, up with the list.
        modifier = Modifier.offset(x = (-12).dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onBack)
        Column {
            Text(
                text = stringResource(Res.string.settings_instruments_assignments),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(Res.string.settings_instruments_assignments_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SoundRow(sound: Sound, chosen: Look?, nameOf: (Look) -> String, onClick: () -> Unit, onReset: () -> Unit) {
    val compact = LocalSettingsCompact.current
    val spacing = if (compact) 12.dp else 16.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 64.dp)
                .padding(horizontal = spacing, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            LookThumbnail(chosen ?: sound.default, Modifier.width(if (compact) 66.dp else 72.dp))
            Column(Modifier.weight(1f)) {
                val numberColor = MaterialTheme.colorScheme.onSurfaceVariant
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = numberColor, fontWeight = FontWeight.Normal)) {
                            append("${sound.number}  ")
                        }
                        append(sound.name)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        chosen == null -> nameOf(sound.default)
                        sound.default == nothing ->
                            stringResource(Res.string.settings_instruments_assignments_replaces_nothing, nameOf(chosen))

                        else -> stringResource(
                            Res.string.settings_instruments_assignments_replaces,
                            nameOf(chosen),
                            nameOf(sound.default),
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (chosen == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    fontWeight = if (chosen == null) null else FontWeight.Medium,
                )
            }
            if (chosen == null) {
                Icon(
                    painterResource(Res.drawable.chevron_right),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (chosen != null) {
            IconButton(onClick = onReset, modifier = Modifier.padding(end = 4.dp)) {
                Icon(
                    painterResource(Res.drawable.undo),
                    contentDescription = stringResource(Res.string.settings_instruments_assignments_reset, sound.name),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** What to call a look on screen. Instruments' names are in English in all languages, but "Nothing" isn't one. */
@Composable
internal fun lookNames(): (Look) -> String {
    val nothingName = stringResource(Res.string.settings_instruments_assignments_nothing)
    return remember(nothingName) { { look -> if (look == nothing) nothingName else look.name } }
}

@Composable
internal fun SearchField(query: String, onQueryChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier,
        placeholder = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(Res.drawable.search), contentDescription = null) },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** Says that a search or a filter leaves nothing to show. */
@Composable
internal fun NothingFound(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(vertical = 32.dp),
    )
}
