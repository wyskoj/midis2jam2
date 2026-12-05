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

import java.util.concurrent.Semaphore
import kotlin.math.ceil

/**
 * A sound device with a clock of its own, for testing live playback without a sound card or the wall clock.
 *
 * It starts playing at [nanos] 0, exactly [FLUIDSYNTH_SAMPLE_RATE] frames a second, and keeps everything written to
 * it in [stream] (frame n of the stream is heard at n / rate). A write that finds the buffer full doesn't wait: it
 * moves the clock on to the moment there is room, as a real device would have made the writer wait. The test can move
 * the clock on itself between writes, as time passing.
 */
internal class FakeDevice(override val bufferFrames: Int = LiveAudio.BUFFER_FRAMES) : PcmSink {
    /** The device's clock, in nanoseconds. */
    var nanos: Long = 0

    private var written = 0L
    private val samples = mutableListOf<Short>()

    /** Everything written, as interleaved stereo. */
    val stream: ShortArray get() = samples.toShortArray()

    override val framePosition: Long
        get() = (nanos / NANOS_PER_FRAME).toLong().coerceAtMost(written)

    override fun write(samples: ShortArray, frames: Int) {
        val roomNeededBy = written + frames - bufferFrames
        if (roomNeededBy > framePosition) nanos = ceil(roomNeededBy * NANOS_PER_FRAME).toLong()
        for (i in 0 until frames * 2) this.samples += samples[i]
        written += frames
    }

    override fun close() = Unit

    companion object {
        const val NANOS_PER_FRAME: Double = 1e9 / FLUIDSYNTH_SAMPLE_RATE
    }
}

/** A sound device whose writes wait until it is closed: a thread playing to it sits still, rather than spinning. */
internal class StillDevice(override val bufferFrames: Int) : PcmSink {
    private val closed = Semaphore(0)

    override val framePosition: Long = 0

    override fun write(samples: ShortArray, frames: Int) {
        closed.acquire()
        closed.release()
        throw IllegalStateException("Closed")
    }

    override fun close() = closed.release()
}
