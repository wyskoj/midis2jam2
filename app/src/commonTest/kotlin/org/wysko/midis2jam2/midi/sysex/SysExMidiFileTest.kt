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

package org.wysko.midis2jam2.midi.sysex

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.TimeBasedSequence.Companion.toTimeBasedSequence
import org.wysko.kmidi.midi.reader.StandardMidiFileReader
import org.wysko.midis2jam2.testing.Cue
import org.wysko.midis2jam2.testing.SysExSongs
import org.wysko.midis2jam2.testing.SysExSongs.TICKS_PER_QUARTER
import org.wysko.midis2jam2.testing.midiBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

/** Songs carrying control messages, written to MIDI file bytes and read back as the app reads them. */
class SysExMidiFileTest {

    private fun readBack(sequence: TimeBasedSequence): List<SysExEvent<*>> =
        StandardMidiFileReader().readByteArray(midiBytes(sequence)).toTimeBasedSequence().sysExEvents()

    private fun List<SysExEvent<*>>.asCues() = map {
        assertEquals(0, it.tick % TICKS_PER_QUARTER, "${it.message} should be on a beat")
        Cue(it.tick / TICKS_PER_QUARTER, it.message)
    }

    private fun assertReadsBack(cues: List<Cue>) = assertEquals(cues, readBack(SysExSongs.song(cues)).asCues())

    @Test
    fun `reads stage display`() = assertReadsBack(SysExSongs.stageDisplay)

    @Test
    fun `reads background colour`() = assertReadsBack(SysExSongs.backgroundColor)

    @Test
    fun `reads every camera mode`() = assertReadsBack(SysExSongs.cameraModes)

    @Test
    fun `reads every camera preset`() = assertReadsBack(SysExSongs.cameraPresets)

    @Test
    fun `reads camera subject`() = assertReadsBack(SysExSongs.cameraSubject)

    @Test
    fun `reads camera move on every axis`() = assertReadsBack(SysExSongs.cameraMove)

    @Test
    fun `reads camera pan speed`() = assertReadsBack(SysExSongs.cameraPanSpeed)

    @Test
    fun `reads camera zoom on both lenses`() = assertReadsBack(SysExSongs.cameraZoom)

    @Test
    fun `reads instrument display for every instance and one`() = assertReadsBack(SysExSongs.instrumentDisplay)

    @Test
    fun `reads instrument visualisation`() = assertReadsBack(SysExSongs.instrumentVisualisation)

    @Test
    fun `reads instrument position on every axis`() = assertReadsBack(SysExSongs.instrumentPosition)

    @Test
    fun `reads instrument scale`() = assertReadsBack(SysExSongs.instrumentScale)

    @Test
    fun `reads a show opening of stage, instrument and camera messages`() = assertReadsBack(SysExSongs.showOpening)

    @Test
    fun `reads a rearranged band with camera moves`() = assertReadsBack(SysExSongs.rearrangedBand)

    @Test
    fun `reads every message type in one song`() {
        assertReadsBack(SysExSongs.everyMessageType)
        assertEquals(
            10,
            SysExSongs.everyMessageType.map { it.message::class }.distinct().size,
            "The song should carry all ten message types",
        )
    }

    @Test
    fun `times messages from the tempo`() {
        val events = readBack(SysExSongs.song(SysExSongs.showOpening))
        events.forEach { event ->
            assertEquals((event.tick / TICKS_PER_QUARTER * 500).milliseconds, event.time, "Time of ${event.message}")
        }
    }

    @Test
    fun `merges tracks into play order`() {
        val conductor = SysExSongs.showOpening.filter { it.message !is InstrumentMessage }
        val band = SysExSongs.rearrangedBand.filter { it.message is InstrumentMessage }

        val read = readBack(SysExSongs.songOnTwoTracks(conductor, band)).asCues()

        assertEquals((conductor + band).sortedBy { it.beat }, read)
    }

    @Test
    fun `keeps only valid midis2jam2 messages among other SysEx`() {
        assertReadsBackAmongOtherSysEx(SysExSongs.everyMessageType)
        assertReadsBackAmongOtherSysEx(emptyList())
    }

    private fun assertReadsBackAmongOtherSysEx(cues: List<Cue>) =
        assertEquals(cues, readBack(SysExSongs.songAmongOtherSysEx(cues)).asCues())
}
