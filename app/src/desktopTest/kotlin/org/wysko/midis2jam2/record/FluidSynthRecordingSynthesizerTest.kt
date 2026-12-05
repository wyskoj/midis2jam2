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
import org.wysko.midis2jam2.midi.fluidsynth.BundledSoundfont
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthRecordingSynthesizer
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthSettings
import org.wysko.midis2jam2.midi.fluidsynth.fluidSynthOrSkip
import org.wysko.midis2jam2.midi.portCount
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A recording's audio is rendered by FluidSynth offline, so it must line up with the song's own clock: a note written
 * at one second into the file must sound one second into the audio, and each MIDI port must sound as it does live.
 */
class FluidSynthRecordingSynthesizerTest {
    private val api = fluidSynthOrSkip()

    private fun synthesizer(portCount: Int = 1) =
        FluidSynthRecordingSynthesizer(api, BundledSoundfont.file(), portCount, FluidSynthSettings())

    @Test
    @Spec("record.audio.offline")
    fun `a note sounds at the time the file puts it, and not before`() {
        val audio = render(MidiFixtures.oneNoteAfterRest(restQuarters = 2), length = 2.seconds)

        val onset = assertNotNull(audio.firstLoudSample(), "The note should be audible")
        assertTrue(
            abs((onset - 1.seconds).inWholeMilliseconds) <= 20,
            "The note is written at 1s into the file, but sounded at $onset",
        )
    }

    @Test
    @Spec("record.audio.sync")
    fun `leading silence delays the song by exactly that long`() {
        val audio = synthesizer().use { synthesizer ->
            synthesizer.queue(MidiFixtures.oneNoteAfterRest(2))
            synthesizer.withLeadingSilence(500.milliseconds).readFor(2.seconds)
        }

        val onset = audio.firstLoudSample()
        assertTrue(onset != null && abs((onset - 1.5.seconds).inWholeMilliseconds) <= 20, "Onset was $onset")
    }

    @Test
    @Spec("midi.ports.recording")
    fun `each MIDI port is rendered on a synthesizer of its own`() {
        val file = MidiFixtures.noteOnSecondPortBesideSilencedFirst(restQuarters = 2)

        val audio = render(file, length = 2.seconds, portCount = file.smf.portCount)
        assertNotNull(
            audio.firstLoudSample(),
            "Port 2's note should sound: only port 1's channel was turned down, but the recording was silent",
        )

        val folded = render(file, length = 2.seconds, portCount = 1)
        assertNull(folded.firstLoudSample(), "On one synthesizer, port 1's volume should silence the note")
    }

    @Test
    fun `messages sent before the song come first, even at the same time`() = synthesizer().use { synthesizer ->
        // Turned down before the song, as the device preparation would: the song's own note at time zero must not
        // get in ahead of it.
        synthesizer.ports[0].sendControlChangeMessage(0, VOLUME, 0)
        synthesizer.queue(MidiFixtures.singleProgram(0, noteCount = 1))

        assertNull(synthesizer.readFor(1.seconds).firstLoudSample(), "The note should be silenced by the earlier message")
    }

    private fun render(sequence: TimeBasedSequence, length: Duration, portCount: Int = 1) =
        synthesizer(portCount).use { synthesizer ->
            synthesizer.queue(sequence)
            synthesizer.readFor(length)
        }

    private class Samples(val data: ShortArray, val sampleRate: Int, val channels: Int) {
        fun firstLoudSample(): Duration? {
            val index = data.indexOfFirst { abs(it.toInt()) > LOUD }
            if (index < 0) return null
            return (index / channels * 1_000_000L / sampleRate).microseconds
        }
    }

    private fun AudioSource.readFor(length: Duration): Samples {
        val total = (length.inWholeMilliseconds * sampleRate / 1000).toInt() * channels
        val data = ShortArray(total)
        var filled = 0
        val chunk = ShortArray(4096 * channels)
        while (filled < total) {
            val read = read(chunk, minOf(chunk.size, total - filled))
            if (read <= 0) break
            chunk.copyInto(data, filled, 0, read)
            filled += read
        }
        return Samples(data, sampleRate, channels)
    }

    private companion object {
        /** Well above silence, well below a piano note at full velocity. */
        const val LOUD = 500
        const val VOLUME = 7
    }
}
