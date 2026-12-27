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

import org.wysko.midis2jam2.midi.transport.logTransportFailure
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds

/**
 * Where live audio goes: 16-bit stereo, little-endian, at [FLUIDSYNTH_SAMPLE_RATE]. The sound device
 * ([openSoundDevice] chooses between [PulseAudioSink] and [SourceDataLineSink]), or a stand-in in the tests.
 */
internal interface PcmSink : AutoCloseable {
    /** How many frames the device holds: how far ahead of what is heard audio can be written. */
    val bufferFrames: Int

    /** How many frames the device has played. */
    val framePosition: Long

    /** Writes [frames] frames of [samples], waiting while the device's buffer is full. */
    fun write(samples: ShortArray, frames: Int)
}

/** The sound device, through Java Sound, with a buffer of about [bufferFrames] frames (the device may round it). */
internal class SourceDataLineSink(bufferFrames: Int) : PcmSink {
    private val format = AudioFormat(FLUIDSYNTH_SAMPLE_RATE.toFloat(), BITS, CHANNELS, true, false)
    private val line: SourceDataLine = AudioSystem.getSourceDataLine(format).apply {
        open(format, bufferFrames * BYTES_PER_FRAME)
        start()
    }
    private var bytes = ByteArray(0)

    override val bufferFrames: Int = line.bufferSize / BYTES_PER_FRAME

    override val framePosition: Long
        get() = line.longFramePosition

    override fun write(samples: ShortArray, frames: Int) {
        val length = frames * BYTES_PER_FRAME
        if (bytes.size < length) bytes = ByteArray(length)
        for (i in 0 until frames * CHANNELS) {
            val sample = samples[i].toInt()
            bytes[i * 2] = sample.toByte()
            bytes[i * 2 + 1] = (sample shr Byte.SIZE_BITS).toByte()
        }
        var written = 0
        while (written < length && line.isOpen) written += line.write(bytes, written, length - written)
    }

    override fun close() {
        line.stop()
        line.flush()
        line.close()
    }

    private companion object {
        const val BITS = 16
        const val CHANNELS = 2
        const val BYTES_PER_FRAME = 4
    }
}

/**
 * Plays [engine] live through [sink]: a thread renders [chunkFrames] at a time and writes them to the device, and
 * notes the device's position as it goes, in a [LineClock].
 *
 * **When messages are heard.** [stampNow] stamps a message with the frame the device will be playing [delay] from now,
 * so every message is heard [delay] after it was sent, however full the device's buffer happens to be at the time. The
 * delay is the device's buffer, plus room for the device's own lag. Until the clock has a second of positions, it
 * estimates the frame from how much has been written. Audio is rendered (silence, at first) from [start], so by the
 * time a song plays, the clock is ready.
 *
 * If writing to the device fails, the failure is logged, the thread stops, and the engine stops taking messages: the
 * song carries on, silently.
 */
internal class LiveAudio(
    private val engine: FluidSynthEngine,
    private val sink: PcmSink,
    private val chunkFrames: Int = CHUNK_FRAMES,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val clock = LineClock(FLUIDSYNTH_SAMPLE_RATE)
    private val samples = ShortArray(chunkFrames * FluidSynth.FLOATS_PER_FRAME)
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null

    @Volatile
    private var framesWritten = 0L

    /** How long after it is sent a message is heard. */
    val delay: Duration = (sink.bufferFrames * NANOS_PER_SECOND / FLUIDSYNTH_SAMPLE_RATE).nanoseconds + DEVICE_LAG

    private val delayFrames = delay.inWholeNanoseconds * FLUIDSYNTH_SAMPLE_RATE / NANOS_PER_SECOND

    /**
     * How long after it is sent a message is heard, including FluidSynth's limiter, which holds audio back
     * [LIMITER_LOOK_AHEAD] to see peaks coming. The band is shown this far behind, to match.
     */
    val latency: Duration = delay + LIMITER_LOOK_AHEAD

    /** The frame that a message sent now is to be played at. */
    fun stampNow(): Long = clock.frameHeardAt(nanoTime() + delay.inWholeNanoseconds)
        ?: (framesWritten + delayFrames - sink.bufferFrames)

    /** Starts the thread. */
    fun start() {
        check(running.compareAndSet(false, true)) { "Already started" }
        thread = Thread(::run, "fluidsynth-audio").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    /**
     * Stops the thread and closes the device. The device is closed first, so a thread waiting for room in a full
     * buffer is let go at once; then (from another thread) this waits for the thread to finish.
     */
    fun stop() {
        running.set(false)
        runCatching { sink.close() }
        thread?.takeIf { it !== Thread.currentThread() }?.join(STOP_TIMEOUT_MILLIS)
    }

    private fun run() {
        try {
            while (running.get()) step()
        } catch (e: Throwable) {
            // A device closed by stop() may fail the write it was in; that's stopping, not a failure. An Error (from
            // JNA, say) is caught too: the thread ends either way, and the engine mustn't go on queueing messages.
            if (running.get()) logTransportFailure("FluidSynth's audio stopped: ${e.message}", e)
            engine.stopAcceptingMessages()
        }
    }

    /** Renders one chunk, writes it to the device, and notes where the device is. */
    internal fun step() {
        engine.render(samples, chunkFrames)
        sink.write(samples, chunkFrames)
        framesWritten += chunkFrames
        clock.record(nanoTime(), sink.framePosition)
    }

    companion object {
        /**
         * Frames rendered at a time: a message is placed to the frame, but a render this short also keeps the thread
         * close to the device.
         */
        const val CHUNK_FRAMES: Int = 128

        /** The device's buffer to ask for, about 43 ms: no underruns in ten busy minutes when it was tried. */
        const val BUFFER_FRAMES: Int = 2048

        /** How far behind its reported position the device may be playing, on top of its buffer (DirectSound: ~30 ms). */
        val DEVICE_LAG: Duration = 50.milliseconds

        /** FluidSynth's limiter looks this far ahead, so its audio comes out this much later. */
        val LIMITER_LOOK_AHEAD: Duration = 5.milliseconds

        private const val NANOS_PER_SECOND = 1_000_000_000L
        private const val STOP_TIMEOUT_MILLIS = 2_000L
    }
}
