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

package org.wysko.midis2jam2.testing

import com.jme3.app.Application
import com.jme3.app.SimpleApplication
import com.jme3.app.state.AbstractAppState
import com.jme3.app.state.AppStateManager
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.arrange.StageArrangement
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.instrument.algorithmic.InstrumentAssignment
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.ManagerProfile
import org.wysko.midis2jam2.manager.OUTRO
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.PlaybackManager
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.record.FixedStepTimer
import org.wysko.midis2jam2.record.quietRecordingSynthesizer
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.record.RecordingException
import org.wysko.midis2jam2.record.RecordingListener
import org.wysko.midis2jam2.record.RecordingManager
import org.wysko.midis2jam2.record.VideoEncoderType
import org.wysko.midis2jam2.session.FailureKind
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.session.Song
import org.wysko.midis2jam2.starter.DesktopShell
import org.wysko.midis2jam2.starter.ShellOptions
import org.wysko.midis2jam2.starter.ShellRecording
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import java.io.File
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Runs a real performance with no display attached.
 *
 * It boots the app's own desktop shell ([DesktopShell]) on jMonkeyEngine's headless context, which supplies a working
 * asset manager, state manager, scene graph and input manager, and a renderer that draws nothing. Each song goes in as
 * MIDI bytes, through the same load step and [PerformanceSession] as a performance a user starts, so the tests that
 * boot a performance run the assembly that ships. Only three things are the test's own: the [output] (a frame-stepped
 * [transport] on a device that records what it is sent), ticking the band by hand (unless asked not to), and keeping
 * whatever the engine thread throws, to fail the test with.
 *
 * It can play a playlist (a queue) of several songs: [playOutSong] lets the current one play out, so the session tears
 * it down and builds the next on a performance of its own, as it does for a user. [performance] and [managers] are
 * always the current song's.
 *
 * Time is driven explicitly rather than by the engine's own loop, so a run is deterministic:
 * [stepInstruments] advances the clock by exactly the delta it is given, however long the test
 * machine actually takes.
 *
 * Every wait here is bounded. An exception on the engine thread stops the update loop, and an
 * unbounded wait would then hang the whole suite rather than report the failure.
 */
class HeadlessPerformance private constructor(
    private val shell: DesktopShell,
    private val run: RunWatch,
    private val recordingOutput: RecordingOutput,
    /** In record mode ([start]'s `isRecording`), the video being recorded; otherwise null. */
    val video: RecordedVideo?,
) : AutoCloseable {

    /**
     * The performance of the song playing now (or of the last one, once the run has ended), which leaves its band for
     * the test to tick ([stepInstruments]). Each song of a playlist has its own.
     */
    val performance: PerformanceManager get() = run.currentSong.performance

    /**
     * The transport the run plays on, one for all its songs, moved a frame at a time by the engine's frames, as a
     * recording's is. It isn't thread-safe: use it on the engine thread ([onEngineThread]).
     */
    val transport: FrameSteppedTransport get() = recordingOutput.transport

    /** The MIDI output the transport plays on, which records every message with the transport's position. */
    val output: RecordingMidiDevice get() = recordingOutput.device

    /** The index (in the songs given to [start]) of each song the session reported started, in order. */
    val startedSongs: List<Int> get() = run.startedSongs

    /** How many times the session reported that the run finished: once it has ended, exactly once. */
    val finishedReports: Int get() = run.finishedReports

    /** The session under test: ask it to move between songs ([navigate]), read its position and count. */
    val session: PerformanceSession get() = run.session

    /** Every failure the session reported (of any kind), in order. */
    val failures: List<SessionFailure> get() = run.failures

    /**
     * Told each time the session reports a failure, on the thread it was reported on (the engine's, once running), as
     * it happens, so a test can react between the failure and what the session does next.
     */
    var onFailure: ((SessionFailure) -> Unit)?
        get() = run.onFailure
        set(value) {
            run.onFailure = value
        }

    /** The thread the session reported finished on (the last time, if more than once), or null before it has. */
    val finishedOn: Thread? get() = run.finishedOn

    /**
     * Told each time the session reports a song started, with its index, on the engine thread, after the harness has
     * taken the song in. The first song has started before [start] returns, so this hears the later songs of a
     * playlist.
     */
    var onSongStarted: ((index: Int) -> Unit)?
        get() = run.onSongStarted
        set(value) {
            run.onSongStarted = value
        }

    /**
     * A recording's video: the [file] the [RecordingManager] writes, and what it has told its listener, in order
     * (`finished`, `cancelled` or `failed`).
     */
    class RecordedVideo internal constructor(
        val file: File,
        private val ownsDirectory: Boolean,
    ) : RecordingListener {
        private val reported: MutableList<String> = Collections.synchronizedList(ArrayList())

        /** The synthesizer the audio is rendered with (silent), made if the recording starts. */
        internal val synthesizer = lazy { quietRecordingSynthesizer() }

        /** How the recording ended, as its listener heard: `finished`, `cancelled` or `failed`, in order. */
        val events: List<String> get() = synchronized(reported) { reported.toList() }

        override fun onProgress(framesCaptured: Long, expectedFrames: Long) = Unit

        override fun onFinished(file: File) {
            reported += "finished"
        }

        override fun onCancelled() {
            reported += "cancelled"
        }

        override fun onFailed(exception: RecordingException) {
            reported += "failed: ${exception.message}"
        }

        /** Once the engine has stopped: closes the synthesizer, and deletes the video if the harness chose where. */
        internal fun dispose() {
            if (synthesizer.isInitialized()) runCatching { synthesizer.value.close() }
            if (ownsDirectory) file.parentFile.deleteRecursively()
        }
    }

    /** A failure the performance reported without stopping (a background it couldn't use): its message and cause. */
    data class ReportedError(val message: String, val cause: Throwable)

    /** The app the performance runs in: the desktop shell. */
    val app: SimpleApplication get() = shell

    /** The failures the performance has reported through its error sink, in order. */
    val reportedErrors: List<ReportedError>
        get() = run.failures.map { ReportedError(it.message, it.cause) }

    /** The performance's time ([PlaybackManager.time]) on every frame since the engine started, in order. */
    val timeOnEachFrame: List<Duration> get() = synchronized(run.frameTimes) { run.frameTimes.toList() }

    /** The instruments the assignment built for this file. */
    val instruments: List<Instrument> get() = performance.instruments

    /** The managers attached to this performance: the current song's. */
    val managers: List<BaseManager> get() = run.currentSong.managers

    /** The current animation clock, as the instruments see it. */
    var time: Duration = Duration.ZERO
        private set

    /**
     * Advances the animation by [frames] frames of [delta] each, ticking every instrument
     * exactly as the performance does on screen.
     *
     * Runs on the engine thread, because instruments touch the scene graph.
     */
    fun stepInstruments(frames: Int = 1, delta: Duration = FRAME) {
        repeat(frames) {
            time += delta
            val at = time
            onEngineThread {
                performance.instruments.forEach { it.tick(at, delta) }
            }
        }
    }

    /**
     * Runs the instrument assignment for [sequence] against this already-booted performance.
     *
     * Booting the engine is the slow part, so a test that needs to know what many different
     * files produce reuses one performance and asks it about each file in turn.
     *
     * The booted song is paused first. It plays on the wall clock, and these tests boot a short
     * one: left playing, it would play out (ending the run) partway through a test that asks
     * about many files on a slow machine.
     */
    fun assignFor(sequence: TimeBasedSequence): List<Instrument> = onEngineThread {
        transport.pause()
        InstrumentAssignment.assign(performance, sequence)
    }

    /**
     * Runs [block] on the engine thread and waits for it, rethrowing whatever it throws.
     *
     * If the engine thread fails while waiting, it stops draining its queue, so the wait gives up
     * with that failure rather than running out the timeout. So it does if the performance ends (its song plays out),
     * since the engine then runs no more frames.
     */
    fun <T> onEngineThread(block: () -> T): T {
        throwIfEngineFailed()
        val task = app.enqueue(Callable { block() })
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ENGINE_CALL_TIMEOUT_SECONDS)
        while (true) {
            try {
                return task.get(ENGINE_FAILURE_POLL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (timeout: TimeoutException) {
                throwIfEngineFailed()
                if (task.isDone) continue
                checkStillRunning()
                if (System.nanoTime() > deadline) throw timeout
            }
        }
    }

    /**
     * Waits until the engine has run [count] complete updates - input, app states and scene -
     * beyond the one in progress now, so everything queued before the call has been acted on.
     *
     * Queued calls can't measure this: the engine drains its whole queue each update, so on a
     * busy machine many of them run within the same one.
     */
    fun awaitFrames(count: Int = 1) {
        val target = onEngineThread { run.frames.completed } + count
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ENGINE_CALL_TIMEOUT_SECONDS)
        while (!run.frames.awaitAtLeast(target, ENGINE_FAILURE_POLL_MILLIS)) {
            throwIfEngineFailed()
            checkStillRunning()
            check(System.nanoTime() < deadline) { "The engine did not run $count more frames in time" }
        }
    }

    /**
     * Lets the current song play out, as a user who leaves it running does, and waits for the session to move on: the
     * next song to start (through the session's real swap, on a new performance) and settle, or, after the last song,
     * the run to finish.
     *
     * The song is moved to just before the end of its outro ([PLAY_OUT] before it) and the rest of the outro plays out
     * with the engine's frames, so its playback tells the session it has ended as it does on screen. Seeking to the
     * start of the outro and playing all of it would take its whole length on the wall clock for every song, since the
     * engine draws at most 60 frames a second here.
     */
    fun playOutSong() {
        val songsBefore = run.startedSongs.size
        onEngineThread {
            val playback = performance.playback
            check(playback.isPlaying) { "The song is paused, so it can't play out" }
            playback.seek(playback.duration + OUTRO - PLAY_OUT)
        }
        awaitMovedOn(songsBefore)
    }

    /**
     * Makes [request] on the engine thread (a navigation request, like `session.next()`), as a manager's input handler
     * would, and waits for the session to move on: the song it moves to started and settled, or the run finished.
     */
    fun navigate(request: () -> Unit) {
        val songsBefore = run.startedSongs.size
        onEngineThread(request)
        awaitMovedOn(songsBefore)
    }

    /**
     * Waits for the session to move on from the song playing when [songsBefore] songs had started: the next song to
     * have started and settled, or the run to have finished. Fails if neither happens within [MOST_PLAY_OUT_FRAMES].
     */
    private fun awaitMovedOn(songsBefore: Int) {
        val lastFrame = run.frames.completed + MOST_PLAY_OUT_FRAMES
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ENGINE_CALL_TIMEOUT_SECONDS)
        while (run.startedSongs.size == songsBefore && !run.hasFinished) {
            throwIfEngineFailed()
            check(run.frames.completed < lastFrame && System.nanoTime() < deadline) {
                "The song should have played out and the session moved on (the next song started, or the run " +
                    "finished), but after $MOST_PLAY_OUT_FRAMES frames it hadn't"
            }
            run.frames.awaitAtLeast(run.frames.completed + 1, ENGINE_FAILURE_POLL_MILLIS)
        }
        throwIfEngineFailed()
        // A manager's sub-states (CameraManager's camera plugins) are initialised a frame after the manager itself,
        // and the last song's are cleaned up a frame after it, so wait for both to have happened.
        if (!run.hasFinished) awaitFrames(QUEUE_TRANSITION_FRAMES)
    }

    /**
     * Waits for the run to end (its song played out, it was closed, or its engine stopped), failing if the engine
     * thread failed: a failure ends the run too.
     */
    fun awaitEnd() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ENGINE_CALL_TIMEOUT_SECONDS)
        while (!run.awaitFinished(ENGINE_FAILURE_POLL_MILLIS, TimeUnit.MILLISECONDS)) {
            throwIfEngineFailed()
            check(System.nanoTime() < deadline) { "The performance did not end in time" }
        }
        throwIfEngineFailed()
    }

    /** Fails with whatever the engine thread threw, if anything has. */
    fun throwIfEngineFailed() {
        run.engineFailure.get()?.let {
            throw AssertionError("The engine thread failed during the performance: ${it.message}", it)
        }
    }

    /** Fails if the run has ended (its song played out, or it was closed): the engine then runs no more frames. */
    private fun checkStillRunning() {
        check(!run.hasFinished) { "The performance has ended (its song played out, or it was closed)" }
    }

    /**
     * Ends the run, as stopping the performance does, and waits for the engine to stop. The session ends the run on
     * the engine thread, between frames, where the song is torn down and the transport closed. A run whose engine
     * failed has already ended.
     */
    override fun close() {
        stopBounded(shell)
        video?.dispose()
    }

    /**
     * What the harness watches of the run: the session's reports (kept as [SessionReports] keeps them), what the engine
     * thread threw, and the engine's frames.
     */
    private class RunWatch : SessionReports() {
        /** What the engine thread threw, if anything. */
        val engineFailure = AtomicReference<Throwable?>(null)

        /** The song playing now, or the last one once the run has ended. Set as each song starts. */
        @Volatile
        private var song: Song? = null

        val currentSong: Song get() = checkNotNull(song) { "No song has started" }

        /** Released once the engine has completed its first frames, the run has finished, or the engine has failed. */
        val ready = CountDownLatch(1)

        val frames = FrameCounter()
        val frameTimes: MutableList<Duration> = Collections.synchronizedList(ArrayList())

        /** The session, for the song it starts. Set before the engine starts. */
        lateinit var session: PerformanceSession

        /** Takes the song in before the start is kept, so a test that sees it started finds it playing. */
        override fun songStarted(index: Int) {
            song = checkNotNull(session.song)
            super.songStarted(index)
        }

        /** Keeps every failure; the engine stopping is kept to fail the test with, too. */
        override fun failed(failure: SessionFailure) {
            super.failed(failure)
            if (failure.kind == FailureKind.Engine) engineFailed(failure.cause)
        }

        override fun finished() {
            super.finished()
            ready.countDown()
        }

        fun engineFailed(failure: Throwable) {
            engineFailure.compareAndSet(null, failure)
            ready.countDown()
        }
    }

    /**
     * Counts the engine's frames once each is complete (after its render), and records the performance's time on each:
     * the time that frame shows. Attached before the engine starts.
     */
    private class FrameWatch(private val run: RunWatch) : AbstractAppState() {
        private lateinit var stateManager: AppStateManager

        override fun initialize(stateManager: AppStateManager, app: Application) {
            super.initialize(stateManager, app)
            this.stateManager = stateManager
        }

        override fun postRender() {
            stateManager.getState(PlaybackManager::class.java)?.let { run.frameTimes += it.time }
            run.frames.increment()

            // A manager that attaches its own sub-states from within its initialize()
            // (CameraManager attaching its camera plugins, for instance) defers those
            // sub-states' own initialize() to the *next* stateManager.update() - one
            // frame later than everything attached when the song started. Waiting
            // for a second completed frame here ensures those sub-states are fully
            // initialised too before a test can act, so a test that tears a manager down
            // right after boot can't race a sibling's still-pending sub-state init (which
            // otherwise could, e.g., resurrect an input mapping the teardown just deleted).
            if (run.frames.completed >= READY_AFTER_FRAMES) run.ready.countDown()
        }
    }

    /** Counts the engine updates that have run to completion. */
    internal class FrameCounter {
        private val lock = ReentrantLock()
        private val advanced = lock.newCondition()

        var completed = 0L
            get() = lock.withLock { field }
            private set

        fun increment() = lock.withLock {
            completed++
            advanced.signalAll()
        }

        /** Waits up to [timeoutMillis] for [target] updates to have completed; `true` if they have. */
        fun awaitAtLeast(target: Long, timeoutMillis: Long): Boolean = lock.withLock {
            if (completed < target) advanced.await(timeoutMillis, TimeUnit.MILLISECONDS)
            completed >= target
        }
    }

    companion object {

        /** A sixtieth of a second, the frame budget the app targets. */
        val FRAME: Duration = (1.0 / 60.0).seconds

        private const val BOOT_TIMEOUT_SECONDS = 180L
        private const val ENGINE_CALL_TIMEOUT_SECONDS = 180L
        private const val ENGINE_FAILURE_POLL_MILLIS = 100L
        private const val STOP_TIMEOUT_MILLIS = 15_000L
        private const val QUEUE_TRANSITION_FRAMES = 3
        private const val MOST_PLAY_OUT_FRAMES = 600L

        /** How much of a song's outro [playOutSong] plays out. */
        private val PLAY_OUT = 0.25.seconds
        private const val READY_AFTER_FRAMES = 2L
        private const val FRAME_RATE = 60

        /** The size of a recording's video: the headless context's own. */
        private const val VIDEO_WIDTH = 640
        private const val VIDEO_HEIGHT = 480

        /**
         * Boots a headless performance of [sequence] and waits until it is fully initialised.
         *
         * The song is written to MIDI bytes and read back by the app's own load step, under [fileName], so it is
         * played as a file a user opened is.
         *
         * [attachManagers] attaches the shipped manager set, as the real application does,
         * and is on by default because that is the configuration users actually run. Tests
         * that only need instruments to exist can turn it off for a quicker boot, but then
         * anything reading the playback clock - drum-set visibility, for one - is absent.
         * [isRecording] runs the shell in record mode, as a recording does: its managers ignore the
         * keys, and a real [RecordingManager] records a [video] (with no pictures: the headless
         * renderer draws nothing) to [videoFile], or to a temporary file deleted on [close]. With
         * [fixedStepFps], every frame is exactly 1/[fixedStepFps] of a second, however long it
         * takes, as in a recording; otherwise frames take as long as they take on the wall clock.
         *
         * The song plays on a [FrameSteppedTransport], prepared as [settings] say and starting
         * again after the outro if [isLooping] (as a performance with looping on does, unless it
         * is recording), on an [output] that records what it is sent.
         *
         * [isArranging] runs it in arrange mode instead, as the Arrange tab does: every instrument is shown and the song
         * never plays.
         *
         * The test ticks the band itself ([stepInstruments]), unless [ticksInstruments]: then the performance ticks it
         * every frame, as it does on screen, with the frame's time, and [stepInstruments] shouldn't be used.
         */
        fun start(
            sequence: TimeBasedSequence,
            settings: AppSettings = AppSettings(),
            fileName: String = "fixture.mid",
            attachManagers: Boolean = true,
            isRecording: Boolean = false,
            fixedStepFps: Int? = null,
            isLooping: Boolean = false,
            videoFile: File? = null,
            ticksInstruments: Boolean = false,
            isArranging: Boolean = false,
            arrangement: StageArrangement = StageArrangement(),
        ): HeadlessPerformance = start(
            songs = listOf(sequence),
            settings = settings,
            fileNames = listOf(fileName),
            attachManagers = attachManagers,
            isRecording = isRecording,
            fixedStepFps = fixedStepFps,
            isLooping = isLooping,
            videoFile = videoFile,
            ticksInstruments = ticksInstruments,
            isArranging = isArranging,
            arrangement = arrangement,
        )

        /**
         * Boots a headless performance of a playlist of [songs], played in turn on one transport as a queue is, named
         * [fileNames], and waits until the first is fully initialised. [playOutSong] moves on to the next. Otherwise as
         * the single-song [start].
         */
        fun start(
            songs: List<TimeBasedSequence>,
            settings: AppSettings = AppSettings(),
            fileNames: List<String> = songs.indices.map { "fixture-${it + 1}.mid" },
            attachManagers: Boolean = true,
            isRecording: Boolean = false,
            fixedStepFps: Int? = null,
            isLooping: Boolean = false,
            videoFile: File? = null,
            ticksInstruments: Boolean = false,
            isArranging: Boolean = false,
            arrangement: StageArrangement = StageArrangement(),
        ): HeadlessPerformance {
            require(songs.isNotEmpty() && fileNames.size == songs.size) { "Give each song a file name" }
            require(!isRecording || songs.size == 1) { "A recording is a playlist of one song" }
            require(!(isRecording && isArranging)) { "A run is recorded or arranged, not both" }
            val output = RecordingOutput()
            val video = if (isRecording) {
                RecordedVideo(
                    file = videoFile ?: File(createTempDirectory("headless-recording").toFile(), "video.mp4"),
                    ownsDirectory = videoFile == null,
                )
            } else {
                null
            }
            val run = RunWatch()
            val session = PerformanceSession(
                LaunchRequest(
                    songs = songs.zip(fileNames) { song, name -> songFile(name, song) },
                    config = PerformanceConfig(
                        settings = settings,
                        isLooping = isLooping,
                        // Required when arranging; never saved to.
                        arrangementName = if (isArranging) "headless" else null,
                        arrangement = arrangement,
                    ),
                    mode = when {
                        isRecording -> PerformanceMode.Record
                        isArranging -> PerformanceMode.Arrange
                        else -> PerformanceMode.Play
                    },
                    output = output,
                    listener = run,
                )
            )
            run.session = session
            if (!session.load()) {
                throw AssertionError("The headless performance couldn't load: ${run.failures}", run.failures.firstOrNull()?.cause)
            }

            val shell = DesktopShell(
                session,
                ShellOptions(
                    isWindowed = false,
                    timer = fixedStepFps?.let(::FixedStepTimer),
                    frameRate = FRAME_RATE,
                    // The test ticks the band itself (stepInstruments), unless it asks otherwise.
                    ticksInstruments = ticksInstruments,
                    managerProfile = if (attachManagers) ManagerProfile.Headless else ManagerProfile.BandOnly,
                    recording = video?.let {
                        ShellRecording(
                            RecordOptions(
                                outputPath = it.file.path,
                                width = VIDEO_WIDTH,
                                height = VIDEO_HEIGHT,
                                fps = fixedStepFps ?: FRAME_RATE,
                                encoder = VideoEncoderType.Software,
                            ),
                            listener = it,
                            synthesizer = it.synthesizer::value,
                        )
                    },
                ),
            )
            shell.stateManager.attach(FrameWatch(run))
            shell.launch()

            val bootedInTime = run.ready.await(BOOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            run.engineFailure.get()?.let {
                stopBounded(shell)
                throw AssertionError("The headless performance failed to initialise: ${it.message}", it)
            }
            if (run.hasFinished) {
                stopBounded(shell)
                throw AssertionError(
                    "The headless performance ended before it was up: ${run.failures}",
                    run.failures.firstOrNull()?.cause,
                )
            }
            if (!bootedInTime) {
                stopBounded(shell)
                error("The headless performance did not initialise within ${BOOT_TIMEOUT_SECONDS}s")
            }

            // The first song started before the engine's first frame.
            return HeadlessPerformance(shell, run, output, video)
        }

        /**
         * Stops the engine without ever blocking forever.
         *
         * A context whose update loop has already died will never acknowledge a waiting stop,
         * so the wait happens on a thread that the caller can abandon.
         */
        private fun stopBounded(app: SimpleApplication) {
            val stopper = Thread({ runCatching { app.stop(true) } }, "headless-performance-stop")
            stopper.isDaemon = true
            stopper.start()
            stopper.join(STOP_TIMEOUT_MILLIS)
            if (stopper.isAlive) {
                runCatching { app.stop(false) }
            }
        }
    }
}
