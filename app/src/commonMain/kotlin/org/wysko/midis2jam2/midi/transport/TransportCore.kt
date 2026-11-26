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
import org.wysko.kmidi.midi.event.MidiEvent
import org.wysko.kmidi.midi.event.SysexEvent
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.manager.OUTRO
import org.wysko.midis2jam2.midi.CHANNELS_PER_PORT
import org.wysko.midis2jam2.midi.PortedEvent
import org.wysko.midis2jam2.midi.portedEventsInPlayOrder
import org.wysko.midis2jam2.midi.system.MidiPorts
import kotlin.time.Duration

/**
 * The [Transport] itself: the song's timeline and the sending of its events, with no threads and no clock of its own.
 *
 * Nothing happens until it is told time has passed: [advance] moves the position and sends every event that is then
 * due, and [nextEventDue] says when the next one will be, so a driver knows when to come back. Drivers move it with
 * real time: [LiveTransport] on its own thread, sleeping for [timeUntilNextWork]; [FrameSteppedTransport] once per
 * frame. It is not thread-safe: one thread at a time.
 *
 * Every event a device can play (channel messages and system exclusive) is sent, to its port's device in [ports], in
 * the order [portedEventsInPlayOrder] gives. Meta events (tempo, lyrics, end of track, ...) are never sent, so they
 * don't count as events here: the last event is the last one a device hears.
 *
 * It opens the devices in [ports] when created, and closes them on [close]. Before each song plays, from the start of
 * its intro, it runs [device preparation][DevicePreparation] as the [options] say: when created, on every loop if
 * looping, and on every [swapSong]. No event is sent until the preparation is done. A [seek] sends a
 * [catch-up][CatchUp] instead, which runs the same preparation.
 *
 * A device that throws costs only the message it threw on: every send is guarded, the failure is reported to the
 * options' `onError` (by default, logged), and playback, seeks and the other devices carry on. After [close], commands
 * do nothing.
 *
 * It starts playing at once, unless the options say it starts paused: then it holds at the start of the intro until
 * [play]ed (the preparation's reset still goes out at once, and its wait passes once playing), so a performance can
 * start its clock only once the band is on screen.
 */
class TransportCore(
    sequence: TimeBasedSequence,
    rawPorts: MidiPorts,
    private val options: TransportOptions = TransportOptions(),
) : Transport {
    /** Every send goes through these: a device that fails costs the message that failed, and nothing else. */
    private val ports: MidiPorts = rawPorts.guarded(options.onError)

    override var position: Duration = -INTRO
        private set

    override var visualOffset: Duration = Duration.ZERO

    override var duration: Duration = sequence.duration
        private set

    override var isPlaying: Boolean = !options.startsPaused
        private set

    override var isSettling: Boolean = false
        private set

    override val isFinished: Boolean
        get() = position >= end

    private val end: Duration
        get() = duration + OUTRO

    /** The events to send, with their times worked out once (the tempo map is slow to read). */
    private var events: List<ScheduledEvent> = scheduledEvents(sequence)

    /** The index in [events] of the next to send. */
    private var nextEvent = 0

    private val devicePreparation = DevicePreparation(options.preparation, ports)

    private val catchUp = CatchUp(options.preparation, ports, devicePreparation)

    /** Whether the catch-up for the last seek has been started (it is started by the next [advance] after a seek). */
    private var isCatchUpStarted = false

    /** Whether [close] has been called: from then on, every command is ignored. */
    private var isClosed = false

    init {
        ports.open()
        devicePreparation.start()
    }

    /** The position at which the next event is due, or null if every event has been sent. */
    val nextEventDue: Duration?
        get() = events.getOrNull(nextEvent)?.time

    /**
     * How much time can pass before the transport next has something to do: an event falls due, a wait after a reset
     * ends, or the end is reached. ZERO when a seek's catch-up is waiting to start; null when nothing will happen until
     * a command, because it is paused, finished or closed. A driver can sleep this long.
     */
    val timeUntilNextWork: Duration?
        get() = when {
            isClosed -> null
            isSettling -> if (isCatchUpStarted) catchUp.waitLeft ?: Duration.ZERO else Duration.ZERO
            !isPlaying || isFinished -> null
            else -> {
                val preparationWait = devicePreparation.waitLeft
                // Nothing is sent until the preparation is done, so an event due before then is not work yet.
                val eventDue = nextEventDue
                    ?.takeIf { preparationWait == null }
                    ?.let { (it - position).coerceAtLeast(Duration.ZERO) }
                listOfNotNull(end - position, preparationWait, eventDue).min()
            }
        }

    /**
     * Moves the position on by [elapsed] (no further than the end), and sends every event due by then: those whose
     * time is at or before the new position. If that reaches the end and the transport is looping, it starts again
     * from the start of the intro. While paused, time doesn't pass: nothing moves and nothing is sent.
     *
     * After a [seek], it first [settles][isSettling]: the first call sends the catch-up (paused or not) and the
     * position moves only by the time left over once all of it is out.
     */
    fun advance(elapsed: Duration) {
        require(!elapsed.isNegative()) { "Time only moves forward, but $elapsed passed." }
        if (isClosed) return
        val playing = if (isSettling) settle(elapsed) ?: return else elapsed
        if (!isPlaying) return
        position = (position + playing).coerceAtMost(end)
        devicePreparation.advance(playing)
        if (!devicePreparation.isRunning) {
            while (nextEvent < events.size && events[nextEvent].time <= position) {
                ports.dispatch(events[nextEvent++].event)
            }
        }
        if (options.isLooping && isFinished) startFromIntro()
    }

    /**
     * Brings the synth to the seek target, holding the position there: the first step after a seek starts the
     * catch-up (the time before it doesn't count, as the position was held), and later steps let its wait pass.
     *
     * @return The part of [elapsed] left once the catch-up is out, for the position to move by; null while it isn't.
     */
    private fun settle(elapsed: Duration): Duration? {
        val left = if (isCatchUpStarted) {
            catchUp.advance(elapsed)
        } else {
            startCatchUp()
            Duration.ZERO
        }
        if (catchUp.isRunning) return null
        isSettling = false
        return left
    }

    /**
     * Silences what is sounding, then starts the catch-up to the state at the [position] (from the events before it),
     * and takes up sending from the first event at or after it. At or past the end of the song (where a seek past the
     * end of the outro lands), the music has stopped: there is nothing to catch up to and nothing more to send.
     */
    private fun startCatchUp() {
        isCatchUpStarted = true
        silence()
        if (position >= duration) {
            nextEvent = events.size
            return
        }
        nextEvent = events.indexOfFirst { it.time >= position }.takeIf { it >= 0 } ?: events.size
        catchUp.start(before = events.subList(0, nextEvent).map { it.event }, song = events.map { it.event })
    }

    /** Goes back to the start of the intro, with nothing sent yet, and prepares the devices again. */
    private fun startFromIntro() {
        position = -INTRO
        nextEvent = 0
        isSettling = false
        catchUp.cancel()
        devicePreparation.start()
    }

    override fun play() {
        if (isClosed || isPlaying) return
        isPlaying = true
        restoreSustain()
    }

    override fun pause() {
        if (isClosed || !isPlaying) return
        isPlaying = false
        silence()
    }

    /**
     * Moves the position to [position] (or where [seekTarget] says it lands) at once, and settles: the catch-up is sent
     * on the next [advance], and the position holds there until it is out. Seeks before the catch-up starts collapse
     * into the last; a seek during one starts it again for the new target. Seeking while paused stays paused.
     */
    override fun seek(position: Duration) {
        if (isClosed) return
        this.position = seekTarget(position, duration)
        isSettling = true
        isCatchUpStarted = false
        catchUp.cancel()
    }

    override fun swapSong(sequence: TimeBasedSequence) {
        if (isClosed) return
        duration = sequence.duration
        events = scheduledEvents(sequence)
        startFromIntro()
    }

    /**
     * Silences every device (the same as pausing does, even if already paused), closes the ports, and ends the
     * transport: later commands do nothing. Closing again does nothing. Not safe to call from another thread while
     * the transport is being advanced (the live driver makes it so).
     */
    override fun close() {
        if (isClosed) return
        isClosed = true
        catchUp.cancel()
        isSettling = false
        silence()
        ports.close()
    }

    /**
     * Makes every device go quiet at once: sustain off, so the pedal holds nothing, and All Sound Off, which cuts the
     * notes and the reverb tails too, on every channel of every device in use.
     */
    private fun silence() {
        ports.distinctDevices.forEach { device ->
            for (channel in 0 until CHANNELS_PER_PORT) {
                device.sendControlChangeMessage(channel, Controller.SUSTAIN_PEDAL, 0)
                device.sendControlChangeMessage(channel, Controller.ALL_SOUND_OFF, 0)
            }
        }
    }

    /**
     * Puts the sustain pedal back as it is at the [position], after [silence] let it up: pressed down again on each
     * channel where it is down in the [state][SynthState] the events sent so far leave the synth in, the same state a
     * catch-up restores (so Reset All Controllers or a reset SysEx since it was pressed has let it up).
     */
    private fun restoreSustain() {
        SynthState(events.subList(0, nextEvent).map { it.event }, ports).sustainPedals.forEach { (key, value) ->
            if (value >= Controller.PEDAL_DOWN_THRESHOLD) {
                key.device.sendControlChangeMessage(key.channel, Controller.SUSTAIN_PEDAL, value)
            }
        }
    }

    private class ScheduledEvent(val time: Duration, val event: PortedEvent)

    private companion object {
        fun scheduledEvents(sequence: TimeBasedSequence): List<ScheduledEvent> =
            sequence.smf.portedEventsInPlayOrder()
                .filter { it.event is MidiEvent || it.event is SysexEvent }
                .map { ScheduledEvent(sequence.getTimeOf(it.event), it) }
    }
}
