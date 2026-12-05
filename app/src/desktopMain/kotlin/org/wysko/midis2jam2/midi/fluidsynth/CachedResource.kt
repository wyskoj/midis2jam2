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

import org.wysko.midis2jam2.starter.configuration.APPLICATION_CONFIG_HOME
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.JarURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

/** The system property that moves the [cache folder][appCacheDirectory], for the tests. */
const val CACHE_DIRECTORY_PROPERTY: String = "midis2jam2.cacheDir"

/**
 * The folder for files the desktop app can always make again: `~/.midis2jam2/cache`, or the [CACHE_DIRECTORY_PROPERTY]
 * folder. If it can't be written to, a folder in the system's temporary directory.
 */
internal fun appCacheDirectory(): File {
    val preferred = System.getProperty(CACHE_DIRECTORY_PROPERTY)?.let(::File) ?: File(APPLICATION_CONFIG_HOME, "cache")
    if (preferred.isWritableFolder()) return preferred
    return File(System.getProperty("java.io.tmpdir"), "midis2jam2-cache").also { it.mkdirs() }
}

private fun File.isWritableFolder(): Boolean = (isDirectory || mkdirs()) && canWrite()

/**
 * Classpath resource [resource] (a path such as `natives/fluidsynth/linux-x64/libfluidsynth.so`, without a leading
 * slash) copied out to a file in [directory], for code that can only read a file: FluidSynth loads its library and its
 * soundbanks by path. The directory is this resource's alone.
 *
 * The resource is copied to `<directory>/<key>/<name>`, where the key comes from its size and checksum, so a changed
 * resource lands in a new folder rather than over the old file. That matters: a library that a process has loaded
 * can't be replaced (on Windows), and the app and its renderer child process may ask for the same file at once. The
 * copy is written beside the target and then moved into place, so a half-written file is never used; if another
 * process got there first, its copy is used. Copies of older versions of the resource are deleted when they can be.
 */
internal class CachedResource(private val resource: String, private val directory: File) {
    /**
     * The file holding the resource, as [loader] finds it. Throws [FileNotFoundException] if there is no such
     * resource, or an [IOException] if it can't be copied.
     */
    fun file(loader: ClassLoader = CachedResource::class.java.classLoader): File {
        val url = loader.getResource(resource) ?: throw FileNotFoundException("$resource isn't on the classpath")
        val (size, key) = identify(url)
        val name = resource.substringAfterLast('/')
        val folder = File(directory, key)
        val target = File(folder, name)
        if (target.isFile && target.length() == size) return target

        Files.createDirectories(folder.toPath())
        // A name of its own, so two copies being written at once (from two processes, or two threads) never mix.
        val partial = Files.createTempFile(folder.toPath(), "$name.", ".partial").toFile()
        try {
            openUncached(url).use { input -> partial.outputStream().use { input.copyTo(it) } }
            Files.move(partial.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            // Another process may have put its copy in place first, and may be using it.
            if (!(target.isFile && target.length() == size)) throw e
        } finally {
            partial.delete()
        }
        deleteOtherVersions(keep = key)
        return target
    }

    /** The resource's size, and a key that changes when its content does. */
    private fun identify(url: URL): Pair<Long, String> {
        val connection = url.openConnection().apply { useCaches = false }
        if (connection is JarURLConnection) {
            val jar = connection.jarFile
            val entry = try {
                connection.jarEntry
            } finally {
                jar.close()
            }
            if (entry.size >= 0 && entry.crc >= 0) return entry.size to key(entry.size, entry.crc)
        }
        // Not in a jar (as when run from Gradle), or the jar doesn't say: read it.
        val checksum = CRC32()
        var size = 0L
        openUncached(url).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                checksum.update(buffer, 0, read)
                size += read
            }
        }
        return size to key(size, checksum.value)
    }

    /**
     * The resource's content, read without Java's cache of open jars: closing the stream closes the jar, so a jar
     * isn't held open (and locked, on Windows) once the copy is made.
     */
    private fun openUncached(url: URL): InputStream = url.openConnection().apply { useCaches = false }.getInputStream()

    private fun key(size: Long, crc: Long): String = "$size-${java.lang.Long.toHexString(crc)}"

    /** Deletes the other folders here, which hold older versions; those still in use are left for next time. */
    private fun deleteOtherVersions(keep: String) {
        directory.listFiles()?.filter { it.isDirectory && it.name != keep }?.forEach { runCatching { it.deleteRecursively() } }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
