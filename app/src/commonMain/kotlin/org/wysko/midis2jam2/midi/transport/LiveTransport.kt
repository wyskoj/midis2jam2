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
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.manager.OUTRO
import org.wysko.midis2jam2.midi.system.MidiPorts
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How long [LiveTransport.close] waits for the transport's thread to silence the devices and end. */
private val CLOSE_TIMEOUT = 2.seconds

/**
 * The most the transport's thread wakes early by, however late its waits have woken: about a Windows timer tick
 * (15.6 ms), which is as late as a timed wait wakes there unless the machine is struggling. So however dense the
 * music, the thread polls for at most this long before each event, and stays far from waking every millisecond.
 */
private val MAX_LATENESS = 16.milliseconds

/** How late the transport's thread assumes a timed wait wakes, until it has seen some: a Windows timer tick. */
private val INITIAL_LATENESS = MAX_LATENESS

/** The least the thread wakes early by, and how much it adds to the lateness it has seen. */
private val LATENESS_MARGIN = 1.milliseconds

/** How slowly the lateness the thread allows for falls when its waits wake on time: by 1/16 of the gap per wait. */
private const val LATENESS_DECAY = 16

/**
 * A [Transport] that plays in real time, for live playback: its own thread sends each event when it is due, timed by
 * a [clock] that only moves forward, so changing the system's time does nothing to the music.
 *
 * The thread sleeps until there is something to do (the next event falls due, a wait after a reset ends, the end is
 * reached) or a command arrives: it doesn't wake while paused, after the end, or while waiting for a distant event.
 * After the end of the outro it idles until a command or [close]. If it is looping, it starts the song again instead.
 *
 * **Threads.** Every command may be called from any thread. Commands are queued and the transport's thread carries them
 * out one at a time, in order; the readings ([position], [isPlaying], [isSettling], ...) reflect each command as soon
 * as it is called, so seeking twice in quick succession seeks from where the first one went, and only the last counts. The
 * readings never wait: they can be read from the render thread while the transport's thread is busy with a slow
 * device. The devices are only ever sent to from the transport's thread.
 *
 * **Seeks.** The catch-up is sent from the transport's thread, and the position holds at the target until all of it is
 * out, however long the devices take to take it; then the music and the position move on together from there.
 *
 * **Close.** [close] may be called from any thread, any number of times, including from a callback on the transport's
 * own thread. It silences and closes the devices and ends the thread, and never waits on itself: from another thread,
 * it returns once that is done (or after a few seconds, if a device has hung); from the transport's thread, at once,
 * with the close done as soon as the callback returns.
 *
 * Otherwise it behaves as [TransportCore] says, with the [options] as there. It starts playing, from the start of the
 * intro, as soon as it is created, unless the options say it starts paused: then it holds there until [play]ed.
 */
class LiveTransport(
    sequence: TimeBasedSequence,
    ports: MidiPorts,
    private val options: TransportOptions = TransportOptions(),
    private val clock: MonotonicClock = MonotonicClock.System,
) : Transport {

    /** The transport itself. Only ever touched from [thread], after it is created here. */
    private val core = TransportCore(sequence, ports, options)

    /** Guards [commands], [isCloseRequested] and the writing of [reading]. Never held while sending to a device. */
    private val lock = ReentrantLock()

    /** Signalled when there is a command for the thread, or it is to close. */
    private val wakeUp = lock.newCondition()

    /** The commands waiting for the thread, oldest first. */
    private val commands = ArrayDeque<TimedCommand>()

    /** Whether [close] has been called (or the thread has stopped): every command from then on is ignored. */
    private var isCloseRequested = false

    /** What the readings read: the transport's state as of the last command or the last time the thread moved it. */
    @Volatile
    private var reading: Reading

    @Volatile
    override var visualOffset: Duration = Duration.ZERO

    override val position: Duration
        get() = reading.let { if (it.isMoving) it.positionAt(clock.now()) else it.position }

    override val duration: Duration
        get() = reading.duration

    override val isPlaying: Boolean
        get() = reading.isPlaying

    override val isSettling: Boolean
        get() = reading.isSettling

    override val isFinished: Boolean
        get() = !options.isLooping && position >= reading.duration + OUTRO

    /**
     * How late a timed wait on [wakeUp] tends to wake. On Windows that is up to a timer tick (about 15.6 ms) unless
     * something has raised the timer's resolution; elsewhere well under a millisecond. Only touched by [thread].
     */
    private var lateness = INITIAL_LATENESS

    private val thread: Thread

    // Last, as it starts the thread, which reads the fields above.
    init {
        val startedAt = clock.now()
        reading = Reading.of(core, startedAt)
        thread = Thread({ drive(startedAt) }, "midis2jam2 transport").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
        }
        thread.start()
    }

    override fun play(): Unit = setPlaying(true)

    override fun pause(): Unit = setPlaying(false)

    override fun togglePlayPause(): Unit = lock.withLock { setPlaying(!reading.isPlaying) }

    private fun setPlaying(playing: Boolean) = post { now ->
        if (reading.isPlaying == playing) return@post null
        if (playing) {
            reading = reading.copy(at = now, isPlaying = true, isMoving = !reading.isSettling)
            Command.Play
        } else {
            reading = reading.copy(position = reading.positionAt(now), at = now, isPlaying = false, isMoving = false)
            Command.Pause
        }
    }

    override fun seek(position: Duration): Unit = post { now ->
        val target = seekTarget(position, reading.duration)
        reading = reading.copy(position = target, at = now, isSettling = true, isMoving = false)
        Command.Seek(position)
    }

    override fun swapSong(sequence: TimeBasedSequence): Unit = post { now ->
        reading = reading.copy(
            position = -INTRO,
            at = now,
            duration = sequence.duration,
            isSettling = false,
            isMoving = reading.isPlaying,
        )
        Command.Swap(sequence)
    }

    /**
     * Silences and closes the devices and ends the transport's thread; later commands do nothing. From another thread,
     * returns once that is done, or after [CLOSE_TIMEOUT] if a device has hung; from the transport's own thread (a
     * device or error callback), returns at once, and the close happens as soon as the callback returns.
     */
    override fun close() {
        lock.withLock {
            if (!isCloseRequested) {
                isCloseRequested = true
                reading = reading.stoppedAt(clock.now())
            }
            wakeUp.signalAll()
        }
        if (Thread.currentThread() !== thread) {
            try {
                thread.join(CLOSE_TIMEOUT.inWholeMilliseconds)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /**
     * Queues the command [change] makes, stamped with the time now, for the thread, after letting it update the
     * [reading] to show it. [change] returns null if there is nothing to do. Nothing is queued once closing.
     */
    private fun post(change: (now: Duration) -> Command?) = lock.withLock {
        if (isCloseRequested) return@withLock
        val now = clock.now()
        val command = change(now) ?: return@withLock
        commands.addLast(TimedCommand(now, command))
        wakeUp.signal()
    }

    /** The transport's thread: moves the transport with the [clock], and carries out the commands, until closed. */
    private fun drive(startedAt: Duration) {
        // The clock's reading that the transport's position is as of.
        var last = startedAt
        try {
            while (true) {
                val batch = awaitWork(last) ?: break
                for ((at, command) in batch) {
                    // Time up to a command passes before it (unless a seek is holding the position, so the seeks that
                    // arrive together collapse into the last).
                    if (!core.isSettling && at > last) {
                        core.advance(at - last)
                        last = at
                    }
                    command.applyTo(core)
                }
                val now = clock.now()
                val wasSettling = core.isSettling
                core.advance((now - last).coerceAtLeast(Duration.ZERO))
                // While settling, the position holds at the target however long the devices took to take the catch-up.
                last = if (wasSettling) clock.now() else now
                publish(last)
            }
        } catch (e: Throwable) {
            options.onError("The transport stopped playing", e)
        } finally {
            lock.withLock {
                if (!isCloseRequested) {
                    isCloseRequested = true
                    reading = Reading.of(core, last).stoppedAt(last)
                }
            }
            core.close()
        }
    }

    /**
     * Sleeps until the transport has something to do, as of [last], or a command arrives or the transport is closed.
     *
     * @return The commands that arrived, oldest first (none if it woke because something fell due); null to close.
     */
    private fun awaitWork(last: Duration): List<TimedCommand>? {
        val due = core.timeUntilNextWork?.let { last + it }
        while (true) {
            lock.lock()
            try {
                if (isCloseRequested) return null
                if (commands.isNotEmpty()) return commands.toList().also { commands.clear() }
                if (due == null) {
                    wakeUp.await()
                    continue
                }
                val left = due - clock.now()
                if (left <= Duration.ZERO) return emptyList()
                if (left > lateness) {
                    // Wake early by as much as such a wait tends to wake late, and take the rest in short sleeps.
                    val wakeAt = due - lateness
                    val timedOut = wakeUp.awaitNanos((left - lateness).inWholeNanoseconds) <= 0
                    if (timedOut) learnLateness(clock.now() - wakeAt)
                    continue
                }
            } finally {
                lock.unlock()
            }
            // The last stretch before something falls due: a timed wait on the condition would overshoot it, but a
            // short sleep is precise. Commands that arrive meanwhile are picked up within the millisecond.
            Thread.sleep(1)
        }
    }

    /** Takes in that a timed wait woke [overshoot] late: [lateness] rises at once to cover it, and falls slowly. */
    private fun learnLateness(overshoot: Duration) {
        lateness = if (overshoot + LATENESS_MARGIN > lateness) {
            (overshoot + LATENESS_MARGIN).coerceAtMost(MAX_LATENESS)
        } else {
            (lateness - (lateness - overshoot) / LATENESS_DECAY).coerceAtLeast(LATENESS_MARGIN)
        }
    }

    /** Shows the transport's state, as of the clock's reading [at], to the readings, unless a command is on its way. */
    private fun publish(at: Duration) = lock.withLock {
        if (commands.isEmpty() && !isCloseRequested) reading = Reading.of(core, at)
    }

    /** A command, and the clock's reading when it was called. */
    private data class TimedCommand(val at: Duration, val command: Command)

    private sealed interface Command {
        fun applyTo(core: TransportCore)

        data object Play : Command {
            override fun applyTo(core: TransportCore) = core.play()
        }

        data object Pause : Command {
            override fun applyTo(core: TransportCore) = core.pause()
        }

        data class Seek(val position: Duration) : Command {
            override fun applyTo(core: TransportCore) = core.seek(position)
        }

        class Swap(val sequence: TimeBasedSequence) : Command {
            override fun applyTo(core: TransportCore) = core.swapSong(sequence)
        }
    }

    /**
     * The transport's state as the readings show it: its [position] at the clock's reading [at], and whether it
     * [is moving][isMoving] with time from there (playing, and not settling).
     */
    private data class Reading(
        val position: Duration,
        val at: Duration,
        val isMoving: Boolean,
        val duration: Duration,
        val isPlaying: Boolean,
        val isSettling: Boolean,
    ) {
        /** The position at the clock's reading [now]: moved on from [position] if [isMoving], up to the end. */
        fun positionAt(now: Duration): Duration =
            if (isMoving) (position + (now - at)).coerceAtMost(duration + OUTRO) else position

        /** The same, but stopped where it is at the clock's reading [now]. */
        fun stoppedAt(now: Duration): Reading = copy(position = positionAt(now), at = now, isMoving = false)

        companion object {
            fun of(core: TransportCore, at: Duration) = Reading(
                position = core.position,
                at = at,
                isMoving = core.isPlaying && !core.isSettling && !core.isFinished,
                duration = core.duration,
                isPlaying = core.isPlaying,
                isSettling = core.isSettling,
            )
        }
    }
}
