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

package org.wysko.midis2jam2.session

import com.jme3.app.SimpleApplication
import com.jme3.app.state.AppState
import currentPlatform
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.CollectorsManager
import org.wysko.midis2jam2.manager.ManagerProfile
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.instantiateManagers
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.midi.transport.Transport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.configuration.arranging
import org.wysko.midis2jam2.starter.setupState
import org.wysko.midis2jam2.util.logger
import org.wysko.midis2jam2.world.AssetLoader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One run of the 3D view, from its launch [request] to its end, hosted by a platform's shell ([SessionHost]).
 *
 * A run goes like this:
 * 1. [load] (before any window): the songs are read and the output is opened ([loadRun]). If there is nothing to
 *    play, the run ends there, and no window should open.
 * 2. [start] (on the render thread, once the shell's app has initialised): what lasts the whole run is set up once
 *    (lights, post-processing and shadows; the asset loader), the run's transport is made on the open output for the
 *    first song, paused at the start of its intro, and the first song starts.
 * 3. Starting a song: its [PerformanceManager] is made and its band built (its progress reported as it goes), then its
 *    managers are made (the shared ones, then the shell's [extras][SessionHost.extrasFor]), and only then is anything
 *    attached: the performance first (it starts every frame), then the managers, then its root node. Song started is
 *    reported, with the song's index in the request.
 * 4. When the song has played to its end (its playback says so), its managers are told
 *    ([songFinished][BaseManager.songFinished]); then it is torn down (its managers in reverse, its performance, its
 *    root node), and the next song is paused and swapped onto the transport, at the start of its intro, and started as
 *    above; its playback plays the transport once its band has been drawn. After the last song, the run [ends][end].
 *
 * The run can also be moved on request ([next], [previous]; the song's managers reach them as their performance's
 * `navigation`): between frames, the song is torn down and the one asked for starts as above. Songs whose band can't be
 * built are skipped in the direction of travel. [position] and [songCount] count the songs that loaded, and [runState]
 * is what outlives a song.
 *
 * A song whose band can't be built is reported (see [FailureKind.Band]) and skipped: the next song is tried in its
 * place, and if none is left, the run ends. (A crash in a frame after the band was built is another matter.)
 *
 * The playlist plays on one transport, whose devices stay open from the first song to the end. Only a play-mode run of
 * a single song loops (then the transport goes back to the intro by itself, and the song never ends); a playlist of
 * several never does.
 *
 * The session alone makes, swaps and closes the transport, and it ends exactly once ([end]): the current song is torn
 * down (on the render thread, while the engine runs), the transport is closed (which silences and closes the output),
 * the app is stopped at most once, and finished is reported once, last. Ending may be asked for from any thread and at
 * any point, the load included; an engine that fails ([engineFailed]) ends the run too, a playlist included.
 */
class PerformanceSession(private val request: LaunchRequest) : SongNavigation {
    val config: PerformanceConfig =
        if (request.mode.isStaging) request.config.arranging() else request.config

    /** Whether the run is played or recorded. */
    val mode: PerformanceMode
        get() = request.mode

    /** The songs that loaded and the open output, once [load] has succeeded. */
    private var loaded: LoadedRun? = null

    @Volatile
    private var host: SessionHost? = null

    /** The run's transport, made by [start] and closed when the run ends. */
    private var transport: Transport? = null

    /** Loads every song's band, one for the whole run. */
    private var assets: AssetLoader? = null

    /** The song playing now: null before the first has started and once the run has ended. Read it on the render thread. */
    var song: Song? = null
        private set

    /** Where the current song is in the loaded songs ([LoadedRun.songs]), counting from 0. */
    @Volatile
    override var position = 0
        private set

    /** How many songs loaded (0 before [load]). */
    override val songCount: Int
        get() = loaded?.songs?.size ?: 0

    /** What outlives a song: the same for every song of the run, reached from each song's performance. */
    val runState = RunState()

    /** The song the transport has been given: the one playing, or the one last tried if its band couldn't be built. */
    private var onTransport: LoadedSong? = null

    /** Guards the run's comings and goings across threads: the load, the start, the end and the engine stopping. */
    private val lock = Any()

    @Volatile
    private var isEndRequested = false

    /** Whether [load] is running, so it, not [end], finishes a run ended meanwhile. */
    private var isLoading = false

    /** The app's render thread, once [start]ed; the run is ended there while the engine runs. */
    private var renderThread: Thread? = null

    /** Whether the engine runs no more frames, so the run is ended on whatever thread asks. */
    @Volatile
    private var isEngineStopped = false

    private val isFinishing = AtomicBoolean(false)
    private val isAppStopped = AtomicBoolean(false)

    /** The states songs' teardowns detached that may not be cleaned up yet, for [engineStopped], in teardown order. */
    private var tornDown: List<AppState> = emptyList()

    /** Whether the run has ended, or been asked to: then no window should open for it. */
    val hasEnded: Boolean
        get() = isEndRequested

    /**
     * The load step: reads every song and opens the output, blocking, on the caller's thread. Returns whether there is
     * something to play, so the shell should open its window and [start]; otherwise the failures have been reported and
     * the run has ended.
     *
     * If the run is [ended][end] meanwhile, from another thread, the load goes no further than the step it is on: what
     * it opened is closed, finished is reported, and it returns false.
     */
    fun load(): Boolean {
        synchronized(lock) {
            check(!isLoading && loaded == null) { "The session has already been loaded." }
            if (isEndRequested) return false
            isLoading = true
        }
        val run = try {
            loadRun(request, ::report, goOn = { !isEndRequested })
        } catch (e: Throwable) {
            synchronized(lock) { isLoading = false }
            throw e
        }
        // In one step with the load's end, so an end asked for from now on finds what the load opened, to close it.
        synchronized(lock) {
            isLoading = false
            loaded = run
            if (run != null && !isEndRequested) return true
            isEndRequested = true
        }
        finishEnd()
        return false
    }

    /**
     * Starts the run in [host]'s app, on its render thread, once the app has initialised: sets up what lasts the run,
     * makes the transport and starts the first song. If the run has already ended, it stops the app instead.
     */
    fun start(host: SessionHost) {
        synchronized(lock) {
            check(this.host == null) { "The session has already been started." }
            this.host = host
            renderThread = Thread.currentThread()
            if (isEndRequested) {
                stopApp()
                return
            }
        }
        val run = checkNotNull(loaded) { "The session must be loaded (load) before it is started." }

        host.app.setupState(config, addFpp = host.isPostProcessed, platform = currentPlatform)
        assets = AssetLoader(host.app.assetManager)

        val first = run.songs.first()
        transport = run.output.makeTransport(first.sequence, transportOptions())
        onTransport = first
        playFrom(0)
    }

    /**
     * Ends the run, once: tears down the current song, closes the transport (or, if none was made, the output), stops
     * the app if it is running, and reports finished, last. Ending again does nothing.
     *
     * It may be called from any thread. While the engine runs, the run is ended on the render thread: at once if called
     * there, otherwise between its next frames. During the [load], the load stops at the step it is on and ends the run.
     */
    fun end() {
        synchronized(lock) {
            if (isEndRequested) return
            isEndRequested = true
            if (!mayFinishHere()) return
        }
        finishEnd()
    }

    /**
     * Whether the run may be ended on this thread now. If not, the load will end it, or it is handed to the render
     * thread, between its next frames. Call it holding [lock].
     */
    private fun mayFinishHere(): Boolean {
        if (isLoading) return false
        val host = host ?: return true
        if (isEngineStopped || Thread.currentThread() === renderThread) return true
        host.app.enqueue(Runnable(::finishEnd))
        return false
    }

    /**
     * The shell's engine has stopped (its window was closed, or it was stopped): ends the run, if it hasn't ended, without
     * stopping the app again. Call it on the render thread, once the engine will run no more frames.
     *
     * The engine cleans up a detached state at the start of its next frame, so the song torn down as the run ends (in
     * the engine's last frame, or here) may never have been: those states are cleaned up here, so each still gets its
     * `cleanup` (a recording cancels its video there).
     */
    fun engineStopped() {
        isAppStopped.set(true)
        synchronized(lock) {
            isEngineStopped = true
            isEndRequested = true
        }
        try {
            finishEnd()
        } finally {
            tornDown.filter(AppState::isInitialized).forEach(AppState::cleanup)
            tornDown = emptyList()
        }
    }

    /**
     * The shell's engine failed with [cause] (an exception on its render thread, or a window that couldn't be created):
     * reports the engine stopped, unless the run has already finished, and ends the run, from any thread like [end].
     * On the render thread it ends the run there and then, even if an end was already handed to it: a render thread
     * that failed may run no more frames.
     */
    fun engineFailed(cause: Throwable) {
        synchronized(lock) {
            if (!isFinishing.get()) report(SessionFailure(FailureKind.Engine, ENGINE_STOPPED, cause))
            isEndRequested = true
            if (!mayFinishHere()) return
        }
        finishEnd()
    }

    /**
     * Does the end, once: on the render thread while the engine runs, or on any thread otherwise. Finished is reported
     * last, even if a step before it fails.
     */
    private fun finishEnd() {
        synchronized(lock) {
            if (!isFinishing.compareAndSet(false, true)) return
        }
        try {
            song?.let(::tearDown)
        } finally {
            try {
                closeOutput()
            } finally {
                try {
                    stopApp()
                } finally {
                    request.listener.finished()
                }
            }
        }
    }

    /** Only a run of one song loops: a playlist of several never does, even if only one of its songs could be read. */
    private fun transportOptions() = TransportOptions(
        preparation = DevicePreparationSettings.from(config.settings),
        isLooping = config.isLooping && request.mode.mayLoop && !request.isPlaylist,
        startsPaused = true,
    )

    /**
     * Moves to the next song whose band can be built (see [SongNavigation.next]), between frames: a request from a song's
     * manager comes while the song is being updated, and moving tears it down.
     */
    override fun next() = betweenFrames {
        val current = song ?: return@betweenFrames
        val from = position + 1
        navigate(current) { playFrom(from) }
    }

    /** Moves to the previous song whose band can be built, or replays this one (see [SongNavigation.previous]). */
    override fun previous() = betweenFrames {
        val current = song ?: return@betweenFrames
        val here = position
        // Songs before this one, nearest first; if none builds, this one again (its band built once, so it will again).
        navigate(current) { playFirstBuildable((here - 1 downTo 0) + here) }
    }

    /** Runs [request] on the render thread at the start of the next frame, unless the run has ended by then. */
    private fun betweenFrames(request: () -> Unit) {
        val host = host ?: return
        if (isEndRequested) return
        host.app.enqueue(Runnable { if (!isEndRequested) request() })
    }

    /**
     * A navigation request: tears [from] down and starts the song [start] picks, which is put on the transport again
     * even if it is the same one, so a replay starts from its intro.
     */
    private inline fun navigate(from: Song, start: () -> Unit) {
        tearDown(from)
        onTransport = null
        start()
    }

    /** Starts the first song from [from] on whose band can be built, as [playFirstBuildable] does. */
    private fun playFrom(from: Int) = playFirstBuildable(from until songCount)

    /**
     * Starts the first of the songs at [candidates] (positions in the loaded songs, tried in order) whose band can be
     * built, on the transport (swapped onto it, paused at the start of its intro, unless it is already there). A band
     * that can't be built is reported and skipped, so the next candidate is tried; if none is left, the run ends. Once
     * the run has been asked to end, no further song is tried.
     */
    private fun playFirstBuildable(candidates: Iterable<Int>) {
        val songs = checkNotNull(loaded).songs
        for (candidate in candidates) {
            if (isEndRequested) return
            val next = songs[candidate]
            position = candidate
            if (next !== onTransport) {
                with(checkNotNull(transport)) {
                    pause()
                    swapSong(next.sequence)
                }
                onTransport = next
            }
            if (play(next)) return
        }
        end()
    }

    /**
     * Starts [loaded]: makes its performance and builds its band, makes its managers, and only then attaches them all.
     * A band that can't be built is reported (with that it is skipped, in a playlist) and nothing is attached: returns
     * false.
     */
    private fun play(loaded: LoadedSong): Boolean {
        val host = checkNotNull(host)
        val transport = checkNotNull(transport)
        val performance = PerformanceManager(
            app = host.app,
            sequence = loaded.sequence,
            fileName = loaded.name,
            config = config,
            assets = checkNotNull(assets),
            collectors = CollectorsManager(),
            onError = { message, cause -> report(SessionFailure(FailureKind.NonFatal, message, cause)) },
            ticksInstruments = host.ticksInstruments,
            run = runState,
            navigation = this,
        )
        try {
            performance.buildBand(onProgress = { request.listener.bandProgress(loaded.index, it) })
        } catch (e: Exception) {
            val message = request.songFailure("The band for \"${loaded.name}\" couldn't be built.")
            report(SessionFailure(FailureKind.Band, message, e, songIndex = loaded.index))
            return false
        }
        val managers = instantiateManagers(
            performance = performance,
            transport = transport,
            onPlaybackComplete = { songPlayedOut(performance) },
            profile = host.managerProfile,
            isRecording = !request.mode.isInteractive,
            isStaging = request.mode.isStaging,
        ) + host.extrasFor(performance).onEach(performance::register)

        with(host.app) {
            stateManager.attach(performance)
            stateManager.attachAll(managers)
            rootNode.attachChild(performance.root)
        }
        song = Song(loaded.index, performance, managers)
        request.listener.songStarted(loaded.index)
        return true
    }

    /**
     * The song of [performance] has played to the end of its outro (its playback says so every frame until it goes):
     * its managers are told ([BaseManager.songFinished]), then the next song starts in its place, or after the last,
     * the run ends.
     */
    private fun songPlayedOut(performance: PerformanceManager) {
        val song = song?.takeIf { it.performance === performance } ?: return
        try {
            song.managers.forEach(BaseManager::songFinished)
        } finally {
            val next = checkNotNull(loaded).songs.getOrNull(position + 1)
            if (next == null) {
                end()
            } else {
                // The next song is paused and swapped onto the transport, at the start of its intro (after device
                // preparation); it plays once its band has been drawn. If its band can't be built, the songs after it
                // are tried in turn.
                tearDown(song)
                playFrom(position + 1)
            }
        }
    }

    /** Takes everything [song] attached away: its managers in reverse, then its performance, then its root node. */
    private fun tearDown(song: Song) {
        this.song = null
        val app = checkNotNull(host).app
        val states = song.managers.asReversed() + song.performance
        states.forEach(app.stateManager::detach)
        app.rootNode.detachChild(song.performance.root)
        // An earlier song's states the engine has since cleaned up can go; its next frame cleans these.
        tornDown = tornDown.filter(AppState::isInitialized) + states
    }

    private fun closeOutput() {
        val transport = transport
        if (transport != null) transport.close() else loaded?.output?.close()
    }

    private fun stopApp() {
        val host = host ?: return
        if (isAppStopped.compareAndSet(false, true)) host.stopApp()
    }

    private fun report(failure: SessionFailure) = request.listener.failed(failure)

    companion object {
        /**
         * The engine stopping, in the app's words: what a session reports when its engine fails ([FailureKind.Engine]),
         * and what the renderer child says when it dies of an exception nothing caught.
         */
        const val ENGINE_STOPPED: String = "The 3D engine stopped unexpectedly."
    }
}

/**
 * A song while it plays: its [index] in the request's songs, its [performance] (its band and root node) and [managers]
 * (the shared ones, then the shell's extras, in the order they were attached).
 */
class Song(
    val index: Int,
    val performance: PerformanceManager,
    val managers: List<BaseManager>,
)

/** What a platform's shell gives the [PerformanceSession] it hosts. */
interface SessionHost {
    /** The app the run is shown in. */
    val app: SimpleApplication

    /** Which managers each song gets: all of them in a window, or only those that work without one. */
    val managerProfile: ManagerProfile

    /** Whether the run has post-processing (bloom, anti-aliasing and shadows). */
    val isPostProcessed: Boolean

    /** Whether each song's performance ticks its band every frame; off for a run whose band is ticked by hand. */
    val ticksInstruments: Boolean

    /** Stops the app. The session calls it at most once, when the run ends while the app is running. */
    fun stopApp()

    /**
     * The managers this shell adds to each song besides the shared ones (desktop record mode's recording; Android's
     * input and loading progress), made for the song's [performance]. They are attached after the shared managers and
     * torn down with them, and hear [songFinished][BaseManager.songFinished] too.
     */
    fun extrasFor(performance: PerformanceManager): List<BaseManager> = emptyList()
}

/**
 * What a shell does with jME's word that its engine failed (`Application.handleError`): logs it, and hands it to
 * [session] ([PerformanceSession.engineFailed]) as [cause], or as [errorMessage] if jME gave no exception.
 */
internal fun SimpleApplication.reportEngineFailure(
    session: PerformanceSession,
    errorMessage: String?,
    cause: Throwable?,
) {
    logger().error("The 3D engine failed: $errorMessage", cause)
    session.engineFailed(cause ?: IllegalStateException(errorMessage ?: "The 3D engine failed."))
}

/**
 * What a shell does as its engine goes, once the session has heard: takes the scene down, empties the asset cache and
 * drops the input mappings, so nothing of the run outlives the app.
 */
internal fun SimpleApplication.releaseScene() {
    rootNode.detachAllChildren()
    assetManager.clearCache()
    inputManager?.clearMappings()
}
