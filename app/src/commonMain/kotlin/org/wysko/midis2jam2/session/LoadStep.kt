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

@file:Suppress("TooGenericExceptionCaught")

package org.wysko.midis2jam2.session

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.reader.StandardMidiFileReader
import org.wysko.midis2jam2.midi.portCount
import org.wysko.midis2jam2.midi.toPerformanceSequence

/** A song that loaded: its [index] in the request's songs, its [name], and the [sequence] it plays. */
class LoadedSong(
    val index: Int,
    val name: String,
    val sequence: TimeBasedSequence,
)

/** What the load step leaves for the window: the [songs] that loaded, in the request's order, and the open [output]. */
class LoadedRun(
    val songs: List<LoadedSong>,
    val output: OpenOutput,
)

/**
 * The load step: everything a run does before its window opens. It reads and parses every song of [request] on its own
 * (trimming its silence if the settings say to, as every performance does), then opens the request's output for the
 * readable song that uses the most MIDI ports.
 *
 * A song that can't be read is reported and dropped, so the others still play; the songs that do load keep their
 * [index][LoadedSong.index] in the request. In a playlist of more than one, the report says the song is skipped.
 *
 * It blocks (reading a file and loading a soundbank take time), so the caller chooses the thread. Each failure is
 * given to [report]. Returns null if there is nothing to play, so no window should open: no song could be read (for a
 * playlist, that is reported too), or the output couldn't be opened.
 *
 * Before each song and before opening the output, it asks [goOn]: once that says no (the run was ended meanwhile), it
 * goes no further and returns null, without reporting that nothing could be played.
 */
internal fun loadRun(
    request: LaunchRequest,
    report: (SessionFailure) -> Unit,
    goOn: () -> Boolean = { true },
): LoadedRun? {
    val unreadable = mutableListOf<Exception>()
    val songs = request.songs.asSequence().takeWhile { goOn() }.mapIndexedNotNull { index, source ->
        try {
            val file = StandardMidiFileReader().readByteArray(source.readBytes())
            LoadedSong(index, source.name, file.toPerformanceSequence(request.config.settings))
        } catch (e: Exception) {
            unreadable += e
            val message = request.songFailure("The MIDI file \"${source.name}\" couldn't be read.")
            report(SessionFailure(FailureKind.UnreadableSong, message, e, songIndex = index))
            null
        }
    }.toList()
    if (!goOn()) return null
    if (songs.isEmpty()) {
        if (request.isPlaylist) {
            val cause = IllegalStateException("None of the ${request.songs.size} songs could be read.", unreadable.firstOrNull())
            report(SessionFailure(FailureKind.NothingPlayable, "None of the songs could be played.", cause))
        }
        return null
    }

    val output = try {
        request.output.open(portCount = songs.maxOf { it.sequence.smf.portCount })
    } catch (e: Exception) {
        report(SessionFailure(FailureKind.Output, outputMessage(e, request), e))
        return null
    }
    return LoadedRun(songs, output)
}

/**
 * Why the output couldn't be opened, in the app's words: what the output says (a soundbank, say), if it says,
 * otherwise the device.
 */
private fun outputMessage(failure: Exception, request: LaunchRequest): String = when (failure) {
    is OutputOpenException -> failure.message
    else -> "The MIDI device \"${request.config.midiDevice}\" couldn't be opened."
}
