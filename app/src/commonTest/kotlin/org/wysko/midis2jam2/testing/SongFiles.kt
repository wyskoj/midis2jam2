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

import org.wysko.kmidi.midi.StandardMidiFile
import org.wysko.kmidi.midi.StandardMidiFileWriter
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.event.MetaEvent
import org.wysko.midis2jam2.session.SongSource

/*
 * Songs as a session gets them: MIDI file bytes, read by the load step as it reads a file the user opened.
 */

/** [sequence] as the MIDI file [name]: written to bytes ([midiBytes]), which the load step reads back. */
fun songFile(name: String, sequence: TimeBasedSequence): SongSource = SongSource(name) { midiBytes(sequence) }

/** [sequence] written as a MIDI file, for a [SongSource] that does more than read it (waits on a latch, say). */
fun midiBytes(sequence: TimeBasedSequence): ByteArray = StandardMidiFileWriter().write(sequence.smf.inPlayOrder())

/** A song called [name] whose bytes aren't a MIDI file, so it can't be read. */
fun garbageSong(name: String): SongSource = SongSource(name) { "not a MIDI file".toByteArray() }

/**
 * This file with each track's events in the order they are played (by tick, keeping the order of events on the same
 * tick), ending with one end of track.
 *
 * kmidi's `smf { }` builder adds each note's on and off together, so its tracks aren't in tick order. That plays the
 * same (the app reads a file in play order), but a file is written as the gaps between one event and the next, so an
 * event earlier than the one before it can't be written. A song built in code must be put in order before it is
 * written to bytes and read back.
 */
fun StandardMidiFile.inPlayOrder(): StandardMidiFile = copy(
    tracks = tracks.map { track ->
        val (ends, events) = track.events.partition { it is MetaEvent.EndOfTrack }
        val inOrder = events.sortedBy { it.tick }
        val last = inOrder.lastOrNull()?.tick ?: 0
        StandardMidiFile.Track(inOrder + ends.take(1).map { MetaEvent.EndOfTrack(maxOf(it.tick, last)) })
    }
)
