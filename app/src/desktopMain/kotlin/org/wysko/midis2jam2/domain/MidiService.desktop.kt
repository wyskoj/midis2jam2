/*
 * Copyright (C) 2025 Jacob Wysko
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

import org.wysko.midis2jam2.midi.system.MidiDevice
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import javax.sound.midi.SysexMessage

/** Java Sound's own entries that aren't devices to play on, or are listed as built-in synthesizers already. */
private val HIDDEN_DEVICES = listOf(BuiltInSynthesizer.Gervill.deviceName, "Real Time Sequencer")

actual class MidiService {
    /**
     * The built-in synthesizers that can play here, the default first, then the MIDI devices Java Sound finds. Making
     * the list loads nothing, so it can be asked for as often as the screen likes.
     */
    actual fun getMidiDevices(): List<MidiDevice> {
        val external = MidiSystem.getMidiDeviceInfo()
            .filter { it.name !in HIDDEN_DEVICES }
            .map { DesktopMidiDevice(it) }

        return BuiltInSynthesizer.available.map { it.listing } + external
    }
}

class DesktopMidiDevice(
    val deviceInfo: javax.sound.midi.MidiDevice.Info,
) : MidiDevice {
    override val name: String
        get() = deviceInfo.name

    private lateinit var device: javax.sound.midi.MidiDevice

    override fun open() {
        device = MidiSystem.getMidiDevice(deviceInfo).also { it.open() }
    }

    override fun close() {
        device.close()
    }

    override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) {
        device.receiver.send(ShortMessage(ShortMessage.NOTE_ON, channel, note, velocity), -1)
    }

    override fun sendNoteOffMessage(channel: Int, note: Int) {
        device.receiver.send(ShortMessage(ShortMessage.NOTE_OFF, channel, note, 0), -1)
    }

    override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) {
        device.receiver.send(ShortMessage(ShortMessage.CONTROL_CHANGE, channel, controller, value), -1)
    }

    override fun sendProgramChangeMessage(channel: Int, program: Int) {
        device.receiver.send(ShortMessage(ShortMessage.PROGRAM_CHANGE, channel, program, 0), -1)
    }

    override fun sendPitchBendMessage(channel: Int, pitch: Int) {
        val lsb = pitch and 0x7F
        val msb = (pitch shr 7) and 0x7F
        device.receiver.send(ShortMessage(ShortMessage.PITCH_BEND, channel, lsb, msb), -1)
    }

    override fun sendChannelPressureMessage(channel: Int, pressure: Int) {
        device.receiver.send(ShortMessage(ShortMessage.CHANNEL_PRESSURE, channel, pressure, 0), -1)
    }

    override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) {
        device.receiver.send(ShortMessage(ShortMessage.POLY_PRESSURE, channel, note, pressure), -1)
    }

    override fun sendData(data: ByteArray) {
        val dataWithPrefix = if (data.first() == 0xF0.toByte()) data else byteArrayOf(0xF0.toByte()) + data
        device.receiver.send(SysexMessage(dataWithPrefix, dataWithPrefix.size), -1)
    }
}
