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

import com.jme3.input.KeyInput
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.InputHarness
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The question asked before a recording is thrown away: closing the preview window by habit, or pressing Escape, used
 * to delete a recording at once however long it had been running.
 *
 * Each test records a long song in the headless shell and drives the dialog through the real input path
 * ([InputHarness]) and the shell's close request, then checks what happened to the recording.
 */
class StopRecordingDialogTest {
    private val directory = createTempDirectory("stop-recording-test").toFile()
    private val videoFile = File(directory, "video.mp4")

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    @Spec("record.stop.asks")
    fun `closing the window or pressing Escape asks, and the recording carries on meanwhile`() = record { performance ->
        val input = InputHarness(performance)

        performance.onEngineThread { performance.app.requestClose(false) }
        input.frames(2)
        assertTrue(dialog(performance).isOpen, "Closing the window should ask whether to stop")
        assertRecording(performance)

        input.tap(KeyInput.KEY_ESCAPE)
        assertFalse(dialog(performance).isOpen, "Escape in the dialog should keep recording")

        input.tap(KeyInput.KEY_ESCAPE)
        input.frames(2)
        assertTrue(dialog(performance).isOpen, "Escape should ask whether to stop, not end the recording")
        assertRecording(performance)
    }

    @Test
    @Spec("record.stop.keep-default")
    fun `keep recording is the default, and the recording carries on`() = record { performance ->
        val input = InputHarness(performance)

        for (key in listOf(KeyInput.KEY_RETURN, KeyInput.KEY_ESCAPE)) {
            input.tap(KeyInput.KEY_ESCAPE)
            assertEquals(StopRecordingDialog.Choice.Keep, dialog(performance).focused, "Keep should be chosen first")
            input.tap(key)
            assertFalse(dialog(performance).isOpen, "Key $key should keep recording")
        }

        input.tap(KeyInput.KEY_ESCAPE)
        val keep = dialog(performance).keepButton
        input.pressMouse(x = (keep.x + keep.width / 2).toInt(), y = (keep.y + keep.height / 2).toInt())
        input.releaseMouse(x = (keep.x + keep.width / 2).toInt(), y = (keep.y + keep.height / 2).toInt())
        assertFalse(dialog(performance).isOpen, "Clicking Keep recording should close the dialog")
        input.frames(5)
        assertRecording(performance)
    }

    @Test
    @Spec("record.stop.confirm")
    fun `clicking stop and delete ends the recording and deletes the partial video`() = record { performance ->
        val input = InputHarness(performance)
        val video = assertNotNull(performance.video)
        video.file.writeText("half a video")

        input.tap(KeyInput.KEY_ESCAPE)
        val stop = dialog(performance).stopButton
        input.pressMouse(x = (stop.x + stop.width / 2).toInt(), y = (stop.y + stop.height / 2).toInt())
        lastInput { input.releaseMouse(x = (stop.x + stop.width / 2).toInt(), y = (stop.y + stop.height / 2).toInt()) }
        performance.awaitEnd()

        assertEquals(listOf("cancelled"), video.events)
        assertFalse(video.file.exists(), "Stopping should delete the partial video")
    }

    @Test
    @Spec("record.stop.confirm")
    fun `tab and enter choose stop and delete too`() = record { performance ->
        val input = InputHarness(performance)

        input.tap(KeyInput.KEY_ESCAPE)
        input.tap(KeyInput.KEY_TAB)
        assertEquals(StopRecordingDialog.Choice.Stop, dialog(performance).focused)
        lastInput { input.tap(KeyInput.KEY_RETURN) }
        performance.awaitEnd()

        assertEquals(listOf("cancelled"), assertNotNull(performance.video).events)
    }

    @Test
    @Spec("record.stop.not-in-video")
    fun `the dialog draws into the window after the video's frame, never into the video`() = record { performance ->
        performance.onEngineThread {
            val dialogView = dialog(performance).viewPort
            val postViews = performance.app.renderManager.postViews
            assertNull(dialogView.outputFrameBuffer, "The dialog should draw into the window")
            assertNotNull(performance.app.guiViewPort.outputFrameBuffer, "The GUI should draw into the video")
            assertTrue(
                postViews.indexOf(dialogView) > postViews.indexOf(performance.app.guiViewPort),
                "The dialog should draw after the GUI, whose frame is read for the video and copied to the window",
            )
        }
    }

    /** Delivers input that ends the run: the harness's wait for the next frame then finds the performance ended. */
    private fun lastInput(deliver: () -> Unit) {
        try {
            deliver()
        } catch (e: IllegalStateException) {
            assertTrue("ended" in e.message.orEmpty(), "Only the run ending was expected, but: ${e.message}")
        }
    }

    private fun dialog(performance: HeadlessPerformance): StopRecordingDialog =
        performance.managers.filterIsInstance<StopRecordingDialog>().single()

    private fun assertRecording(performance: HeadlessPerformance) {
        val video = assertNotNull(performance.video)
        assertTrue(video.events.isEmpty(), "The recording should still be going, but it was ${video.events}")
    }

    private fun record(block: (HeadlessPerformance) -> Unit) =
        HeadlessPerformance.start(MidiFixtures.longSong(), isRecording = true, fixedStepFps = FPS, videoFile = videoFile)
            .use { performance ->
                performance.awaitFrames(SETTLE_FRAMES)
                block(performance)
            }

    private companion object {
        const val FPS = 30
        const val SETTLE_FRAMES = 10
    }
}
