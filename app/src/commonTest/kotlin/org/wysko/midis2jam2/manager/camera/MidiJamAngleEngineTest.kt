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

package org.wysko.midis2jam2.manager.camera

import org.wysko.midis2jam2.manager.camera.MidiJamAngleEngine.Angle
import org.wysko.midis2jam2.midi.sysex.AnglePreset
import kotlin.test.Test
import kotlin.test.assertEquals

class MidiJamAngleEngineTest {

    @Test
    fun `triggering a category again cycles through its angles`() {
        val engine = MidiJamAngleEngine()
        assertEquals(
            listOf(Angle.Angle2A, Angle.Angle2B, Angle.Angle2A),
            List(3) { engine.triggerCategory(2) },
        )
    }

    @Test
    fun `triggering a category skips its prohibited angles`() {
        val engine = MidiJamAngleEngine(prohibitedAngles = setOf(Angle.Angle6B))
        assertEquals(listOf(Angle.Angle6A, Angle.Angle6A), List(2) { engine.triggerCategory(6) })
    }

    @Test
    fun `triggering a category with every angle prohibited stays put`() {
        val engine = MidiJamAngleEngine(prohibitedAngles = setOf(Angle.Angle5))
        engine.triggerCategory(3)
        assertEquals(Angle.Angle3A, engine.triggerCategory(5))
    }

    @Test
    fun `triggering an unknown category stays put`() {
        val engine = MidiJamAngleEngine()
        engine.triggerCategory(4)
        assertEquals(Angle.Angle4A, engine.triggerCategory(9))
    }

    @Test
    fun `selecting an angle again does not cycle`() {
        val engine = MidiJamAngleEngine()
        assertEquals(listOf(Angle.Angle3B, Angle.Angle3B), List(2) { engine.select(3, 1) })
    }

    @Test
    fun `selecting a prohibited or missing angle falls back to the category's first`() {
        val engine = MidiJamAngleEngine(prohibitedAngles = setOf(Angle.Angle6B))
        assertEquals(Angle.Angle6A, engine.select(6, 1))
        assertEquals(Angle.Angle5, engine.select(5, 3))
    }

    @Test
    fun `selecting in a category with every angle prohibited stays put`() {
        val engine = MidiJamAngleEngine(prohibitedAngles = setOf(Angle.Angle5))
        engine.select(2, 1)
        assertEquals(Angle.Angle2B, engine.select(5, 0))
    }

    @Test
    fun `each angle preset picks its own angle category`() {
        assertEquals((1..6).toList(), AnglePreset.entries.map { it.category })
    }
}
