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

package org.wysko.midis2jam2.session

import org.wysko.midis2jam2.starter.configuration.PerformanceConfig

/**
 * What a [PerformanceSession] starts from: the [songs] to play in turn, the [config] they are played with, the [mode],
 * the [output] their MIDI goes to, and the [listener] the session reports to.
 */
class LaunchRequest(
    val songs: List<SongSource>,
    val config: PerformanceConfig,
    val mode: PerformanceMode,
    val output: PerformanceOutput,
    val listener: SessionListener,
) {
    /**
     * Whether this is a playlist of more than one song: then a song that can't be played is skipped (and its report
     * says so, [songFailure]), and the run never loops, even if only one of its songs could be read.
     */
    val isPlaylist: Boolean
        get() = songs.size > 1

    /** The report of a song that can't be played, [message], saying it is skipped in a [playlist][isPlaylist]. */
    internal fun songFailure(message: String): String = if (isPlaylist) "$message It will be skipped." else message
}

/**
 * A song to play: its [name] (a file name, as reports and the HUD show it) and how to read its bytes. [readBytes] is
 * called once, by the load step, on whatever thread runs it; it may block, and throws if the song can't be read.
 */
class SongSource(
    val name: String,
    val readBytes: () -> ByteArray,
)

/**
 * How a session runs its songs.
 *
 * @property isInteractive Whether the songs' managers listen to the keys (play/pause, seek, ...).
 * @property mayLoop Whether a run of one song may loop, if the configuration asks for it.
 * @property isStaging Whether the song is never played: its band stands on stage, all of it shown at once, at the
 * start of its intro, for the user to look around.
 */
enum class PerformanceMode(
    val isInteractive: Boolean,
    val mayLoop: Boolean,
    val isStaging: Boolean = false,
) {
    /** Played for the user to watch and control. */
    Play(isInteractive = true, mayLoop = true),

    /** Recorded to a video: it never loops, and the keys are left alone, so the video stays in step with its audio. */
    Record(isInteractive = false, mayLoop = false),

    /**
     * Shown for the user to arrange the stage: every instrument of the song is on stage at once, and nothing plays.
     * The playback keys are left alone, since there is nothing to play; the camera moves as it always does.
     */
    Arrange(isInteractive = false, mayLoop = false, isStaging = true),
}

/**
 * Hears what a [PerformanceSession] reports. [bandProgress] and [songStarted] are told on the render thread; [failed]
 * and [finished] on whichever thread the failure or the end happened on.
 */
interface SessionListener {
    /**
     * How much of the band of the song at [index] in the request's songs has been built, from 0 to 1, told as it is
     * built (before [songStarted]). Only rises, and ends at 1 for a band that was built.
     */
    fun bandProgress(index: Int, progress: Float) = Unit

    /** The song at [index] in the request's songs (counting those that couldn't be played) has started. */
    fun songStarted(index: Int) = Unit

    /** Something failed: a song or the output couldn't be loaded, a band couldn't be built, and so on. */
    fun failed(failure: SessionFailure) = Unit

    /** The run has ended. Told exactly once, and always last. */
    fun finished() = Unit
}

/**
 * A failure a session reports: what [kind] it is, a [message] for the user, and its [cause]. For a failure of one song
 * ([FailureKind.UnreadableSong], [FailureKind.Band]), [songIndex] is where the song is in the request's songs, counting
 * those that couldn't be played; otherwise it is null.
 */
data class SessionFailure(
    val kind: FailureKind,
    val message: String,
    val cause: Throwable,
    val songIndex: Int? = null,
)

/** The kinds of failure a session reports, each with its own message. */
enum class FailureKind {
    /** A song's bytes couldn't be read or parsed as MIDI. */
    UnreadableSong,

    /** The output (a MIDI device or a soundbank) couldn't be opened. */
    Output,

    /** A song's band couldn't be built. */
    Band,

    /** None of the songs could be played. */
    NothingPlayable,

    /** The 3D engine stopped unexpectedly. */
    Engine,

    /** Something that doesn't stop the performance, such as a background image that can't be used. */
    NonFatal,
}
