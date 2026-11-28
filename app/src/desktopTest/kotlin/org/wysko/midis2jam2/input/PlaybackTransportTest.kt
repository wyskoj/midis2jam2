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

package org.wysko.midis2jam2.input

import com.jme3.app.state.AbstractAppState
import com.jme3.input.KeyInput
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.PlaybackSettings.MidiSpecificationResetSettings.MidiSpecification
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.instrument.algorithmic.Collector
import org.wysko.midis2jam2.manager.CollectorsManager.Companion.registerCollector
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.manager.OUTRO
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.PlaybackManager
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.InputHarness
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.withMidiSpecificationReset
import org.wysko.midis2jam2.testing.withSynthesizer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The performance runs on the transport: its keys reach the transport, the band's time is the transport's position,
 * and a queue plays every song on the one transport.
 *
 * Before the transport, the band kept a clock of its own beside the old MIDI engine's, and the play/pause test only
 * checked a flag, so the music could start early or keep sounding while paused with no test noticing. These look at
 * what the MIDI output actually received.
 */
class PlaybackTransportTest {

    @Test
    @Spec("playback.pause.silences-everything", "playback.play-pause")
    fun `space pauses the transport and silences the synth, and space again plays on`() {
        withPlayback(MidiFixtures.longSong()) { performance, input, playback ->
            performance.output.clear()

            input.tap(KeyInput.KEY_SPACE)

            assertFalse(performance.onEngineThread { performance.transport.isPlaying }, "Space did not pause the transport")
            assertTrue(
                performance.output.messages.containsAll(silencing),
                "Pausing should silence the synth (sustain off and All Sound Off on every channel), but it got " +
                    performance.output.messages,
            )
            val whilePaused = performance.output.messages
            input.frames(SETTLE_FRAMES)
            assertEquals(whilePaused, performance.output.messages, "Nothing should be sent while paused")

            input.tap(KeyInput.KEY_SPACE)

            assertTrue(performance.onEngineThread { performance.transport.isPlaying }, "Space did not play on")
            assertTrue(playback.isPlaying, "Playback should say it is playing")
            input.framesUntil("the song should sound again once playing") {
                performance.output.messages.drop(whilePaused.size).any { it.startsWith("noteOn") }
            }
        }
    }

    @Test
    @Spec("playback.seek.restores-synth-state", "playback.seek.forward", "playback.seek.backward", "playback.restart")
    fun `the seek keys move the transport, which brings the synth to where they land`() {
        withPlayback(MidiFixtures.longSongSwitchingProgram(first = PIANO, second = ORGAN)) { performance, input, playback ->
            input.tap(KeyInput.KEY_SPACE)
            performance.onEngineThread { playback.seek(MidiFixtures.LONG_SONG_SWITCH - 5.seconds) }
            input.frames(SETTLE_FRAMES)

            performance.output.clear()
            input.tap(KeyInput.KEY_RIGHT)
            input.frames(SETTLE_FRAMES)
            assertLanded(performance, MidiFixtures.LONG_SONG_SWITCH + 5.seconds, ORGAN, "Right, past the switch")

            performance.output.clear()
            input.tap(KeyInput.KEY_LEFT)
            input.frames(SETTLE_FRAMES)
            assertLanded(performance, MidiFixtures.LONG_SONG_SWITCH - 5.seconds, PIANO, "Left, back before the switch")

            performance.output.clear()
            input.tap(KeyInput.KEY_HOME)
            input.frames(SETTLE_FRAMES)
            assertLanded(performance, Duration.ZERO, PIANO, "Home")
        }
    }

    /**
     * After a seek by [key] while paused, the transport is at [position], settled, and the synth was silenced and
     * given [program], the instrument for there.
     */
    private fun assertLanded(performance: HeadlessPerformance, position: Duration, program: Int, key: String) {
        val (landed, settling) = performance.onEngineThread {
            performance.transport.position to performance.transport.isSettling
        }
        assertEquals(position, landed, "$key should have moved the transport to $position")
        assertFalse(settling, "$key's seek should have settled")
        val sent = performance.output.messages
        assertTrue(sent.containsAll(silencing), "$key's seek should silence the synth first, but it got $sent")
        assertEquals(
            "programChange ch=0 program=$program",
            sent.lastOrNull { it.startsWith("programChange") },
            "$key's seek should leave the synth on the instrument for $position",
        )
    }

    @Test
    fun `the band's time on every frame is the transport's position, less the visual offset`() {
        withPlayback(MidiFixtures.longSong()) { performance, input, playback ->
            val first = readings(performance, input, playback)
            first.forEach { (time, position) ->
                assertEquals(position, time, "The band's time should be the transport's position")
            }
            assertTrue(first.last().first > first.first().first, "The band's time should move while playing")

            performance.onEngineThread { performance.transport.visualOffset = 0.25.seconds }
            input.frames(1)

            readings(performance, input, playback).forEach { (time, position) ->
                assertEquals(position - 0.25.seconds, time, "The band should be the visual offset behind the transport")
            }
        }
    }

    /**
     * The performance ticks the band itself here, as it does on screen, and a [TickProbe] joins the band to hear what
     * it is ticked with. Each frame, that should be the frame's reading of the transport: read before anything ticks,
     * not left over from the frame before (as it would be if the playback read it in its own update, after the band).
     */
    @Test
    fun `on every frame the band is ticked with the time read from the transport at the start of that frame`() {
        val song = MidiFixtures.longSong()
        HeadlessPerformance.start(song, fixedStepFps = FIXED_FPS, ticksInstruments = true).use { performance ->
            val frames = performance.onEngineThread {
                val probe = TickProbe(performance.performance)
                joinBand(performance.performance, probe)
                FrameTicks(probe, performance.performance.playback).also(performance.app.stateManager::attach)
            }
            performance.awaitFrames(FIXED_FPS)
            val ticks = performance.onEngineThread { frames.ticks.toList() }

            assertTrue(
                ticks.map { (_, read) -> read }.distinct().size > FIXED_FPS / 2,
                "The clock should have started moving, but read ${ticks.map { (_, read) -> read }}",
            )
            ticks.forEachIndexed { frame, (ticked, read) ->
                assertEquals(
                    read,
                    ticked,
                    "On frame $frame the transport read $read, and the band should have been ticked with that",
                )
            }
        }
    }

    /** An instrument that plays nothing, and keeps the time it was last ticked with. */
    private class TickProbe(context: PerformanceManager) : Instrument(context) {
        var lastTicked: Duration? = null

        override fun tick(time: Duration, delta: Duration) {
            lastTicked = time
        }

        override fun calculateVisibility(time: Duration): Boolean = false
    }

    /** After each frame, records what [probe] was ticked with (null if it wasn't) and the time [playback] read. */
    private class FrameTicks(private val probe: TickProbe, private val playback: PlaybackManager) : AbstractAppState() {
        val ticks = mutableListOf<Pair<Duration?, Duration>>()

        override fun postRender() {
            ticks += probe.lastTicked to playback.time
            probe.lastTicked = null
        }
    }

    /**
     * Adds [instrument] to [performance]'s band, which the instrument assignment builds from the song with no way in
     * for a test's own instrument; so it is set by reflection, between frames.
     */
    private fun joinBand(performance: PerformanceManager, instrument: Instrument) {
        PerformanceManager::class.java.getDeclaredField("band").apply {
            isAccessible = true
            set(performance, performance.instruments + instrument)
        }
    }

    /**
     * The band's time (as the instruments get it) and the transport's position, read together on several frames.
     * Both are read between frames, when nothing moves either.
     */
    private fun readings(
        performance: HeadlessPerformance,
        input: InputHarness,
        playback: PlaybackManager,
    ): List<Pair<Duration, Duration>> = List(5) {
        input.frames(2)
        performance.onEngineThread {
            assertEquals(playback.time, performance.performance.time, "The instruments should get the playback's time")
            playback.time to performance.transport.position
        }
    }

    @Test
    @Spec("playback.pause.during-intro-stays-in-sync")
    fun `pausing and resuming during the intro keeps the band and the music together, the first note sounding at the start`() {
        withPlayback(MidiFixtures.longSong()) { performance, input, playback ->
            val pausedAt = performance.onEngineThread { performance.transport.position }
            assertTrue(pausedAt < Duration.ZERO, "The test should pause during the intro, but the song was at $pausedAt")

            input.tap(KeyInput.KEY_SPACE)
            input.frames(SETTLE_FRAMES)
            val (held, bandWhilePaused) = performance.onEngineThread { performance.transport.position to playback.time }
            assertTrue(held < Duration.ZERO, "Pausing in the intro should hold it, but the song was at $held")
            input.frames(SETTLE_FRAMES)
            assertEquals(
                held to bandWhilePaused,
                performance.onEngineThread { performance.transport.position to playback.time },
                "Neither the music nor the band should move while paused in the intro",
            )
            assertFalse(performance.output.messages.any { it.startsWith("noteOn") }, "No note should sound in the intro")

            input.tap(KeyInput.KEY_SPACE)
            readings(performance, input, playback).forEach { (time, position) ->
                assertEquals(position, time, "After resuming, the band's time should still be the music's position")
            }
            input.framesUntil("the first note should sound once the intro has played out") {
                performance.output.messages.any { it.startsWith("noteOn") }
            }

            val firstNote = performance.output.sent.first { it.message.startsWith("noteOn") }
            assertTrue(firstNote.position >= Duration.ZERO, "The first note sounded early, at ${firstNote.position}")
            assertTrue(
                firstNote.position < 0.5.seconds,
                "The first note should sound as the song starts, but it sounded at ${firstNote.position}",
            )
        }
    }

    @Test
    @Spec("playback.queue.next-starts-at-intro")
    fun `a queue plays each song on its one open transport, from the start of its intro after device preparation`() {
        val settings = AppSettings()
            .withMidiSpecificationReset {
                copy(isSendSpecificationResetMessage = true, midiSpecification = MidiSpecification.GeneralStandard)
            }
            .withSynthesizer { copy(isUseReverb = false) }
        val next = MidiFixtures.singleProgram(program = ORGAN)
        val queue = listOf(MidiFixtures.longSong(), next)
        HeadlessPerformance.start(queue, settings, fixedStepFps = FIXED_FPS).use { performance ->
            val input = InputHarness(performance)
            input.frames(SETTLE_FRAMES)
            val transport = performance.transport
            val first = performance.performance

            // Into the first song's outro, where nothing more of it is sent once its catch-up has gone out; then the
            // outro plays out and the queue moves on by itself.
            performance.onEngineThread { first.playback.seek(first.playback.duration + OUTRO - 1.seconds) }
            input.framesUntil("the first song should have caught up after the seek") {
                performance.onEngineThread { !performance.transport.isSettling }
            }
            performance.onEngineThread { performance.output.clear() }
            input.framesUntil("the next song's first note should be sent") {
                performance.output.messages.any { it.startsWith("noteOn") }
            }

            val playback = performance.performance.playback
            assertNotSame(first, performance.performance, "The next song should be played on a performance of its own")
            assertEquals(listOf(0, 1), performance.startedSongs, "The next song's start should be reported")
            assertSame(transport, performance.transport, "The queue should play every song on its one transport")
            assertTrue(performance.output.isOpen, "The queue should keep the MIDI device open between songs")
            assertEquals(0, performance.output.closeCount, "The queue should not close the MIDI device between songs")
            assertEquals(next.duration, performance.onEngineThread { performance.transport.duration })
            assertEquals(next.duration, playback.duration, "The next song's playback should be of the next song")

            val sent = performance.output.sent
            val reset = sent.indexOfFirst { it.message == GS_RESET }
            assertTrue(reset >= 0, "The next song should start with the reset, but the device got $sent")
            assertEquals(-INTRO, sent[reset].position, "The reset should go out at the start of the next song's intro")
            val effects = sent.withIndex().filter { it.value.message.endsWith("controller=91 value=0") }
            assertEquals(16, effects.size, "Reverb should be turned off on every channel for the next song")
            effects.forEach { (index, effect) ->
                assertTrue(index > reset, "Reverb off should follow the reset")
                assertTrue(effect.position >= -INTRO + 50.milliseconds, "Reverb off should wait after the reset")
            }
            val firstNote = sent.indexOfFirst { it.message.startsWith("noteOn") }
            assertTrue(firstNote > effects.last().index, "The song should only start after the device preparation")
            assertTrue(sent[firstNote].position >= Duration.ZERO, "The song should start after its intro")
            assertEquals(
                "programChange ch=0 program=$ORGAN",
                sent.lastOrNull { it.message.startsWith("programChange") }?.message,
                "The next song's own events should be the ones sent",
            )
            performance.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("playback.loop.prepares-devices")
    fun `a looping performance goes back to the start of its intro at the end, and prepares the synth again`() {
        val settings = AppSettings().withMidiSpecificationReset {
            copy(isSendSpecificationResetMessage = true, midiSpecification = MidiSpecification.GeneralStandard)
        }
        withPlayback(MidiFixtures.singleProgram(program = PIANO), settings, isLooping = true) { performance, input, playback ->
            val band = SeekRecordingCollector()
            val nearTheEnd = playback.duration + OUTRO - 0.1.seconds
            performance.onEngineThread {
                performance.performance.registerCollector(band)
                playback.seek(nearTheEnd)
                // Between frames, so nothing of the loop can have been sent yet.
                performance.output.clear()
            }

            input.framesUntil("the performance should go back to its intro at the end") {
                performance.onEngineThread { playback.time } < Duration.ZERO
            }

            assertTrue(playback.isPlaying, "A loop should carry on playing")
            assertEquals(listOf(nearTheEnd, -INTRO), band.seeks, "The band should go back to the start of the intro too")
            assertEquals(
                listOf(RecordingMidiDevice.Sent(-INTRO, GS_RESET)),
                performance.output.sent.filter { it.message.startsWith("data") },
                "Each loop should start with the reset, at the start of the intro",
            )
            input.framesUntil("the song should play again") {
                performance.output.messages.any { it.startsWith("noteOn") }
            }
        }
    }

    /** Stands in for an instrument's note collector, recording each time the band is moved to a new time. */
    private class SeekRecordingCollector : Collector<Unit> {
        val seeks: MutableList<Duration> = CopyOnWriteArrayList()

        override fun seek(time: Duration) {
            seeks += time
        }

        override fun peek(): Unit? = null

        override fun prev(): Unit? = null
    }

    private companion object {
        const val SETTLE_FRAMES = 12

        /** A frame rate for a performance whose clock moves by a fixed step each frame, as a recording's does. */
        const val FIXED_FPS = 60

        /** How many frames to wait for something before giving up: ten seconds' worth. */
        const val MOST_FRAMES = 600

        const val PIANO = 0
        const val ORGAN = 19

        const val GS_RESET = "data f0 41 10 42 12 40 0 7f 0 41 f7"

        /** What pausing or seeking sends first: sustain off and All Sound Off, on every channel. */
        val silencing: List<String> = (0..15).flatMap {
            listOf("controlChange ch=$it controller=64 value=0", "controlChange ch=$it controller=120 value=0")
        }

        /** Runs frames until [condition] holds, failing with [message] if it doesn't within [MOST_FRAMES]. */
        fun InputHarness.framesUntil(message: String, condition: () -> Boolean) {
            repeat(MOST_FRAMES) {
                if (condition()) return
                frames(1)
            }
            if (!condition()) fail("After $MOST_FRAMES frames: $message")
        }

        fun withPlayback(
            sequence: TimeBasedSequence,
            settings: AppSettings = AppSettings(),
            isLooping: Boolean = false,
            block: (HeadlessPerformance, InputHarness, PlaybackManager) -> Unit,
        ) {
            HeadlessPerformance.start(sequence, settings, isLooping = isLooping).use { performance ->
                val input = InputHarness(performance)
                input.frames(SETTLE_FRAMES)

                val playback = assertNotNull(
                    performance.app.stateManager.getState(PlaybackManager::class.java),
                    "No playback manager was attached"
                )
                block(performance, input, playback)
                performance.throwIfEngineFailed()
            }
        }
    }
}
