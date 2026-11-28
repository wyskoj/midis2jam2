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
import com.jme3.asset.plugins.ClasspathLocator
import org.wysko.midis2jam2.record.FixedStepTimer
import org.wysko.midis2jam2.session.FailureKind
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.starter.DesktopShell
import org.wysko.midis2jam2.starter.ShellOptions
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.RecordingOutput
import org.wysko.midis2jam2.testing.SessionReports
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.garbageSong
import org.wysko.midis2jam2.testing.songFile
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The session moves between the songs of a run when it is asked to (next and previous), the way a playlist's buttons
 * and keys will: through the real swap in the headless desktop shell, on one transport.
 *
 * A request made from inside a song (a manager's input handler) must take effect between frames, since it tears that
 * song down. Songs whose band can't be built are skipped in the direction of travel, made to fail the way
 * [BadSongsTest] does (the asset manager can't find a model, see [ModelBlockingLocator]).
 */
class SongNavigationTest {

    @Test
    @Spec("queue.next-and-previous")
    fun `next moves to the next song on the same transport, and previous moves back`() {
        HeadlessPerformance.start(songs(3)).use { run ->
            val transport = run.transport
            val first = run.performance

            run.navigate { run.session.next() }

            assertEquals(listOf(0, 1), run.startedSongs)
            assertNotSame(first, run.performance, "The next song should be on a performance of its own")
            assertSame(transport, run.transport, "The songs should share one transport")
            assertEquals(1, run.session.position)
            run.onEngineThread {
                assertFalse(run.app.stateManager.hasState(first), "The song left should be torn down")
                assertTrue(run.app.stateManager.hasState(run.performance), "The song moved to should be attached")
            }

            run.navigate { run.session.previous() }

            assertEquals(listOf(0, 1, 0), run.startedSongs, "Previous should go back one song")
            assertEquals(0, run.session.position)
            assertEquals("fixture-1.mid", run.performance.fileName)
            assertEquals(0, run.output.closeCount, "The device should stay open")
            assertEquals(0, run.finishedReports)
            run.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("queue.previous-at-first-replays")
    fun `previous at the first song plays it again from the start`() {
        HeadlessPerformance.start(songs(2)).use { run ->
            val first = run.performance
            run.onEngineThread { run.transport.seek(1.seconds) }

            run.navigate { run.session.previous() }

            assertEquals(listOf(0, 0), run.startedSongs, "The first song should start again")
            assertNotSame(first, run.performance)
            assertEquals(0, run.session.position)
            run.onEngineThread {
                assertTrue(run.transport.position < 1.seconds, "The song should be back at its intro")
            }
            assertEquals(0, run.finishedReports)
            run.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("queue.next-at-last-ends")
    fun `next at the last song finishes the run`() {
        HeadlessPerformance.start(songs(2)).use { run ->
            run.navigate { run.session.next() }
            run.navigate { run.session.next() }

            assertEquals(1, run.finishedReports, "The run should finish once")
            assertEquals(listOf(0, 1), run.startedSongs, "No song should start after the last")
            assertEquals(1, run.output.closeCount, "The device should be closed once, at the end")
            run.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("queue.navigation-skips-unbuildable")
    fun `next skips a song whose band can't be built and goes on to the one after`() {
        HeadlessPerformance.start(songs(3)).use { run ->
            val blocking = BandBlocker(run, failures = 1)

            run.navigate {
                blocking.start()
                run.session.next()
            }

            assertEquals(listOf(0, 2), run.startedSongs, "Song 1 should have been skipped")
            assertEquals(listOf(1), blocking.failedSongs)
            assertEquals(2, run.session.position)
            assertEquals("fixture-3.mid", run.performance.fileName)
            run.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("queue.navigation-skips-unbuildable")
    fun `previous skips a song whose band can't be built and goes on to the one before`() {
        HeadlessPerformance.start(songs(3)).use { run ->
            run.navigate { run.session.next() }
            run.navigate { run.session.next() }
            val blocking = BandBlocker(run, failures = 1)

            run.navigate {
                blocking.start()
                run.session.previous()
            }

            assertEquals(listOf(0, 1, 2, 0), run.startedSongs, "Song 1 should have been skipped going back")
            assertEquals(listOf(1), blocking.failedSongs)
            assertEquals(0, run.session.position)
            run.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("queue.navigation-skips-unbuildable")
    fun `previous replays the current song when no earlier song's band can be built`() {
        HeadlessPerformance.start(songs(2)).use { run ->
            run.navigate { run.session.next() }
            val blocking = BandBlocker(run, failures = 1)

            run.navigate {
                blocking.start()
                run.session.previous()
            }

            assertEquals(listOf(0, 1, 1), run.startedSongs, "The song should be replayed")
            assertEquals(listOf(0), blocking.failedSongs)
            assertEquals(1, run.session.position)
            assertEquals(0, run.finishedReports)
            run.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("queue.next-and-previous")
    fun `a request made from a manager's update takes effect between frames`() {
        HeadlessPerformance.start(songs(2)).use { run ->
            val first = run.performance
            val seen = CopyOnWriteArrayList<String>()
            val handler = object : AbstractAppState() {
                @Volatile
                var armed = false

                override fun update(tpf: Float) {
                    if (!armed) return
                    armed = false
                    first.navigation.next()
                    seen += if (run.session.song?.performance === first) "still on song 0" else "already moved"
                }
            }
            run.onEngineThread { run.app.stateManager.attach(handler) }

            run.navigate { handler.armed = true }

            assertEquals(listOf("still on song 0"), seen, "The song should still be up when the handler returns")
            assertEquals(listOf(0, 1), run.startedSongs)
            run.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("app.run-state.outlives-songs")
    fun `run-level state is the same for every song of the run`() {
        class Flag(var isOn: Boolean = false)
        HeadlessPerformance.start(songs(2)).use { run ->
            val firstSeen = run.performance.run.getOrPut { Flag() }
            firstSeen.isOn = true

            run.navigate { run.session.next() }
            val secondSeen = run.performance.run.getOrPut { Flag() }

            assertSame(firstSeen, secondSeen, "The next song should find the run's state, not make its own")
            assertTrue(secondSeen.isOn)
            run.navigate { run.session.previous() }
            assertSame(firstSeen, run.performance.run.getOrPut { Flag() })
        }
    }

    @Test
    @Spec("queue.position-and-count")
    fun `the position and count are over the songs that loaded`() {
        val firstStarted = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val reports = SessionReports()
        reports.onSongStarted = { (if (reports.startedSongs.size == 1) firstStarted else secondStarted).countDown() }
        val session = PerformanceSession(
            LaunchRequest(
                songs = listOf(
                    garbageSong("broken.mid"),
                    midi("a.mid", FIRST),
                    midi("b.mid", SECOND),
                ),
                config = PerformanceConfig(),
                mode = PerformanceMode.Play,
                output = RecordingOutput(),
                listener = reports,
            )
        )
        assertTrue(session.load())
        val shell = DesktopShell(session, ShellOptions(isWindowed = false, timer = FixedStepTimer(FPS), frameRate = 0))
        try {
            shell.launch()
            assertTrue(firstStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            fun onEngine(block: () -> Unit) = shell.enqueue(Callable { block() }).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)

            onEngine {
                assertEquals(2, session.songCount, "The song that couldn't be read shouldn't count")
                assertEquals(0, session.position)
                session.next()
            }
            assertTrue(secondStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            onEngine { assertEquals(1, session.position) }
            assertEquals(
                listOf(1, 2),
                reports.startedSongs,
                "The songs started should carry their places in the request",
            )
        } finally {
            val stopper = Thread({ runCatching { shell.stop(true) } }, "navigation-test-stop").apply { isDaemon = true }
            stopper.start()
            stopper.join(STOP_TIMEOUT_MILLIS)
        }
    }

    private fun songs(count: Int) =
        List(count) { MidiFixtures.singleProgram(program = 0, noteCount = 2, note = FIRST + it * STEP) }

    private fun midi(name: String, firstNote: Int) =
        songFile(name, MidiFixtures.singleProgram(program = 0, noteCount = 2, note = firstNote))

    /**
     * Makes the next [failures] bands fail to build: [start] (on the engine thread) takes the models away from the
     * asset manager, and they come back as soon as that many failures have been reported, so the song after is built.
     */
    private class BandBlocker(run: HeadlessPerformance, private var failures: Int) {
        private val assetManager = run.app.assetManager
        val failedSongs = CopyOnWriteArrayList<Int>()

        init {
            run.onFailure = { failure ->
                if (failure.kind == FailureKind.Band) {
                    failure.songIndex?.let(failedSongs::add)
                    if (--failures == 0) ModelBlockingLocator.modelsBlocked = false
                }
            }
        }

        fun start() {
            assetManager.unregisterLocator("/", ClasspathLocator::class.java)
            assetManager.registerLocator("/", ModelBlockingLocator::class.java)
            ModelBlockingLocator.modelsBlocked = true
            assetManager.clearCache()
        }
    }

    private companion object {
        const val FIRST = 60
        const val SECOND = 70
        const val STEP = 10
        const val FPS = 60
        const val TIMEOUT_SECONDS = 180L
        const val STOP_TIMEOUT_MILLIS = 15_000L
    }
}
