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

package org.wysko.midis2jam2.testing

import org.wysko.midis2jam2.midi.system.MidiDevice
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration

/**
 * A MIDI device that records every message sent to it, in order, with the position the transport was at when it was
 * sent.
 *
 * Messages are written as readable text (`"noteOn ch=0 note=60 velocity=100"`,
 * `"controlChange ch=0 controller=91 value=0"`, `"data f0 7e 7f 9 1 f7"`, ...).
 *
 * It may be sent to from one thread while another reads what it got, as a live transport's tests do.
 *
 * @param position Where the transport is now. Set it once the transport exists; [transportOn] does this for you.
 */
class RecordingMidiDevice(
    override val name: String = "Recording Device",
    var position: () -> Duration = { Duration.ZERO },
) : MidiDevice {

    /** A message, and the transport's position when it was sent. */
    data class Sent(val position: Duration, val message: String) {
        override fun toString(): String = "$message @ $position"
    }

    private val _sent = CopyOnWriteArrayList<Sent>()

    /** Every message sent, in order, with its position. */
    val sent: List<Sent>
        get() = _sent.toList()

    /** Every message sent, in order. */
    val messages: List<String>
        get() = _sent.map { it.message }

    /**
     * Whether the device throws instead of taking a message, given the message as [messages] writes it. A message
     * that throws is not recorded. Set it to make a flaky device.
     */
    var failWhen: (String) -> Boolean = { false }

    /**
     * Called with each message as [messages] writes it, on the sending thread, before it is recorded (or [failWhen]
     * is asked about it). Set it to watch messages arrive, or to make a slow device by blocking in it.
     */
    var onReceive: (String) -> Unit = {}

    /** Whether [open] throws. */
    var failsToOpen: Boolean = false

    /** Whether [close] throws (after the device has recorded being closed). */
    var failsToClose: Boolean = false

    /** Whether the device is open. */
    @Volatile
    var isOpen: Boolean = false
        private set

    /** How many times the device was closed. */
    @Volatile
    var closeCount: Int = 0
        private set

    /** Forgets everything sent so far. */
    fun clear(): Unit = _sent.clear()

    override fun open() {
        check(!failsToOpen) { "$name failed to open" }
        isOpen = true
    }

    override fun close() {
        isOpen = false
        closeCount++
        check(!failsToClose) { "$name failed to close" }
    }

    override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) =
        record("noteOn ch=$channel note=$note velocity=$velocity")

    override fun sendNoteOffMessage(channel: Int, note: Int) = record("noteOff ch=$channel note=$note")

    override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) =
        record("controlChange ch=$channel controller=$controller value=$value")

    override fun sendProgramChangeMessage(channel: Int, program: Int) =
        record("programChange ch=$channel program=$program")

    override fun sendPitchBendMessage(channel: Int, pitch: Int) = record("pitchBend ch=$channel pitch=$pitch")

    override fun sendChannelPressureMessage(channel: Int, pressure: Int) =
        record("channelPressure ch=$channel pressure=$pressure")

    override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) =
        record("polyphonicPressure ch=$channel note=$note pressure=$pressure")

    override fun sendData(data: ByteArray) =
        record("data ${data.joinToString(" ") { byte -> byte.toUByte().toString(16) }}")

    private fun record(message: String) {
        onReceive(message)
        check(!failWhen(message)) { "$name failed to take: $message" }
        _sent += Sent(position(), message)
    }
}
