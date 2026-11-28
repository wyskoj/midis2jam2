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

package org.wysko.midis2jam2.testing

import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.session.SessionListener
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The test kit's [SessionListener]: keeps everything a session reports, from whichever thread it is told, for a test to
 * assert on. Each report is kept first, then its hook ([onSongStarted], [onFailure], [onFinished]) is told, so a test
 * can act between a report and what the session does next.
 *
 * [events] puts the reports in one list, in order, as text: `started <index>`, `failed <kind>[ #<song index>]:
 * <message>` and `finished`.
 *
 * It is open, for a harness that must take a report in before the test can see it (a song started, say): it overrides
 * the report, does its part, then calls this one.
 */
open class SessionReports : SessionListener {
    private val reported = CopyOnWriteArrayList<String>()
    private val failed = CopyOnWriteArrayList<SessionFailure>()
    private val started = CopyOnWriteArrayList<Int>()
    private val progress = CopyOnWriteArrayList<Pair<Int, Float>>()
    private val finishedCount = AtomicInteger()
    private val finishedLatch = CountDownLatch(1)

    /** Every report but the band's progress, in order, as text. */
    val events: List<String> get() = reported.toList()

    /** Every failure reported, in order. */
    val failures: List<SessionFailure> get() = failed.toList()

    /** The index (in the request's songs) of each song reported started, in order. */
    val startedSongs: List<Int> get() = started.toList()

    /** Each band progress report, in order: the song's index and how far its band has been built. */
    val bandProgress: List<Pair<Int, Float>> get() = progress.toList()

    /** How many band progress reports came before the last song was reported started; -1 before any song has. */
    @Volatile
    var progressBeforeStart: Int = -1
        private set

    /** How many times the session reported finished: once it has ended, exactly once. */
    val finishedReports: Int get() = finishedCount.get()

    /** The thread the session last reported finished on, or null before it has. */
    @Volatile
    var finishedOn: Thread? = null
        private set

    /** Whether the session has reported finished. */
    val hasFinished: Boolean get() = finishedLatch.count == 0L

    /** Told of each song started, with its index, once it is kept. */
    @Volatile
    var onSongStarted: ((index: Int) -> Unit)? = null

    /** Told of each failure, once it is kept. */
    @Volatile
    var onFailure: ((SessionFailure) -> Unit)? = null

    /** Told once the run has finished, before [awaitFinished] returns. */
    @Volatile
    var onFinished: (() -> Unit)? = null

    /** Waits up to [timeout] [unit]s for the session to report finished; true if it has. */
    fun awaitFinished(timeout: Long, unit: TimeUnit): Boolean = finishedLatch.await(timeout, unit)

    override fun bandProgress(index: Int, progress: Float) {
        this.progress += index to progress
    }

    override fun songStarted(index: Int) {
        progressBeforeStart = progress.size
        started += index
        reported += "started $index"
        onSongStarted?.invoke(index)
    }

    override fun failed(failure: SessionFailure) {
        failed += failure
        reported += "failed ${failure.kind}${failure.songIndex?.let { " #$it" }.orEmpty()}: ${failure.message}"
        onFailure?.invoke(failure)
    }

    override fun finished() {
        finishedOn = Thread.currentThread()
        finishedCount.incrementAndGet()
        reported += "finished"
        try {
            onFinished?.invoke()
        } finally {
            finishedLatch.countDown()
        }
    }
}
