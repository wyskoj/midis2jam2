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

@file:Suppress("TooGenericExceptionCaught")

package org.wysko.midis2jam2.midi.fluidsynth

import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import java.io.File
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.math.roundToInt

/**
 * FluidSynth playing a song's MIDI ports: a [FluidSynth] for each of [portCount] ports, so a reset or a rhythm-part
 * message on one port only changes that port's channels, as with Gervill. Their audio is added together, limited and
 * made 16-bit stereo by [render].
 *
 * **Timing.** A message sent to one of the [ports] doesn't reach its synthesizer straight away. [stamp] gives it the
 * frame of audio it belongs at, and [render] plays it at exactly that frame, cutting its rendering short there. Live
 * playback stamps by the sound device's clock (see [LiveAudio]), so every message is heard the same time after it is
 * sent; a recording stamps by the song's time. Stamps never go backwards, so a message is never played before one
 * sent ahead of it. A message stamped for audio already rendered plays at the start of the next render, and is
 * counted in [lateMessages].
 *
 * **Threads.** Messages may be sent from any thread. [render] is called from one thread at a time. [close] may be
 * called from any thread, any number of times: it runs the [beforeClose] actions (which stop the audio thread), waits
 * for a render in progress, and frees the synthesizers. Messages after that are dropped and renders give silence.
 *
 * Throws [org.wysko.midis2jam2.session.SoundbankLoadException] if [soundbank] can't be loaded; any synthesizers
 * already made are freed first.
 */
internal class FluidSynthEngine(
    api: FluidSynthApi,
    portCount: Int,
    soundbank: File?,
    settings: FluidSynthSettings,
    private val stamp: () -> Long,
) : AutoCloseable {
    private val synths: List<FluidSynth> = buildList {
        try {
            repeat(portCount.coerceAtLeast(1)) { add(FluidSynth(api, soundbank, settings)) }
        } catch (e: Exception) {
            forEach { it.close() }
            throw e
        }
    }

    /** The device for each MIDI port. */
    val ports: MidiPorts = MidiPorts(synths.indices.map { Port(it) })

    private class Message(val frame: Long, val order: Long, val port: Int, val apply: (FluidSynth) -> Unit)

    /** Messages sent since the last render, in the order they were sent. */
    private val incoming = ConcurrentLinkedQueue<Message>()

    /** Messages waiting for their frame, the earliest first (and in order sent, for the same frame). */
    private val due = PriorityQueue(compareBy<Message>({ it.frame }, { it.order }))

    private val stampLock = Any()
    private var lastStamp = Long.MIN_VALUE
    private var order = 0L

    private val lock = ReentrantReadWriteLock()
    private val isClosing = AtomicBoolean(false)

    @Volatile
    private var isClosed = false

    @Volatile
    private var acceptsMessages = true

    private val closeActions = CopyOnWriteArrayList<() -> Unit>()
    private val limiter = PeakLimiter(FLUIDSYNTH_SAMPLE_RATE)
    private var mix = FloatArray(0)

    /** How many frames have been rendered. */
    @Volatile
    var framesRendered: Long = 0
        private set

    /** How many messages were played later than stamped, because their frame had already been rendered. */
    val lateMessages: AtomicLong = AtomicLong()

    /** Runs [action] when the engine closes, before the synthesizers are freed. */
    fun beforeClose(action: () -> Unit) {
        closeActions += action
    }

    /** Drops every message from now on: for when nothing will render them any more. */
    fun stopAcceptingMessages() {
        acceptsMessages = false
    }

    /**
     * Renders the next [frames] frames into [out], as interleaved 16-bit stereo, playing each message at its frame.
     * After [close], silence.
     */
    fun render(out: ShortArray, frames: Int): Unit = lock.read {
        val samples = frames * FluidSynth.FLOATS_PER_FRAME
        if (isClosed) {
            out.fill(0, 0, samples)
            return
        }
        if (mix.size < samples) mix = FloatArray(samples) else mix.fill(0f, 0, samples)
        while (true) due += incoming.poll() ?: break

        val start = framesRendered
        var at = 0
        while (at < frames) {
            val now = start + at
            while (due.peek()?.let { it.frame <= now } == true) {
                val message = due.poll()
                if (message.frame < start) lateMessages.incrementAndGet()
                message.apply(synths[message.port])
            }
            val next = due.peek()?.frame
            val length = if (next != null && next < start + frames) (next - now).toInt() else frames - at
            synths.forEach { it.renderAdding(length, mix, at) }
            at += length
        }
        framesRendered = start + frames

        limiter.process(mix, frames)
        for (i in 0 until samples) {
            out[i] = (mix[i] * Short.MAX_VALUE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
    }

    /** The bank and preset playing on [channel] of [port], from the synthesizer's state (for the tests). */
    fun program(port: Int, channel: Int): Pair<Int, Int> = lock.read {
        check(!isClosed) { "Closed" }
        synths[port].program(channel)
    }

    override fun close() {
        if (!isClosing.compareAndSet(false, true)) return
        acceptsMessages = false
        closeActions.forEach { action -> runCatching(action) }
        lock.write {
            isClosed = true
            incoming.clear()
            due.clear()
            synths.forEach { it.close() }
        }
    }

    private fun send(port: Int, apply: (FluidSynth) -> Unit) {
        if (!acceptsMessages) return
        synchronized(stampLock) {
            val frame = maxOf(stamp(), lastStamp)
            lastStamp = frame
            incoming += Message(frame, order++, port, apply)
        }
    }

    /** One MIDI port: its messages go to its own synthesizer. Closing it closes the whole engine. */
    private inner class Port(private val index: Int) : MidiDevice {
        override val name: String = if (index == 0) DEVICE_NAME else "$DEVICE_NAME (port ${index + 1})"

        /** Already open: the engine opened its synthesizers when it was made. */
        override fun open() = Unit

        override fun close() = this@FluidSynthEngine.close()

        override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) =
            send(index) { it.noteOn(channel, note, velocity) }

        override fun sendNoteOffMessage(channel: Int, note: Int) = send(index) { it.noteOff(channel, note) }

        override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) =
            send(index) { it.controlChange(channel, controller, value) }

        override fun sendProgramChangeMessage(channel: Int, program: Int) =
            send(index) { it.programChange(channel, program) }

        override fun sendPitchBendMessage(channel: Int, pitch: Int) = send(index) { it.pitchBend(channel, pitch) }

        override fun sendChannelPressureMessage(channel: Int, pressure: Int) =
            send(index) { it.channelPressure(channel, pressure) }

        override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) =
            send(index) { it.keyPressure(channel, note, pressure) }

        override fun sendData(data: ByteArray) {
            val copy = data.copyOf()
            send(index) { it.systemExclusive(copy) }
        }
    }

    companion object {
        /** The name FluidSynth's devices go by. */
        const val DEVICE_NAME: String = "FluidSynth"
    }
}
