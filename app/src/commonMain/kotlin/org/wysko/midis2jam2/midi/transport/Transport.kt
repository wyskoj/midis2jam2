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

package org.wysko.midis2jam2.midi.transport

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.manager.OUTRO
import kotlin.time.Duration

/**
 * Plays a song's MIDI, and owns where in the song it is: the only clock of a performance.
 *
 * The [position] runs on one timeline: the [INTRO] from `-INTRO` to 0, the song from 0 to its [duration], then the
 * [OUTRO], ending at `duration + OUTRO`. Each event of the song is sent when the position reaches its time.
 *
 * How the position moves with real time is up to the driver: [LiveTransport] moves it with a clock, on its own thread;
 * [FrameSteppedTransport] moves it by each frame's time.
 */
interface Transport : AutoCloseable {
    /** Where the transport is on its timeline, from `-INTRO` to `duration + OUTRO`. */
    val position: Duration

    /**
     * How far the band lags behind the [position], so it can be lined up with audio that reaches the listener late
     * (an audio-latency setting could set it). 0 by default.
     */
    var visualOffset: Duration

    /** Where the band is on the timeline: the [position], [visualOffset] behind. */
    val bandPosition: Duration
        get() = position - visualOffset

    /** The song's length: the time of its last event of any kind. */
    val duration: Duration

    /** Whether the position moves with time, rather than being paused. */
    val isPlaying: Boolean

    /** Whether the transport is bringing the synth up to a new position after a seek, holding the position there. */
    val isSettling: Boolean

    /** Whether the position has reached the end of the outro, `duration + OUTRO`. */
    val isFinished: Boolean

    /** Lets the position move with time. */
    fun play()

    /** Stops the position moving. */
    fun pause()

    /** [Pauses][pause] if playing, otherwise [plays][play]. */
    fun togglePlayPause(): Unit = if (isPlaying) pause() else play()

    /**
     * Moves to [position] on the timeline: the position reads as it at once, and holds there, [settling][isSettling],
     * until the synth has been brought to the state it would have had playing from the start to there. Only the last
     * of several seeks before that starts counts. Seeking while paused stays paused. A seek past the end of the outro
     * lands at the end of the song, so the outro plays out ([seekTarget]).
     */
    fun seek(position: Duration)

    /** Plays [sequence] instead of the current song, from the start of its intro, on the same devices. */
    fun swapSong(sequence: TimeBasedSequence)

    /** Stops playing and closes the devices. */
    override fun close()
}

/**
 * Where a seek to [target] lands, on the timeline of a song lasting [duration]: there, if it is on the timeline; at the
 * start of the intro if before it; and at the end of the song if past the end of the outro, so the outro plays out.
 */
internal fun seekTarget(target: Duration, duration: Duration): Duration =
    if (target > duration + OUTRO) duration else target.coerceAtLeast(-INTRO)
