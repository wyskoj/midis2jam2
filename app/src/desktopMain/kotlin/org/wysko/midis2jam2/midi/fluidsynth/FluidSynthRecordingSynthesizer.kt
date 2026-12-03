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

package org.wysko.midis2jam2.midi.fluidsynth

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.midi.portedEventsInPlayOrder
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.record.RecordingSynthesizer
import java.io.File

/**
 * FluidSynth rendering a recording's audio: a synthesizer for each of [portCount] MIDI ports, as live playback has,
 * playing [soundbank] (or nothing, silently, if null), with each message placed at the frame of its time in the song.
 *
 * Reading it renders on demand, so a whole song renders far faster than it plays. Throws
 * [org.wysko.midis2jam2.session.SoundbankLoadException] if the soundbank can't be loaded.
 */
internal class FluidSynthRecordingSynthesizer(
    api: FluidSynthApi,
    soundbank: File?,
    portCount: Int,
    settings: FluidSynthSettings,
) : RecordingSynthesizer {
    override val sampleRate: Int = FLUIDSYNTH_SAMPLE_RATE
    override val channels: Int = FluidSynth.FLOATS_PER_FRAME

    /** The time, in microseconds of the song, that messages sent now are placed at. */
    @Volatile
    private var timestampMicros = 0L

    private val engine = FluidSynthEngine(api, portCount, soundbank, settings) {
        timestampMicros * FLUIDSYNTH_SAMPLE_RATE / MICROS_PER_SECOND
    }

    override val ports: MidiPorts = engine.ports

    @Volatile
    override var isOpen: Boolean = true
        private set

    override fun queue(sequence: TimeBasedSequence) {
        sequence.smf.portedEventsInPlayOrder().forEach { event ->
            timestampMicros = sequence.getTimeAtTick(event.event.tick).inWholeMicroseconds
            ports.dispatch(event)
        }
    }

    override fun read(buffer: ShortArray, count: Int): Int {
        if (!isOpen) return -1
        engine.render(buffer, count / channels)
        return count
    }

    override fun close() {
        isOpen = false
        engine.close()
    }

    private companion object {
        const val MICROS_PER_SECOND = 1_000_000L
    }
}
