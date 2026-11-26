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

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.midi.system.MidiPorts
import kotlin.time.Duration

/**
 * A [Transport] whose time is moved by hand, a frame at a time, rather than by a clock: for recordings, whose frames
 * each stand for a fixed time however long they take to render, and for tests.
 *
 * Its position moves by exactly the time [stepped][step], so it never drifts from the frames that moved it.
 */
class FrameSteppedTransport private constructor(private val core: TransportCore) : Transport by core {

    /** A transport playing [sequence] on [ports], from the start of its intro, as the [options] say. */
    constructor(
        sequence: TimeBasedSequence,
        ports: MidiPorts,
        options: TransportOptions = TransportOptions(),
    ) : this(TransportCore(sequence, ports, options))

    /** The position at which the next event is due, or null if every event has been sent. */
    val nextEventDue: Duration?
        get() = core.nextEventDue

    /** Moves time on by one frame of [frameTime], sending whatever is then due. */
    fun step(frameTime: Duration): Unit = core.advance(frameTime)
}
