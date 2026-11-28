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

import org.wysko.midis2jam2.renderer.RendererMessage
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.session.SessionListener
import java.io.File

/**
 * What the app does with a performance's reports, whether its session runs in this process or in the renderer child:
 * a song that starts goes in the [history] (only then: a file that couldn't be played never does), and failures go to
 * the [errorLog].
 */
internal class PerformanceReports(
    private val errorLog: ErrorLogService,
    private val history: PlaybackHistoryStore,
) {
    /**
     * The listener of a session, in this process, playing [files] in turn: it reports as above, calls [onSongStarted]
     * each time a song starts, and [onFinished] once the run has ended, whether or not its window opened.
     */
    fun listenerFor(
        files: List<File>,
        onSongStarted: () -> Unit = {},
        onFinished: () -> Unit,
    ): SessionListener = object : SessionListener {
        override fun songStarted(index: Int) {
            songStarted(files, index)
            onSongStarted()
        }

        override fun failed(failure: SessionFailure) = errorLog.addFailure(failure)

        override fun finished() = onFinished()
    }

    /**
     * Takes in what [message] reports from a renderer child playing [files] in turn: a song start (a single file's too),
     * an error or a warning. Whatever else it means to the app (the run's state, a recording's) is for the caller.
     */
    fun rendererMessage(message: RendererMessage, files: List<File>) {
        when (message.type) {
            RendererMessage.TRACK_START -> message.trackIndex?.let { songStarted(files, it) }
            RendererMessage.ERROR, RendererMessage.WARNING -> errorLog.addError(
                message.message ?: "The renderer reported an error",
                message.stackTrace ?: "No stacktrace"
            )
        }
    }

    /** The song at [index] in [files] has started. */
    private fun songStarted(files: List<File>, index: Int) {
        val file = files.getOrNull(index) ?: return
        history.addPlayback(filePath = file.absolutePath, title = file.name)
    }
}
