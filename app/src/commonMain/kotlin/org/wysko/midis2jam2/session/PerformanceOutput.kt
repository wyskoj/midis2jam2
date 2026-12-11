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

package org.wysko.midis2jam2.session

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.LiveTransport
import org.wysko.midis2jam2.midi.transport.Transport
import org.wysko.midis2jam2.midi.transport.TransportOptions

/**
 * Where a session's MIDI goes: a device, a synthesizer, or a recording device in tests.
 *
 * The load step [opens][open] it once it knows how many MIDI ports the songs use. The [PerformanceSession] then makes
 * the run's one transport on it, and closing that transport closes the output.
 */
fun interface PerformanceOutput {
    /**
     * Opens the output for songs using up to [portCount] MIDI ports, blocking until it is ready (a soundbank may take
     * a while to load). Throws if it can't be opened.
     */
    fun open(portCount: Int): OpenOutput
}

/**
 * What an output throws from [PerformanceOutput.open] to say, in its [message], why it couldn't be opened, when that
 * isn't a MIDI device failing (a recording's synthesizer, say). The load step reports the message as it is. Any other
 * exception from opening is reported as the configured MIDI device that couldn't be opened.
 */
open class OutputOpenException(override val message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * What an output throws from [PerformanceOutput.open] when the soundbank [soundbank] (a name the user would know it by,
 * such as its file name) couldn't be loaded, so the load step can say so rather than blame the MIDI device.
 */
class SoundbankLoadException(val soundbank: String, cause: Throwable? = null) :
    OutputOpenException("The soundbank \"$soundbank\" couldn't be loaded.", cause)

/** An output that is open, ready for the run's transport. */
interface OpenOutput {
    /**
     * Makes the run's transport, playing [sequence] on this output as the [options] say. It decides how the
     * transport is driven: with a clock of its own ([LiveTransport]), or a frame at a time ([FrameSteppedTransport]).
     * Called at most once, by the session, which then owns the transport: closing it closes this output.
     */
    fun makeTransport(sequence: TimeBasedSequence, options: TransportOptions): Transport

    /** Closes the output, for a run that ends before its transport is made. */
    fun close()
}

/** How a run's transport is moved on: by a clock, or a frame at a time. */
enum class TransportDriver {
    /** On its own thread, with the system clock ([LiveTransport]): for a performance played to the user. */
    Live,

    /** By each frame's time ([FrameSteppedTransport]): for a recording, and for the tests. */
    FrameStepped,
}

/**
 * An output on the MIDI ports that [makePorts] makes for a port count, driven by [driver]. The ports are opened as
 * soon as they are made, so a device that can't be opened fails the load rather than playing silently.
 */
class PortsOutput(
    private val driver: TransportDriver,
    private val makePorts: (portCount: Int) -> MidiPorts,
) : PerformanceOutput {
    override fun open(portCount: Int): OpenOutput = OpenPorts(makePorts(portCount).apply { open() })

    private inner class OpenPorts(private val ports: MidiPorts) : OpenOutput {
        override fun makeTransport(sequence: TimeBasedSequence, options: TransportOptions): Transport =
            when (driver) {
                TransportDriver.Live -> LiveTransport(sequence, ports, options)
                TransportDriver.FrameStepped -> FrameSteppedTransport(sequence, ports, options)
            }

        override fun close() = ports.close()
    }
}

val SilentOutput: PerformanceOutput = PortsOutput(TransportDriver.Live) { MidiPorts.of(SilentMidiDevice) }

/** A MIDI device that takes every message and does nothing with it. */
private object SilentMidiDevice : MidiDevice {
    override val name: String = "Silent"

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
