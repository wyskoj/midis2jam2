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

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileNotFoundException
import java.net.URLClassLoader
import java.util.concurrent.CyclicBarrier
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

/**
 * Copying resources out of the jar for FluidSynth, which only reads files. The copy has to be safe to share: the app
 * and its renderer child process may want it at once, and a library in use can't be overwritten, so a changed
 * resource must land somewhere new, and a half-written copy must never be used.
 */
class CachedResourceTest {
    @TempDir
    lateinit var temporary: File

    private val resource = "natives/test/library.bin"

    /** The jars' class loaders, closed after each test: an open jar can't be deleted on Windows. */
    private val loaders = mutableListOf<URLClassLoader>()

    @AfterEach
    fun closeLoaders() = loaders.forEach { it.close() }

    private fun jarWith(content: ByteArray, name: String = "app.jar"): ClassLoader {
        val jar = File(temporary, name)
        JarOutputStream(jar.outputStream()).use { out ->
            out.putNextEntry(JarEntry(resource))
            out.write(content)
            out.closeEntry()
        }
        return URLClassLoader(arrayOf(jar.toURI().toURL()), null).also { loaders += it }
    }

    private val cache get() = CachedResource(resource, File(temporary, "cache"))

    @Test
    fun `a resource in a jar is copied out whole, once`() {
        val content = ByteArray(100_000) { (it * 31).toByte() }
        val loader = jarWith(content)

        val first = cache.file(loader)
        val modified = first.lastModified()
        val second = cache.file(loader)

        assertContentEquals(content, first.readBytes())
        assertEquals(first, second)
        assertEquals(modified, second.lastModified(), "The second request should reuse the copy, not write it again")
        assertFalse(first.parentFile.listFiles().orEmpty().any { it.name.endsWith(".partial") })
    }

    @Test
    fun `a resource outside a jar is copied too, as when run from Gradle`() {
        val folder = File(temporary, "classes").apply { File(this, resource).apply { parentFile.mkdirs() }.writeText("x") }
        val loader = URLClassLoader(arrayOf(folder.toURI().toURL()), null)

        assertEquals("x", cache.file(loader).readText())
    }

    @Test
    fun `a changed resource goes to a new folder, and the old copy is cleared away`() {
        val old = cache.file(jarWith(byteArrayOf(1, 2, 3), "old.jar"))
        val new = cache.file(jarWith(byteArrayOf(4, 5, 6, 7), "new.jar"))

        assertNotEquals(old.parentFile, new.parentFile)
        assertContentEquals(byteArrayOf(4, 5, 6, 7), new.readBytes())
        assertFalse(old.exists(), "The older copy should be deleted")
    }

    @Test
    fun `two asking at once both get the same whole copy`() {
        val content = ByteArray(2_000_000) { it.toByte() }
        val loader = jarWith(content)
        val start = CyclicBarrier(2)
        val results = arrayOfNulls<File>(2)
        val failures = arrayOfNulls<Throwable>(2)
        val threads = List(2) { index ->
            thread {
                start.await()
                results[index] = runCatching { cache.file(loader) }.onFailure { failures[index] = it }.getOrNull()
            }
        }
        threads.forEach { it.join() }
        failures.filterNotNull().firstOrNull()?.let { throw AssertionError("A request failed: $it", it) }

        assertEquals(results[0], results[1])
        assertContentEquals(content, results[0]!!.readBytes())
    }

    @Test
    fun `a resource that isn't there is reported`() {
        assertFailsWith<FileNotFoundException> { cache.file(URLClassLoader(arrayOf(), null)) }
    }
}
