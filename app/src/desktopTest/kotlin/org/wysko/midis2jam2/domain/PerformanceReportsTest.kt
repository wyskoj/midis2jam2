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
import java.io.IOException
import java.nio.file.Files
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * How the app takes in what a performance reports ([PerformanceReports]), wherever its session runs: in this process
 * (Windows and Linux), or in the renderer child (macOS, recordings, and the developer switch).
 *
 * A song goes in History when it starts, and only then: a file that couldn't be played doesn't clutter it, and a
 * single file played on macOS reaches it at last (only queued songs used to). Failures reach the error log, and the
 * app is free to play again once the run has finished, even if no window ever opened.
 */
class PerformanceReportsTest {
    private val errorLog = ErrorLogService()
    private val history = PlaybackHistoryStore(PreferenceBackedPlaybackHistoryPersistor(PropertiesSettings(Properties())))
    private val reports = PerformanceReports(errorLog, history)
    private val folder = Files.createTempDirectory("performance-reports").toFile()

    @AfterTest
    fun deleteFiles() {
        folder.deleteRecursively()
    }

    @Test
    @Spec("history.records-played-songs")
    fun `a song that starts in this process goes in History`() {
        val files = listOf(file("one.mid"), file("two.mid"), file("three.mid"))
        val listener = reports.listenerFor(files) {}

        listener.songStarted(1)

        assertEquals(listOf(files[1].absolutePath), history.historyEntries.value.map { it.filePath })
        assertEquals("two.mid", history.historyEntries.value.single().title)
    }

    @Test
    fun `a file that can't be played is logged, not put in History, and the run finishes without a window`() {
        val broken = file("broken.mid", "not a MIDI file")
        var finishes = 0
        val session = PerformanceSession(
            playRequest(listOf(broken), PerformanceConfig(), reports.listenerFor(listOf(broken)) { finishes++ })
        )

        val loaded = session.load()

        assertEquals(false, loaded, "Nothing could be played, so no window should open")
        assertEquals(
            listOf("The MIDI file \"broken.mid\" couldn't be read."),
            errorLog.errors.value.map { it.message },
            "The error log should say the file couldn't be read, not blame the MIDI device",
        )
        assertTrue(history.historyEntries.value.isEmpty(), "A file that never played shouldn't be in History")
        assertEquals(1, finishes, "The app should be free to play again, though no window opened")
    }

    @Test
    @Spec("history.records-played-songs")
    fun `a single file's start reported by the renderer child goes in History`() {
        val song = file("song.mid")

        fromRenderer(listOf(song)) { songStarted(0) }

        assertEquals(listOf(song.absolutePath), history.historyEntries.value.map { it.filePath })
    }

    @Test
    fun `a queue's song starts reported by the renderer child go in History, and its errors in the error log`() {
        val files = listOf(file("a.mid"), file("broken.mid"), file("c.mid"))

        fromRenderer(files) {
            failed(
                SessionFailure(
                    FailureKind.UnreadableSong,
                    "The MIDI file \"broken.mid\" couldn't be read. It will be skipped.",
                    IllegalStateException(),
                    songIndex = 1,
                )
            )
            songStarted(0)
            failed(SessionFailure(FailureKind.NonFatal, "The background image couldn't be used.", IOException()))
            songStarted(2)
        }

        assertEquals(
            listOf(files[2].absolutePath, files[0].absolutePath),
            history.historyEntries.value.map { it.filePath },
            "Only the songs that played should be in History, the latest first",
        )
        assertEquals(
            listOf(
                "The MIDI file \"broken.mid\" couldn't be read. It will be skipped.",
                "The background image couldn't be used.",
            ),
            errorLog.errors.value.map { it.message },
            "Errors and warnings alike should reach the error log",
        )
    }

    /**
     * What the renderer child playing [files] reports with [report], carried to this side as the protocol carries it
     * (a line of JSON each) and taken in here.
     */
    private fun fromRenderer(files: List<File>, report: RendererReports.() -> Unit) {
        val lines = mutableListOf<String>()
        RendererReports { lines += Json.encodeToString(it) }.report()
        lines.forEach { reports.rendererMessage(Json.decodeFromString<RendererMessage>(it), files) }
    }

    private fun file(name: String, content: String = ""): File = File(folder, name).apply { writeText(content) }
}
