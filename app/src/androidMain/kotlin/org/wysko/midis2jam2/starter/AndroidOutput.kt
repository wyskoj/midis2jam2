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

import org.wysko.midis2jam2.domain.FluidSynthDevice
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.session.OpenOutput
import org.wysko.midis2jam2.session.OutputOpenException
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.session.PortsOutput
import org.wysko.midis2jam2.session.SoundbankLoadException
import org.wysko.midis2jam2.session.TransportDriver
import java.io.File

/**
 * Android's live output: the first MIDI device there is, which is the built-in FluidSynth, driven by a clock of its
 * own.
 *
 * FluidSynth gets 16 channels for each MIDI port the songs use, and loads [soundbank] (a path, resolved to a file by
 * [resolveSoundbank]) instead of its built-in one if one is chosen. Any other device plays every port.
 *
 * The device is made when the output opens, so a synthesizer that can't be started fails the load with its own
 * message rather than a device name that means nothing on Android.
 *
 * @param devices The devices there are, asked for when the output opens.
 * @param onOpening Told when the output starts opening (loading a soundbank can take a while).
 */
internal class AndroidOutput(
    private val soundbank: String?,
    private val devices: () -> List<MidiDevice>,
    private val resolveSoundbank: (String) -> String,
    private val onOpening: () -> Unit = {},
) : PerformanceOutput {
    override fun open(portCount: Int): OpenOutput {
        onOpening()
        val device = try {
            devices().first()
        } catch (e: Exception) {
            throw OutputOpenException(SYNTHESIZER_FAILED, e)
        }
        return try {
            PortsOutput(TransportDriver.Live) { portsOf(device, portCount) }.open(portCount)
        } catch (e: Exception) {
            throw when {
                device !is FluidSynthDevice -> OutputOpenException("The MIDI device \"${device.name}\" couldn't be opened.", e)
                // Opening FluidSynth is mostly loading its soundbank, so with one chosen, that is what is named.
                soundbank != null -> SoundbankLoadException(File(soundbank).name, e)
                else -> OutputOpenException(SYNTHESIZER_FAILED, e)
            }
        }
    }

    private fun portsOf(device: MidiDevice, portCount: Int): MidiPorts = when (device) {
        is FluidSynthDevice -> device.apply {
            soundfontOverridePath = soundbank?.let(resolveSoundbank)
            this.portCount = portCount
        }.ports()

        else -> MidiPorts.of(device)
    }

    private companion object {
        const val SYNTHESIZER_FAILED = "The synthesizer couldn't be started."
    }
}
