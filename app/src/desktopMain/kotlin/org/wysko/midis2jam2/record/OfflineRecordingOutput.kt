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

@file:Suppress("TooGenericExceptionCaught")

package org.wysko.midis2jam2.record

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.midi.fluidsynth.BundledSoundfont
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthLibrary
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthRecordingSynthesizer
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthSettings
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthUnavailableException
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.midi.transport.prepareAtOnce
import org.wysko.midis2jam2.session.OpenOutput
import org.wysko.midis2jam2.session.OutputOpenException
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.session.SoundbankLoadException
import java.io.File

/**
 * A recording's output. The song's audio is rendered by a [RecordingSynthesizer]: FluidSynth, playing [soundbank], or
 * GeneralUser GS if there is none. The recording queues the whole song on it itself, so the run's transport only
 * keeps the time, a frame at a time ([FrameSteppedTransport]), on a [silent device][SilentMidiDevice].
 *
 * Opening it makes the synthesizer, one per MIDI port, with the effects as [preparation] has them, and prepares it as
 * a transport would prepare a device, all at once, ahead of the song. If it can't, it says what is to blame: the
 * soundbank ([SoundbankLoadException]), or FluidSynth ([OutputOpenException]); not the MIDI device the user plays on.
 * The run's end closes the synthesizer: closing the transport does, or closing the output if the run ends before its
 * transport is made.
 *
 * @param makeSynthesizer Makes the synthesizer for a soundbank (null for GeneralUser GS), a port count and settings.
 */
class OfflineRecordingOutput(
    private val soundbank: File?,
    private val preparation: DevicePreparationSettings,
    private val makeSynthesizer: (File?, Int, FluidSynthSettings) -> RecordingSynthesizer = ::fluidSynthForRecording,
) : PerformanceOutput {

    /** The synthesizer the audio is rendered with, once the output is open. */
    lateinit var synthesizer: RecordingSynthesizer
        private set

    override fun open(portCount: Int): OpenOutput {
        val settings = FluidSynthSettings(reverb = preparation.isReverbOn, chorus = preparation.isChorusOn)
        val synthesizer = try {
            makeSynthesizer(soundbank, portCount, settings)
        } catch (e: SoundbankLoadException) {
            throw e
        } catch (e: FluidSynthUnavailableException) {
            throw OutputOpenException(
                "Recording needs FluidSynth, which couldn't be started on this computer: ${e.reason}",
                e,
            )
        } catch (e: Exception) {
            throw OutputOpenException("The synthesizer couldn't be started for recording.", e)
        }.also { this.synthesizer = it }
        synthesizer.ports.prepareAtOnce(preparation)
        return object : OpenOutput {
            // The silent device needs no preparation: the synthesizer has had it. Closing the transport closes the
            // device, and with it the synthesizer, as closing a run's transport closes its output.
            override fun makeTransport(sequence: TimeBasedSequence, options: TransportOptions) =
                FrameSteppedTransport(
                    sequence,
                    MidiPorts.of(SilentMidiDevice(onClose = synthesizer::close)),
                    options.copy(preparation = DevicePreparationSettings()),
                )

            override fun close() = synthesizer.close()
        }
    }
}

/** The app's FluidSynth, playing [soundbank] (a missing file is reported by name), or GeneralUser GS. */
private fun fluidSynthForRecording(soundbank: File?, portCount: Int, settings: FluidSynthSettings): RecordingSynthesizer {
    val api = FluidSynthLibrary.load()
    val bank = soundbank?.also { if (!it.isFile) throw SoundbankLoadException(it.name) } ?: BundledSoundfont.file()
    return FluidSynthRecordingSynthesizer(api, bank, portCount, settings)
}

/**
 * Plays nothing: for a recording's transport, which keeps the time while the offline synthesizer makes the sound.
 * Closing it calls [onClose], which closes the synthesizer.
 */
internal class SilentMidiDevice(private val onClose: () -> Unit) : MidiDevice {
    override val name: String = "Silent"

    override fun open() = Unit
    override fun close() = onClose()
    override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) = Unit
    override fun sendNoteOffMessage(channel: Int, note: Int) = Unit
    override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) = Unit
    override fun sendProgramChangeMessage(channel: Int, program: Int) = Unit
    override fun sendPitchBendMessage(channel: Int, pitch: Int) = Unit
    override fun sendChannelPressureMessage(channel: Int, pressure: Int) = Unit
    override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) = Unit
    override fun sendData(data: ByteArray) = Unit
}
