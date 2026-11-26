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
import org.wysko.midis2jam2.midi.transport.LiveTransport
import org.wysko.midis2jam2.midi.transport.MonotonicClock
import org.wysko.midis2jam2.midi.transport.TransportOptions
import java.util.concurrent.locks.LockSupport
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/*
 * The kit for testing the live transport, which runs on its own thread in real time: desktop-only, as the tests that
 * use it run real threads (see `LiveTransportTest`). Builds on the frame-stepped kit in `TransportKit.kt`.
 */

/**
 * A live transport playing [sequence] in real time on its own thread, timed by [clock], port `n` on
 * `devices[n % devices.size]`, otherwise as [transportOn]. Each device records the transport's position with every
 * message. Close it when done (`use { }`).
 */
fun liveTransportOn(
    sequence: TimeBasedSequence,
    vararg devices: RecordingMidiDevice,
    clock: MonotonicClock = MonotonicClock.System,
    options: TransportOptions = TransportOptions(),
): LiveTransport {
    var transport: LiveTransport? = null
    devices.forEach { device -> device.position = { transport?.position ?: -INTRO } }
    return LiveTransport(sequence, MidiPorts(devices.toList()), options, clock).also { transport = it }
}

/**
 * Waits until [condition] holds, checking it every millisecond or so, and fails with [message] if it still doesn't
 * after [timeout] of real time. For tests of things that happen on another thread: wait for them, never sleep.
 */
fun awaitUntil(message: String, timeout: Duration = 10.seconds, condition: () -> Boolean) {
    val start = TimeSource.Monotonic.markNow()
    while (!condition()) {
        if (start.elapsedNow() > timeout) fail("After $timeout: $message")
        LockSupport.parkNanos(1.milliseconds.inWholeNanoseconds)
    }
}
