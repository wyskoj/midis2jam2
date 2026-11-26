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

package org.wysko.midis2jam2.input

import com.jme3.input.KeyInput
import org.wysko.midis2jam2.manager.PlaybackManager
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.InputHarness
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The playback keys, checked against the times the documentation quotes.
 *
 * Playback is paused before each measurement so the clock holds still; otherwise the engine's
 * own frame loop would be advancing it while the assertion is being made.
 */
class PlaybackInputTest {

    @Test
    @Spec("playback.play-pause")
    fun `space toggles play and pause`() {
        withPlayback { _, input, playback ->
            assertTrue(playback.isPlaying, "A performance should begin playing")

            input.tap(KeyInput.KEY_SPACE)
            assertTrue(!playback.isPlaying, "Space did not pause playback")

            input.tap(KeyInput.KEY_SPACE)
            assertTrue(playback.isPlaying, "Space did not resume playback")
        }
    }

    @Test
    @Spec("playback.seek.forward")
    fun `the right arrow seeks forward by ten seconds`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(20.seconds) }

            val before = playback.time
            input.tap(KeyInput.KEY_RIGHT)

            assertEquals(before + 10.seconds, playback.time, "The right arrow should seek forward ten seconds")
        }
    }

    @Test
    @Spec("playback.seek.backward")
    fun `the left arrow seeks backward by ten seconds`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(20.seconds) }

            val before = playback.time
            input.tap(KeyInput.KEY_LEFT)

            assertEquals(before - 10.seconds, playback.time, "The left arrow should seek backward ten seconds")
        }
    }

    @Test
    fun `seeking backward never goes past the beginning`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(Duration.ZERO) }

            input.tap(KeyInput.KEY_LEFT)

            assertTrue(
                playback.time >= Duration.ZERO,
                "Seeking backward from the start went to ${playback.time}"
            )
        }
    }

    @Test
    @Spec("playback.restart")
    fun `the home key restarts the song`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(30.seconds) }

            input.tap(KeyInput.KEY_HOME)

            assertEquals(Duration.ZERO, playback.time, "Home should return playback to the beginning")
        }
    }

    @Test
    @Spec("playback.seek.resumes")
    fun `playback carries on from where a seek lands`() {
        withPlayback { performance, input, playback ->
            // The transport is at the target as soon as the seek returns, the quickest it can be. Playback must
            // carry on from there rather than wait for something that never comes.
            performance.onEngineThread { playback.seek(5.seconds) }
            input.frames(SETTLE_FRAMES)

            assertTrue(playback.isPlaying, "Seeking shouldn't pause playback")
            assertTrue(
                playback.time > 5.seconds,
                "After seeking to 5 s, playback should carry on from there, but it is stuck at ${playback.time}"
            )
        }
    }

    @Test
    @Spec("playback.seek.forward")
    fun `three quick presses of right land thirty seconds ahead`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(5.seconds) }

            repeat(3) { input.tap(KeyInput.KEY_RIGHT) }

            assertEquals(35.seconds, performance.timeOf(playback), "Three presses of Right should seek 30 seconds")
        }
    }

    @Test
    @Spec("playback.seek.forward")
    fun `presses of right while playing add ten seconds each on top of the running clock`() {
        withPlayback { performance, input, playback ->
            performance.onEngineThread { playback.seek(5.seconds) }

            repeat(3) { input.tap(KeyInput.KEY_RIGHT) }

            // The clock keeps running between presses, so the landing time is a little later than 35 s, but never
            // as far as a fourth press would take it.
            val landed = performance.timeOf(playback)
            assertTrue(landed >= 35.seconds, "Three presses of Right from 5 s should reach at least 35 s, got $landed")
            assertTrue(landed < 45.seconds, "Three presses of Right from 5 s overshot to $landed")
        }
    }

    @Test
    @Spec("playback.seek.backward")
    fun `the left arrow stops at the start of the song and does not go back into the intro`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(5.seconds) }

            input.tap(KeyInput.KEY_LEFT)
            assertEquals(Duration.ZERO, performance.timeOf(playback), "Left from 5 s should stop at the start (0)")

            input.tap(KeyInput.KEY_LEFT)
            assertEquals(Duration.ZERO, performance.timeOf(playback), "Left at the start should stay at 0")
        }
    }

    @Test
    @Spec("playback.restart")
    fun `home lands on the start of the song while playing, not back in the intro`() {
        withPlayback { performance, input, playback ->
            performance.onEngineThread { playback.seek(30.seconds) }

            input.tap(KeyInput.KEY_HOME)

            val landed = performance.timeOf(playback)
            assertTrue(landed >= Duration.ZERO, "Home should land at the start of the song, but went to $landed")
            assertTrue(landed < 5.seconds, "Home should land at the start of the song, but went to $landed")
        }
    }

    @Test
    @Spec("playback.seek.resumes")
    fun `time keeps advancing after a seek by key`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_RIGHT)
            val landed = performance.timeOf(playback)

            input.frames(SETTLE_FRAMES)

            val later = performance.timeOf(playback)
            assertTrue(playback.isPlaying, "Seeking shouldn't pause playback")
            assertTrue(later > landed, "Time was stuck at $later after the seek landed at $landed")
        }
    }

    @Test
    @Spec("playback.play-pause")
    fun `time stops advancing while paused and carries on when resumed`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            assertTrue(!playback.isPlaying, "Space did not pause playback")
            performance.onEngineThread { playback.seek(5.seconds) }
            val pausedAt = performance.timeOf(playback)

            input.frames(SETTLE_FRAMES)
            assertEquals(pausedAt, performance.timeOf(playback), "Time moved while playback was paused")

            input.tap(KeyInput.KEY_SPACE)
            input.frames(SETTLE_FRAMES)
            assertTrue(playback.isPlaying, "Space did not resume playback")
            assertTrue(performance.timeOf(playback) > pausedAt, "Time did not advance after resuming")
        }
    }

    @Test
    @Spec("playback.seek.while-paused")
    fun `seeking while paused stays paused with the time held at the target`() {
        withPlayback { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(5.seconds) }

            input.tap(KeyInput.KEY_RIGHT)
            input.frames(SETTLE_FRAMES)

            assertTrue(!playback.isPlaying, "Seeking forward while paused started playback")
            assertEquals(15.seconds, performance.timeOf(playback), "The time should be held at the seek target")

            input.tap(KeyInput.KEY_LEFT)
            input.frames(SETTLE_FRAMES)

            assertTrue(!playback.isPlaying, "Seeking backward while paused started playback")
            assertEquals(5.seconds, performance.timeOf(playback), "The time should be held at the seek target")
        }
    }

    private companion object {

        const val SETTLE_FRAMES = 12

        /** The playback clock, read on the engine thread so it can't be caught mid-update. */
        fun HeadlessPerformance.timeOf(playback: PlaybackManager): Duration = onEngineThread { playback.time }

        fun withPlayback(block: (HeadlessPerformance, InputHarness, PlaybackManager) -> Unit) {
            HeadlessPerformance.start(MidiFixtures.longSong()).use { performance ->
                val input = InputHarness(performance)
                input.frames(SETTLE_FRAMES)

                val playback = assertNotNull(
                    performance.app.stateManager.getState(PlaybackManager::class.java),
                    "No playback manager was attached"
                )
                block(performance, input, playback)
                performance.throwIfEngineFailed()
            }
        }
    }
}
