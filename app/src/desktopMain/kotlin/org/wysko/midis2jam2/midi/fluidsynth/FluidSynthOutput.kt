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

package org.wysko.midis2jam2.midi.fluidsynth

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.LiveTransport
import org.wysko.midis2jam2.midi.transport.Transport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.session.OpenOutput
import org.wysko.midis2jam2.session.OutputOpenException
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.session.SoundbankLoadException
import java.io.File

/**
 * The desktop's FluidSynth as a performance's output: a synthesizer for each MIDI port, playing [soundbank] (a path),
 * or GeneralUser GS if none is chosen, live through the sound device.
 *
 * Its transport shows the band [LiveAudio.latency] behind, which is when the music is heard.
 *
 * Opening fails, with a message for the user, if FluidSynth can't be loaded on this computer
 * ([OutputOpenException]) or the soundbank can't be ([SoundbankLoadException]). It fails with the device's own
 * exception if there is no sound device to play on.
 *
 * @param library Loads FluidSynth.
 * @param openSink Opens the sound device, with a buffer of about the frames given.
 */
internal class FluidSynthOutput(
    private val soundbank: String?,
    private val settings: FluidSynthSettings,
    private val library: () -> FluidSynthApi = FluidSynthLibrary::load,
    private val openSink: (bufferFrames: Int) -> PcmSink = { openSoundDevice(it) },
) : PerformanceOutput {
    override fun open(portCount: Int): OpenOutput {
        val api = try {
            library()
        } catch (e: FluidSynthUnavailableException) {
            throw OutputOpenException("${e.message} Choose Gervill or another MIDI device on the home tab.", e)
        }
        // Read the soundbank's file before making anything, so one that's missing leaves nothing to close.
        val bank = BundledSoundfont.unlessChosen(soundbank?.let(::File))

        lateinit var live: LiveAudio
        val engine = FluidSynthEngine(api, portCount, bank, settings) { live.stampNow() }
        try {
            live = LiveAudio(engine, openSink(LiveAudio.BUFFER_FRAMES))
        } catch (e: Exception) {
            engine.close()
            throw e
        }
        engine.beforeClose(live::stop)
        live.start()
        return Open(engine, live)
    }

    internal class Open(private val engine: FluidSynthEngine, private val live: LiveAudio) : OpenOutput {
        /** The ports a transport made here plays: one synthesizer each. */
        val ports: MidiPorts
            get() = engine.ports

        override fun makeTransport(sequence: TimeBasedSequence, options: TransportOptions): Transport =
            LiveTransport(sequence, engine.ports, options).also { it.visualOffset = live.latency }

        override fun close() = engine.close()
    }
}
