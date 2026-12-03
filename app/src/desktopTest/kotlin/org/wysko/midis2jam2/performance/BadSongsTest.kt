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
import com.jme3.asset.AssetInfo
import com.jme3.asset.AssetKey
import com.jme3.asset.AssetLocator
import com.jme3.asset.AssetManager
import com.jme3.asset.plugins.ClasspathLocator
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.midi.transport.Transport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.record.FixedStepTimer
import org.wysko.midis2jam2.session.FailureKind
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.OpenOutput
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceOutput
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SongSource
import org.wysko.midis2jam2.session.SoundbankLoadException
import org.wysko.midis2jam2.starter.DesktopShell
import org.wysko.midis2jam2.starter.ShellOptions
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig.Companion.DEFAULT_MIDI_DEVICE
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.RecordingOutput
import org.wysko.midis2jam2.testing.SessionReports
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.garbageSong
import org.wysko.midis2jam2.testing.songFile
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A run whose songs are bad is explained, and carries on without them: through the session in the headless desktop
 * shell, the way a launcher drives it (load, then open the window only if there is something to play).
 *
 * Four failures: a song that can't be read (in a playlist, among good ones, and alone, or all of them), an output that
 * can't be opened, a soundbank that can't be loaded, and a band that can't be built. Each is reported with its own
 * kind and message and, for a song, its place in the request; a run that can't go on finishes exactly once, last; and
 * where there is nothing to play, no window opens (the shell is never launched, so it never has an engine).
 *
 * A band that can't be built is made by taking the bundled assets away from jME's own asset manager (its classpath
 * locator is unregistered and its cache cleared) just before that song's band is built, and putting them back once the
 * failure has been reported. The band loads its models through that asset manager, so what fails is the real build,
 * with no hook in production code for the test to use; the test finds the moment by wrapping the output's transport,
 * which the session swaps onto each next song just before building its band.
 */
class BadSongsTest {

    @Test
    @Spec("queue.skips-unreadable-files", "app.failures.each-kind-has-own-message")
    fun `a playlist with garbage in the middle plays the other songs and says why it skipped the one`() {
        val run = Scenario(listOf(song("a.mid", FIRST), garbageSong("broken.mid"), song("c.mid", THIRD)))

        assertTrue(run.load(), "The readable songs should load, so the window opens")
        run.play()

        assertEquals(
            listOf(
                "failed UnreadableSong #1: The MIDI file \"broken.mid\" couldn't be read. It will be skipped.",
                "started 0",
                "started 2",
                "finished",
            ),
            run.events,
            "The garbage should be reported with its place in the request, the others started with theirs, and the " +
                "run finished once, last",
        )
        assertEquals(
            listOf(FIRST, FIRST + 1, THIRD, THIRD + 1),
            run.notesPlayed(),
            "Both good songs should have been played, in order, and nothing of the garbage",
        )
        assertEquals(1, run.output.device.closeCount, "The device should be closed once, at the end")
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a playlist of only garbage reports each song and that none could be played, then finishes with no window`() {
        val run = Scenario(listOf(garbageSong("one.mid"), garbageSong("two.mid")))

        assertFalse(run.load(), "Nothing can be played, so no window should open")

        assertEquals(
            listOf(
                "failed UnreadableSong #0: The MIDI file \"one.mid\" couldn't be read. It will be skipped.",
                "failed UnreadableSong #1: The MIDI file \"two.mid\" couldn't be read. It will be skipped.",
                "failed NothingPlayable: None of the songs could be played.",
                "finished",
            ),
            run.events,
        )
        assertNull(run.output.openedFor, "The output shouldn't be opened when there is nothing to play")
        run.assertNoWindowOpened()
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a single unreadable file is reported on its own, then the run finishes with no window`() {
        val run = Scenario(listOf(garbageSong("broken.mid")))

        assertFalse(run.load(), "Nothing can be played, so no window should open")

        assertEquals(
            listOf("failed UnreadableSong #0: The MIDI file \"broken.mid\" couldn't be read.", "finished"),
            run.events,
            "A single file's report doesn't say it is skipped, and there is no 'none could be played' on top of it",
        )
        run.assertNoWindowOpened()
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `an output that can't be opened is reported, and the run finishes with no window`() {
        val device = RecordingMidiDevice().apply { failsToOpen = true }
        val run = Scenario(listOf(song("a.mid", FIRST), song("b.mid", SECOND)), output = RecordingOutput(device))

        assertFalse(run.load(), "There is nothing to play it on, so no window should open")

        assertEquals(
            listOf("failed Output: The MIDI device \"$DEFAULT_MIDI_DEVICE\" couldn't be opened.", "finished"),
            run.events,
        )
        run.assertNoWindowOpened()
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a soundbank that can't be loaded is reported, and the run finishes with no window`() {
        val run = Scenario(
            listOf(song("a.mid", FIRST)),
            outputOverride = PerformanceOutput { throw SoundbankLoadException("Big.sf2", IOException("bad")) },
        )

        assertFalse(run.load(), "There is nothing to play it with, so no window should open")

        assertEquals(
            listOf("failed Output: The soundbank \"Big.sf2\" couldn't be loaded.", "finished"),
            run.events,
        )
        run.assertNoWindowOpened()
    }

    @Test
    @Spec("queue.skips-unbuildable-songs", "app.failures.each-kind-has-own-message")
    fun `a song in the middle whose band can't be built is skipped, and the run goes on to the next`() {
        val run = Scenario(listOf(song("a.mid", FIRST), song("b.mid", SECOND), song("c.mid", THIRD)), bandFails = setOf(1))

        assertTrue(run.load())
        run.play()

        assertEquals(
            listOf(
                "started 0",
                "failed Band #1: The band for \"b.mid\" couldn't be built. It will be skipped.",
                "started 2",
                "finished",
            ),
            run.events,
            "The band that failed should be reported with its place in the request, and the next song started",
        )
        assertEquals(
            listOf(FIRST, FIRST + 1, THIRD, THIRD + 1),
            run.notesPlayed(),
            "The song after the skipped one should play on the same transport, with nothing of the skipped one",
        )
        assertEquals(1, run.output.device.closeCount, "The device should be closed once, at the end")
    }

    @Test
    @Spec("queue.skips-unbuildable-songs")
    fun `a first song whose band can't be built is skipped, and the second one plays`() {
        val run = Scenario(listOf(song("a.mid", FIRST), song("b.mid", SECOND)), bandFails = setOf(0))

        assertTrue(run.load())
        run.play()

        assertEquals(
            listOf(
                "failed Band #0: The band for \"a.mid\" couldn't be built. It will be skipped.",
                "started 1",
                "finished",
            ),
            run.events,
        )
        assertEquals(listOf(SECOND, SECOND + 1), run.notesPlayed(), "Only the second song should have been played")
    }

    @Test
    @Spec("queue.skips-unbuildable-songs")
    fun `a last song whose band can't be built is reported, and the run finishes`() {
        val run = Scenario(listOf(song("a.mid", FIRST), song("b.mid", SECOND)), bandFails = setOf(1))

        assertTrue(run.load())
        run.play()

        assertEquals(
            listOf(
                "started 0",
                "failed Band #1: The band for \"b.mid\" couldn't be built. It will be skipped.",
                "finished",
            ),
            run.events,
            "The run should finish once, after the report, when no song is left",
        )
        assertEquals(listOf(FIRST, FIRST + 1), run.notesPlayed())
        assertEquals(1, run.output.device.closeCount, "The device should be closed once, at the end")
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a single file whose band can't be built is reported without saying it is skipped, and the run finishes`() {
        val run = Scenario(listOf(song("only.mid", FIRST)), bandFails = setOf(0))

        assertTrue(run.load())
        run.play()

        assertEquals(
            listOf("failed Band #0: The band for \"only.mid\" couldn't be built.", "finished"),
            run.events,
        )
        assertEquals(emptyList(), run.notesPlayed(), "Nothing should have been played")
        assertEquals(1, run.output.device.closeCount, "The device should be closed once")
    }

    private fun song(name: String, firstNote: Int) =
        songFile(name, MidiFixtures.singleProgram(program = 0, noteCount = 2, note = firstNote))

    /**
     * A run of [songs] in the headless desktop shell, with what it reported. The shell is only [launched][play] once
     * the run has [loaded][load].
     *
     * The bands of the songs at the indexes in [bandFails] can't be built: the app's asset manager can't find a model
     * ([ModelBlockingLocator]) from the moment before the song's band is built (for the first song, as its transport is
     * made; for another, a few frames into the song before it) until a band's failure is reported. It counts songs by their
     * place in the request, so only use it with songs that can all be read.
     *
     * [outputOverride] replaces the recording [output] (for an output that fails in its own way).
     */
    private class Scenario(
        songs: List<SongSource>,
        val output: RecordingOutput = RecordingOutput(),
        private val bandFails: Set<Int> = emptySet(),
        outputOverride: PerformanceOutput? = null,
    ) {
        /** What the session reported; a band's failure being reported gives the models back. */
        private val reports = SessionReports().apply {
            onFailure = { if (it.kind == FailureKind.Band) ModelBlockingLocator.modelsBlocked = false }
        }

        val events: List<String>
            get() = reports.events

        private val session: PerformanceSession = PerformanceSession(
            LaunchRequest(
                songs = songs,
                config = PerformanceConfig(),
                mode = PerformanceMode.Play,
                output = outputOverride ?: PerformanceOutput { portCount ->
                    val open = output.open(portCount)
                    object : OpenOutput by open {
                        // Made on the render thread, just before the first song's band is built.
                        override fun makeTransport(sequence: TimeBasedSequence, options: TransportOptions): Transport {
                            shell.assetManager.unregisterLocator("/", ClasspathLocator::class.java)
                            shell.assetManager.registerLocator("/", ModelBlockingLocator::class.java)
                            if (0 in bandFails) blockModels()
                            return open.makeTransport(sequence, options)
                        }
                    }
                },
                listener = reports,
            )
        )

        private val shell: DesktopShell = DesktopShell(
            session,
            ShellOptions(isWindowed = false, timer = FixedStepTimer(FPS), frameRate = 0),
        )

        /**
         * Blocks the models once the song before a failing one has been up for a couple of frames: its managers load
         * theirs as they initialise, a frame after the song starts, and they should still find them.
         */
        private val blocksModelsBeforeFailingSong = object : AbstractAppState() {
            private var playing: Int? = null
            private var frames = 0

            override fun update(tpf: Float) {
                val index = session.song?.index
                if (index != playing) {
                    playing = index
                    frames = 0
                }
                if (index != null && ++frames == FRAMES_TO_SETTLE && index + 1 in bandFails) blockModels()
            }
        }

        init {
            shell.stateManager.attach(blocksModelsBeforeFailingSong)
        }

        fun load(): Boolean = session.load()

        /** Opens the shell and waits for the run to finish, however long it takes (but not forever). */
        fun play() {
            shell.launch()
            try {
                if (!reports.awaitFinished(RUN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    fail("The session never reported finished; the reports were $events")
                }
            } finally {
                ModelBlockingLocator.modelsBlocked = false
                val stopper = Thread({ runCatching { shell.stop(true) } }, "bad-songs-test-stop")
                stopper.isDaemon = true
                stopper.start()
                stopper.join(STOP_TIMEOUT_MILLIS)
            }
        }

        fun assertNoWindowOpened() = assertNull(shell.context, "No window (no engine) should have been opened")

        fun notesPlayed(): List<Int> = output.device.messages
            .filter { it.startsWith("noteOn") }
            .map { NOTE.find(it)!!.groupValues[1].toInt() }

        /** From now on the app's asset manager can't find a model, even one it loaded before. */
        private fun blockModels() {
            ModelBlockingLocator.modelsBlocked = true
            shell.assetManager.clearCache()
        }
    }

    private companion object {
        const val FIRST = 60 // (first notes of the songs, so the device's notes say which songs played)
        const val SECOND = 70
        const val THIRD = 80
        const val FPS = 60
        const val FRAMES_TO_SETTLE = 3
        const val RUN_TIMEOUT_SECONDS = 180L
        const val STOP_TIMEOUT_MILLIS = 15_000L
        val NOTE = Regex("note=(\\d+)")
    }
}

/**
 * jME's classpath locator, except that while [modelsBlocked] it finds no model (`.j3o`): what a band is built from, and
 * nothing the engine's own states or the managers load (fonts, textures, materials). It is registered by class, so the
 * switch is static; [BadSongsTest] sets it and clears it again.
 */
class ModelBlockingLocator : AssetLocator {
    private val classpath = ClasspathLocator()

    override fun setRootPath(rootPath: String) = classpath.setRootPath(rootPath)

    override fun locate(manager: AssetManager, key: AssetKey<*>): AssetInfo? =
        if (modelsBlocked && key.name.endsWith(".j3o")) null else classpath.locate(manager, key)

    companion object {
        @Volatile
        var modelsBlocked = false
    }
}
