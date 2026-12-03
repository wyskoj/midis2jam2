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

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.midi.system.MidiPorts

/**
 * The synthesizer a recording's audio is rendered with, faster than real time: reading it as an [AudioSource] renders
 * the song, audio time zero being the start of the song.
 *
 * Messages sent to its [ports] before the song is [queued][queue] (the device preparation) take effect at time zero,
 * ahead of the song's own time-zero events. It never runs out while open; [close] ends it, once.
 */
interface RecordingSynthesizer : AudioSource {
    /** The device for each of the song's MIDI ports. */
    val ports: MidiPorts

    /** Whether it is still open. */
    val isOpen: Boolean

    /** Schedules every event in [sequence] at its time in the song, after anything already sent. */
    fun queue(sequence: TimeBasedSequence)
}
