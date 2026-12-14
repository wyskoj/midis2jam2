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

import com.jme3.material.RenderState.BlendMode
import com.jme3.math.FastMath
import com.jme3.math.Quaternion
import com.jme3.math.Transform
import com.jme3.math.Vector3f
import com.jme3.renderer.queue.RenderQueue.Bucket
import com.jme3.scene.Geometry
import com.jme3.scene.Spatial
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import org.wysko.midis2jam2.arrange.ArrangementNameProblem
import org.wysko.midis2jam2.arrange.ArrangementPersistor
import org.wysko.midis2jam2.arrange.SavedInstrumentStaging
import org.wysko.midis2jam2.arrange.SavedPlacement
import org.wysko.midis2jam2.arrange.StageArrangement
import org.wysko.midis2jam2.instrument.family.piano.Keyboard
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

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
            arrangement = StageArrangement(mapOf(key to SavedInstrumentStaging.placed(saved))),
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
    fun `a hidden instrument is left out of a performance, without renumbering the rest`() {
        HeadlessPerformance.start(
            MidiFixtures.twoPorts(first = PIANO, second = PIANO),
            arrangement = StageArrangement(
                mapOf(
                    "Keyboard#0" to SavedInstrumentStaging(hidden = true),
                    "Keyboard#1" to SavedInstrumentStaging.placed(saved),
                ),
            ),
        ).use { performance ->
            performance.onEngineThread {
                val keyboards = performance.performance.instruments.filterIsInstance<Keyboard>()
                assertEquals(listOf("Keyboard#1"), keyboards.map { it.arrangementKey })
                assertTransformEquals(saved, keyboards.single().arrangedTransform())
            }
        }
    }

    @Test
    fun `a hidden instrument is see-through while arranging, and solid again once shown`() {
        HeadlessPerformance.start(
            MidiFixtures.twoPorts(first = PIANO, second = PIANO),
            isArranging = true,
            ticksInstruments = true,
            fixedStepFps = FPS,
            arrangement = StageArrangement(mapOf("Keyboard#0" to SavedInstrumentStaging(hidden = true))),
        ).use { performance ->
            val (hidden, shown) = performance.onEngineThread {
                performance.performance.instruments.filterIsInstance<Keyboard>().let { it[0] to it[1] }
            }
            performance.awaitFrames(2)

            val ghosts = performance.onEngineThread {
                assertTrue(hidden.arrangementHidden, "The saved flag should be loaded while arranging")
                assertFalse(shown.arrangementHidden)
                val geometries = hidden.arrangement.geometries()
                assertTrue(geometries.isNotEmpty())
                geometries.forEach {
                    assertEquals(BlendMode.Alpha, it.material.additionalRenderState.blendMode, "$it should blend")
                    assertEquals(Bucket.Transparent, it.localQueueBucket, "$it should be drawn as transparent")
                }
                val ghosts = geometries.map { it.material }.toSet()
                assertTrue(
                    shown.arrangement.geometries().none { it.material in ghosts },
                    "The keyboard that isn't hidden shouldn't share its see-through materials",
                )
                hidden.arrangementHidden = false
                ghosts
            }
            performance.awaitFrames(2)

            performance.onEngineThread {
                hidden.arrangement.geometries().forEach {
                    assertFalse(it.material in ghosts, "$it should have its own material back")
                    assertTrue(it.localQueueBucket != Bucket.Transparent, "$it should be drawn as before")
                }
            }
        }
    }

    @Test
    fun `an instrument is only saved if it's moved or hidden`() {
        HeadlessPerformance.start(MidiFixtures.theWholeBand()).use { performance ->
            performance.onEngineThread {
                val instrument = performance.performance.instruments.first()
                assertNull(SavedInstrumentStaging.of(instrument), "Shown where it normally stands")

                instrument.arrangementHidden = true
                assertEquals(SavedInstrumentStaging(placement = null, hidden = true), SavedInstrumentStaging.of(instrument))

                instrument.arrangeAt(saved)
                val movedAndHidden = assertNotNull(SavedInstrumentStaging.of(instrument))
                assertTransformEquals(saved, assertNotNull(movedAndHidden.placement).toTransform())
                assertEquals(true, movedAndHidden.hidden)

                instrument.arrangementHidden = false
                val moved = assertNotNull(SavedInstrumentStaging.of(instrument))
                assertTransformEquals(saved, assertNotNull(moved.placement).toTransform())
                assertNull(moved.hidden, "Shown instruments shouldn't save hidden = false")

                instrument.arrangement.localTransform = Transform.IDENTITY
                assertNull(SavedInstrumentStaging.of(instrument), "Put back and shown again")
            }
        }
    }

    @Test
    fun `only the parts of a staging that are set are written`() {
        val file = File(createTempDirectory("arrangement").toFile(), "arrangement.json")
        val persistor = ArrangementPersistor(file)
        val arrangement = StageArrangement(
            mapOf(
                "Banjo#0" to SavedInstrumentStaging(hidden = true),
                "Keyboard#0" to SavedInstrumentStaging.placed(SavedPlacement(1f, 2f, 3f)),
            ),
        )
        persistor.save(arrangement)

        val json = Json.parseToJsonElement(file.readText()).jsonObject.getValue("instruments").jsonObject
        assertEquals(setOf("hidden"), json.getValue("Banjo#0").jsonObject.keys)
        assertEquals(setOf("placement"), json.getValue("Keyboard#0").jsonObject.keys)
        assertEquals(arrangement, persistor.load())
        file.parentFile.deleteRecursively()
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
        val elsewhere = SavedInstrumentStaging.placed(saved)
        persistor.save(StageArrangement(mapOf("Banjo#0" to elsewhere, "Keyboard#0" to elsewhere)))

        val moved = SavedInstrumentStaging(SavedPlacement(1f, 2f, 3f))
        val hidden = SavedInstrumentStaging(hidden = true)
        persistor.update(mapOf("Keyboard#0" to null, "Keyboard#1" to moved, "Keyboard#2" to hidden))

        val loaded = persistor.load().instruments
        assertEquals(elsewhere, loaded["Banjo#0"])
        assertNull(loaded["Keyboard#0"])
        assertEquals(moved, loaded["Keyboard#1"])
        assertEquals(hidden, loaded["Keyboard#2"])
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

        library.persistor("Live").update(mapOf("Banjo#0" to SavedInstrumentStaging.placed(SavedPlacement(1f, 2f, 3f))))
        assertEquals(SavedInstrumentStaging.placed(SavedPlacement(1f, 2f, 3f)), library.load("Live").instruments["Banjo#0"])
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

    private fun Spatial.geometries(): List<Geometry> = buildList {
        depthFirstTraversal { if (it is Geometry) add(it) }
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

    private companion object {
        const val PIANO = 0
        const val FPS = 60
    }
}
