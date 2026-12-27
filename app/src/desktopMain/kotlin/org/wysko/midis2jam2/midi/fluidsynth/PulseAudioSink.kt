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

@file:Suppress("FunctionName", "FunctionNaming", "LongParameterList", "TooGenericExceptionCaught")

package org.wysko.midis2jam2.midi.fluidsynth

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import org.wysko.midis2jam2.util.logger
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The functions of PulseAudio's "simple" client library, bound through JNA. The names and signatures are PulseAudio's
 * own (`pulse/simple.h` and `pulse/error.h`); a `Pointer` returned by [pa_simple_new] is a `pa_simple*`.
 */
internal interface PulseSimpleApi : Library {
    /** Connects to the sound server and makes a stream, or returns null and sets [error]. */
    fun pa_simple_new(
        server: String?,
        name: String,
        direction: Int,
        device: String?,
        streamName: String,
        sampleSpec: Pointer,
        channelMap: Pointer?,
        bufferAttributes: Pointer?,
        error: IntByReference,
    ): Pointer?

    fun pa_simple_free(stream: Pointer)

    /** Writes [bytes] bytes, waiting while the stream's buffer is full. Returns a negative number if it fails. */
    fun pa_simple_write(stream: Pointer, data: ShortArray, bytes: Long, error: IntByReference): Int

    /** How long, in microseconds, until audio written now is heard. Sets [error] if it fails. */
    fun pa_simple_get_latency(stream: Pointer, error: IntByReference): Long

    fun pa_strerror(error: Int): String?

    companion object {
        /** The versioned name: the unversioned one is only there when the development package is installed. */
        private const val LIBRARY = "libpulse-simple.so.0"

        /** Loads the library. Throws an [UnsatisfiedLinkError] if this computer hasn't got it. */
        fun load(): PulseSimpleApi = Native.load(LIBRARY, PulseSimpleApi::class.java)
    }
}

/**
 * The desktop's sound server on Linux, through PulseAudio's client library, which PipeWire serves too. The app is
 * listed in the system's volume mixer, and plays to the output the user chose there.
 *
 * Java Sound only knows ALSA, which goes past the sound server to a sound card of its own choosing, unless the
 * system has a package (such as `pipewire-alsa`) that points ALSA back at the sound server.
 *
 * PulseAudio's functions mustn't be called with a stream that has been freed, and [close] comes from another thread
 * than [write], so a lock keeps them apart. If the server has stopped answering in the middle of a write, [close]
 * doesn't wait for it forever: the write frees the stream when it returns.
 *
 * Throws an [IOException] if there is no sound server to connect to.
 */
internal class PulseAudioSink(
    override val bufferFrames: Int,
    private val api: PulseSimpleApi = PulseSimpleApi.load(),
    private val closeTimeoutMillis: Long = CLOSE_TIMEOUT_MILLIS,
) : PcmSink {
    private val lock = ReentrantLock()

    @Volatile
    private var closed = false

    /** Null once it has been freed. Used only with the [lock] held. */
    private var stream: Pointer? = connect()

    private var framesWritten = 0L

    /**
     * How much has been written, less what is still to be heard.
     *
     * The latency includes the output device's own, which can be far more than this stream's buffer (Bluetooth
     * headphones, say). No more than the buffer is taken off, as [PcmSink] has it: [LiveAudio] stamps messages a buffer
     * ahead of this position, and that must not be a frame it has already rendered.
     */
    override val framePosition: Long
        get() = lock.withLock {
            val error = IntByReference()
            val micros = api.pa_simple_get_latency(openStream(), error)
            if (error.value != 0) throw failure("report its position", error)
            val latencyFrames = micros * FLUIDSYNTH_SAMPLE_RATE / MICROS_PER_SECOND
            (framesWritten - latencyFrames.coerceIn(0, bufferFrames.toLong())).coerceAtLeast(0)
        }

    override fun write(samples: ShortArray, frames: Int) = lock.withLock {
        try {
            val error = IntByReference()
            if (api.pa_simple_write(openStream(), samples, frames.toLong() * BYTES_PER_FRAME, error) < 0) {
                throw failure("play", error)
            }
            framesWritten += frames
        } finally {
            if (closed) free()
        }
    }

    override fun close() {
        closed = true
        if (lock.tryLock(closeTimeoutMillis, TimeUnit.MILLISECONDS)) {
            try {
                free()
            } finally {
                lock.unlock()
            }
        }
    }

    private fun connect(): Pointer {
        val error = IntByReference()
        return api.pa_simple_new(
            server = null,
            name = "midis2jam2",
            direction = PLAYBACK,
            device = null,
            streamName = "MIDI playback",
            sampleSpec = sampleSpec(),
            channelMap = null,
            bufferAttributes = bufferAttributes(),
            error = error,
        ) ?: throw failure("connect", error)
    }

    /** A `pa_sample_spec`: the format, the rate, and the number of channels (a byte). */
    private fun sampleSpec() = Memory(SAMPLE_SPEC_BYTES).apply {
        clear()
        setInt(0, FORMAT_S16LE)
        setInt(INT_BYTES, FLUIDSYNTH_SAMPLE_RATE)
        setByte(INT_BYTES * 2, CHANNELS)
    }

    /**
     * A `pa_buffer_attr`: maxlength, tlength (the buffer), prebuf, minreq and fragsize. The server asks for audio a
     * quarter of the buffer at a time: its default is nearly half of it, which leaves little to spare.
     */
    private fun bufferAttributes() = Memory(INT_BYTES * 5).apply {
        val bufferBytes = bufferFrames * BYTES_PER_FRAME
        listOf(SERVER_DEFAULT, bufferBytes, SERVER_DEFAULT, bufferBytes / 4, SERVER_DEFAULT)
            .forEachIndexed { i, value -> setInt(i * INT_BYTES, value) }
    }

    private fun openStream(): Pointer = stream?.takeUnless { closed } ?: throw IOException("The sound device is closed.")

    private fun free() {
        stream?.let(api::pa_simple_free)
        stream = null
    }

    private fun failure(action: String, error: IntByReference) =
        IOException("PulseAudio couldn't $action: ${api.pa_strerror(error.value) ?: "error ${error.value}"}")

    private companion object {
        /** `PA_STREAM_PLAYBACK`. */
        const val PLAYBACK = 1

        /** `PA_SAMPLE_S16LE`. */
        const val FORMAT_S16LE = 3

        /** `(uint32_t) -1`, which leaves a buffer attribute to the server. */
        const val SERVER_DEFAULT = -1

        const val CHANNELS: Byte = 2
        const val BYTES_PER_FRAME = 4
        const val INT_BYTES = 4L
        const val SAMPLE_SPEC_BYTES = 12L
        const val MICROS_PER_SECOND = 1_000_000L

        /** Less than [LiveAudio] waits for its thread. A write takes about 10 ms. */
        const val CLOSE_TIMEOUT_MILLIS = 1_000L
    }
}

/**
 * Opens the sound device to play live audio on, with a buffer of about [bufferFrames] frames: on Linux the sound
 * server ([PulseAudioSink]) or, if there is none, Java Sound's device, as on every other system.
 */
internal fun openSoundDevice(
    bufferFrames: Int,
    isLinux: Boolean = System.getProperty("os.name").lowercase().contains("linux"),
    pulseAudio: (Int) -> PcmSink = { PulseAudioSink(it) },
    javaSound: (Int) -> PcmSink = ::SourceDataLineSink,
): PcmSink {
    if (isLinux) {
        try {
            return pulseAudio(bufferFrames)
        } catch (e: Exception) {
            warnOfFallback(e)
        } catch (e: LinkageError) {
            // The library isn't installed, or isn't one the app can use.
            warnOfFallback(e)
        }
    }
    return javaSound(bufferFrames)
}

private fun warnOfFallback(cause: Throwable) =
    FluidSynthLibrary.logger().warn("Playing through Java Sound, because PulseAudio can't be used: ${cause.message}")
