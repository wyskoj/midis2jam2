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
import com.jme3.math.Vector3f
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.manager.camera.CameraAngleCategory
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.InputHarness
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.withCamera
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.manager.PlaybackManager
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * Checks that the camera keys still work after the queue moves on to its next song, through the session's real swap
 * (the first song plays out).
 *
 * The queue tears down one song (its managers and its performance) and builds the next. The free
 * camera is a sub-state of the camera manager, so it is cleaned up a frame after everything
 * else, by which time the next song's actions manager has already bound the keys again. When
 * the free camera deleted those bindings on its way out, `` ` `` and 1-6 did nothing from the
 * second song on (issue #482).
 */
class QueueTransitionInputTest {

    @Test
    fun `the camera keys still move the camera on the second song of a queue`() {
        val settings = AppSettings().withCamera { copy(isSmoothFreecam = false) }
        val queue = listOf(MidiFixtures.singleProgram(program = 0), MidiFixtures.singleProgram(program = 0))
        HeadlessPerformance.start(queue, settings = settings).use { performance ->
            val input = InputHarness(performance)
            input.frames(SETTLE_FRAMES)

            performance.playOutSong()
            input.frames(SETTLE_FRAMES)

            // The new free camera starts on category 1, so visit the others first: each key then
            // arrives from a different category and shows its main view.
            listOf(2, 3, 4, 5, 6, 1).forEach { category ->
                input.assertKeyMovesCameraTo(cameraKeyFor(category), "Camera key $category", expectedLocation(category))
            }

            input.tap(KeyInput.KEY_2)
            input.frames(SETTLE_FRAMES)
            input.assertKeyMovesCameraTo(KeyInput.KEY_GRAVE, "The reset key", expectedLocation(1))

            performance.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("playback.queue.next-starts-at-intro")
    fun `the next song of a queue starts playing from the beginning of its intro`() {
        val sequence = MidiFixtures.longSong()
        HeadlessPerformance.start(listOf(MidiFixtures.singleProgram(program = 0), sequence)).use { performance ->
            val input = InputHarness(performance)
            input.frames(SETTLE_FRAMES)
            val first = playbackOf(performance)

            performance.playOutSong()

            val next = playbackOf(performance)
            val time = performance.onEngineThread { next.time }
            assertTrue(next !== first, "The next song should get its own playback manager")
            assertSame(next, performance.performance.playback, "The next song's playback should be its performance's")
            assertTrue(next.isPlaying, "The next song should start playing")
            assertEquals(sequence.duration, next.duration, "The next song should be the one loaded")
            assertTrue(
                time >= -INTRO && time < Duration.ZERO,
                "The next song should start in its intro (from $INTRO before the song), but its time is $time"
            )

            performance.throwIfEngineFailed()
        }
    }

    private companion object {
        fun playbackOf(performance: HeadlessPerformance): PlaybackManager = assertNotNull(
            performance.onEngineThread { performance.app.stateManager.getState(PlaybackManager::class.java) },
            "No playback manager was attached"
        )

        const val SETTLE_FRAMES = 12
        const val POSITION_TOLERANCE = 0.5f

        fun InputHarness.assertKeyMovesCameraTo(key: Int, keyName: String, expected: Vector3f) {
            tap(key)
            frames(SETTLE_FRAMES)
            val actual = cameraPose().location
            assertTrue(
                actual.distance(expected) < POSITION_TOLERANCE,
                "On the second song of a queue, $keyName should move the camera to $expected, but it is at $actual"
            )
        }

        fun cameraKeyFor(category: Int): Int = KeyInput.KEY_1 + (category - 1)

        /** Where the bundled camera angles put category [category]'s main view. */
        fun expectedLocation(category: Int): Vector3f = assertNotNull(
            CameraAngleCategory.categories.firstOrNull { it.category == category },
            "camera_angles.yaml has no category $category"
        ).angles[0].location
    }
}
