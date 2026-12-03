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

package org.wysko.midis2jam2.domain

import org.wysko.midis2jam2.midi.fluidsynth.BundledSoundfont
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthLibrary
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthOutput
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthSettings
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.starter.GervillOutput
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig

/**
 * The synthesizers that come with the desktop app: FluidSynth, the default, and Gervill, Java's own. Each plays a
 * soundbank the user chooses, or its own sound.
 *
 * A synthesizer is known by its [deviceName], which is also how the home tab saves it, so the names must not change.
 */
enum class BuiltInSynthesizer(val deviceName: String) {
    FluidSynth(PerformanceConfig.DEFAULT_MIDI_DEVICE),
    Gervill("Gervill"),
    ;

    /**
     * Whether it can play on this computer: FluidSynth needs a library for this platform (or one the user chose);
     * Gervill comes with Java. Finding out loads nothing.
     */
    val isAvailable: Boolean
        get() = when (this) {
            FluidSynth -> FluidSynthLibrary.isAvailable
            Gervill -> true
        }

    /** The soundbank it plays when none is chosen, by the name the user knows it by; null for its own sounds. */
    val defaultSoundbankName: String?
        get() = when (this) {
            FluidSynth -> BundledSoundfont.NAME
            Gervill -> null
        }

    /** Its entry in the list of MIDI devices. */
    val listing: BuiltInSynthesizerListing by lazy { BuiltInSynthesizerListing(this) }

    /** The output that plays it, with [soundbank] (a path) if one is chosen, and the effects [preparation] asks for. */
    fun output(soundbank: String?, preparation: DevicePreparationSettings): PerformanceOutput = when (this) {
        FluidSynth -> FluidSynthOutput(
            soundbank,
            FluidSynthSettings(reverb = preparation.isReverbOn, chorus = preparation.isChorusOn),
        )

        Gervill -> GervillOutput(soundbank)
    }

    companion object {
        /** The synthesizer called [deviceName], or null if it isn't one of these. */
        fun named(deviceName: String): BuiltInSynthesizer? = entries.find { it.deviceName == deviceName }

        /** The ones that can play on this computer, the default first. */
        val available: List<BuiltInSynthesizer>
            get() = entries.filter { it.isAvailable }
    }
}

/**
 * A [BuiltInSynthesizer] as an entry in the list of MIDI devices. It is only a name to choose: playing on it goes
 * through its [synthesizer]'s own output, which opens the synthesizer, so it can't be opened or sent to itself.
 */
class BuiltInSynthesizerListing internal constructor(val synthesizer: BuiltInSynthesizer) : MidiDevice {
    override val name: String = synthesizer.deviceName

    override fun open() = unsupported()
    override fun close() = Unit
    override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) = unsupported()
    override fun sendNoteOffMessage(channel: Int, note: Int) = unsupported()
    override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) = unsupported()
    override fun sendProgramChangeMessage(channel: Int, program: Int) = unsupported()
    override fun sendPitchBendMessage(channel: Int, pitch: Int) = unsupported()
    override fun sendChannelPressureMessage(channel: Int, pressure: Int) = unsupported()
    override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) = unsupported()
    override fun sendData(data: ByteArray) = unsupported()

    private fun unsupported(): Nothing =
        throw UnsupportedOperationException("$name is played through its own output, not as a listed device")
}
