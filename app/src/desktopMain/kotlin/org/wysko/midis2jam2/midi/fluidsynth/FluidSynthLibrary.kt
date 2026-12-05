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

@file:Suppress("TooGenericExceptionCaught")

package org.wysko.midis2jam2.midi.fluidsynth

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.ptr.IntByReference
import org.wysko.midis2jam2.util.logger
import java.io.File

/** Why FluidSynth can't be used on this computer: the [reason] finishes a sentence a user can act on. */
class FluidSynthUnavailableException(val reason: String, cause: Throwable? = null) :
    Exception("FluidSynth couldn't be started on this computer: $reason", cause)

/** The platforms a FluidSynth library is bundled for, and where it is in the jar. */
internal enum class NativePlatform(folder: String, fileName: String) {
    WindowsX64("windows-x64", "fluidsynth.dll"),
    LinuxX64("linux-x64", "libfluidsynth.so"),

    /** One library for both Apple silicon and Intel Macs. */
    MacUniversal("macos-universal", "libfluidsynth.dylib"),
    ;

    /** The classpath resource holding the library. */
    val resource: String = "natives/fluidsynth/$folder/$fileName"

    companion object {
        /** The platform of a machine running [osName] on [osArch] (Java's names), or null if none is bundled. */
        fun of(osName: String, osArch: String): NativePlatform? {
            val os = osName.lowercase()
            val is64BitX86 = osArch.lowercase() in setOf("amd64", "x86_64")
            return when {
                os.contains("mac") -> MacUniversal
                os.contains("win") && is64BitX86 -> WindowsX64
                os.contains("linux") && is64BitX86 -> LinuxX64
                else -> null
            }
        }

        /** This machine's platform, or null if none is bundled. */
        val current: NativePlatform? by lazy { of(System.getProperty("os.name"), System.getProperty("os.arch")) }
    }
}

/**
 * Finds and loads a FluidSynth library.
 *
 * - **An override first:** [override] (from [FluidSynthLibrary.OVERRIDE_PROPERTY] or
 *   [FluidSynthLibrary.OVERRIDE_ENVIRONMENT]) is the absolute path of a library to use instead, or `system` to let
 *   the operating system find its own. This keeps the library replaceable, as its license (LGPL) asks.
 * - **Otherwise the bundled one:** the library for [platform], from [classLoader], copied out to [cacheDirectory].
 *
 * The library must be FluidSynth 2, and every function [FluidSynthApi] declares is bound straight away, so a wrong or
 * old library fails here, with a clear message, rather than in the middle of a song. Failures are
 * [FluidSynthUnavailableException]s.
 */
internal class FluidSynthLoader(
    private val override: String?,
    private val platform: NativePlatform?,
    private val classLoader: ClassLoader = FluidSynthLoader::class.java.classLoader,
    private val cacheDirectory: () -> File = { File(appCacheDirectory(), "fluidsynth-library") },
) {
    /** Whether there is a library to try: an override, or one bundled for this platform. Loads nothing. */
    val isAvailable: Boolean
        get() = !override.isNullOrBlank() || platform?.let { classLoader.getResource(it.resource) } != null

    fun load(): FluidSynthApi {
        val candidates = locate()
        var failure: Throwable? = null
        val (location, library) = candidates.firstNotNullOfOrNull { candidate ->
            runCatching { candidate to NativeLibrary.getInstance(candidate, OPTIONS) }.onFailure { failure = it }.getOrNull()
        } ?: throw FluidSynthUnavailableException("${candidates.first()} couldn't be loaded (${failure?.message}).", failure)
        FUNCTIONS.forEach { name ->
            try {
                library.getFunction(name)
            } catch (e: Throwable) {
                throw FluidSynthUnavailableException("$location has no $name, so it isn't a FluidSynth 2 library.", e)
            }
        }
        val api = Native.load(location, FluidSynthApi::class.java, OPTIONS)
        val major = IntByReference()
        api.fluid_version(major, IntByReference(), IntByReference())
        if (major.value != SUPPORTED_MAJOR_VERSION) {
            throw FluidSynthUnavailableException(
                "$location is FluidSynth ${api.fluid_version_str()}, but FluidSynth $SUPPORTED_MAJOR_VERSION is needed."
            )
        }
        return api
    }

    /** What to try loading, in order: a path, or names for the operating system to find. */
    private fun locate(): List<String> {
        override?.trim()?.takeIf { it.isNotEmpty() }?.let { chosen ->
            if (chosen == SYSTEM) return SYSTEM_LIBRARY_NAMES
            if (!File(chosen).isFile) throw FluidSynthUnavailableException("the chosen library $chosen doesn't exist.")
            return listOf(File(chosen).absolutePath)
        }
        val bundled = platform ?: throw FluidSynthUnavailableException(
            "there is no FluidSynth for ${System.getProperty("os.name")} on ${System.getProperty("os.arch")}."
        )
        return try {
            listOf(CachedResource(bundled.resource, cacheDirectory()).file(classLoader).absolutePath)
        } catch (e: Exception) {
            throw FluidSynthUnavailableException("its library couldn't be copied out (${e.message}).", e)
        }
    }

    companion object {
        /** The override's value that means the operating system's own library. */
        const val SYSTEM: String = "system"

        /**
         * The names the operating system may know FluidSynth by: `fluidsynth` finds libfluidsynth.so(.3),
         * libfluidsynth.dylib and fluidsynth.dll; builds for Windows are often named libfluidsynth-3.dll.
         */
        private val SYSTEM_LIBRARY_NAMES = listOf("fluidsynth", "libfluidsynth-3", "fluidsynth-3")

        private const val SUPPORTED_MAJOR_VERSION = 2

        /** Strings cross into FluidSynth as UTF-8, which it expects, including for paths on Windows. */
        private val OPTIONS: Map<String, Any> = mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")

        /** Every function [FluidSynthApi] binds. */
        val FUNCTIONS: List<String> = FluidSynthApi::class.java.declaredMethods.map { it.name }.distinct().sorted()
    }
}

/**
 * The app's FluidSynth library: loaded the first time it is asked for, then kept (or the reason it couldn't be loaded
 * kept, so it isn't tried again and again). Asking whether it [is available][isAvailable] loads nothing, so the device
 * list can ask freely.
 */
internal object FluidSynthLibrary {
    /** The system property that chooses the library (see [FluidSynthLoader]). */
    const val OVERRIDE_PROPERTY: String = "midis2jam2.fluidsynth.library"

    /** The environment variable that chooses the library, if [OVERRIDE_PROPERTY] doesn't. */
    const val OVERRIDE_ENVIRONMENT: String = "MIDIS2JAM2_FLUIDSYNTH_LIBRARY"

    /** The chosen library, if any: a path, or `system`. */
    val override: String?
        get() = System.getProperty(OVERRIDE_PROPERTY) ?: System.getenv(OVERRIDE_ENVIRONMENT)

    private val loader by lazy { FluidSynthLoader(override, NativePlatform.current) }

    private var loaded: Result<FluidSynthApi>? = null

    /** FluidSynth's messages, which go to the log. Kept here: a callback JNA lost track of would crash the app. */
    private val log = FluidSynthApi.LogFunction { level, message, _ ->
        val text = "FluidSynth: ${message.orEmpty().trim()}"
        when (level) {
            FLUID_PANIC, FLUID_ERR, FLUID_WARN -> logger().warn(text)
            else -> logger().debug(text)
        }
    }

    /** Whether there is a FluidSynth to try on this computer. Loads nothing. */
    val isAvailable: Boolean
        get() = loader.isAvailable

    /** The library, loading it the first time. Throws [FluidSynthUnavailableException] if it can't be. */
    @Synchronized
    fun load(): FluidSynthApi {
        val result = loaded ?: runCatching {
            loader.load().also { api ->
                listOf(FLUID_PANIC, FLUID_ERR, FLUID_WARN, FLUID_INFO, FLUID_DBG).forEach { level ->
                    api.fluid_set_log_function(level, log, null)
                }
            }
        }.also { loaded = it }
        return result.getOrElse {
            throw it as? FluidSynthUnavailableException ?: FluidSynthUnavailableException("${it.message}", it)
        }
    }

    private const val FLUID_PANIC = 0
    private const val FLUID_ERR = 1
    private const val FLUID_WARN = 2
    private const val FLUID_INFO = 3
    private const val FLUID_DBG = 4
}
