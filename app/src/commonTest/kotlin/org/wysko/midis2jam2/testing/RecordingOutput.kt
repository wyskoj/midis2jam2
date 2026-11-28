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

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.session.OpenOutput
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.session.PortsOutput
import org.wysko.midis2jam2.session.TransportDriver

/**
 * The output a test gives a session: every MIDI port plays on one [device], which records what it is sent with the
 * transport's position, and the session's transport is frame-stepped, moved on by the engine's frames as a recording's
 * is. Make the device fail to open ([RecordingMidiDevice.failsToOpen]) to make the output fail.
 */
class RecordingOutput(val device: RecordingMidiDevice = RecordingMidiDevice()) : PerformanceOutput {
    private val ports = PortsOutput(TransportDriver.FrameStepped) { MidiPorts.of(device) }

    private var made: FrameSteppedTransport? = null

    /** The port count the output was last opened for, or null if it hasn't been. */
    var openedFor: Int? = null
        private set

    /**
     * The transport the session made on this output. It isn't thread-safe: use it on the engine thread, or once the
     * engine has stopped.
     */
    val transport: FrameSteppedTransport
        get() = checkNotNull(made) { "The session hasn't made its transport on this output yet" }

    init {
        // What is sent while the transport is being made (the reset) goes out at the start of the intro.
        device.position = { made?.position ?: -INTRO }
    }

    override fun open(portCount: Int): OpenOutput {
        val open = ports.open(portCount)
        openedFor = portCount
        return object : OpenOutput {
            override fun makeTransport(sequence: TimeBasedSequence, options: TransportOptions): FrameSteppedTransport =
                (open.makeTransport(sequence, options) as FrameSteppedTransport).also { made = it }

            override fun close() = open.close()
        }
    }
}
