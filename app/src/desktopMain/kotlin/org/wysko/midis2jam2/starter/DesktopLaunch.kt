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

package org.wysko.midis2jam2.starter

import org.koin.mp.KoinPlatformTools
import org.wysko.midis2jam2.domain.BuiltInSynthesizer
import org.wysko.midis2jam2.domain.GervillMidiDevice
import org.wysko.midis2jam2.domain.MidiService
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.OpenOutput
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.PortsOutput
import org.wysko.midis2jam2.session.SessionListener
import org.wysko.midis2jam2.session.SongSource
import org.wysko.midis2jam2.session.SoundbankLoadException
import org.wysko.midis2jam2.session.TransportDriver
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.util.logger
import java.io.File
import javax.sound.midi.MidiSystem
import javax.sound.midi.Soundbank

/** [file] as a song of a launch request: named by its file name, its bytes read from disk by the load step. */
internal fun songSource(file: File): SongSource = SongSource(file.name, file::readBytes)

/**
 * The request to play [files] in turn (one file, or a queue) with [config], on the MIDI device it names, reporting to
 * [listener].
 */
internal fun playRequest(files: List<File>, config: PerformanceConfig, listener: SessionListener): LaunchRequest =
    LaunchRequest(
        songs = files.map(::songSource),
        config = config,
        mode = PerformanceMode.Play,
        output = MidiDeviceOutput(config.midiDevice, config.soundbank, DevicePreparationSettings.from(config.settings)),
        listener = listener,
    )

/**
 * The request to arrange the stage for [file]: its band is shown with [config], every instrument at once, and nothing
 * plays, so it needs no MIDI device. It reports to [listener].
 */
internal fun arrangeRequest(file: File, config: PerformanceConfig, listener: SessionListener): LaunchRequest =
    LaunchRequest(
        songs = listOf(songSource(file)),
        config = config,
        mode = PerformanceMode.Arrange,
        output = MidiDeviceOutput(config.midiDevice, config.soundbank, DevicePreparationSettings.from(config.settings)),
        listener = listener,
    )

/**
 * Runs [session]'s load step on this thread (it blocks while the songs are read and the device and soundbank load),
 * then, if there is something to play, opens a [DesktopShell] for it with [options] and returns it. Returns null if
 * nothing could be played: the load has reported why, and the run has finished, without a window.
 *
 * If the window can't be opened, that is reported as the engine stopping, and the run ends.
 */
internal fun launchSession(session: PerformanceSession, options: ShellOptions = ShellOptions()): DesktopShell? {
    if (!session.load()) return null
    val shell = DesktopShell(session, options)
    try {
        shell.launch()
    } catch (e: Exception) {
        session.engineFailed(e)
    }
    return shell
}

/**
 * The desktop's live output: the MIDI device named [deviceName], driven by a clock of its own.
 *
 * A [built-in synthesizer][BuiltInSynthesizer] plays through its own output, with [soundbank] (a file path) if one is
 * chosen and the effects [preparation] asks for; FluidSynth, where this computer has none, gives way to Gervill. Any
 * other device plays every port on its one set of 16 channels.
 *
 * @param devices The devices there are to choose from, asked for when the output opens.
 */
internal class MidiDeviceOutput(
    private val deviceName: String,
    private val soundbank: String?,
    private val preparation: DevicePreparationSettings = DevicePreparationSettings(),
    private val devices: () -> List<MidiDevice> = {
        KoinPlatformTools.defaultContext().get().get<MidiService>().getMidiDevices()
    },
) : PerformanceOutput {
    override fun open(portCount: Int): OpenOutput {
        BuiltInSynthesizer.named(deviceName)?.let { synthesizer ->
            val playing = synthesizer.takeIf { it.isAvailable } ?: BuiltInSynthesizer.Gervill.also {
                logger().warn("$deviceName isn't available on this computer, so ${it.deviceName} plays instead.")
            }
            return playing.output(soundbank, preparation).open(portCount)
        }
        val device = checkNotNull(devices().find { it.name == deviceName }) { "MIDI device $deviceName not found" }
        return PortsOutput(TransportDriver.Live) { MidiPorts.of(device) }.open(portCount)
    }
}

/**
 * Gervill, Java's own synthesizer, as a live output: a Gervill for each MIDI port the songs use, so that each port's
 * channels are heard apart, with [soundbank] (a file path) loaded if one is chosen.
 */
internal class GervillOutput(private val soundbank: String?) : PerformanceOutput {
    override fun open(portCount: Int): OpenOutput {
        // Read before any synthesizer opens, so a soundbank that can't be read leaves nothing to close.
        val bank = soundbank?.let(::readSoundbank)
        val ports = gervillPorts(portCount)
        val open = PortsOutput(TransportDriver.Live) { ports }.open(portCount)
        // Once the soundbank is in, the transport's device preparation reaches a synthesizer that is ready.
        bank?.let { loadInto(ports, it, open) }
        return open
    }

    private fun readSoundbank(path: String): Soundbank = try {
        MidiSystem.getSoundbank(File(path))
    } catch (e: Exception) {
        throw SoundbankLoadException(File(path).name, e)
    }

    private fun loadInto(ports: MidiPorts, bank: Soundbank, open: OpenOutput) {
        try {
            ports.distinctDevices.filterIsInstance<GervillMidiDevice>().forEach {
                it.synthesizer.loadAllInstruments(bank)
            }
        } catch (e: Exception) {
            open.close()
            throw SoundbankLoadException(File(checkNotNull(soundbank)).name, e)
        }
    }
}

/** A Gervill for each of [portCount] MIDI ports: the app's own for the first, and a new one for each other. */
internal fun gervillPorts(portCount: Int): MidiPorts =
    MidiPorts(listOf(GervillMidiDevice.instance) + List(portCount - 1) { GervillMidiDevice.forExtraPort() })
