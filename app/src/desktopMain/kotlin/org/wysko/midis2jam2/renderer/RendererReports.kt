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

package org.wysko.midis2jam2.renderer

import org.wysko.midis2jam2.session.FailureKind
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.session.SessionListener
import java.util.concurrent.CountDownLatch

/**
 * The renderer child's [SessionListener]: turns what its [PerformanceSession] reports into the messages the parent
 * process reads, written with [write].
 *
 * - A song started becomes the track-start message ([RendererMessage.queueTrackStart]) with its index in the request,
 *   for a single file as for a queue, so the parent can add it to History.
 * - A failure becomes an error message, with its message and its cause's stack trace; one that doesn't stop the run
 *   ([FailureKind.NonFatal], such as a background image that can't be used) a warning, so the parent doesn't take a
 *   recording to have failed.
 * - The run finishing becomes the finish message, sent last: not when the session reports it, but by
 *   [finishOnceEnded], once whatever has to follow the end (a recording's outcome) has been sent. Nothing is sent after
 *   it.
 *
 * Messages may come from several threads (the render thread, the load, a recording's encoder), so they are written one
 * at a time.
 */
internal class RendererReports(private val write: (RendererMessage) -> Unit) : SessionListener {
    private val lock = Any()
    private val ended = CountDownLatch(1)
    private var isFinishSent = false

    /** Whether a song has started, so the run got as far as its window. */
    @Volatile
    var hasSongStarted: Boolean = false
        private set

    override fun songStarted(index: Int) {
        hasSongStarted = true
        send(RendererMessage.queueTrackStart(index))
    }

    override fun failed(failure: SessionFailure) {
        val stackTrace = failure.cause.stackTraceToString()
        send(
            when (failure.kind) {
                FailureKind.NonFatal -> RendererMessage.warning(failure.message, stackTrace)
                else -> RendererMessage.error(failure.message, stackTrace)
            }
        )
    }

    override fun finished() = ended.countDown()

    /** Sends [message] to the parent, unless finish has been sent: nothing follows it. */
    fun send(message: RendererMessage) = synchronized(lock) {
        if (!isFinishSent) write(message)
    }

    /**
     * Waits until the run has finished, then for [outcome] (whatever else must reach the parent first), then sends
     * finish, the last message.
     */
    fun finishOnceEnded(outcome: () -> Unit = {}) {
        ended.await()
        outcome()
        synchronized(lock) {
            if (isFinishSent) return
            write(RendererMessage.finish())
            isFinishSent = true
        }
    }
}
