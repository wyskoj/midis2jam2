/*
 * Copyright (C) 2025 Jacob Wysko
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

package org.wysko.midis2jam2.domain

import com.russhwolf.settings.PropertiesSettings
import kotlinx.serialization.json.Json
import org.wysko.midis2jam2.renderer.RendererMessage
import org.wysko.midis2jam2.renderer.RendererReports
import org.wysko.midis2jam2.session.FailureKind
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.playRequest
import org.wysko.midis2jam2.testing.Spec
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What Play shows of the app's run ([PerformanceRun]): loading from the click until the first song starts, so the
 * wait while songs are read, a soundbank opened and the first band built isn't silent, then nothing until the run
 * ends. Both ways a run reports are covered, with the listener [ApplicationService] gives a session in this process
 * and with the messages of the renderer child (macOS, and the developer switch).
 */
class PerformanceRunTest {
    private val run = PerformanceRun()
    private val reports = PerformanceReports(
        ErrorLogService(),
        PlaybackHistoryStore(PreferenceBackedPlaybackHistoryPersistor(PropertiesSettings(Properties()))),
    )
    private val folder = Files.createTempDirectory("performance-run").toFile()

    @AfterTest
    fun deleteFiles() {
        folder.deleteRecursively()
    }

    @Test
    @Spec("home.play.shows-loading")
    fun `a performance in this process loads until a song starts, and runs until it ends`() {
        val files = listOf(file("broken.mid"), file("song.mid"))
        val listener = reports.listenerFor(files, onSongStarted = run::songStarted, onFinished = run::ended)

        run.play()
        assertLoading("once Play is clicked")

        listener.failed(unreadable(index = 0))
        assertLoading("after a song that couldn't be read, since the next one may yet start")

        listener.songStarted(1)
        assertFalse(run.isLoading.value, "Play should stop saying it is loading once a song starts")
        assertTrue(run.isRunning.value, "The run goes on after it has loaded, so Play can't be pressed")

        listener.finished()
        assertEnded()
    }

    @Test
    @Spec("home.play.shows-loading")
    fun `a performance that never starts a song stops loading when it ends`() {
        val broken = file("broken.mid", "not a MIDI file")
        val session = PerformanceSession(
            playRequest(
                listOf(broken),
                PerformanceConfig(),
                reports.listenerFor(listOf(broken), onSongStarted = run::songStarted, onFinished = run::ended),
            )
        )

        run.play()
        session.load()

        assertEnded()
    }

    @Test
    @Spec("home.play.shows-loading")
    fun `a performance in the renderer child loads until a song starts, and runs until it finishes`() {
        run.play()
        assertLoading("once Play is clicked")

        fromRenderer { failed(unreadable(index = 0)) }
        assertLoading("after a song that couldn't be read, since the next one may yet start")

        fromRenderer { songStarted(1) }
        assertFalse(run.isLoading.value, "Play should stop saying it is loading once a song starts")
        assertTrue(run.isRunning.value, "The run goes on after it has loaded, so Play can't be pressed")

        fromRenderer {
            finished()
            finishOnceEnded()
        }
        assertEnded()
    }

    @Test
    fun `a recording runs but never loads, having progress of its own`() {
        run.record()

        assertTrue(run.isRunning.value, "A recording should keep Play from being pressed")
        assertFalse(run.isLoading.value, "A recording shouldn't make Play say it is loading")

        run.ended()
        assertEnded()
    }

    private fun assertLoading(moment: String) {
        assertTrue(run.isLoading.value, "Play should say the performance is loading $moment")
        assertTrue(run.isRunning.value, "Play can't be pressed while a performance loads ($moment)")
    }

    private fun assertEnded() {
        assertFalse(run.isLoading.value, "Play should stop saying it is loading once the run has ended")
        assertFalse(run.isRunning.value, "The app should be free to play again once the run has ended")
    }

    /**
     * What the renderer child reports with [report], carried to this side as the protocol carries it (a line of JSON
     * each) and taken in by the run.
     */
    private fun fromRenderer(report: RendererReports.() -> Unit) {
        val lines = mutableListOf<String>()
        RendererReports { lines += Json.encodeToString(it) }.report()
        lines.forEach { run.rendererMessage(Json.decodeFromString<RendererMessage>(it)) }
    }

    private fun unreadable(index: Int) = SessionFailure(
        FailureKind.UnreadableSong,
        "The MIDI file couldn't be read. It will be skipped.",
        IllegalStateException(),
        songIndex = index,
    )

    private fun file(name: String, content: String = ""): File = File(folder, name).apply { writeText(content) }
}
