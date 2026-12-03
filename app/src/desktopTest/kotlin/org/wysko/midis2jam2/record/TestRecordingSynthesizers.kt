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
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthLibrary
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthRecordingSynthesizer
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthSettings
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts

/**
 * A recording synthesizer for tests that record but don't listen: FluidSynth with no soundbank (silent, but the real
 * thing, without loading a 31 MB soundbank), or, on a platform with no FluidSynth bundled, a [silent stand-in][Silent].
 */
internal fun quietRecordingSynthesizer(portCount: Int = 1): RecordingSynthesizer =
    if (FluidSynthLibrary.isAvailable) {
        FluidSynthRecordingSynthesizer(FluidSynthLibrary.load(), null, portCount, FluidSynthSettings())
    } else {
        Silent(portCount)
    }

/** Renders silence, and takes messages without playing them. */
private class Silent(portCount: Int) : RecordingSynthesizer {
    override val sampleRate: Int = 48_000
    override val channels: Int = 2
    override val ports: MidiPorts = MidiPorts(List(portCount) { Nothing })

    @Volatile
    override var isOpen: Boolean = true
        private set

    override fun queue(sequence: TimeBasedSequence) = Unit

    override fun read(buffer: ShortArray, count: Int): Int {
        if (!isOpen) return -1
        buffer.fill(0, 0, count)
        return count
    }

    override fun close() {
        isOpen = false
    }

    private object Nothing : MidiDevice {
        override val name: String = "Nothing"
        override fun open() = Unit
        override fun close() = Unit
        override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) = Unit
        override fun sendNoteOffMessage(channel: Int, note: Int) = Unit
        override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) = Unit
        override fun sendProgramChangeMessage(channel: Int, program: Int) = Unit
        override fun sendPitchBendMessage(channel: Int, pitch: Int) = Unit
        override fun sendChannelPressureMessage(channel: Int, pressure: Int) = Unit
        override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) = Unit
        override fun sendData(data: ByteArray) = Unit
    }
}
