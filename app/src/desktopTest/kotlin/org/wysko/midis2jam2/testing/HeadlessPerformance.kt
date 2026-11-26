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
import com.jme3.app.FlyCamAppState
import com.jme3.app.SimpleApplication
import com.jme3.app.state.AppStateManager
import com.jme3.system.JmeContext
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.instrument.algorithmic.InstrumentAssignment
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.CollectorsManager
import org.wysko.midis2jam2.manager.DrumSetVisibilityManager
import org.wysko.midis2jam2.manager.INTRO
import org.wysko.midis2jam2.manager.ManagerProfile
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.PlaybackManager
import org.wysko.midis2jam2.manager.instantiateManagers
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.record.FixedStepTimer
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.world.AssetLoader
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import com.jme3.system.AppSettings as JmeAppSettings

/**
 * Runs a real performance with no display attached.
 *
 * The engine boots on jMonkeyEngine's headless context, which supplies a working asset
 * manager, state manager, scene graph and input manager, and a renderer that draws nothing.
 * That is enough to build the band from a MIDI file - loading every model, texture and data
 * table on the way - and to step its animation.
 *
 * Time is driven explicitly rather than by the engine's own loop, so a run is deterministic:
 * [stepInstruments] advances the clock by exactly the delta it is given, however long the test
 * machine actually takes.
 *
 * Every wait here is bounded. An exception on the engine thread stops the update loop, and an
 * unbounded wait would then hang the whole suite rather than report the failure.
 */
class HeadlessPerformance private constructor(
    val app: SimpleApplication,
    val performance: TestPerformanceManager,
    private val engineFailure: AtomicReference<Throwable?>,
    private val frameCounter: FrameCounter,
    /**
     * The transport the performance plays on, moved a frame at a time by the engine's frames, as a recording's is. It
     * isn't thread-safe: use it on the engine thread ([onEngineThread]).
     */
    val transport: FrameSteppedTransport,
    /** The MIDI output the transport plays on, which records every message with the transport's position. */
    val output: RecordingMidiDevice,
    private val frameTimes: MutableList<Duration>,
) : AutoCloseable {

    /** The performance's time ([PlaybackManager.time]) on every frame since the engine started, in order. */
    val timeOnEachFrame: List<Duration> get() = synchronized(frameTimes) { frameTimes.toList() }

    /**
     * The performance's time as the band read it on every frame since the engine started, in order: what the shipped
     * performance ticks its instruments with, read where it does (in the performance's own update, before the
     * managers'). It should match [timeOnEachFrame] frame for frame.
     */
    val bandTimeOnEachFrame: List<Duration> get() = performance.bandTimeOnEachFrame

    /** The instruments the assignment built for this file. */
    val instruments: List<Instrument> get() = performance.instruments

    /** The managers attached to this performance. */
    val managers: List<BaseManager> get() = performance.attachedManagers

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
     */
    fun assignFor(sequence: TimeBasedSequence): List<Instrument> = onEngineThread {
        InstrumentAssignment.assign(performance, sequence)
    }

    /**
     * Runs [block] on the engine thread and waits for it, rethrowing whatever it throws.
     *
     * If the engine thread fails while waiting, it stops draining its queue, so the wait gives up
     * with that failure rather than running out the timeout.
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
        val target = onEngineThread { frameCounter.completed } + count
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ENGINE_CALL_TIMEOUT_SECONDS)
        while (!frameCounter.awaitAtLeast(target, ENGINE_FAILURE_POLL_MILLIS)) {
            throwIfEngineFailed()
            check(System.nanoTime() < deadline) { "The engine did not run $count more frames in time" }
        }
    }

    /**
     * Swaps the managers for a fresh set to play [sequence], the way the queue does when one song
     * ends and the next begins (`Midis2jam2QueueApplication.loadSong`): the one transport is
     * paused and given the next song, from the start of its intro. Waits until the old managers
     * have been cleaned up and the new ones initialised.
     *
     * The performance itself (the band) stays; only the managers and the song change over.
     */
    fun startNextQueuedTrack(sequence: TimeBasedSequence = performance.sequence) {
        onEngineThread {
            val stateManager = app.stateManager
            performance.attachedManagers.reversed().forEach(stateManager::detach)
            transport.pause()
            transport.swapSong(sequence)
            val managers = instantiateManagers(
                config = performance.config,
                sequence = sequence,
                transport = transport,
                profile = ManagerProfile.Headless,
            )
            performance.attachedManagers = managers
            stateManager.attachAll(*managers.toTypedArray())
        }
        // A manager's sub-states (CameraManager's camera plugins) are cleaned up and initialised
        // a frame after the manager itself, so wait for both to have happened.
        awaitFrames(QUEUE_TRANSITION_FRAMES)
    }

    /** Fails with whatever the engine thread threw, if anything has. */
    fun throwIfEngineFailed() {
        engineFailure.get()?.let {
            throw AssertionError("The engine thread failed during the performance: ${it.message}", it)
        }
    }

    override fun close() {
        stopBounded(app)
        // Once the engine has stopped, nothing else moves the transport.
        transport.close()
    }

    /**
     * A performance that does not tick its own instruments.
     *
     * The shipped managers drive animation from the engine's wall clock; here the test drives
     * it, so that a slow or busy machine cannot change the result.
     */
    class TestPerformanceManager(
        sequence: TimeBasedSequence,
        fileName: String,
        config: PerformanceConfig,
    ) : PerformanceManager(sequence, fileName, config) {

        override val onLoadingProgress: (Float) -> Unit = {}

        /** The managers attached alongside this performance, if any were asked for. */
        var attachedManagers: List<BaseManager> = emptyList()
            internal set

        private val bandFrameTimes: MutableList<Duration> = Collections.synchronizedList(ArrayList())

        /** The performance's time when this updated, on every frame the playback manager was there to give it. */
        val bandTimeOnEachFrame: List<Duration> get() = synchronized(bandFrameTimes) { bandFrameTimes.toList() }

        override fun initialize(stateManager: AppStateManager, app: Application) {
            super.initialize(stateManager, app)
        }

        override fun update(tpf: Float) {
            super.update(tpf)
            // Where the shipped performance ticks its instruments with the performance's time.
            app.stateManager.getState(PlaybackManager::class.java)?.let { bandFrameTimes += it.time }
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

        /**
         * Boots a headless performance of [sequence] and waits until it is fully initialised.
         *
         * [attachManagers] attaches the shipped manager set, as the real application does,
         * and is on by default because that is the configuration users actually run. Tests
         * that only need instruments to exist can turn it off for a quicker boot, but then
         * anything reading the playback clock - drum-set visibility, for one - is absent.
         * [isRecording] builds the managers the way a recording does. With [fixedStepFps], every
         * frame is exactly 1/[fixedStepFps] of a second, however long it takes, as in a recording;
         * otherwise frames take as long as they take on the wall clock.
         *
         * The song plays on a [FrameSteppedTransport], prepared as [settings] say and starting
         * again after the outro if [isLooping] (as a performance with looping on does, unless it
         * is recording), on an [output] that records what it is sent.
         */
        fun start(
            sequence: TimeBasedSequence,
            settings: AppSettings = AppSettings(),
            fileName: String = "fixture.mid",
            attachManagers: Boolean = true,
            isRecording: Boolean = false,
            fixedStepFps: Int? = null,
            isLooping: Boolean = false,
        ): HeadlessPerformance {
            val config = PerformanceConfig(settings = settings, isLooping = isLooping)

            val output = RecordingMidiDevice()
            var made: FrameSteppedTransport? = null
            // What it sends while being made (the reset) goes out at the start of the intro.
            output.position = { made?.position ?: -INTRO }
            val transport = FrameSteppedTransport(
                sequence,
                MidiPorts.of(output),
                TransportOptions(
                    preparation = DevicePreparationSettings.from(settings),
                    isLooping = config.isLooping && !isRecording,
                    startsPaused = true,
                ),
            ).also { made = it }

            val performance = TestPerformanceManager(sequence, fileName, config)
            val ready = CountDownLatch(1)
            val failure = AtomicReference<Throwable?>(null)
            val frameCounter = FrameCounter()
            val frameTimes: MutableList<Duration> = Collections.synchronizedList(ArrayList())

            val app = object : SimpleApplication(FlyCamAppState()) {
                private var initialised = false

                override fun simpleInitApp() {
                    // The attach order mirrors the shipped application exactly, and it
                    // matters in both directions: instruments look up the asset loader and
                    // the collector registry while still in their constructors (the state
                    // manager finds states that are attached but not yet initialised), while
                    // the drum-set visibility manager reads the instrument list and so must
                    // initialise after the performance has built it.
                    stateManager.attach(AssetLoader())
                    stateManager.attach(performance)
                    rootNode.attachChild(performance.root)

                    val managers = when {
                        attachManagers -> instantiateManagers(
                            config = config,
                            sequence = sequence,
                            transport = transport,
                            profile = ManagerProfile.Headless,
                            isRecording = isRecording,
                        )

                        // The minimum an instrument needs in order to exist and be shown.
                        else -> listOf(CollectorsManager(), DrumSetVisibilityManager())
                    }
                    performance.attachedManagers = managers
                    stateManager.attachAll(*managers.toTypedArray())
                }

                override fun simpleUpdate(tpf: Float) {
                    // After the managers' updates, so the time is the one this frame shows.
                    stateManager.getState(PlaybackManager::class.java)?.let { frameTimes += it.time }
                    frameCounter.increment()

                    // A manager that attaches its own sub-states from within its initialize()
                    // (CameraManager attaching its camera plugins, for instance) defers those
                    // sub-states' own initialize() to the *next* stateManager.update() - one
                    // frame later than everything attached up front in simpleInitApp(). Waiting
                    // for a second completed frame here ensures those sub-states are fully
                    // initialised too before a test can act, so a test that tears a manager down
                    // right after boot can't race a sibling's still-pending sub-state init (which
                    // otherwise could, e.g., resurrect an input mapping the teardown just deleted).
                    if (!initialised && frameCounter.completed >= 2) {
                        initialised = true
                        ready.countDown()
                    }
                }

                override fun handleError(errorMsg: String?, t: Throwable?) {
                    failure.compareAndSet(null, t ?: IllegalStateException(errorMsg))
                    ready.countDown()
                    // Deliberately not calling super: it would tear the context down from
                    // underneath a test that is still trying to read the failure.
                }
            }

            app.setSettings(
                JmeAppSettings(true).apply {
                    audioRenderer = null
                    frameRate = 60
                    setUseJoysticks(true)
                }
            )
            app.isShowSettings = false
            app.isPauseOnLostFocus = false
            app.setDisplayStatView(false)
            app.setDisplayFps(false)
            fixedStepFps?.let { app.setTimer(FixedStepTimer(it)) }

            app.start(JmeContext.Type.Headless)

            val bootedInTime = ready.await(BOOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            failure.get()?.let {
                stopBounded(app)
                throw AssertionError("The headless performance failed to initialise: ${it.message}", it)
            }
            if (!bootedInTime) {
                stopBounded(app)
                error("The headless performance did not initialise within ${BOOT_TIMEOUT_SECONDS}s")
            }

            return HeadlessPerformance(app, performance, failure, frameCounter, transport, output, frameTimes)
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
