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

import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.manager.OUTRO
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The performance's clock as a recording sees it, frame by frame from the moment it boots.
 *
 * A recording starts its video on the first frame the clock moves, and puts the song's audio, rendered separately, as
 * far into the video as the clock was then from the song's start. So the clock must hold at the start of the intro
 * while the band loads, then move exactly a frame per frame: a frame lost or doubled would show less of the intro, or
 * put the audio out of step with the band for the whole video.
 */
class RecordingClockTest {

    @Test
    @Spec("record.audio.sync", "record.frames.fixed-step")
    fun `a recording's clock shows the whole intro, then moves a frame per frame, so the audio starts with the song`() {
        val song = MidiFixtures.longSong()
        HeadlessPerformance.start(song, isRecording = true, fixedStepFps = FPS).use { performance ->
            performance.awaitFrames(FPS)
            val times = performance.timeOnEachFrame
            val timeline = RecordingTimeline(FPS, song.duration + OUTRO).apply { times.forEach(::onFrame) }

            assertEquals(-INTRO, times.first(), "While the band loads, the clock should be at the start of the intro")
            val moving = times.dropWhile { it == -INTRO }
            assertTrue(moving.size > FPS / 2, "The clock should have started moving, but read $times")
            assertClose(-INTRO + FRAME, moving.first(), "The video's first frame should be one frame into the intro")
            moving.zipWithNext().forEach { (before, after) ->
                assertClose(FRAME, after - before, "The clock should move one frame per frame, from $before")
            }
            assertClose(
                INTRO - FRAME,
                timeline.audioDelay,
                "The song's audio should start as far into the video as the band's intro lasts in it",
            )
        }
    }

    private fun assertClose(expected: Duration, actual: Duration, message: String) = assertTrue(
        (actual - expected).absoluteValue < TOLERANCE,
        "$message: expected $expected, got $actual",
    )

    private companion object {
        const val FPS = 30

        /** One frame of the video. */
        val FRAME: Duration = (1.0 / FPS).seconds

        /** A frame's length in whole nanoseconds is a little off 1/[FPS] s, so allow for that. */
        val TOLERANCE: Duration = 1.microseconds
    }
}
