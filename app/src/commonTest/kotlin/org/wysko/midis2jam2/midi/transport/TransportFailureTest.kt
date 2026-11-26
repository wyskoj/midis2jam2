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
import org.wysko.midis2jam2.domain.settings.AppSettings.PlaybackSettings.MidiSpecificationResetSettings.MidiSpecification
import org.wysko.midis2jam2.testing.FRAME
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.song
import org.wysko.midis2jam2.testing.stepUntil
import org.wysko.midis2jam2.testing.transportOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * What the transport does when a device misbehaves, and when it is closed.
 *
 * A flaky external device (#357) throws on some messages; one bad send must cost that message only, and never the
 * playback, the seek or the other devices (in the old engine an exception during a catch-up froze the band for good).
 * Closing must leave every device silent, and must be safe to repeat, since several owners may each close it.
 */
class TransportFailureTest {

    private val errors = mutableListOf<String>()

    private fun report(message: String, @Suppress("UNUSED_PARAMETER") error: Throwable) {
        errors += message
    }

    /** Every control change that silences a device: sustain off and All Sound Off on all 16 channels. */
    private val silencing: List<String> = (0..15).flatMap {
        listOf("controlChange ch=$it controller=64 value=0", "controlChange ch=$it controller=120 value=0")
    }

    private fun threeNotes(): TimeBasedSequence = song {
        track {
            channel(0) {
                program(40, absoluteTime = 0)
                note(60, duration = 1.quarter, absoluteTime = 0)
                note(62, duration = 1.quarter, absoluteTime = 2.quarter)
                note(64, duration = 1.quarter, absoluteTime = 4.quarter)
            }
        }
    }

    private fun twoPorts(): TimeBasedSequence = song {
        track {
            midiPort(0, absoluteTime = 0)
            channel(0) { note(60, duration = 1.quarter, absoluteTime = 0) }
        }
        track {
            midiPort(1, absoluteTime = 0)
            channel(0) { note(62, duration = 1.quarter, absoluteTime = 0) }
        }
    }

    @Test
    fun `when a device throws on one message it is logged and the later messages are still sent when due`() {
        val sequence = threeNotes()
        val device = RecordingMidiDevice()
        device.failWhen = { it == "noteOn ch=0 note=62 velocity=100" }
        val transport = transportOn(sequence, device, options = TransportOptions(onError = ::report))

        transport.stepUntil(sequence.duration + 1.seconds)

        assertEquals(1, errors.size, "Exactly the one failed send should be logged, but got: $errors")
        assertTrue("noteOn ch=0 note=62" in errors.single(), "The log should say which message failed: $errors")
        assertEquals(
            listOf(
                "programChange ch=0 program=40",
                "noteOn ch=0 note=60 velocity=100",
                "noteOff ch=0 note=60",
                "noteOff ch=0 note=62",
                "noteOn ch=0 note=64 velocity=100",
                "noteOff ch=0 note=64",
            ),
            device.messages,
            "Every other message should still go out, in order",
        )
        val noteOn = device.sent.first { it.message == "noteOn ch=0 note=64 velocity=100" }
        assertTrue(noteOn.position >= 2.seconds && noteOn.position < 2.seconds + FRAME, "It should go out when due")
    }

    @Test
    fun `a failure on one device does not stop the messages to the others`() {
        val broken = RecordingMidiDevice("Broken")
        broken.failWhen = { true }
        val healthy = RecordingMidiDevice("Healthy")
        val sequence = twoPorts()
        val transport = transportOn(sequence, broken, healthy, options = TransportOptions(onError = ::report))

        transport.stepUntil(sequence.duration + 1.seconds)
        transport.pause()

        assertTrue(errors.isNotEmpty(), "The broken device's failures should be logged")
        assertTrue("noteOn ch=0 note=62 velocity=100" in healthy.messages, "The healthy device should still play")
        assertTrue(healthy.messages.containsAll(silencing), "Pausing should still silence the healthy device")
    }

    @Test
    fun `pausing silences every channel even if some messages fail`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(threeNotes(), device, options = TransportOptions(onError = ::report))
        transport.stepUntil(0.2.seconds)
        device.clear()
        device.failWhen = { it == "controlChange ch=3 controller=64 value=0" }

        transport.pause()

        assertEquals(silencing - "controlChange ch=3 controller=64 value=0", device.messages)
        assertEquals(1, errors.size)
    }

    @Test
    fun `when sends fail during a catch-up the rest of it is sent, the seek completes and the position advances`() {
        val sequence = song {
            track {
                channel(0) {
                    controller(0, 8, absoluteTime = 0)
                    program(40, absoluteTime = 0)
                    repeat(60) { note(60, duration = 1.quarter, absoluteTime = (it * 2).quarter) }
                }
                channel(1) { program(10, absoluteTime = 0) }
            }
        }
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device, options = TransportOptions(onError = ::report))
        transport.stepUntil(2.seconds)
        device.clear()
        // Fail the silencing of one channel, a default, and the bank select the catch-up restores.
        device.failWhen = {
            it == "controlChange ch=5 controller=120 value=0" ||
                it == "pitchBend ch=0 pitch=8192" ||
                it == "controlChange ch=0 controller=0 value=8"
        }

        transport.seek(10.seconds)
        transport.step(FRAME)

        assertFalse(transport.isSettling, "The seek should still complete")
        assertEquals(10.seconds, transport.position, "The position should be at the target as the catch-up goes out")
        assertTrue("programChange ch=0 program=40" in device.messages, "The program should still be restored")
        assertTrue("programChange ch=1 program=10" in device.messages, "The other channel should still be restored")
        assertTrue("controlChange ch=15 controller=120 value=0" in device.messages, "Silencing should go on to the end")
        assertEquals(3, errors.size, "Each failed send should be logged: $errors")

        transport.step(FRAME)
        assertEquals(10.seconds + FRAME, transport.position, "The position should advance after the seek")
    }

    @Test
    fun `a catch-up that fails while waiting for the reset still finishes`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            threeNotes(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard, isReverbOn = false),
                onError = ::report,
            ),
        )
        transport.stepUntil(0.5.seconds)
        device.failWhen = { it.startsWith("data") || it == "controlChange ch=2 controller=91 value=0" }

        transport.seek(1.seconds)
        repeat(6) { transport.step(FRAME) }

        assertFalse(transport.isSettling, "The seek should complete even though the reset and an effect failed")
        assertTrue(transport.position > 1.seconds, "The position should have moved on from the target")
        assertTrue("controlChange ch=3 controller=91 value=0" in device.messages, "The later effects should be sent")
    }

    @Test
    fun `a failure during device preparation does not stop playback`() {
        val sequence = threeNotes()
        val device = RecordingMidiDevice()
        device.failWhen = { it.startsWith("data") || it == "controlChange ch=0 controller=91 value=0" }
        val transport = transportOn(
            sequence,
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard, isReverbOn = false),
                onError = ::report,
            ),
        )

        transport.stepUntil(sequence.duration + 1.seconds)

        assertTrue(errors.size >= 2, "The reset and the effect should be logged as failed: $errors")
        assertTrue("controlChange ch=1 controller=91 value=0" in device.messages, "The rest of the effects should go out")
        assertTrue("noteOn ch=0 note=64 velocity=100" in device.messages, "The song should play to the end")
    }

    @Test
    fun `a device that fails to open does not stop the transport being created or played`() {
        val sequence = threeNotes()
        val device = RecordingMidiDevice()
        device.failsToOpen = true

        val transport = transportOn(sequence, device, options = TransportOptions(onError = ::report))
        transport.stepUntil(sequence.duration + 1.seconds)

        assertEquals(1, errors.size, "The failure to open should be logged")
        assertTrue("noteOn ch=0 note=64 velocity=100" in device.messages)
    }

    @Test
    fun `the default error log does not throw`() {
        val sequence = threeNotes()
        val device = RecordingMidiDevice()
        device.failWhen = { it.startsWith("noteOn") }
        val transport = transportOn(sequence, device)

        transport.stepUntil(sequence.duration + 1.seconds)

        assertTrue("noteOff ch=0 note=64" in device.messages, "Failing sends should not break playback or its logging")
    }

    @Test
    fun `closing sends sustain off and all sound off on every channel of each device in use, then closes the ports`() {
        val first = RecordingMidiDevice("First")
        val second = RecordingMidiDevice("Second")
        val transport = transportOn(twoPorts(), first, second)
        transport.stepUntil(0.1.seconds)
        first.clear()
        second.clear()

        transport.close()

        listOf(first, second).forEach { device ->
            assertEquals(silencing, device.messages, "${device.name} should be silenced on every channel, once")
            assertFalse(device.isOpen, "${device.name} should be closed")
            assertEquals(1, device.closeCount, "${device.name} should be closed once")
        }
    }

    @Test
    fun `a device shared by several ports is silenced and closed once`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(twoPorts(), device)
        device.clear()

        transport.close()

        assertEquals(silencing, device.messages)
        assertEquals(1, device.closeCount)
    }

    @Test
    fun `closing silences even while paused, and if a device fails the others are still silenced and closed`() {
        val broken = RecordingMidiDevice("Broken")
        val healthy = RecordingMidiDevice("Healthy")
        val transport = transportOn(twoPorts(), broken, healthy, options = TransportOptions(onError = ::report))
        transport.pause()
        healthy.clear()
        broken.failWhen = { true }
        broken.failsToClose = true

        transport.close()

        assertEquals(silencing, healthy.messages, "The healthy device should be silenced again on close")
        assertEquals(1, healthy.closeCount, "The healthy device should still be closed")
        assertEquals(1, broken.closeCount, "Closing the broken device should have been tried")
        assertTrue(errors.isNotEmpty(), "The failures should be logged")
    }

    @Test
    fun `closing a second time does nothing and does not throw`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(threeNotes(), device)
        transport.close()
        val sent = device.messages

        transport.close()
        transport.close()

        assertEquals(sent, device.messages, "Nothing more should be sent")
        assertEquals(1, device.closeCount, "The ports should be closed once")
    }

    @Test
    fun `commands after close are ignored without throwing`() {
        val sequence = threeNotes()
        val device = RecordingMidiDevice()
        val transport = transportOn(sequence, device)
        transport.stepUntil(0.2.seconds)
        transport.close()
        val sent = device.messages
        val position = transport.position

        transport.step(10.seconds)
        transport.pause()
        transport.play()
        transport.togglePlayPause()
        transport.seek(3.seconds)
        transport.step(FRAME)
        transport.swapSong(sequence)
        transport.step(10.seconds)
        transport.close()

        assertEquals(sent, device.messages, "Nothing should be sent after close")
        assertEquals(position, transport.position, "The position should not move after close")
        assertEquals(1, device.closeCount, "The ports should not be closed or reopened again")
        assertFalse(device.isOpen, "The device should stay closed")
    }

    @Test
    fun `closing during a seek's catch-up cancels the rest of it`() {
        val device = RecordingMidiDevice()
        val transport = transportOn(
            threeNotes(),
            device,
            options = TransportOptions(
                preparation = DevicePreparationSettings(reset = MidiSpecification.GeneralStandard),
            ),
        )
        transport.stepUntil(0.5.seconds)
        transport.seek(1.seconds)
        transport.step(FRAME)
        transport.close()
        val sent = device.messages

        repeat(10) { transport.step(FRAME) }

        assertEquals(sent, device.messages, "The catch-up should not go on after close")
    }
}
