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

import com.jme3.app.Application
import com.jme3.app.state.AbstractAppState
import com.jme3.app.state.AppState
import com.jme3.app.state.AppStateManager
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.PlaybackManager
import org.wysko.midis2jam2.record.FixedStepTimer
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SongSource
import org.wysko.midis2jam2.starter.DesktopShell
import org.wysko.midis2jam2.starter.ShellOptions
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig.Companion.DEFAULT_MIDI_DEVICE
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.RecordingOutput
import org.wysko.midis2jam2.testing.SceneFootprint
import org.wysko.midis2jam2.testing.SessionReports
import org.wysko.midis2jam2.testing.garbageSong
import org.wysko.midis2jam2.testing.songFile
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The tracer for the session rebuild: one song played from start to finish through a [PerformanceSession] in the
 * [DesktopShell], booted on jME's headless context with nothing but the launch request.
 *
 * The song goes in as MIDI bytes, through the real load step; it plays on a frame-stepped transport over a recording
 * device, with a fixed-step timer, so it runs as fast as the machine can draw frames. What comes out is what a launcher
 * and the user would see: the reports (song 0 started, then finished once), the running scene (the band and its
 * managers up), the device's messages, and nothing of the song left attached once it has ended.
 *
 * A run with nothing to play (a song that can't be read, an output that can't be opened) ends in the load step, before
 * any window would open, with the failure reported and then finished.
 */
class PerformanceSessionTest {

    @Test
    fun `one song plays through the session in the headless desktop shell and finishes once after its outro`() {
        val song = MidiFixtures.singleProgram(program = 0, noteCount = 4)
        val output = RecordingOutput()
        val reports = SessionReports()
        val session = PerformanceSession(
            request(songFile("song.mid", song), output, reports)
        )

        assertTrue(session.load(), "The song should load, so the window opens; the reports were ${reports.events}")
        assertEquals(1, output.openedFor, "The output should be opened once, for the song's one MIDI port")

        val shell = DesktopShell(session, ShellOptions(isWindowed = false, timer = FixedStepTimer(FPS), frameRate = 0))
        val watch = SongWatch(session).also(shell.stateManager::attach)
        reports.onSongStarted = { watch.attachedInOrder = SceneFootprint.attachedStatesInOrder(shell) }
        reports.onFinished = {
            watch.leftAttached = watch.everything().filter(shell.stateManager::hasState).map { it.javaClass.simpleName }
            watch.rootLeftAttached = watch.performance?.root?.parent != null
            watch.transportFinishedAtEnd = output.transport.isFinished
        }

        shell.launch()
        try {
            if (!reports.awaitFinished(RUN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                fail("The session never reported finished; the reports were ${reports.events}")
            }
        } finally {
            stopBounded(shell)
        }

        assertEquals(
            listOf("started 0", "finished"),
            reports.events,
            "Song 0 should be reported started, then finished exactly once and last"
        )
        assertTrue(watch.transportFinishedAtEnd, "Finished should come once the outro has played out")
        val bandProgress = reports.bandProgress.map { (_, progress) -> progress }
        assertEquals(
            setOf(0),
            reports.bandProgress.map { (index, _) -> index }.toSet(),
            "The progress should be for the only song",
        )
        assertEquals(bandProgress.sorted(), bandProgress, "The band's progress should never go backwards")
        assertEquals(1f, bandProgress.last(), "The band's progress should end complete")
        assertEquals(
            bandProgress.size,
            reports.progressBeforeStart,
            "All of the band's progress should be reported before the song is reported started"
        )

        val performance = checkNotNull(watch.performance) { "The session never had a song playing" }
        assertTrue(performance.instruments.isNotEmpty(), "The song's band should have been built")
        assertTrue(watch.sawEverythingUp, "The performance and every manager should have been attached and initialised")
        assertTrue(watch.managers.any { it is PlaybackManager }, "The song's managers should include its playback")
        assertEquals(
            watch.everything(),
            watch.attachedInOrder.filter { it in watch.everything() },
            "By the time the song started, the performance should have been attached, then its managers"
        )

        val notesPlayed = output.device.messages.filter { it.startsWith("noteOn") }
        assertEquals(
            (60..63).map { "noteOn ch=0 note=$it velocity=100" },
            notesPlayed,
            "The device should have been sent the song's four notes"
        )
        assertEquals(1, output.device.closeCount, "The device should be closed once, by the session's transport")

        assertEquals(emptyList(), watch.leftAttached, "Nothing of the song should be attached once it has ended")
        assertFalse(watch.rootLeftAttached, "The song's root node should be detached once it has ended")
    }

    @Test
    fun `a song that can't be read is reported, and the run finishes before any window opens`() {
        val output = RecordingOutput()
        val reports = SessionReports()
        val session = PerformanceSession(request(garbageSong("garbage.mid"), output, reports))

        assertFalse(session.load(), "Nothing can be played, so no window should open")
        assertEquals(
            listOf("failed UnreadableSong #0: The MIDI file \"garbage.mid\" couldn't be read.", "finished"),
            reports.events,
        )
        assertNull(output.openedFor, "The output shouldn't be opened when there is nothing to play")
    }

    @Test
    fun `an output that can't be opened is reported, and the run finishes before any window opens`() {
        val output = RecordingOutput(RecordingMidiDevice().apply { failsToOpen = true })
        val reports = SessionReports()
        val song = MidiFixtures.singleProgram(program = 0)
        val session = PerformanceSession(request(songFile("song.mid", song), output, reports))

        assertFalse(session.load(), "The output can't be opened, so no window should open")
        assertEquals(
            listOf("failed Output: The MIDI device \"$DEFAULT_MIDI_DEVICE\" couldn't be opened.", "finished"),
            reports.events,
        )
    }

    private fun request(song: SongSource, output: RecordingOutput, reports: SessionReports) = LaunchRequest(
        songs = listOf(song),
        config = PerformanceConfig(),
        mode = PerformanceMode.Play,
        output = output,
        listener = reports,
    )

    /**
     * Watches the session's song from the engine's own frames: which song is playing, and whether it was ever wholly
     * up (the performance and every manager attached and initialised).
     */
    private class SongWatch(private val session: PerformanceSession) : AbstractAppState() {
        var performance: PerformanceManager? = null
        var managers: List<BaseManager> = emptyList()
        var sawEverythingUp = false
        var attachedInOrder: List<AppState> = emptyList()
        var leftAttached: List<String> = listOf("(never read)")
        var rootLeftAttached = true
        var transportFinishedAtEnd = false

        private lateinit var stateManager: AppStateManager

        fun everything(): List<AppState> = listOfNotNull(performance) + managers

        override fun initialize(stateManager: AppStateManager, app: Application) {
            super.initialize(stateManager, app)
            this.stateManager = stateManager
        }

        override fun update(tpf: Float) {
            val song = session.song ?: return
            performance = song.performance
            managers = song.managers
            if (everything().all { it.isInitialized && stateManager.hasState(it) }) sawEverythingUp = true
        }
    }

    private companion object {
        const val FPS = 60
        const val RUN_TIMEOUT_SECONDS = 180L
        const val STOP_TIMEOUT_MILLIS = 15_000L

        /** Stops the shell and waits for its engine to end, without ever blocking forever. */
        fun stopBounded(shell: DesktopShell) {
            val stopper = Thread({ runCatching { shell.stop(true) } }, "session-test-stop")
            stopper.isDaemon = true
            stopper.start()
            stopper.join(STOP_TIMEOUT_MILLIS)
        }
    }
}
