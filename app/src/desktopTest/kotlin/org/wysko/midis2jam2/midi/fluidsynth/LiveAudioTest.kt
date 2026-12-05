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

import org.wysko.midis2jam2.testing.Spec
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Live playback must sound every message the same time after it was sent, however full the device's buffer is when it
 * is sent, so the band can be shown that same time behind. Driven by a [FakeDevice] with its own clock: the test
 * renders and sends, and checks where in the device's stream each note starts.
 */
class LiveAudioTest {
    private val api = fluidSynthOrSkip()
    private val device = FakeDevice()

    private lateinit var live: LiveAudio
    private val engine = FluidSynthEngine(api, 1, BundledSoundfont.file(), FluidSynthSettings()) { live.stampNow() }

    init {
        live = LiveAudio(engine, device, nanoTime = { device.nanos })
    }

    /** Renders and writes until the device's clock passes [nanos]. */
    private fun playUntil(nanos: Long) {
        while (device.nanos < nanos) live.step()
    }

    /** The frame of the device's stream heard at [nanos]. */
    private fun frameAt(nanos: Long) = (nanos / FakeDevice.NANOS_PER_FRAME).toLong()

    /** Sends a note now, plays on until it has surely sounded, and returns where it starts in the stream. */
    private fun noteSentAt(nanos: Long): Int {
        device.nanos = maxOf(device.nanos, nanos)
        engine.ports[0].sendNoteOnMessage(0, 60, 110)
        playUntil(nanos + 500_000_000L)
        return assertNotNull(firstAudibleFrame(device.stream), "The note should sound")
    }

    private fun assertHeardDelayAfter(sentAt: Long, onset: Int) {
        val expected = frameAt(sentAt + live.delay.inWholeNanoseconds)
        // FluidSynth starts a note at its next 64-frame block, and the piano takes a moment to get loud.
        assertTrue(
            onset in expected..expected + 64 + 300,
            "A note sent at ${sentAt / 1e6} ms should be heard ${live.delay} later, at frame $expected; it starts at " +
                "frame $onset (${(onset - expected) / 48.0} ms off)",
        )
    }

    @Test
    @Spec("synth.fluidsynth.timing")
    fun `a message is heard exactly the delay after it is sent`() = engine.use {
        playUntil(1_500_000_000L)

        val sentAt = device.nanos
        assertHeardDelayAfter(sentAt, noteSentAt(sentAt))
    }

    @Test
    @Spec("synth.fluidsynth.timing")
    fun `a message sent partway between renders is heard the same delay after it`() = engine.use {
        playUntil(1_500_000_000L)

        // As if 1.9 ms passed since the last write: the buffer is a little emptier than just after one.
        val sentAt = device.nanos + 1_900_000L
        assertHeardDelayAfter(sentAt, noteSentAt(sentAt))
    }

    @Test
    fun `before the clock has settled, a message is still heard about the delay after it is sent`() = engine.use {
        playUntil(100_000_000L)

        val sentAt = device.nanos
        val onset = noteSentAt(sentAt)
        val expected = frameAt(sentAt + live.delay.inWholeNanoseconds)
        assertTrue(onset in expected - 48 * 5..expected + 48 * 10, "Expected about frame $expected, got $onset")
    }

    @Test
    fun `the delay is the device's buffer and room for its lag, and the band is shown that far behind`() =
        engine.use {
            assertEquals(
                LiveAudio.BUFFER_FRAMES * 1000.0 / 48_000 + 50,
                live.delay.inWholeMicroseconds / 1000.0,
                0.01,
                "The delay should be the device's buffer plus 50 ms for its lag",
            )
            assertEquals(
                live.delay + 5.milliseconds,
                live.latency,
                "The band should be shown the delay plus the limiter's 5 ms look-ahead behind",
            )
        }

    @Test
    fun `if the device fails, playback goes on silently, and messages aren't kept waiting`() =
        assertDropsMessagesAfter(IOException("The device went away"))

    @Test
    fun `if the audio thread fails with an Error, messages aren't kept waiting either`() =
        assertDropsMessagesAfter(UnsatisfiedLinkError("A native call went wrong"))

    /** Runs live audio on a device whose writes throw [failure], and checks that later messages are dropped. */
    private fun assertDropsMessagesAfter(failure: Throwable) {
        val writing = CountDownLatch(1)
        val failing = object : PcmSink by FakeDevice() {
            override fun write(samples: ShortArray, frames: Int) {
                writing.countDown()
                throw failure
            }
        }
        FluidSynthEngine(api, 1, BundledSoundfont.file(), FluidSynthSettings()) { 0 }.use { engine ->
            val audio = LiveAudio(engine, failing)
            audio.start()
            writing.await()
            // Waits for the thread, which has failed by now.
            audio.stop()

            engine.ports[0].sendNoteOnMessage(0, 60, 110)

            assertNull(firstAudibleFrame(engine.renderFor(24_000)), "Messages after the failure should be dropped")
        }
    }
}
