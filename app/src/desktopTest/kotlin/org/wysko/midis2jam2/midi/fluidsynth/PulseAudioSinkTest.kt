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

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import org.wysko.midis2jam2.testing.Spec
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * On Linux, live audio goes to the sound server, or to Java Sound if there is none. The sink reports a position that
 * [LiveAudio] can time messages by, and never uses a stream it has freed. Played to a [FakePulse], so no sound server
 * is needed.
 */
class PulseAudioSinkTest {
    private val pulse = FakePulse()
    private val samples = ShortArray(CHUNK * 2)

    private fun sink(closeTimeoutMillis: Long = 10_000) = PulseAudioSink(BUFFER, pulse, closeTimeoutMillis)

    @Test
    @Spec("synth.fluidsynth.linux-sound-server")
    fun `on Linux the sound server is played to`() {
        val server = StillDevice(BUFFER)

        val opened = openSoundDevice(BUFFER, isLinux = true, pulseAudio = { server }, javaSound = { error("Not this") })

        assertSame(server, opened)
    }

    @Test
    @Spec("synth.fluidsynth.linux-sound-server")
    fun `on Linux, Java Sound is played to if the sound server can't be`() {
        val failures = listOf(IOException("Connection refused"), UnsatisfiedLinkError("No libpulse-simple.so.0"))
        for (failure in failures) {
            val java = StillDevice(BUFFER)

            val opened = openSoundDevice(BUFFER, isLinux = true, pulseAudio = { throw failure }, javaSound = { java })

            assertSame(java, opened, "Java Sound should be played to after $failure")
        }
    }

    @Test
    fun `on other systems Java Sound is played to, and PulseAudio isn't tried`() {
        val java = StillDevice(BUFFER)

        val opened = openSoundDevice(BUFFER, isLinux = false, pulseAudio = { error("Not this") }, javaSound = { java })

        assertSame(java, opened)
    }

    @Test
    fun `it asks for 16-bit stereo at FluidSynth's rate, with the buffer it is given`() {
        sink().close()

        assertEquals(listOf(3, FLUIDSYNTH_SAMPLE_RATE, 2), pulse.sampleSpec)
        assertEquals(listOf(-1, BUFFER * 4, -1, BUFFER, -1), pulse.bufferAttributes)
    }

    @Test
    fun `without a sound server, opening fails with PulseAudio's reason`() {
        pulse.refusesConnection = true

        val failure = assertFailsWith<IOException> { sink() }

        assertEquals("PulseAudio couldn't connect: Error 6", failure.message)
    }

    @Test
    fun `its position is what has been written less what is still to be heard`() {
        val sink = sink()
        repeat(100) { sink.write(samples, CHUNK) }

        pulse.latencyMicros = 10_000
        assertEquals(100L * CHUNK - 480, sink.framePosition)
    }

    @Test
    fun `with an output that lags far behind, its position is still at most a buffer behind`() {
        val sink = sink()
        repeat(100) { sink.write(samples, CHUNK) }

        pulse.latencyMicros = 250_000
        assertEquals(100L * CHUNK - BUFFER, sink.framePosition)
    }

    @Test
    fun `its position is never before the start`() {
        pulse.latencyMicros = 250_000

        assertEquals(0, sink().framePosition)
    }

    @Test
    fun `a failed write or position is reported with PulseAudio's reason`() {
        val sink = sink()
        pulse.failing = true

        assertEquals("PulseAudio couldn't play: Error 11", assertFailsWith<IOException> { sink.write(samples, CHUNK) }.message)
        assertEquals("PulseAudio couldn't report its position: Error 11", assertFailsWith<IOException> { sink.framePosition }.message)
    }

    @Test
    fun `once closed it can't be used, and closing again does nothing`() {
        val sink = sink()
        sink.close()
        sink.close()

        assertFailsWith<IOException> { sink.write(samples, CHUNK) }
        assertFailsWith<IOException> { sink.framePosition }
        assertEquals(1, pulse.freed, "The stream should be freed once")
        assertEquals(0, pulse.usesAfterFree)
    }

    @Test
    fun `closing waits for a write to finish before it frees the stream`() {
        val sink = sink()
        pulse.holdWrites()
        val writer = thread { sink.write(samples, CHUNK) }
        pulse.awaitWrite()
        val closer = thread { sink.close() }

        // The closer can only be waiting for the writer here: nothing else in close() waits.
        while (closer.state != Thread.State.TIMED_WAITING) Thread.onSpinWait()
        assertEquals(0, pulse.freed, "The stream is still being written to")

        pulse.releaseWrites()
        writer.join()
        closer.join()
        assertEquals(1, pulse.freed)
    }

    @Test
    fun `closing doesn't wait forever for a write that is stuck, which frees the stream itself in the end`() {
        val sink = sink(closeTimeoutMillis = 1)
        pulse.holdWrites()
        val writer = thread { sink.write(samples, CHUNK) }
        pulse.awaitWrite()

        sink.close()
        assertEquals(0, pulse.freed, "The stream is still being written to")

        pulse.releaseWrites()
        writer.join()
        assertEquals(1, pulse.freed)
        assertEquals(0, pulse.usesAfterFree)
    }

    private companion object {
        const val BUFFER = 2048
        const val CHUNK = 128
    }
}

/** PulseAudio's client library with one stream, which counts how often it is freed and whether it is used after. */
private class FakePulse : PulseSimpleApi {
    var refusesConnection = false
    var failing = false
    var latencyMicros = 0L

    var sampleSpec = emptyList<Int>()
    var bufferAttributes = emptyList<Int>()

    @Volatile
    var freed = 0

    @Volatile
    var usesAfterFree = 0

    private val stream = Memory(1)
    private val writing = CountDownLatch(1)
    private var release = CountDownLatch(0)

    /** Makes writes wait for [releaseWrites]. */
    fun holdWrites() {
        release = CountDownLatch(1)
    }

    fun releaseWrites() = release.countDown()

    fun awaitWrite() = assertTrue(writing.await(10, TimeUnit.SECONDS), "Nothing was written")

    override fun pa_simple_new(
        server: String?,
        name: String,
        direction: Int,
        device: String?,
        streamName: String,
        sampleSpec: Pointer,
        channelMap: Pointer?,
        bufferAttributes: Pointer?,
        error: IntByReference,
    ): Pointer? {
        if (refusesConnection) {
            error.value = CONNECTION_REFUSED
            return null
        }
        this.sampleSpec = listOf(sampleSpec.getInt(0), sampleSpec.getInt(4), sampleSpec.getByte(8).toInt())
        this.bufferAttributes = bufferAttributes!!.getIntArray(0, 5).toList()
        return stream
    }

    override fun pa_simple_free(stream: Pointer) {
        freed++
    }

    override fun pa_simple_write(stream: Pointer, data: ShortArray, bytes: Long, error: IntByReference): Int {
        writing.countDown()
        release.await()
        return if (use(error)) 0 else -1
    }

    override fun pa_simple_get_latency(stream: Pointer, error: IntByReference): Long {
        use(error)
        return latencyMicros
    }

    override fun pa_strerror(error: Int): String = "Error $error"

    /** Notes a use of the stream, and returns whether it works. */
    private fun use(error: IntByReference): Boolean {
        if (freed > 0) usesAfterFree++
        if (failing) error.value = CONNECTION_TERMINATED
        return !failing
    }

    private companion object {
        const val CONNECTION_REFUSED = 6
        const val CONNECTION_TERMINATED = 11
    }
}
