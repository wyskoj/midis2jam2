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

package org.wysko.midis2jam2.midi.fluidsynth

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import org.wysko.midis2jam2.testing.ProjectPaths
import java.io.File
import java.net.URLClassLoader
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Finding and loading the FluidSynth library: the binding and the build agree on its functions, each platform finds
 * its own library, the library loads from inside a jar (as it ships), and a wrong library is reported in words a user
 * can act on, rather than crashing the app later.
 */
class FluidSynthLibraryTest {
    @TempDir
    lateinit var temporary: File

    @Test
    fun `the binding binds exactly the functions the build checks the library exports`() {
        val checked = File(ProjectPaths.repositoryRoot, "native/fluidsynth/symbols.txt").readLines()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.sorted()

        assertEquals(
            checked,
            FluidSynthLoader.FUNCTIONS,
            "native/fluidsynth/symbols.txt and FluidSynthApi must list the same functions",
        )
    }

    @Test
    fun `each platform with a bundled library finds it, and the others find none`() {
        assertEquals(NativePlatform.WindowsX64, NativePlatform.of("Windows 11", "amd64"))
        assertEquals(NativePlatform.LinuxX64, NativePlatform.of("Linux", "amd64"))
        assertEquals(NativePlatform.MacUniversal, NativePlatform.of("Mac OS X", "aarch64"))
        assertEquals(NativePlatform.MacUniversal, NativePlatform.of("Mac OS X", "x86_64"))
        assertNull(NativePlatform.of("Windows 11", "aarch64"))
        assertNull(NativePlatform.of("Linux", "aarch64"))
    }

    @Test
    fun `the bundled library loads, and is the version it was built from`() {
        val api = fluidSynthOrSkip()
        val platform = checkNotNull(NativePlatform.current)
        val buildInfo = checkNotNull(
            javaClass.classLoader.getResource(platform.resource.substringBeforeLast('/') + "/BUILD-INFO.txt")
        ) { "The bundled library has no BUILD-INFO.txt" }.readText()

        assertTrue(
            buildInfo.startsWith("FluidSynth v${api.fluid_version_str()} "),
            "The library is FluidSynth ${api.fluid_version_str()}, but its BUILD-INFO.txt says: ${buildInfo.lines()[0]}",
        )
    }

    @Test
    fun `the library loads from inside a jar, as it ships`() {
        val platform = NativePlatform.current
        assumeTrue(platform != null && FluidSynthLibrary.isAvailable, "No FluidSynth library is bundled here")
        val jar = File(temporary, "app.jar")
        JarOutputStream(jar.outputStream()).use { out ->
            out.putNextEntry(JarEntry(platform!!.resource))
            checkNotNull(javaClass.classLoader.getResourceAsStream(platform.resource)).use { it.copyTo(out) }
            out.closeEntry()
        }
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { jarLoader ->
            // Not in the temporary folder: a loaded library can't be deleted on Windows.
            val loader = FluidSynthLoader(null, platform, jarLoader) { File(appCacheDirectory(), "library-from-jar-test") }
            assertTrue(loader.isAvailable)

            val api = loader.load()

            assertTrue(api.fluid_version_str().startsWith("2."))
        }
    }

    @Test
    fun `a chosen library is the one loaded`() {
        val platform = NativePlatform.current
        assumeTrue(platform != null && FluidSynthLibrary.isAvailable, "No FluidSynth library is bundled here")
        // Not in the temporary folder: a loaded library can't be deleted on Windows.
        val chosen = File(appCacheDirectory(), "chosen-library-test/${File(platform!!.resource).name}")
        chosen.parentFile.mkdirs()
        checkNotNull(javaClass.classLoader.getResourceAsStream(platform.resource)).use { input ->
            chosen.outputStream().use { input.copyTo(it) }
        }

        // No platform, so there is no bundled library to fall back on: only the chosen one can load.
        val api = FluidSynthLoader(override = chosen.absolutePath, platform = null).load()

        assertTrue(api.fluid_version_str().startsWith("2."), "The chosen library should load as FluidSynth 2")
    }

    @Test
    fun `a chosen library that doesn't exist is reported by its path`() {
        val missing = File(temporary, "no-such-fluidsynth.so").absolutePath
        val failure = assertFailsWith<FluidSynthUnavailableException> {
            FluidSynthLoader(override = missing, platform = NativePlatform.current).load()
        }

        assertTrue(missing in failure.message.orEmpty(), "The message should name $missing: ${failure.message}")
    }

    @Test
    fun `a chosen file that isn't a library is reported, not loaded`() {
        val notALibrary = File(temporary, "fluidsynth.dll").apply { writeText("not a library") }
        val failure = assertFailsWith<FluidSynthUnavailableException> {
            FluidSynthLoader(override = notALibrary.absolutePath, platform = NativePlatform.current).load()
        }

        assertTrue("couldn't be loaded" in failure.message.orEmpty(), "Message was: ${failure.message}")
    }

    @Test
    fun `without a library for the platform, FluidSynth isn't available, and says why`() {
        val loader = FluidSynthLoader(override = null, platform = null)

        assertFalse(loader.isAvailable)
        val failure = assertFailsWith<FluidSynthUnavailableException> { loader.load() }
        assertTrue(failure.message.orEmpty().startsWith("FluidSynth couldn't be started on this computer: there is no"))
    }

    @Test
    fun `a platform whose library isn't in the jar isn't available`() {
        val empty = URLClassLoader(arrayOf(temporary.toURI().toURL()), null)

        assertFalse(FluidSynthLoader(override = null, platform = NativePlatform.MacUniversal, classLoader = empty).isAvailable)
    }
}
