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

import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Looks
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.ui.settings.LookSection.Heading
import org.wysko.midis2jam2.ui.settings.Sound
import org.wysko.midis2jam2.ui.settings.changedCount
import org.wysko.midis2jam2.ui.settings.findLooks
import org.wysko.midis2jam2.ui.settings.findSounds
import org.wysko.midis2jam2.ui.settings.nothing
import org.wysko.midis2jam2.ui.settings.soundFamilies
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the instrument assignments list and the instrument picker show, for a search and for what the user chose. */
class InstrumentAssignmentsTest {

    @Test
    fun `the list has all General MIDI sounds, in families of eight`() {
        assertEquals(16, soundFamilies.size)
        assertEquals((1..128).toList(), soundFamilies.flatMap { family -> family.sounds.map { it.number } })
        assertTrue(soundFamilies.all { it.sounds.size == 8 })
        assertEquals("Keyboard.Piano", sound(1).default.id)
        assertEquals(nothing, sound(ENGLISH_HORN).default, "There is no English horn")
    }

    @Test
    @Spec("midi.assignment.user-choice.search")
    fun `sounds are found by number, name, or instrument`() {
        assertEquals(listOf(ENGLISH_HORN), found("english"))
        assertEquals(listOf(ENGLISH_HORN), found("70"))
        assertEquals(listOf(LEAD_1, LEAD_2), found(" space LASER "), "By the instrument they appear as")
        assertEquals(emptyList(), found("theremin"))

        val assignments = mapOf(ENGLISH_HORN - 1 to "Lead.Saw")
        assertEquals(listOf(ENGLISH_HORN, LEAD_1, LEAD_2), found("space laser", assignments), "By the one the user chose")
    }

    @Test
    fun `the changed filter leaves only sounds with another instrument`() {
        // The piano has its default, and there is no look called Theremin.
        val assignments = mapOf(
            0 to "Keyboard.Piano",
            1 to "Theremin",
            ENGLISH_HORN - 1 to "Oboe",
            LEAD_1 - 1 to Looks.NONE,
        )

        assertEquals(listOf(ENGLISH_HORN, LEAD_1), found("", assignments, isChangedOnly = true))
        assertEquals(2, changedCount(assignments))
        assertNull(sound(1).chosenIn(assignments))
        assertNull(sound(2).chosenIn(assignments))
        assertEquals(nothing, sound(LEAD_1).chosenIn(assignments))
    }

    @Test
    fun `the picker offers all looks once, with the default first and then those like it`() {
        soundFamilies.flatMap { it.sounds }.forEach { sound ->
            val looks = findLooks(sound, "").flatMap { it.looks }
            assertEquals(Looks.byId.size, looks.size, "${sound.name} has a look missing or twice")
            assertEquals(Looks.byId.values.toSet(), looks.toSet())
            assertEquals(sound.default, looks.first())
        }

        val headings = findLooks(sound(LEAD_1), "").map { it.heading }
        assertEquals(listOf(Heading.Default, Heading.Group(LookGroup.Synths)), headings.take(2))
        assertEquals(Heading.NoInstrument, headings.last())
    }

    @Test
    fun `the picker for a sound with no instrument starts with those of the sounds around it`() {
        val sections = findLooks(sound(ENGLISH_HORN), "")

        assertEquals(listOf(nothing), sections.first().looks)
        assertEquals(Heading.Group(LookGroup.Winds), sections[1].heading)
        assertTrue(sections.none { it.heading == Heading.NoInstrument }, "Nothing is already there, as the default")
    }

    @Test
    @Spec("midi.assignment.user-choice.search")
    fun `the picker finds looks by name`() {
        val sections = findLooks(sound(1), "HORN")

        assertEquals(listOf("FrenchHorn"), sections.flatMap { it.looks }.map { it.id })
        assertEquals(listOf<Heading>(Heading.Group(LookGroup.Brass)), sections.map { it.heading })
        assertEquals(emptyList(), findLooks(sound(1), "theremin"))
    }

    private fun sound(number: Int): Sound = soundFamilies.flatMap { it.sounds }.single { it.number == number }

    private fun found(query: String, assignments: Map<Int, String> = emptyMap(), isChangedOnly: Boolean = false) =
        findSounds(query, assignments, isChangedOnly).flatMap { family -> family.sounds.map { it.number } }

    /** Numbers that count from one, as the list shows them. */
    private companion object {
        const val ENGLISH_HORN = 70
        const val LEAD_1 = 81
        const val LEAD_2 = 82
    }
}
