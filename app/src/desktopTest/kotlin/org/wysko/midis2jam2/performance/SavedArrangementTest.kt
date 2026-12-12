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

package org.wysko.midis2jam2.performance

import com.jme3.math.FastMath
import com.jme3.math.Quaternion
import com.jme3.math.Transform
import com.jme3.math.Vector3f
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import org.wysko.midis2jam2.arrange.ArrangementNameProblem
import org.wysko.midis2jam2.arrange.ArrangementPersistor
import org.wysko.midis2jam2.arrange.SavedPlacement
import org.wysko.midis2jam2.arrange.StageArrangement
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedArrangementTest {

    private val saved = Transform(
        Vector3f(12f, 3f, -40f),
        Quaternion().fromAngles(0f, 30f * FastMath.DEG_TO_RAD, 0f),
        Vector3f(1.5f, 1.5f, 1.5f),
    )

    @Test
    fun `a saved placement puts the instrument there when the performance starts`() {
        val key = HeadlessPerformance.start(MidiFixtures.theWholeBand()).use { performance ->
            performance.onEngineThread { performance.performance.instruments.first().arrangementKey }
        }

        HeadlessPerformance.start(
            MidiFixtures.theWholeBand(),
            arrangement = StageArrangement(mapOf(key to SavedPlacement.of(saved))),
        ).use { performance ->
            performance.onEngineThread {
                val band = performance.performance.instruments
                assertTransformEquals(saved, band.first().arrangedTransform())
                band.drop(1).forEach {
                    assertTrue(it.arrangement.localTransform.isIdentity, "$it wasn't arranged, so shouldn't move")
                }
            }
        }
    }

    @Test
    fun `a saved placement holds when the code moves the instrument`() {
        HeadlessPerformance.start(MidiFixtures.theWholeBand()).use { performance ->
            performance.onEngineThread {
                val instrument = performance.performance.instruments.first()
                instrument.arrangeAt(saved)
                assertTransformEquals(saved, instrument.arrangedTransform())

                // Simulates a code change to the default position.
                instrument.placement.move(30f, -5f, 10f)
                instrument.placement.rotate(0f, 1f, 0f)
                instrument.arrangeAt(saved)
                assertTransformEquals(saved, instrument.arrangedTransform())
            }
        }
    }

    @Test
    fun `saving keeps the placements of instruments not in the song, and forgets those put back`() {
        val file = File(createTempDirectory("arrangement").toFile(), "arrangement.json")
        val persistor = ArrangementPersistor(file)
        val elsewhere = SavedPlacement.of(saved)
        persistor.save(StageArrangement(mapOf("Banjo#0" to elsewhere, "Keyboard#0" to elsewhere)))

        val moved = SavedPlacement(1f, 2f, 3f)
        persistor.update(mapOf("Keyboard#0" to null, "Keyboard#1" to moved))

        val loaded = persistor.load().placements
        assertEquals(elsewhere, loaded["Banjo#0"])
        assertNull(loaded["Keyboard#0"])
        assertEquals(moved, loaded["Keyboard#1"])
        file.parentFile.deleteRecursively()
    }

    @Test
    fun `an arrangement that can't be read is empty`() {
        val file = File(createTempDirectory("arrangement").toFile(), "arrangement.json").apply { writeText("{ nope") }
        assertEquals(StageArrangement(), ArrangementPersistor(file).load())
        file.parentFile.deleteRecursively()
    }

    @Test
    fun `arrangements are named files that can be made, listed and loaded`() {
        val directory = createTempDirectory("arrangements").toFile()
        // Not an arrangement.
        File(directory, "home.json").writeText("{}")
        val library = ArrangementLibrary(directory)
        assertEquals(emptyList(), library.names.value)

        assertEquals("Live", library.create("  Live "))
        library.create("concert")
        assertEquals(listOf("concert", "Live"), library.names.value)
        assertTrue(File(directory, "Live.arrangement.json").isFile)

        library.persistor("Live").update(mapOf("Banjo#0" to SavedPlacement(1f, 2f, 3f)))
        assertEquals(SavedPlacement(1f, 2f, 3f), library.load("Live").placements["Banjo#0"])
        assertEquals(StageArrangement(), library.load("concert"), "Another arrangement is kept apart")
        assertEquals(StageArrangement(), library.load(null), "No arrangement places nothing")
        directory.deleteRecursively()
    }

    @Test
    fun `a new arrangement needs a name of its own that can name a file`() {
        val directory = createTempDirectory("arrangements").toFile()
        val library = ArrangementLibrary(directory).apply { create("Live") }

        assertEquals(ArrangementNameProblem.Blank, library.problemWith("  "))
        assertEquals(ArrangementNameProblem.AlreadyExists, library.problemWith("Live "))
        listOf("a/b", "a\\b", "what?", ".hidden").forEach {
            assertEquals(ArrangementNameProblem.InvalidCharacters, library.problemWith(it), it)
        }
        assertNull(library.problemWith("Big Band 2"))
        directory.deleteRecursively()
    }

    private fun assertTransformEquals(expected: Transform, actual: Transform) {
        val tolerance = 1e-3f
        assertTrue(expected.translation.distance(actual.translation) < tolerance, "Expected $expected, was $actual")
        assertTrue(expected.scale.distance(actual.scale) < tolerance, "Expected $expected, was $actual")
        assertTrue(
            FastMath.abs(expected.rotation.dot(actual.rotation)) > 1 - tolerance,
            "Expected $expected, was $actual",
        )
    }
}
