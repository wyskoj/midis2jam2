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

import org.wysko.kmidi.midi.StandardMidiFile
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.TimeBasedSequence.Companion.toTimeBasedSequence
import org.wysko.kmidi.midi.builder.StandardMidiFileBuilder
import org.wysko.kmidi.midi.builder.smf
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/*
 * The kit for testing the transport without real time or real devices: build a song in code, play it on
 * [RecordingMidiDevice]s, and step the clock by hand.
 */

/** Ticks per quarter note in a [song]. */
const val SONG_TPQ: Int = 96

/** One frame at 60 fps, the step the tests use unless they say otherwise. */
val FRAME: Duration = (1.0 / 60).seconds

/**
 * A Format 1 song built with kmidi's `smf { }` builder, at [SONG_TPQ] ticks per quarter note and, unless [block] sets
 * a tempo, 120 BPM: a quarter note (`1.quarter`) is 0.5 s.
 */
fun song(block: StandardMidiFileBuilder.() -> Unit): TimeBasedSequence = smf {
    format = StandardMidiFile.Header.Format.Format1
    division = tpq(SONG_TPQ)
    block()
}.toTimeBasedSequence()

/**
 * A frame-stepped transport playing [sequence], port `n` on `devices[n % devices.size]`, as the [options] say. Each
 * device records the transport's position with every message (`-INTRO` for those sent while the transport is being
 * created).
 */
fun transportOn(
    sequence: TimeBasedSequence,
    vararg devices: RecordingMidiDevice,
    options: TransportOptions = TransportOptions(),
): FrameSteppedTransport {
    var transport: FrameSteppedTransport? = null
    devices.forEach { device -> device.position = { transport?.position ?: -INTRO } }
    return FrameSteppedTransport(sequence, MidiPorts(devices.toList()), options).also { transport = it }
}

/** Steps [count] frames of [frame] each. */
fun FrameSteppedTransport.stepFrames(count: Int, frame: Duration = FRAME): Unit = repeat(count) { step(frame) }

/** Steps frames of [frame] until the position has reached [position]. Fails if the position stops moving first. */
fun FrameSteppedTransport.stepUntil(position: Duration, frame: Duration = FRAME) {
    while (this.position < position) {
        val before = this.position
        step(frame)
        check(this.position > before) { "The position stopped at $before before reaching $position" }
    }
}
