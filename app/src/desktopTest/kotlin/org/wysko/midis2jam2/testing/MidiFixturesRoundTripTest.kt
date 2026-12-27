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
import org.wysko.kmidi.midi.reader.StandardMidiFileReader
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every [MidiFixtures] song comes back the same once written to MIDI bytes and read again.
 *
 * [HeadlessPerformance] hands its song to the app as bytes, read by the app's own load step, so a fixture that doesn't
 * survive the trip would quietly play something else (notes moved or lost, a shorter song) and the test using it would
 * check the wrong thing.
 */
class MidiFixturesRoundTripTest {

    @Test
    fun `every fixture is read back from its bytes event for event`() {
        val fixtures = with(MidiFixtures) {
            mapOf(
                "empty" to empty(),
                "singleProgram" to singleProgram(program = 0),
                "longSong" to longSong(),
                "longSongSwitchingProgram" to longSongSwitchingProgram(0, 1),
                "musicBoxWithLateTempo" to musicBoxWithLateTempo(),
                "oneNoteAfterRest" to oneNoteAfterRest(),
                "programSwitch" to programSwitch(24, 25),
                "noteHeldAcrossProgramChange" to noteHeldAcrossProgramChange(0, 1),
                "noProgramChange" to noProgramChange(),
                "everyGeneralMidiProgram" to everyGeneralMidiProgram(),
                "everyPercussionNote" to everyPercussionNote(),
                "soloOverBand" to soloOverBand(),
                "secondPianoJoins" to secondPianoJoins(),
                "theWholeBand" to theWholeBand(),
                "secondRhythmChannel" to secondRhythmChannel(primaryKit = 0, secondKit = 32, melodicFrom = 4),
                "twoPorts" to twoPorts(0, 1),
                "drumsOnSecondPort" to drumsOnSecondPort(),
                "resetOnSecondPort" to resetOnSecondPort(kit = 0),
                "noteOnSecondPortBesideSilencedFirst" to noteOnSecondPortBesideSilencedFirst(),
                "withLyrics" to withLyrics(),
                "withStanzaBreak" to withStanzaBreak(),
                "withNonAsciiLyrics" to withNonAsciiLyrics(),
                "withXgDisplay" to withXgDisplay(lyrics = true),
                "malletRun" to malletRun(),
                "humanizedGuitarChords" to humanizedGuitarChords(),
                "dropDRiff" to dropDRiff(delayed = true),
                "guitarSoloWithBends" to guitarSoloWithBends(),
                "capoChords" to capoChords(),
                "drumGroove" to drumGroove(),
                "rideBellGroove" to rideBellGroove(),
                "everyRideStruckOnceTogether" to everyRideStruckOnceTogether(),
                "banjoCapoChords" to banjoCapoChords(),
                "rhythmThenSolo" to rhythmThenSolo(),
                "bassLine" to bassLine(),
                "setupDuringSilentIntro" to setupDuringSilentIntro(program = 40),
            )
        }

        fixtures.forEach { (name, sequence) ->
            val readBack = StandardMidiFileReader().readByteArray(StandardMidiFileWriter().write(sequence.smf))
            assertEquals(
                sequence.smf.eventsByTrack(),
                readBack.eventsByTrack(),
                "The fixture $name should read back from its bytes as it was built",
            )
        }
    }

    private fun StandardMidiFile.eventsByTrack() = tracks.map { track -> track.events.map { "${it.tick}: $it" } }
}
