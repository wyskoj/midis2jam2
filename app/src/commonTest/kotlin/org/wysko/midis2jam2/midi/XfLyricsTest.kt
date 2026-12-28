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
import org.wysko.kmidi.midi.StandardMidiFileWriter
import org.wysko.kmidi.midi.TimeBasedSequence.Companion.toTimeBasedSequence
import org.wysko.kmidi.midi.builder.smf
import org.wysko.kmidi.midi.event.MetaEvent
import org.wysko.kmidi.midi.reader.StandardMidiFileReader
import org.wysko.midis2jam2.manager.LyricManager.Companion.lyricEvents
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.world.lyric.partitionByNewLines
import org.wysko.midis2jam2.world.lyric.renderString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/** The lyrics of Yamaha XF files, which are in a chunk of their own after the tracks (#299). */
class XfLyricsTest {

    @Test
    @Spec("lyrics.xf")
    fun `the lyrics are read from the karaoke chunk of a file`() {
        val file = StandardMidiFileReader().readByteArray(
            StandardMidiFileWriter().write(song()) +
                chunk("XFIH", meta(0, TEXT, "XFhd:::::::::::")) +
                chunk(
                    "XFKM",
                    meta(0, CUE_POINT, "\$Lyrc:1:218:L1") + meta(0, LYRIC, "<") + meta(0, LYRIC, "I^") +
                        meta(96, LYRIC, "hear") + meta(96, LYRIC, "/") + meta(0, LYRIC, "drums")
                )
        )

        val sequence = file.toTimeBasedSequence()
        val lyrics = sequence.lyricEvents()

        assertEquals(listOf("I hear", "drums"), linesOf(lyrics))
        assertEquals(
            listOf(0.seconds, 0.5.seconds, 1.seconds),
            lyrics.filter { it.text != "\n" }.map { sequence.getTimeOf(it) },
        )
    }

    /** As in the file from #299: a space in an event of its own, just before the next page, after a long rest. */
    @Test
    fun `a line ends with its last word, not with the blank after it`() {
        val lyrics = karaoke(0 to "<", 96 to "quiet^", 192 to "night", 9000 to "^", 9020 to "<", 9600 to "She's^").xfLyrics()

        val (first, second) = lyrics.partitionByNewLines()
        assertEquals("quiet night", first.renderString())
        assertEquals(96 to 192, first.first().tick to first.last().tick)
        assertEquals(9600, second.first().tick)
    }

    @Test
    fun `line breaks can be anywhere in a lyric`() {
        assertEquals(
            listOf("one", "two three", "four"),
            linesOf(karaoke(0 to "<one/two^", 96 to "three<", 192 to "four/").xfLyrics()),
        )
    }

    @Test
    fun `a space in an event of its own stays between the words around it`() {
        assertEquals(listOf("one two"), linesOf(karaoke(0 to "one", 96 to "^", 192 to "two").xfLyrics()))
    }

    @Test
    fun `hints for a keyboard's display are not shown`() {
        assertEquals(listOf("one two"), linesOf(karaoke(0 to ">one^", 96 to "%two").xfLyrics()))
    }

    @Test
    fun `lyrics repeated in the other tracks are not shown twice`() {
        val file = song(lyric = "again").copy(xfKaraokeTrack = karaoke(0 to "once").xfKaraokeTrack)

        assertEquals(listOf("once"), file.toTimeBasedSequence().lyricEvents().map { it.text })
    }

    @Test
    fun `a karaoke track without words leaves the lyrics of the other tracks`() {
        val file = song(lyric = "words").copy(xfKaraokeTrack = karaoke(0 to "<", 96 to "^").xfKaraokeTrack)

        assertEquals(listOf("words"), file.toTimeBasedSequence().lyricEvents().map { it.text })
    }

    private companion object {
        const val TPQ = 96
        const val TEXT = 0x01
        const val LYRIC = 0x05
        const val CUE_POINT = 0x07

        fun song(lyric: String? = null): StandardMidiFile = smf {
            format = StandardMidiFile.Header.Format.Format0
            division = tpq(TPQ)
            track {
                tempo(120)
                lyric?.let { lyric(it, absoluteTime = 0) }
                note(60, duration = 4.quarter, absoluteTime = 0)
            }
        }

        /** A song with a karaoke track of these lyrics, at these ticks. */
        fun karaoke(vararg lyrics: Pair<Int, String>): StandardMidiFile = song().copy(
            xfKaraokeTrack = StandardMidiFile.Track(lyrics.map { (tick, text) -> MetaEvent.Lyric(tick, text) })
        )

        fun linesOf(lyrics: List<MetaEvent.Lyric>): List<String> =
            lyrics.partitionByNewLines().map { it.renderString() }

        /** A meta-event, [delta] ticks (less than 128) after the one before it. */
        fun meta(delta: Int, type: Int, text: String): ByteArray =
            byteArrayOf(delta.toByte(), 0xFF.toByte(), type.toByte(), text.length.toByte()) + text.encodeToByteArray()

        fun chunk(type: String, data: ByteArray): ByteArray =
            type.encodeToByteArray() + byteArrayOf(0, 0, (data.size shr 8).toByte(), data.size.toByte()) + data
    }
}
