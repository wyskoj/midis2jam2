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
import org.wysko.kmidi.midi.TimeBasedSequence.Companion.toTimeBasedSequence
import org.wysko.kmidi.midi.builder.TrackBuilder
import org.wysko.kmidi.midi.builder.smf
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Reading Yamaha XG Display Letter messages, and working out which is showing at a time.
 *
 * Files animate the display by sending a whole new screen for each step, some of them a hundredth of a second apart,
 * and rely on where the text starts and wraps, so a cell out of place or a message held too long spoils the effect.
 */
class XgDisplayLetterTest {

    @Test
    @Spec("xg-display.displayed")
    fun `a message is laid out from its start cell on two rows of sixteen`() {
        assertScreen("You may enter~~~", "", parse(0x00, "You may enter~~~"))
        assertScreen("   #  VOW  #", "", parse(0x03, "#  VOW  #"))
        assertScreen("", "WELCOME", parse(0x10, "WELCOME"))
        assertScreen("", "       WELCOME", parse(0x17, "WELCOME"))
        assertScreen("", "               X", parse(0x1F, "X"))
    }

    @Test
    fun `text runs on from the upper row to the lower and is cut at the end of it`() {
        assertScreen(" WELCOME        ", " to", parse(0x01, "WELCOME         to"))
        assertScreen("0123456789ABCDEF", "0123456789ABCDEF", parse(0x00, "0123456789ABCDEF".repeat(3)))
        assertScreen("", "              AB", parse(0x1E, "ABCD"))
    }

    @Test
    fun `codes that are not printable are blank cells and every other character is kept`() {
        assertScreen("Chill Out!", "", parse(0x00, "Chill Out!\u0000\u000F"))
        assertScreen("A B C", "", parse(0x00, "A\u007FB\u001FC"))
        assertScreen("/\\<^\"~", "", parse(0x00, "/\\<^\"~"))
    }

    @Test
    fun `any device number is accepted, with or without the start and end bytes`() {
        val body = bytes(0x43, 0x1F, 0x4C, 0x06, 0x00, 0x00) + "HI".encodeToByteArray()
        listOf(body, bytes(0xF0) + body, body + bytes(0xF7), bytes(0xF0) + body + bytes(0xF7)).forEach {
            assertScreen("HI", "", XgDisplayScreen.parse(it))
        }
    }

    @Test
    fun `other messages are ignored`() {
        val text = "HI".encodeToByteArray()
        mapOf(
            "a start cell off the screen" to bytes(0x43, 0x10, 0x4C, 0x06, 0x00, 0x20) + text,
            "a display bitmap" to bytes(0x43, 0x10, 0x4C, 0x07, 0x00, 0x00) + text,
            "another manufacturer" to bytes(0x41, 0x10, 0x4C, 0x06, 0x00, 0x00) + text,
            "a Yamaha message that isn't a parameter change" to bytes(0x43, 0x00, 0x4C, 0x06, 0x00, 0x00) + text,
            "a Yamaha model that isn't XG" to bytes(0x43, 0x10, 0x4B, 0x06, 0x00, 0x00) + text,
            "no text" to bytes(0x43, 0x10, 0x4C, 0x06, 0x00, 0x00, 0xF7),
            "no start cell" to bytes(0x43, 0x10, 0x4C, 0x06, 0x00, 0xF7),
            "only a manufacturer" to bytes(0x43),
            "only start and end bytes" to bytes(0xF0, 0xF7),
            "nothing" to bytes(),
        ).forEach { (what, data) ->
            assertNull(XgDisplayScreen.parse(data), "A message with $what should not be shown")
        }
    }

    @Test
    @Spec("xg-display.replaces-screen")
    fun `a message replaces the whole screen and a blank one clears it`() {
        val timeline = timeline {
            letters("UPPER", at = 1.seconds)
            letters("LOWER", at = 1.seconds + 10.milliseconds, cell = 0x10)
            letters(" ", at = 2.seconds)
        }

        assertNull(timeline.screenAt((-1).seconds), "Nothing should show during the intro")
        assertNull(timeline.screenAt(1.seconds - 1.milliseconds), "Nothing should show before the first message")
        assertScreen("UPPER", "", timeline.screenAt(1.seconds))
        assertScreen("UPPER", "", timeline.screenAt(1.seconds + 9.milliseconds))
        assertScreen("", "LOWER", timeline.screenAt(1.seconds + 10.milliseconds))
        assertScreen("", "LOWER", timeline.screenAt(2.seconds - 1.milliseconds))
        assertNull(timeline.screenAt(2.seconds), "A blank message should clear the screen")
    }

    @Test
    @Spec("xg-display.expires")
    fun `a message is taken down after its time unless it is sent again`() {
        val timeline = timeline {
            letters("ONCE", at = 1.seconds)
            letters("AGAIN", at = 10.seconds)
            letters("AGAIN", at = 12.seconds)
        }

        assertScreen("ONCE", "", timeline.screenAt(1.seconds + XG_DISPLAY_DURATION - 1.milliseconds))
        assertNull(timeline.screenAt(1.seconds + XG_DISPLAY_DURATION))
        assertScreen("AGAIN", "", timeline.screenAt(12.seconds + XG_DISPLAY_DURATION - 1.milliseconds))
        assertNull(timeline.screenAt(12.seconds + XG_DISPLAY_DURATION))
    }

    @Test
    fun `of messages at the same time the last to be played shows`() {
        val file = smf {
            format = StandardMidiFile.Header.Format.Format1
            division = tpq(TPQ)
            track {
                letters("FIRST", at = 1.seconds)
                letters("SECOND", at = 1.seconds)
            }
            track { letters("OTHER TRACK", at = 1.seconds) }
        }

        assertScreen("OTHER TRACK", "", XgDisplayTimeline.from(file.toTimeBasedSequence()).screenAt(1.seconds))
    }

    @Test
    fun `messages follow the song when its silence is trimmed`() {
        val file = smf {
            format = StandardMidiFile.Header.Format.Format0
            division = tpq(TPQ)
            track {
                letters("EARLY", at = 1.seconds)
                letters("INTRO", at = 2.seconds)
                note(60, duration = 1.quarter, absoluteTime = 4.seconds.ticks)
                letters("DURING", at = 5.seconds)
                note(60, duration = 1.quarter, absoluteTime = 8.seconds.ticks)
            }
        }

        val timeline = XgDisplayTimeline.from(file.trimSilence().toTimeBasedSequence())

        assertScreen("INTRO", "", timeline.screenAt(Duration.ZERO))
        assertScreen("DURING", "", timeline.screenAt(1.seconds))
    }

    @Test
    fun `a file without messages has an empty timeline`() {
        val timeline = timeline { note(60, duration = TPQ) }

        assertTrue(timeline.isEmpty)
        assertNull(timeline.screenAt(1.seconds))
    }

    private companion object {
        /** At the default 120 BPM, one tick is a millisecond. */
        const val TPQ = 500

        val Duration.ticks: Int get() = inWholeMilliseconds.toInt()

        fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        fun message(cell: Int, text: String): ByteArray =
            bytes(0x43, 0x10, 0x4C, 0x06, 0x00, cell) + text.encodeToByteArray() + bytes(0xF7)

        fun parse(cell: Int, text: String): XgDisplayScreen? = XgDisplayScreen.parse(message(cell, text))

        fun TrackBuilder.letters(text: String, at: Duration, cell: Int = 0) =
            sysex(message(cell, text), absoluteTime = at.ticks)

        fun timeline(events: TrackBuilder.() -> Unit): XgDisplayTimeline = XgDisplayTimeline.from(
            smf {
                format = StandardMidiFile.Header.Format.Format0
                division = tpq(TPQ)
                track { events() }
            }.toTimeBasedSequence()
        )

        /** Checks both rows of [actual], which are always full width; the expected ones may leave out the padding. */
        fun assertScreen(upperRow: String, lowerRow: String, actual: XgDisplayScreen?) {
            assertNotNull(actual, "Nothing is shown, but \"$upperRow\" / \"$lowerRow\" should be")
            assertEquals(XgDisplayScreen(upperRow.padEnd(16), lowerRow.padEnd(16)), actual)
        }
    }
}
