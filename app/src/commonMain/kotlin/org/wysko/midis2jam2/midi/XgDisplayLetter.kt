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

package org.wysko.midis2jam2.midi

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.event.SysexEvent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long a message stays up unless another replaces it. The hardware's exact time isn't known. */
internal val XG_DISPLAY_DURATION: Duration = 3.seconds

/** How many characters fit on a row of an XG display. */
internal const val XG_DISPLAY_COLUMNS: Int = 16

private const val XG_DISPLAY_CELLS = 2 * XG_DISPLAY_COLUMNS

private const val SYSEX_START = 0xF0
private const val SYSEX_END = 0xF7

/** The bytes of a Display Letter message before its text: `43 1n 4C 06 00 pp`. */
private const val HEADER_SIZE = 6

/**
 * What an XG synthesizer's display shows after a Display Letter message: two rows of [XG_DISPLAY_COLUMNS] characters,
 * padded with spaces.
 */
internal data class XgDisplayScreen(val upperRow: String, val lowerRow: String) {

    /** Whether there is nothing on the screen, which is how a file clears it. */
    val isBlank: Boolean get() = upperRow.isBlank() && lowerRow.isBlank()

    companion object {
        /**
         * Reads the screen a Yamaha XG Display Letter message shows, or returns `null` if [raw] isn't one.
         *
         * The message is `43 1n 4C 06 00 pp text`, where `n` is any device number and `pp` is the cell the text starts
         * in: 00 to 0F on the upper row, 10 to 1F on the lower. The text runs on from the upper row to the lower, and
         * what doesn't fit is cut. Every cell the text doesn't fill is blank, as is any code that isn't printable
         * ASCII (files send stray 00 and 0F bytes after the text).
         */
        fun parse(raw: ByteArray): XgDisplayScreen? {
            // The data may or may not carry the leading F0 and trailing F7, depending on where it came from.
            val data = raw.map { it.toInt() and 0xFF }
                .let { if (it.firstOrNull() == SYSEX_START) it.drop(1) else it }
                .let { if (it.lastOrNull() == SYSEX_END) it.dropLast(1) else it }

            if (data.size <= HEADER_SIZE) return null
            val isDisplayLetter = data[0] == 0x43 && (data[1] and 0xF0) == 0x10 && data[2] == 0x4C &&
                data[3] == 0x06 && data[4] == 0x00
            val start = data[5]
            if (!isDisplayLetter || start >= XG_DISPLAY_CELLS) return null

            val text = data.drop(HEADER_SIZE).map { if (it in 0x20..0x7E) it.toChar() else ' ' }.joinToString("")
            val cells = (" ".repeat(start) + text).take(XG_DISPLAY_CELLS).padEnd(XG_DISPLAY_CELLS)
            return XgDisplayScreen(cells.take(XG_DISPLAY_COLUMNS), cells.drop(XG_DISPLAY_COLUMNS))
        }
    }
}

/**
 * What the Display Letter messages of a song show, and when. A message replaces the whole screen, and stays up for
 * [XG_DISPLAY_DURATION] unless another comes first.
 */
internal class XgDisplayTimeline private constructor(private val messages: List<Message>) {

    private class Message(val time: Duration, val screen: XgDisplayScreen)

    /** Whether the song has no Display Letter messages. */
    val isEmpty: Boolean get() = messages.isEmpty()

    /** The screen showing at [time], or `null` if there is nothing to show. */
    fun screenAt(time: Duration): XgDisplayScreen? {
        // Find the first message after [time]; the one before it is the last to have been sent.
        var low = 0
        var high = messages.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (messages[middle].time <= time) low = middle + 1 else high = middle
        }
        return messages.getOrNull(low - 1)
            ?.takeIf { time - it.time < XG_DISPLAY_DURATION }
            ?.screen
            ?.takeUnless { it.isBlank }
    }

    companion object {
        /** Reads the Display Letter messages of [sequence], on all of its tracks and ports. */
        fun from(sequence: TimeBasedSequence): XgDisplayTimeline = XgDisplayTimeline(
            sequence.smf.eventsInPlayOrder().filterIsInstance<SysexEvent>().mapNotNull { event ->
                XgDisplayScreen.parse(event.data)?.let { Message(sequence.getTimeOf(event), it) }
            }
        )
    }
}
