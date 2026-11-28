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

package org.wysko.midis2jam2.record

import com.jme3.app.state.AbstractAppState
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import java.io.File
import java.util.concurrent.Callable
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A recording run through the desktop shell in record mode, with a real [RecordingManager] writing to a file.
 *
 * The recording manager comes to each song through the shell's extras, and the session tells it when the song has
 * played to its end, before the song is torn down: that is when the video is completed. A song torn down before then
 * (the performance closed, or its window) is a cancelled recording, whose partial file must not be left behind. The
 * session's final teardown happens in the frame the engine stops, so these tests check the manager is still cleaned up
 * however the engine goes.
 *
 * The headless renderer draws nothing, so the video has no pictures in it; what matters here is when it is completed
 * or cancelled. [RecordingManagerTest] covers the manager on its own.
 */
class RecordModeTest {
    private val directory = createTempDirectory("record-mode-test").toFile()
    private val videoFile = File(directory, "video.mp4")

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun `a recording that plays to the end of its outro completes its video`() {
        record(MidiFixtures.singleProgram(0), fps = FAST_FPS).use { performance ->
            val video = checkNotNull(performance.video) { "A recording should record a video" }
            assertIs<RecordingManager>(
                performance.managers.last(),
                "The recording manager should be the song's last manager, after the shared ones",
            )

            performance.awaitEnd()
            assertEquals(listOf("finished"), video.events, "The video should be completed once the song has played out")
            performance.close()

            assertEquals(listOf("finished"), video.events, "A completed video shouldn't also count as cancelled")
            assertTrue(video.file.exists(), "The completed video should be left in place")
        }
    }

    @Test
    @Spec("record.cancel.removes-partial")
    fun `closing a recording before its song ends cancels it and deletes the partial file`() {
        record(MidiFixtures.longSong(), fps = FPS).use { performance ->
            val video = checkNotNull(performance.video) { "A recording should record a video" }
            performance.awaitFrames(SETTLE_FRAMES)
            video.file.writeText("half a video")

            performance.close()

            assertEquals(listOf("cancelled"), video.events, "Closing a recording early should cancel it")
            assertFalse(video.file.exists(), "The partial file should be deleted")
        }
    }

    @Test
    @Spec("record.cancel.removes-partial")
    fun `closing a recording's window before its song ends cancels it and deletes the partial file`() {
        record(MidiFixtures.longSong(), fps = FPS).use { performance ->
            val video = checkNotNull(performance.video) { "A recording should record a video" }
            performance.awaitFrames(SETTLE_FRAMES)
            video.file.writeText("half a video")

            // As closing the window does: the engine stops without the shell being asked to, so the session only hears
            // of it once the engine has ended.
            performance.app.enqueue(Callable { performance.app.context.destroy(false) })
            performance.awaitEnd()
            performance.close()

            assertEquals(listOf("cancelled"), video.events, "Closing a recording's window early should cancel it")
            assertFalse(video.file.exists(), "The partial file should be deleted")
        }
    }

    @Test
    @Spec("record.cancel.removes-partial")
    fun `a crash mid-recording cancels the video and deletes the partial file`() {
        record(MidiFixtures.longSong(), fps = FPS).use { performance ->
            val video = checkNotNull(performance.video) { "A recording should record a video" }
            performance.awaitFrames(SETTLE_FRAMES)
            video.file.writeText("half a video")

            // The engine's next frame fails. Headless, jME never destroys an app whose engine thread failed.
            performance.onEngineThread {
                performance.app.stateManager.attach(
                    object : AbstractAppState() {
                        override fun update(tpf: Float) = throw IllegalStateException("A frame went wrong")
                    }
                )
            }
            assertFailsWith<AssertionError>("The crash should end the run") { performance.awaitEnd() }
            performance.close()

            assertEquals(listOf("cancelled"), video.events, "A recording ended by a crash should be cancelled")
            assertFalse(video.file.exists(), "The partial file should be deleted")
        }
    }

    /** Records [song] in the headless shell, a frame every 1/[fps] s, to [videoFile]. */
    private fun record(song: TimeBasedSequence, fps: Int) =
        HeadlessPerformance.start(song, isRecording = true, fixedStepFps = fps, videoFile = videoFile)

    private companion object {
        /** A fast frame rate, so the song plays out in a fraction of the time it lasts. */
        const val FAST_FPS = 240
        const val FPS = 30
        const val SETTLE_FRAMES = 10
    }
}
