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

import com.jme3.scene.Geometry
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.BackgroundSettings.BackgroundType
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A background that can't be loaded never stops the performance: the default one is shown instead, and the reason
 * goes to the error sink the performance was made with (the error log, in the app).
 *
 * The fallback used to be copied into the desktop and Android performances, and Android only logged the reason, so
 * its users never saw why they got the default background.
 */
@Spec("background.fallback-on-failure")
class BackgroundFallbackTest {

    @Test
    fun `a cube map with a side left unassigned falls back to the default background, and says so`() {
        assertFallsBack(
            cubeMapTextures = MutableList(6) { if (it == 0) "" else "face$it.png" },
            reason = "Not all cubemap background images have been assigned. Please assign all 6 images in the settings.",
        )
    }

    @Test
    fun `a cube map naming images that are not there falls back to the default background, and says so`() {
        assertFallsBack(
            cubeMapTextures = MutableList(6) { "definitely-not-a-real-image-$it.png" },
            reason = "One or more background images could not be found. Please check your background settings.",
        )
    }

    @Test
    fun `the default background reports nothing`() {
        HeadlessPerformance.start(MidiFixtures.singleProgram(0), attachManagers = false).use { performance ->
            assertEquals(1, skies(performance), "The default background should be shown")
            assertEquals(emptyList(), performance.reportedErrors, "Nothing went wrong, so nothing should be reported")
        }
    }

    private fun assertFallsBack(cubeMapTextures: List<String>, reason: String) {
        val settings = AppSettings(
            backgroundSettings = AppSettings.BackgroundSettings(
                type = BackgroundType.CubeMap,
                cubeMapTextures = cubeMapTextures,
            )
        )
        HeadlessPerformance.start(MidiFixtures.singleProgram(0), settings, attachManagers = false).use { performance ->
            assertEquals(
                1,
                skies(performance),
                "A background that can't be loaded should be replaced by the default one",
            )
            val reported = performance.reportedErrors
            assertEquals(
                listOf(reason),
                reported.map { it.message },
                "The reason the background couldn't be used should be reported once",
            )
            assertTrue(reported.single().cause.stackTraceToString().isNotBlank(), "The report should carry its cause")
        }
    }

    /** How many sky spheres hang from the performance's root. */
    private fun skies(performance: HeadlessPerformance): Int = performance.onEngineThread {
        performance.performance.root.children.count { it is Geometry && it.name == "Sky" }
    }
}
