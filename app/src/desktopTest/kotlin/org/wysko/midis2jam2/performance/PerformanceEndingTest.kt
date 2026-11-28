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

package org.wysko.midis2jam2.performance

import com.jme3.app.state.AbstractAppState
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SongSource
import org.wysko.midis2jam2.starter.DesktopShell
import org.wysko.midis2jam2.starter.ShellOptions
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.RecordingOutput
import org.wysko.midis2jam2.testing.SessionReports
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.midiBytes
import org.wysko.midis2jam2.testing.songFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * However a performance ends, it ends once and cleanly: the song playing is torn down on the engine thread, the
 * transport is closed once (which silences every channel of the device and closes it), no further song starts, and the
 * session reports finished exactly once, last. A crash on the engine thread ends it the same way, in a playlist too,
 * and is reported as the engine stopping, in the app's own words, with what was thrown.
 *
 * Each way of ending is tried at a different point of the run: during the intro, mid-song, in the outro, between the
 * songs of a playlist, and before the window opens (during the load, or after it), where the load goes no further and
 * no window opens.
 */
class PerformanceEndingTest {

    @Test
    @Spec("app.performance.crash-reported-and-closed", "app.performance.ends-once")
    fun `a crash mid-song is reported as the engine stopping, and ends the run once`() {
        HeadlessPerformance.start(MidiFixtures.longSong(), fixedStepFps = FPS).use { performance ->
            val engineThread = performance.onEngineThread { Thread.currentThread() }
            moveToMidSong(performance)
            val crash = IllegalStateException("A frame went wrong")

            crashNextFrame(performance, crash)

            val failure = assertFailsWith<AssertionError>("The test should still fail with the engine's exception") {
                performance.awaitEnd()
            }
            assertSame(crash, failure.cause, "The harness should fail the test with what the engine thread threw")
            assertEquals(
                listOf(ENGINE_STOPPED to crash),
                performance.reportedErrors.map { it.message to it.cause },
                "The crash should be reported once, as the engine stopping, with what was thrown",
            )
            assertEndedOnce(performance, engineThread, started = listOf(0))
        }
    }

    @Test
    @Spec("app.performance.crash-reported-and-closed")
    fun `a crash mid-song ends a playlist too, and the next song never starts`() {
        val songs = listOf(MidiFixtures.longSong(), MidiFixtures.singleProgram(program = 0))
        HeadlessPerformance.start(songs, fixedStepFps = FPS).use { performance ->
            val engineThread = performance.onEngineThread { Thread.currentThread() }
            moveToMidSong(performance)
            val crash = IllegalStateException("A frame went wrong")

            crashNextFrame(performance, crash)

            assertFailsWith<AssertionError> { performance.awaitEnd() }
            assertEquals(
                listOf(ENGINE_STOPPED to crash),
                performance.reportedErrors.map { it.message to it.cause },
                "The crash should be reported once, as the engine stopping",
            )
            assertEndedOnce(performance, engineThread, started = listOf(0))
        }
    }

    @Test
    @Spec("app.performance.ends-once")
    fun `stopping during the intro, from another thread, ends the run once`() {
        HeadlessPerformance.start(MidiFixtures.longSong(), fixedStepFps = FPS).use { performance ->
            val engineThread = performance.onEngineThread { Thread.currentThread() }

            // From the test's thread, as the renderer child's parent or the app would: twice, as ending may be asked
            // for more than once.
            performance.app.stop()
            performance.app.stop()
            performance.awaitEnd()

            assertTrue(
                performance.timeOnEachFrame.last() < Duration.ZERO,
                "The run should have ended during the intro, but its last frame was at ${performance.timeOnEachFrame.last()}",
            )
            assertEndedOnce(performance, engineThread, started = listOf(0))
        }
    }

    @Test
    @Spec("app.performance.ends-once")
    fun `asking to close the window mid-song ends the run once`() {
        HeadlessPerformance.start(MidiFixtures.longSong(), fixedStepFps = FPS).use { performance ->
            val engineThread = performance.onEngineThread { Thread.currentThread() }
            moveToMidSong(performance)

            // What jME does when the window's close button is pressed.
            performance.app.enqueue(Runnable { performance.app.requestClose(false) })
            performance.awaitEnd()

            assertEndedOnce(performance, engineThread, started = listOf(0))
        }
    }

    @Test
    @Spec("app.performance.ends-once")
    fun `the window closing in the outro ends the run once`() {
        HeadlessPerformance.start(MidiFixtures.singleProgram(program = 0), fixedStepFps = FPS).use { performance ->
            val engineThread = performance.onEngineThread { Thread.currentThread() }
            val duration = performance.onEngineThread {
                performance.performance.playback.run {
                    seek(duration + 1.seconds)
                    duration
                }
            }
            performance.awaitFrames(2)

            // The window closed: the engine stops without the shell being asked to.
            performance.app.context.destroy(false)
            performance.awaitEnd()

            assertTrue(
                performance.timeOnEachFrame.last() > duration,
                "The run should have ended in the outro, but its last frame was at ${performance.timeOnEachFrame.last()}",
            )
            assertEndedOnce(performance, engineThread, started = listOf(0))
        }
    }

    @Test
    @Spec("app.performance.ends-once")
    fun `stopping between songs ends the run once, and no further song starts`() {
        val songs = List(3) { MidiFixtures.singleProgram(program = 0) }
        HeadlessPerformance.start(songs, fixedStepFps = FPS).use { performance ->
            val engineThread = performance.onEngineThread { Thread.currentThread() }
            val first = performance.performance
            // As the session moves on to the second song, before it has drawn a frame.
            performance.onSongStarted = { performance.app.stop() }

            performance.playOutSong()

            assertNotAttached(performance, first)
            assertEndedOnce(performance, engineThread, started = listOf(0, 1))
        }
    }

    @Test
    @Spec("app.performance.ends-once")
    fun `ending while the songs load stops the load there, and no window opens`() {
        val reading = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val secondRead = CountDownLatch(1)
        val output = RecordingOutput()
        val reports = SessionReports()
        val session = PerformanceSession(
            request(
                songs = listOf(
                    SongSource("first.mid") {
                        reading.countDown()
                        ended.await(WAIT_SECONDS, TimeUnit.SECONDS)
                        midiBytes(MidiFixtures.singleProgram(program = 0))
                    },
                    SongSource("second.mid") {
                        secondRead.countDown()
                        midiBytes(MidiFixtures.singleProgram(program = 0))
                    },
                ),
                output = output,
                reports = reports,
            )
        )
        var loaded: Boolean? = null
        val loader = thread(name = "load") { loaded = session.load() }

        assertTrue(reading.await(WAIT_SECONDS, TimeUnit.SECONDS), "The load should have started reading")
        session.end()
        ended.countDown()
        loader.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))

        assertEquals(false, loaded, "A run ended during its load should have nothing to open a window for")
        assertEquals(1L, secondRead.count, "The load should go no further than the song it was reading")
        assertNull(output.openedFor, "The output should never be opened")
        assertEquals(listOf("finished"), reports.events, "The run should report finished once, and nothing else")
        assertWindowNeverOpens(session, reports)
    }

    @Test
    @Spec("app.performance.ends-once")
    fun `ending while the output opens closes it once it is open, and no window opens`() {
        val opening = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val recording = RecordingOutput()
        val output = PerformanceOutput { portCount ->
            opening.countDown()
            ended.await(WAIT_SECONDS, TimeUnit.SECONDS)
            recording.open(portCount)
        }
        val reports = SessionReports()
        val session = PerformanceSession(
            request(listOf(songFile("song.mid", MidiFixtures.singleProgram(program = 0))), output, reports)
        )
        var loaded: Boolean? = null
        val loader = thread(name = "load") { loaded = session.load() }

        assertTrue(opening.await(WAIT_SECONDS, TimeUnit.SECONDS), "The load should have started opening the output")
        session.end()
        assertEquals(emptyList(), reports.events, "Finished should wait for the output, so it can be closed first")
        ended.countDown()
        loader.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))

        assertEquals(false, loaded, "A run ended during its load should have nothing to open a window for")
        assertEquals(1, recording.device.closeCount, "The output opened for the run should be closed once")
        assertEquals(listOf("finished"), reports.events, "The run should report finished once, and nothing else")
        assertWindowNeverOpens(session, reports)
    }

    @Test
    @Spec("app.performance.ends-once")
    fun `ending once the songs have loaded, before the window opens, closes the output and opens no window`() {
        val output = RecordingOutput()
        val reports = SessionReports()
        val session = PerformanceSession(
            request(listOf(songFile("song.mid", MidiFixtures.singleProgram(program = 0))), output, reports)
        )
        assertTrue(session.load(), "The song should load")

        session.end()
        session.end()

        assertEquals(1, output.device.closeCount, "The output opened for the run should be closed once")
        assertEquals(listOf("finished"), reports.events, "The run should report finished once, and nothing else")
        assertWindowNeverOpens(session, reports)
    }

    /** Launches a shell for an [ended][PerformanceSession.end] [session]: it opens no window, and reports nothing more. */
    private fun assertWindowNeverOpens(session: PerformanceSession, reports: SessionReports) {
        val shell = DesktopShell(session, ShellOptions(isWindowed = false))
        shell.launch()
        assertNull(shell.context, "No window (nor headless context) should open for a run that has ended")
        shell.stop(true)
        assertEquals(listOf("finished"), reports.events, "Nothing more should be reported once the run has finished")
    }

    /**
     * The run has ended once, cleanly: finished reported once, on the [engineThread] (where the song was torn down);
     * only the [started] songs started; the song torn down; the device closed once, after being silenced.
     */
    private fun assertEndedOnce(performance: HeadlessPerformance, engineThread: Thread, started: List<Int>) {
        assertEquals(1, performance.finishedReports, "The run should report finished exactly once")
        assertSame(engineThread, performance.finishedOn, "The run should be ended (and its song torn down) on the engine thread")
        assertEquals(started, performance.startedSongs, "No further song should start once the run has ended")
        assertNotAttached(performance, performance.performance)
        assertEquals(1, performance.output.closeCount, "The transport should be closed once, which closes the device")
        assertEquals(
            SILENCE,
            performance.output.messages.takeLast(SILENCE.size),
            "Closing the transport should silence every channel last",
        )
    }

    /** [song]'s performance and band are no longer attached: it has been torn down. */
    private fun assertNotAttached(performance: HeadlessPerformance, song: PerformanceManager) {
        assertFalse(performance.app.stateManager.hasState(song), "The song's performance should be detached")
        assertNull(song.root.parent, "The song's band should be taken off the scene")
    }

    /** Moves the song to its middle and lets a couple of frames play there. */
    private fun moveToMidSong(performance: HeadlessPerformance) {
        performance.onEngineThread { performance.performance.playback.run { seek(duration / 2) } }
        performance.awaitFrames(2)
    }

    /** Attaches an app state (with jME's own API) whose update throws [crash], so the engine's next frame fails. */
    private fun crashNextFrame(performance: HeadlessPerformance, crash: Exception) {
        performance.onEngineThread {
            performance.app.stateManager.attach(
                object : AbstractAppState() {
                    override fun update(tpf: Float) = throw crash
                }
            )
        }
    }

    private fun request(songs: List<SongSource>, output: PerformanceOutput, reports: SessionReports) = LaunchRequest(
        songs = songs,
        config = PerformanceConfig(),
        mode = PerformanceMode.Play,
        output = output,
        listener = reports,
    )

    private companion object {
        const val FPS = 60
        const val WAIT_SECONDS = 30L

        /** The engine stopping, in the app's own words. */
        const val ENGINE_STOPPED = "The 3D engine stopped unexpectedly."

        /** What closing the transport sends last: the sustain pedal up and All Sound Off, on every channel. */
        val SILENCE = (0 until 16).flatMap {
            listOf("controlChange ch=$it controller=64 value=0", "controlChange ch=$it controller=120 value=0")
        }

    }
}
