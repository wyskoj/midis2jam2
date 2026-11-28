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
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.session.SongSource
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.testing.RecordingOutput
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the renderer child tells its parent: the session's reports turned into protocol messages
 * ([RendererReports]).
 *
 * The child is the only way macOS plays anything, and there is no Mac to check it on by hand, so what the parent relies
 * on is pinned here as plain code: every song start is reported, a single file's too (the parent puts it in History
 * from that, which macOS single files never reached before); a failure arrives with the app's message; and finish
 * comes last, after anything a recording has to say about its video, since the parent takes it to mean the run is
 * over.
 */
class RendererReportsTest {
    private val messages = mutableListOf<RendererMessage>()
    private val reports = RendererReports { messages += it }

    @Test
    fun `a single file's song start is reported, with its index`() {
        reports.songStarted(0)

        assertEquals(
            listOf(RendererMessage.queueTrackStart(0)),
            messages,
            "A single file should report its start as a queue's songs do, so the parent can add it to History",
        )
    }

    @Test
    fun `a queue's song starts keep their indexes in the files the child was given`() {
        reports.songStarted(0)
        reports.songStarted(2)

        assertEquals(listOf(0, 2), messages.map { it.trackIndex })
    }

    @Test
    fun `a failure is reported as an error, in the session's words, then finish`() {
        val session = PerformanceSession(
            LaunchRequest(
                songs = listOf(SongSource("broken.mid") { "not a MIDI file".encodeToByteArray() }),
                config = PerformanceConfig(),
                mode = PerformanceMode.Play,
                output = RecordingOutput(),
                listener = reports,
            )
        )

        val loaded = session.load()
        reports.finishOnceEnded()

        assertEquals(false, loaded, "Nothing could be played")
        assertEquals(
            listOf(RendererMessage.ERROR to "The MIDI file \"broken.mid\" couldn't be read.", RendererMessage.FINISH to null),
            messages.map { it.type to it.message },
        )
        assertTrue(
            messages.first().stackTrace.orEmpty().isNotBlank(),
            "The error should carry what went wrong, for the error log",
        )
    }

    @Test
    fun `an error carries its cause's stack trace`() {
        val cause = IllegalStateException("the engine broke")

        reports.failed(SessionFailure(FailureKind.Engine, "The 3D engine stopped unexpectedly.", cause))

        val error = messages.single()
        assertEquals(RendererMessage.ERROR, error.type)
        assertEquals("The 3D engine stopped unexpectedly.", error.message)
        assertTrue("the engine broke" in error.stackTrace.orEmpty(), "Got the stack trace ${error.stackTrace}")
    }

    @Test
    fun `a failure that doesn't stop the run is only a warning, so a recording isn't taken to have failed`() {
        reports.failed(SessionFailure(FailureKind.NonFatal, "The background image couldn't be used.", IOException()))

        assertEquals(
            listOf(RendererMessage.WARNING to "The background image couldn't be used."),
            messages.map { it.type to it.message },
        )
    }

    @Test
    fun `finish is sent last, after what has to follow the end, and nothing after it`() {
        reports.songStarted(0)
        reports.finished()

        reports.finishOnceEnded {
            // A recording's outcome is only known once the engine has stopped, after the session has finished.
            reports.send(RendererMessage.recordCancelled())
        }
        reports.send(RendererMessage.recordProgress(1, 2))
        reports.failed(SessionFailure(FailureKind.NonFatal, "Too late", IllegalStateException()))

        assertEquals(
            listOf(RendererMessage.TRACK_START, RendererMessage.RECORD_CANCELLED, RendererMessage.FINISH),
            messages.map { it.type },
            "The parent takes finish as the end of the run, so it must come last",
        )
    }

    @Test
    fun `finish is not sent before the session has finished`() {
        val sender = Thread { reports.finishOnceEnded() }.apply { start() }
        reports.songStarted(0)

        assertEquals(listOf(RendererMessage.TRACK_START), messages.map { it.type })

        reports.finished()
        sender.join(10_000)

        assertEquals(listOf(RendererMessage.TRACK_START, RendererMessage.FINISH), messages.map { it.type })
    }
}
