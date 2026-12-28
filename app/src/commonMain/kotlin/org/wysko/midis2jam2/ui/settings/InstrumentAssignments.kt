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

import org.wysko.midis2jam2.instrument.algorithmic.assignment.Look
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Looks
import org.wysko.midis2jam2.instrument.algorithmic.assignment.VoiceCatalogues
import org.wysko.midis2jam2.midi.GENERAL_MIDI_1_PROGRAMS
import org.wysko.midis2jam2.midi.GENERAL_MIDI_1_PROGRAM_CATEGORIES

/** The look that puts nothing on stage. */
internal val nothing: Look = Looks.byId.getValue(Looks.NONE)

/**
 * A General MIDI sound, whose instrument the user can choose.
 *
 * @property program The zero-based program.
 * @property default The look it has unless the user chooses another, which is [nothing] if it has no instrument.
 */
internal data class Sound(val program: Int, val name: String, val default: Look) {
    /** The number General MIDI gives it, which counts from one. */
    val number: Int get() = program + 1

    /**
     * The look the user chose in place of [default], or `null` if they didn't. A saved look that doesn't exist, from
     * another version of the app, counts as not choosing one, as it does on stage.
     */
    fun chosenIn(assignments: Map<Int, String>): Look? =
        assignments[program]?.let { Looks[it] }?.takeIf { it != default }
}

/** Eight related [sounds], as General MIDI groups them. */
internal data class SoundFamily(val name: String, val sounds: List<Sound>)

/** All of General MIDI's sounds. */
internal val soundFamilies: List<SoundFamily> by lazy {
    GENERAL_MIDI_1_PROGRAMS
        .mapIndexed { program, name ->
            val default = VoiceCatalogues.gm[0, 0, program]?.look?.let { Looks[it] } ?: nothing
            Sound(program, name, default)
        }
        .chunked(GENERAL_MIDI_1_PROGRAMS.size / GENERAL_MIDI_1_PROGRAM_CATEGORIES.size)
        .mapIndexed { index, sounds -> SoundFamily(GENERAL_MIDI_1_PROGRAM_CATEGORIES[index], sounds) }
}

/** How many sounds [assignments] gives another look. */
internal fun changedCount(assignments: Map<Int, String>): Int =
    soundFamilies.sumOf { family -> family.sounds.count { it.chosenIn(assignments) != null } }

/**
 * The sounds whose number, name or instrument has [query] in it, in their families.
 *
 * @param isChangedOnly Whether to leave out sounds that have their default look.
 * @param nameOf What the user sees a look called.
 */
internal fun findSounds(
    query: String,
    assignments: Map<Int, String>,
    isChangedOnly: Boolean = false,
    nameOf: (Look) -> String = Look::name,
): List<SoundFamily> = soundFamilies.mapNotNull { family ->
    val found = family.sounds.filter { sound ->
        val chosen = sound.chosenIn(assignments)
        val texts = listOfNotNull("${sound.number} ${sound.name}", chosen?.let(nameOf), nameOf(sound.default))
        (!isChangedOnly || chosen != null) && texts.any { it.contains(query.trim(), ignoreCase = true) }
    }
    if (found.isEmpty()) null else family.copy(sounds = found)
}

/** A heading in the instrument picker, and the looks under it. */
internal data class LookSection(val heading: Heading, val looks: List<Look>) {
    sealed interface Heading {
        /** The look the sound has unless the user chooses another. */
        data object Default : Heading

        data class Group(val group: LookGroup) : Heading

        /** The choice to show nothing. */
        data object NoInstrument : Heading
    }
}

/**
 * The looks to choose from for [sound] whose name has [query] in it. The default one is first, then those like it.
 *
 * @param nameOf What the user sees a look called.
 */
internal fun findLooks(sound: Sound, query: String, nameOf: (Look) -> String = Look::name): List<LookSection> {
    // A sound with no look of its own has looks like its neighbors' first.
    val closest = sound.default.group
        ?: soundFamilies.first { sound in it.sounds }.sounds.firstNotNullOfOrNull { it.default.group }
    val others = Looks.byId.values.filter { it != sound.default }

    return buildList {
        add(LookSection(LookSection.Heading.Default, listOf(sound.default)))
        LookGroup.entries.sortedByDescending { it == closest }.forEach { group ->
            add(LookSection(LookSection.Heading.Group(group), others.filter { it.group == group }))
        }
        add(LookSection(LookSection.Heading.NoInstrument, others.filter { it == nothing }))
    }
        .map { section -> section.copy(looks = section.looks.filter { nameOf(it).contains(query.trim(), ignoreCase = true) }) }
        .filter { it.looks.isNotEmpty() }
}
