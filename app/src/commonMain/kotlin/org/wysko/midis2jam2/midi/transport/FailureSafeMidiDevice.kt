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

package org.wysko.midis2jam2.midi.transport

import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.util.logger

private object TransportLog

/**
 * Logs a failure of the transport's device [message], with its [error], to the application log.
 *
 * Logging must never be what breaks playback, so a logger that itself throws (as Android's does when it isn't running
 * on a device) is ignored.
 */
fun logTransportFailure(message: String, error: Throwable) {
    try {
        TransportLog.logger().error(message, error)
    } catch (_: Throwable) {
        // Nothing left to do: the failure was already survived.
    }
}

/**
 * A [MidiDevice] that never throws: every call goes to [device], and one that fails is reported to [onError] and
 * skipped, so one bad message, from a flaky external device for example, costs only that message.
 *
 * This is the one place the transport protects its sends: everything it sends goes through [guarded] ports.
 */
internal class FailureSafeMidiDevice(
    private val device: MidiDevice,
    private val onError: (String, Throwable) -> Unit,
) : MidiDevice {
    override val name: String
        get() = device.name

    override fun open() = guard({ "Opening $name" }) { device.open() }

    override fun close() = guard({ "Closing $name" }) { device.close() }

    override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) =
        guard({ "noteOn ch=$channel note=$note velocity=$velocity" }) { device.sendNoteOnMessage(channel, note, velocity) }

    override fun sendNoteOffMessage(channel: Int, note: Int) =
        guard({ "noteOff ch=$channel note=$note" }) { device.sendNoteOffMessage(channel, note) }

    override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) =
        guard({ "controlChange ch=$channel controller=$controller value=$value" }) {
            device.sendControlChangeMessage(channel, controller, value)
        }

    override fun sendProgramChangeMessage(channel: Int, program: Int) =
        guard({ "programChange ch=$channel program=$program" }) { device.sendProgramChangeMessage(channel, program) }

    override fun sendPitchBendMessage(channel: Int, pitch: Int) =
        guard({ "pitchBend ch=$channel pitch=$pitch" }) { device.sendPitchBendMessage(channel, pitch) }

    override fun sendChannelPressureMessage(channel: Int, pressure: Int) =
        guard({ "channelPressure ch=$channel pressure=$pressure" }) { device.sendChannelPressureMessage(channel, pressure) }

    override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) =
        guard({ "polyphonicPressure ch=$channel note=$note pressure=$pressure" }) {
            device.sendPolyphonicPressureMessage(channel, note, pressure)
        }

    override fun sendData(data: ByteArray) =
        guard({ "sysex of ${data.size} bytes" }) { device.sendData(data) }

    private inline fun guard(describe: () -> String, action: () -> Unit) {
        try {
            action()
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            onError("${describe()} failed on $name", e)
        }
    }
}

/**
 * These ports, with every device wrapped so none of its calls can throw: a device is wrapped once, so ports sharing one
 * still share it (and its channel state).
 */
internal fun MidiPorts.guarded(onError: (String, Throwable) -> Unit): MidiPorts {
    val wrapped = distinctDevices.associateWith { FailureSafeMidiDevice(it, onError) }
    return MidiPorts(devices.map { wrapped.getValue(it) })
}
