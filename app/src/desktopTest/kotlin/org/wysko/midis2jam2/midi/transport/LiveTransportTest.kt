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
import org.wysko.midis2jam2.testing.FRAME
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.awaitUntil
import org.wysko.midis2jam2.testing.liveTransportOn
import org.wysko.midis2jam2.testing.song
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The live transport: the transport run in real time by its own thread, for live playback on desktop and Android.
 *
 * The old engine timed the song with wall-clock time (a system time change made the audio jump or stall), woke 1,000
 * times a second whatever was due (costing battery on Android), let a slow device's catch-up push the music ahead of
 * the band (#240), and once deadlocked by waiting on its own thread when closed from it (0f60c42e). These tests pin
 * the opposite at the transport's interface.
 *
 * They run on real threads and real time, so they never sleep to assert: they wait for conditions with timeouts, and
 * keep their timing tolerances generous enough for a machine busy with other builds, while still far tighter than
 * what each bug would cause.
 */
class LiveTransportTest {

    /** A message a device received, and the clock's reading when it did. */
    private data class Received(val at: Duration, val message: String)

    /** Records, with [clock]'s reading, every message [device] receives. */
    private fun timed(device: RecordingMidiDevice, clock: MonotonicClock = MonotonicClock.System): List<Received> {
        val received = CopyOnWriteArrayList<Received>()
        device.onReceive = { received += Received(clock.now(), it) }
        return received
    }

    /** A note every quarter of a second (an eighth note at 120 BPM), for [count] notes. */
    private fun steadyNotes(count: Int): TimeBasedSequence = song {
        track {
            channel(0) {
                repeat(count) { note(60 + it % 12, duration = EIGHTH / 2, absoluteTime = it * EIGHTH) }
            }
        }
    }

    @Test
    fun `events are sent in real time when they are due, measured on the monotonic clock`() {
        val device = RecordingMidiDevice()
        val received = timed(device)
        liveTransportOn(steadyNotes(NOTES), device).use { transport ->
            transport.seek((-0.1).seconds)
            awaitUntil("all $NOTES notes should have been sent") { received.count { it.isNoteOn } == NOTES }

            // Each note's lateness, from an arbitrary zero. Measured from the run's typical lateness, not the first
            // note's, so one stalled note (a shared CI machine can stall a thread for 100 ms) is the only one off.
            val notes = received.filter { it.isNoteOn }
            val lateness = notes.mapIndexed { index, note -> note.at - notes.first().at - 0.25.seconds * index }
            val typical = lateness.sorted()[lateness.size / 2]
            val errors = lateness.mapIndexed { index, late ->
                val error = (late - typical).absoluteValue
                assertTrue(
                    error < STALL_TOLERANCE,
                    "Note $index was sent ${late - typical} off from when the other notes put it due",
                )
                error
            }
            // A driver that sleeps on a coarse timer (Windows' is 15.6 ms) is off by most of a tick on most notes.
            assertTrue(
                errors.sorted()[errors.size / 2] < TYPICAL_TOLERANCE,
                "Notes should typically be sent within $TYPICAL_TOLERANCE of when due, but were off by $errors",
            )
            val firstPosition = device.sent.first { it.message.startsWith("noteOn") }.position
            assertTrue(
                firstPosition >= Duration.ZERO && firstPosition < TOLERANCE,
                "The first note is due at 0, but was sent at position $firstPosition",
            )
        }
    }

    @Test
    fun `while paused, after the end, or waiting for a distant event, the driver does not wake`() {
        val clock = CountingClock()

        // Paused.
        RecordingMidiDevice().let { device ->
            liveTransportOn(steadyNotes(240), device, clock = clock).use { transport ->
                transport.pause()
                awaitUntil("pausing should silence the device") { device.messages.containsAll(silencing) }
                assertIdle(clock, "while paused")
            }
        }

        // After the end.
        RecordingMidiDevice().let { device ->
            liveTransportOn(steadyNotes(1), device, clock = clock).use { transport ->
                transport.seek(transport.duration + 10.seconds)
                assertTrue(
                    transport.position < transport.duration + 1.seconds,
                    "A seek past the end of the outro should land at the end of the song (${transport.duration}), " +
                        "so the outro plays out, but the position read ${transport.position}",
                )
                awaitUntil("seeking past the end should finish the song") {
                    transport.isFinished && !transport.isSettling && device.messages.containsAll(silencing)
                }
                assertIdle(clock, "after the end")
            }
        }

        // Waiting for a distant event.
        RecordingMidiDevice().let { device ->
            val distant = song { track { channel(0) { note(60, duration = EIGHTH, absoluteTime = 60 * EIGHTH) } } }
            liveTransportOn(distant, device, clock = clock).use { transport ->
                transport.seek(1.seconds)
                awaitUntil("the seek should settle") { !transport.isSettling && device.messages.containsAll(silencing) }
                assertIdle(clock, "with the next event 14 s away")
            }
        }
    }

    @Test
    fun `however late a wait wakes, the driver wakes no earlier than about a Windows timer tick before a note`() {
        // The first wait (the intro) seems to the driver to wake far too late, as a stalled machine would make it.
        val clock = OversleptClock(oversleep = 200.milliseconds)
        val device = RecordingMidiDevice()
        val received = timed(device, clock)
        liveTransportOn(steadyNotes(EARLY_WAKE_NOTES), device, clock = clock).use {
            awaitUntil("all $EARLY_WAKE_NOTES notes should have been sent") {
                received.count { it.isNoteOn } == EARLY_WAKE_NOTES
            }
        }

        // Where the driver woke from a wait: a read after a while with none (its polls are a millisecond apart).
        val wakes = clock.reads.zipWithNext().filter { (before, after) -> after.real - before.real >= WAIT_GAP }
            .map { (_, wake) -> wake.reading }
        val earlyBy = received.filter { it.isNoteOn }.drop(1).map { note ->
            note.at - wakes.last { it <= note.at }
        }
        assertTrue(
            earlyBy.sorted()[earlyBy.size / 2] < MOST_EARLY_WAKE,
            "Once a wait has woken late, the driver wakes that much early for each note and polls until it is due, " +
                "but by no more than about a Windows timer tick (16 ms), or dense music would keep it polling; it " +
                "woke this early before the notes: $earlyBy",
        )
    }

    /** Watches the driver for a while, and fails if it read the clock more than a handful of times: it was awake. */
    private fun assertIdle(clock: CountingClock, state: String) {
        val before = clock.readsByOthers
        watchFor(IDLE_WINDOW) {}
        val reads = clock.readsByOthers - before
        assertTrue(
            reads <= MOST_IDLE_READS,
            "The driver should sleep $state, but read the clock $reads times in $IDLE_WINDOW",
        )
    }

    @Test
    fun `a command wakes a sleeping driver well within a frame`() {
        // Asleep for good, while paused.
        RecordingMidiDevice().let { device ->
            val received = timed(device)
            liveTransportOn(steadyNotes(240), device).use { transport ->
                transport.pause()
                awaitUntil("pausing should silence the device") { received.size >= silencing.size }
                assertWakesPromptly(transport, received)
            }
        }
        // Asleep until a distant event.
        RecordingMidiDevice().let { device ->
            val received = timed(device)
            val distant = song { track { channel(0) { note(60, duration = EIGHTH, absoluteTime = 240 * EIGHTH) } } }
            liveTransportOn(distant, device).use { transport -> assertWakesPromptly(transport, received) }
        }
    }

    /**
     * Seeks [transport] a few times, each once its driver has gone back to sleep, timing how long each takes to reach
     * the device (a seek starts by silencing it). The median must be well within a frame.
     */
    private fun assertWakesPromptly(transport: LiveTransport, received: List<Received>) {
        val delays = (1..WAKES).map { seek ->
            awaitUntil("the last seek should settle") { !transport.isSettling }
            val before = received.size
            watchFor(SETTLE_WINDOW) {} // Let the driver go back to sleep.
            val commandedAt = MonotonicClock.System.now()
            transport.seek(seek.seconds)
            awaitUntil("seeking should reach the device") { received.size > before }
            received[before].at - commandedAt
        }
        assertTrue(
            delays.sorted()[delays.size / 2] < FRAME / 2,
            "A command should wake the driver well within a frame (${FRAME / 2}), but took $delays",
        )
    }

    @Test
    fun `seeks from several threads at once land at the last, with no doubled or stuck notes`() {
        val device = RecordingMidiDevice()
        liveTransportOn(steadyNotes(240), device).use { transport ->
            seekFromSeveralThreadsAtOnce(transport)
            val target = 30.seconds
            thread { transport.seek(target) }.join()

            awaitUntil("the transport should play on from the last seek") { transport.position > target + 1.seconds }
            val afterLastSeek = device.sent.drop(device.sent.indexOfLast { it.message == LAST_OF_SILENCING } + 1)
            val firstNote = afterLastSeek.first { it.message.startsWith("noteOn") }
            assertTrue(
                firstNote.position >= target && firstNote.position < target + TOLERANCE,
                "The music should carry on from the last seek, $target, but its first note was at ${firstNote.position}",
            )
            assertNoDoubledOrStuckNotes(device.messages)
        }
    }

    @Test
    fun `seeks from several threads at once while paused land at the last, and play nothing`() {
        val device = RecordingMidiDevice()
        liveTransportOn(steadyNotes(240), device).use { transport ->
            transport.seek(5.seconds)
            awaitUntil("the transport should play from the first seek") { transport.position > 6.seconds }
            val beforePause = device.messages.size
            transport.pause()
            // A note due just before the pause may still go out before it; the pause is its silencing.
            awaitUntil("pausing should silence the device") {
                LAST_OF_SILENCING in device.messages.drop(beforePause)
            }
            val pausedFrom = beforePause + device.messages.drop(beforePause).indexOf(LAST_OF_SILENCING) + 1
            seekFromSeveralThreadsAtOnce(transport)
            val target = 30.seconds
            thread { transport.seek(target) }.join()

            awaitUntil("the last seek should settle") { !transport.isSettling }
            assertEquals(target, transport.position, "A seek while paused should land at the last target")
            assertFalse(transport.isPlaying, "Seeking while paused should stay paused")
            watchFor(SETTLE_WINDOW) {
                assertEquals(target, transport.position, "Paused, the position should stay at the last seek")
            }
            val sentWhilePaused = device.messages.drop(pausedFrom)
            assertTrue(sentWhilePaused.none { it.startsWith("noteOn") }, "Nothing should play while paused")
        }
    }

    /** Has a few threads seek [transport] to random places, many times each, all at once. */
    private fun seekFromSeveralThreadsAtOnce(transport: LiveTransport) {
        val start = CountDownLatch(1)
        val seekers = (1..SEEKERS).map { seeker ->
            thread {
                val random = Random(seeker)
                start.await()
                repeat(SEEKS_EACH) { transport.seek((random.nextDouble() * 50).seconds) }
            }
        }
        start.countDown()
        seekers.forEach { it.join() }
    }

    /**
     * Fails if a note is struck again while still sounding (doubled), or if more than one note is still sounding at
     * the end of [messages] (stuck: [steadyNotes] never has two at once). Silencing stops everything sounding.
     */
    private fun assertNoDoubledOrStuckNotes(messages: List<String>) {
        val sounding = mutableSetOf<String>()
        messages.forEach { message ->
            val note = message.substringAfter(' ').substringBefore(" velocity")
            when {
                message.startsWith("noteOn") -> assertTrue(sounding.add(note), "Note $note was struck twice")
                message.startsWith("noteOff") -> sounding.remove(note)
                message.endsWith("controller=120 value=0") -> sounding.clear()
            }
        }
        assertTrue(sounding.size <= 1, "Only the current note should be sounding, but $sounding are")
    }

    @Test
    fun `with a slow device, the position holds at the seek target until the catch-up is out, then moves on`() {
        val device = RecordingMidiDevice()
        val received = CopyOnWriteArrayList<Received>()
        val isSlow = AtomicBoolean(false)
        val gate = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        device.onReceive = {
            if (isSlow.get() && it.startsWith("controlChange")) { // The catch-up's messages, not the notes.
                blocked.countDown()
                gate.await()
            }
            received += Received(MonotonicClock.System.now(), it)
        }
        liveTransportOn(steadyNotes(240), device).use { transport ->
            transport.seek(Duration.ZERO)
            awaitUntil("the song should start") { transport.position > 0.5.seconds }
            val target = 10.seconds
            isSlow.set(true)
            transport.seek(target)
            assertTrue(blocked.await(10, TimeUnit.SECONDS), "The seek should reach the device")

            watchFor(SLOW_DEVICE_HOLD) {
                assertEquals(target, transport.position, "The position should hold at the target during the catch-up")
                assertTrue(transport.isSettling, "The transport should be settling during the catch-up")
            }
            isSlow.set(false)
            val releasedAt = MonotonicClock.System.now()
            gate.countDown()

            awaitUntil("the music should carry on") { received.count { it.isNoteOn && it.at > releasedAt } >= 2 }
            val (atTarget, next) = received.filter { it.isNoteOn && it.at > releasedAt }
            assertEquals("noteOn ch=0 note=64 velocity=100", atTarget.message, "The note at the target comes first")
            val nextAfterRelease = next.at - releasedAt
            assertTrue(
                nextAfterRelease > 0.25.seconds - TOLERANCE,
                "The next note is due 0.25 s after the target, so should come about 0.25 s after the catch-up is " +
                    "out, but came $nextAfterRelease after: the position ran on during the catch-up",
            )
        }
    }

    @Test
    fun `close from the driver's own thread returns, silences the devices and ends the thread`() {
        val device = RecordingMidiDevice()
        lateinit var transport: LiveTransport
        val driver = AtomicReference<Thread>()
        val closeReturned = CountDownLatch(1)
        device.onReceive = { message ->
            if (message.startsWith("noteOn") && driver.compareAndSet(null, Thread.currentThread())) {
                transport.close()
                closeReturned.countDown()
            }
        }
        transport = liveTransportOn(steadyNotes(240), device)
        transport.seek((-0.05).seconds)

        assertTrue(closeReturned.await(1, TimeUnit.SECONDS), "Close from the driver's thread should return at once")
        awaitUntil("the driver's thread should end") { !driver.get().isAlive }
        assertEquals(1, device.closeCount, "The device should be closed once")
        assertEquals(silencing, device.messages.takeLast(silencing.size), "The device should be silenced last")
        transport.close()
        assertEquals(1, device.closeCount, "Closing again should do nothing")
    }

    @Test
    fun `close from another thread returns once the devices are silenced and the thread has ended`() {
        val device = RecordingMidiDevice()
        val driver = driverThreadOf(device)
        val transport = liveTransportOn(steadyNotes(240), device)
        transport.seek(1.seconds)
        awaitUntil("the seek should reach the device") { driver.get() != null }

        thread { transport.close() }.join()

        assertFalse(driver.get().isAlive, "The driver's thread should have ended")
        assertEquals(1, device.closeCount, "The device should be closed")
        assertEquals(silencing, device.messages.takeLast(silencing.size), "The device should be silenced last")
    }

    @Test
    fun `close from two threads at the same time returns on both, and closes once`() {
        val device = RecordingMidiDevice()
        val driver = driverThreadOf(device)
        val transport = liveTransportOn(steadyNotes(240), device)
        transport.seek(1.seconds)
        awaitUntil("the seek should settle") { !transport.isSettling && driver.get() != null }
        val silencedBefore = device.messages.count { it == LAST_OF_SILENCING }

        val start = CountDownLatch(1)
        val closers = (1..2).map { thread { start.await(); transport.close() } }
        start.countDown()
        closers.forEach { it.join(10_000) }

        assertTrue(closers.none { it.isAlive }, "Both closes should return")
        assertFalse(driver.get().isAlive, "The driver's thread should have ended")
        assertEquals(1, device.closeCount, "The device should be closed once")
        assertEquals(silencedBefore + 1, device.messages.count { it == LAST_OF_SILENCING }, "Silenced once")
        assertEquals(silencing, device.messages.takeLast(silencing.size), "The device should be silenced last")
    }

    @Test
    fun `close returns even if a device has hung`() {
        val device = RecordingMidiDevice()
        val gate = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        val transport = liveTransportOn(steadyNotes(240), device)
        try {
            device.onReceive = {
                blocked.countDown()
                gate.await()
            }
            transport.seek(1.seconds)
            assertTrue(blocked.await(10, TimeUnit.SECONDS), "The seek should reach the device")

            val closer = thread { transport.close() }
            closer.join(10_000)
            assertFalse(closer.isAlive, "Close should return although the device has hung")
        } finally {
            gate.countDown()
        }
        awaitUntil("once the device recovers, the transport should close it") { device.closeCount == 1 }
    }

    @Test
    fun `time comes from the monotonic clock, not real time passing`() {
        val clock = ManualClock()
        val device = RecordingMidiDevice()
        liveTransportOn(steadyNotes(4), device, clock = clock).use { transport ->
            transport.seek((-0.1).seconds)
            awaitUntil("the seek should settle") { !transport.isSettling }
            watchFor(SETTLE_WINDOW) {
                assertEquals((-0.1).seconds, transport.position, "With the clock stopped, the position stays put")
            }
            assertTrue(device.messages.none { it.startsWith("noteOn") }, "With the clock stopped, nothing falls due")

            clock.time += 0.2.seconds
            assertEquals(0.1.seconds, transport.position, "The position moves exactly as far as the clock")
            awaitUntil("the first note should be sent") { device.messages.any { it.startsWith("noteOn") } }
            assertEquals(0.1.seconds, device.sent.first { it.message.startsWith("noteOn") }.position)
        }
    }

    @Test
    fun `a live transport made paused holds at the start of its intro until played`() {
        val clock = ManualClock()
        val device = RecordingMidiDevice()
        liveTransportOn(
            steadyNotes(4),
            device,
            clock = clock,
            options = TransportOptions(
                startsPaused = true,
            ),
        ).use { transport ->
            clock.time += 5.seconds
            watchFor(SETTLE_WINDOW) {
                assertEquals((-2).seconds, transport.position, "While paused it should hold at the start of the intro")
            }
            assertFalse(transport.isPlaying, "A transport made paused should report that it is paused")
            assertEquals(emptyList(), device.messages, "Nothing should be sent before it is played")

            transport.play()
            clock.time += 2.1.seconds
            assertEquals(0.1.seconds, transport.position, "Once played, it should move from the start of the intro")
            awaitUntil("the first note should be sent once played") {
                device.messages.any { it.startsWith("noteOn") }
            }
        }
    }

    /** Where [device] will put the thread that first sends to it after this. */
    private fun driverThreadOf(device: RecordingMidiDevice): AtomicReference<Thread> {
        val driver = AtomicReference<Thread>()
        device.onReceive = { driver.compareAndSet(null, Thread.currentThread()) }
        return driver
    }

    /** Calls [check] every millisecond or so for [window] of real time. */
    private fun watchFor(window: Duration, check: () -> Unit) {
        val start = TimeSource.Monotonic.markNow()
        while (start.elapsedNow() < window) {
            check()
            LockSupport.parkNanos(1.milliseconds.inWholeNanoseconds)
        }
    }

    /** The system's monotonic clock, counting how often it is read from threads other than the one that made it. */
    private class CountingClock : MonotonicClock {
        private val owner = Thread.currentThread()
        private val reads = AtomicInteger()

        val readsByOthers: Int
            get() = reads.get()

        override fun now(): Duration {
            if (Thread.currentThread() !== owner) reads.incrementAndGet()
            return MonotonicClock.System.now()
        }
    }

    /**
     * The system's monotonic clock, except that the first time it is read after a pause of [WAIT_GAP] or more by a
     * thread other than the one that made it (the driver, waking from a wait), it jumps ahead by [oversleep] for good:
     * to the driver, that wait woke [oversleep] late. It records every such read.
     */
    private class OversleptClock(private val oversleep: Duration) : MonotonicClock {
        private val owner = Thread.currentThread()

        @Volatile
        private var offset = Duration.ZERO

        /** A read: the system clock's time, and what this clock read then. */
        data class Read(val real: Duration, val reading: Duration)

        /** Every read from threads other than the one that made it, oldest first. */
        val reads = CopyOnWriteArrayList<Read>()

        override fun now(): Duration {
            val real = MonotonicClock.System.now()
            if (Thread.currentThread() !== owner) {
                val previous = reads.lastOrNull()
                if (offset == Duration.ZERO && previous != null && real - previous.real >= WAIT_GAP) offset = oversleep
                reads += Read(real, real + offset)
            }
            return real + offset
        }
    }

    /** A clock that only moves when the test moves it. */
    private class ManualClock : MonotonicClock {
        @Volatile
        var time: Duration = Duration.ZERO

        override fun now(): Duration = time
    }

    private val Received.isNoteOn: Boolean
        get() = message.startsWith("noteOn")

    private companion object {
        /** Every control change that silences a device: sustain off and All Sound Off on all 16 channels. */
        val silencing: List<String> = (0..15).flatMap {
            listOf("controlChange ch=$it controller=64 value=0", "controlChange ch=$it controller=120 value=0")
        }

        /** The last message of [silencing]. */
        val LAST_OF_SILENCING = silencing.last()

        /** How long the idle test watches for the driver waking. */
        val IDLE_WINDOW = 300.milliseconds

        /** The most clock reads allowed in [IDLE_WINDOW]: a driver waking every millisecond would make ~300. */
        const val MOST_IDLE_READS = 3

        /** A short while to let things settle, or to watch that they stay put. */
        val SETTLE_WINDOW = 100.milliseconds

        /** How long the slow device takes to take the catch-up. */
        val SLOW_DEVICE_HOLD = 400.milliseconds

        /** How many times the wake test wakes the driver. */
        const val WAKES = 5

        /** How many threads seek at once, and how many times each. */
        const val SEEKERS = 4
        const val SEEKS_EACH = 25


        /** An eighth note in ticks: a quarter of a second at 120 BPM. */
        const val EIGHTH = 48

        /** How far real time may stray from what is due: wide for a busy machine, tight next to the bugs' errors. */
        val TOLERANCE = 50.milliseconds

        /**
         * How far one note may stray from what is due in the timing test: a thread stalled on a busy machine (macOS CI
         * runners stall for ~100 ms). The typical note is held to [TYPICAL_TOLERANCE], which a wrong clock breaks.
         */
        val STALL_TOLERANCE = 150.milliseconds

        /** How far real time may typically (in the median) stray from what is due. */
        val TYPICAL_TOLERANCE = 8.milliseconds

        /** How many notes the timing test plays. */
        const val NOTES = 8

        /** How many notes the early-wake test plays: the early wake it learns fades over a second or two. */
        const val EARLY_WAKE_NOTES = 6

        /** A gap between clock reads that only a wait makes: the driver's polls are about a millisecond apart. */
        val WAIT_GAP = 20.milliseconds

        /**
         * The most the driver may typically wake early before a note: a Windows timer tick (about 16 ms), with room
         * for a busy machine. Allowed to grow to 50 ms, it would poll for over three times as long.
         */
        val MOST_EARLY_WAKE = 25.milliseconds
    }
}
