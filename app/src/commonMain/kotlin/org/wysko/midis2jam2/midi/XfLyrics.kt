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

import org.wysko.kmidi.midi.StandardMidiFile
import org.wysko.kmidi.midi.event.MetaEvent

/** What the lyrics of an XF file start a new line with: `/` for a line, `<` for a page. */
private val XF_LINE_BREAKS = setOf('/', '<', '\r', '\n')

/** Layout hints for the small display of a keyboard (a line break and a tab), which aren't part of the words. */
private val XF_LAYOUT_HINTS = setOf('%', '>')

/** The lyric that separates two lines. */
private const val LINE_BREAK = "\n"

/**
 * The lyrics in the karaoke track of a Yamaha XF file, in the order they are sung, written as other files write them:
 * spaces are spaces, and a line break is a lyric of its own.
 *
 * XF files write a space as `^`, and often put it, or a line break, in an event of its own. Blanks at either end of a
 * line are left out: files put one just before the next line, however long the rest between them, which would make the
 * line seem to be sung until then.
 *
 * These are new events, so a sequence only knows their times once they are
 * [registered][org.wysko.kmidi.midi.TimeBasedSequence.registerEvents].
 */
internal fun StandardMidiFile.xfLyrics(): List<MetaEvent.Lyric> {
    val lines = mutableListOf(mutableListOf<MetaEvent.Lyric>())
    xfKaraokeTrack?.events.orEmpty().filterIsInstance<MetaEvent.Lyric>().sortedBy { it.tick }.forEach { event ->
        val words = StringBuilder()
        fun endWords() {
            if (words.isNotEmpty()) lines.last() += MetaEvent.Lyric(event.tick, words.toString())
            words.clear()
        }
        event.text.forEach { char ->
            when (char) {
                in XF_LINE_BREAKS -> {
                    endWords()
                    lines += mutableListOf<MetaEvent.Lyric>()
                }

                in XF_LAYOUT_HINTS -> Unit
                '^' -> words.append(' ')
                else -> words.append(char)
            }
        }
        endWords()
    }

    return lines
        .map { line -> line.dropWhile { it.text.isBlank() }.dropLastWhile { it.text.isBlank() } }
        .filter { it.isNotEmpty() }
        .flatMapIndexed { index, line ->
            if (index == 0) line else listOf(MetaEvent.Lyric(line.first().tick, LINE_BREAK)) + line
        }
}
