/*
 * Copyright (C) 2025 Jacob Wysko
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

package org.wysko.midis2jam2.starter

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jme3.app.SimpleApplication
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.source
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.wysko.midis2jam2.Midis2jam2Action
import org.wysko.midis2jam2.domain.ApplicationService
import org.wysko.midis2jam2.domain.ErrorLogService
import org.wysko.midis2jam2.domain.MidiService
import org.wysko.midis2jam2.manager.AndroidInputManager
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.LoadingProgress
import org.wysko.midis2jam2.manager.ManagerProfile
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.camera.AndroidCameraManager
import org.wysko.midis2jam2.manager.camera.CameraManager
import org.wysko.midis2jam2.manager.camera.CameraStateListener
import org.wysko.midis2jam2.midi.sysex.CameraMessage
import org.wysko.midis2jam2.midi.sysex.SysExCollector
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.session.SessionHost
import org.wysko.midis2jam2.session.SessionListener
import org.wysko.midis2jam2.session.SongSource
import org.wysko.midis2jam2.session.releaseScene
import org.wysko.midis2jam2.session.reportEngineFailure
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.util.logger
import java.io.File
import kotlin.concurrent.thread

/**
 * The Android shell: the jME application the performance's view shows, hosting one [PerformanceSession] of the file
 * chosen on the home screen.
 *
 * Once the engine has initialised, the session's load step runs on a thread of its own (reading the file through
 * FileKit, then opening FluidSynth with the chosen soundbank and a channel set for each MIDI port), while the view
 * shows its loading screen; then the session starts on the render thread. [LoadingProgress] is made up front, so it
 * reports the load's stages, then what the session reports: the band's build progress, and the song started (ready).
 *
 * Each song gets an [AndroidInputManager] besides the shared managers ([extrasFor]). The UI thread's calls (actions,
 * camera-state and playback-state listeners) go through references held here, set as each song's managers are made.
 *
 * Failures go to the error log, and finished calls [onFinish] once, on the main thread, which finishes the activity.
 * Every way of leaving ends the run once: [stop] and [requestClose] (and [Midis2jam2Harness.shutdown] through them),
 * an engine failure ([handleError], which [Midis2jam2Harness] forwards, since it replaces the context's listener), and
 * the engine going ([destroy], [renderThreadEnded]).
 */
internal class Midis2jam2Application(
    private val onFinish: () -> Unit = {},
) : SimpleApplication(), SessionHost, KoinComponent {
    /** Made up front, so that it can report the stages that come before the performance is made. */
    private val loadingProgress = LoadingProgress()

    private val errorLog: ErrorLogService = get()

    private val session: PerformanceSession = PerformanceSession(launchRequest())

    /** The render thread, once the engine has initialised. */
    @Volatile
    private var engineThread: Thread? = null

    /** Whether the session has been started on the render thread; until then the engine going only ends the run. */
    @Volatile
    private var isSessionStarted = false

    private var isDestroyed = false

    /** The playing song's input manager, which the UI thread's actions go to. */
    @Volatile
    private var androidInput: AndroidInputManager? = null

    // Read and written on the render thread only.
    private var songCamera: CameraManager? = null
    private var cameraStateListener: CameraStateListener? = null
    private var playbackStateListener: ((Boolean) -> Unit)? = null

    init {
        assetConfigLogger // quiets jME's warnings about loaders the app doesn't ship
    }

    override val app: SimpleApplication
        get() = this

    override val managerProfile: ManagerProfile
        get() = ManagerProfile.Full

    override val isPostProcessed: Boolean
        get() = true

    override val ticksInstruments: Boolean
        get() = true

    override fun initialize() {
        engineThread = Thread.currentThread()
        super.initialize()
    }

    override fun simpleInitApp() {
        thread(name = "performance-load", isDaemon = true) {
            if (!session.load()) return@thread
            loadingProgress.onLoadingStage(LoadingStage.BuildingBand)
            enqueueTask {
                // No camera sets the field of view when it starts here (the free camera that does on desktop isn't
                // used on Android), so it is set to the user's once.
                camera.fov = session.config.settings.cameraSettings.defaultFieldOfView
                isSessionStarted = true
                try {
                    session.start(this)
                } catch (e: Exception) {
                    // A queued task's exception is only kept by jME, never thrown, so it is reported here.
                    session.engineFailed(e)
                }
            }
        }
    }

    /** Each song's input manager; it and the song's camera get the UI's listeners. */
    override fun extrasFor(performance: PerformanceManager): List<BaseManager> {
        val input = AndroidInputManager(performance)
        playbackStateListener?.let(input::registerPlaybackStateListener)
        songCamera = performance.camera.also { camera -> cameraStateListener?.let(camera::registerCameraStateListener) }
        androidInput = input
        return listOf(input)
    }

    /** Ends the run (the session stops the app). */
    override fun stop(waitFor: Boolean) {
        session.end()
    }

    override fun requestClose(esc: Boolean) {
        session.end()
    }

    override fun stopApp() {
        super.stop(false)
    }

    /**
     * jME's Android context calls this (through [Midis2jam2Harness]) from its render thread's uncaught-exception
     * handler, so the render thread is ending: the failure is reported, the run ends, and since no frame will come to
     * destroy the app, it is destroyed here.
     */
    override fun handleError(errorMessage: String?, t: Throwable?) {
        reportEngineFailure(session, errorMessage, t)
        if (Thread.currentThread() === engineThread && isSessionStarted) destroy()
    }

    /**
     * The engine runs no more frames: ends the run, if it hasn't ended, and lets go of the scene. Runs once, on the
     * render thread (after its last frame, or as it fails).
     */
    override fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        try {
            engineGone()
        } finally {
            releaseScene()
            super.destroy()
        }
    }

    /**
     * The view's render thread has exited (the view was taken off the screen, as the activity went), so no frame will
     * run again, nor [destroy]: the run is ended here, on the UI thread.
     */
    fun renderThreadEnded() {
        engineGone()
    }

    /** Ends the run once the engine will run no more frames: the session ends it here, or the load does. */
    private fun engineGone() {
        if (isSessionStarted) session.engineStopped() else session.end()
    }

    fun callAction(action: Midis2jam2Action) {
        androidInput?.callAction(action)
    }

    fun registerProgressListener(listener: ProgressListener): Unit =
        loadingProgress.registerProgressListener(listener)

    /** Gives [listener] the camera's mode changes, from the playing song and every song after. */
    fun registerCameraStateListener(listener: CameraStateListener): Unit = enqueueTask {
        cameraStateListener = listener
        songCamera?.registerCameraStateListener(listener)
    }

    /** Gives [listener] whether the song plays, from the playing song and every song after. */
    fun registerPlaybackStateListener(listener: (Boolean) -> Unit): Unit = enqueueTask {
        playbackStateListener = listener
        androidInput?.registerPlaybackStateListener(listener)
    }

    private fun enqueueTask(block: () -> Unit) {
        enqueue(Runnable(block))
    }

    private fun launchRequest(): LaunchRequest {
        val applicationService: ApplicationService = get()
        val config = applicationService.config.value ?: PerformanceConfig()
        val midiService: MidiService = get()
        return LaunchRequest(
            // Without a file (the activity came back after the app was stopped), there is nothing to play: it closes.
            songs = listOfNotNull(applicationService.midiFile.value?.let(::songSource)),
            config = config,
            mode = PerformanceMode.Play,
            output = AndroidOutput(
                soundbank = config.soundbank,
                devices = midiService::getMidiDevices,
                resolveSoundbank = ::resolveSoundbankPath,
                onOpening = { loadingProgress.onLoadingStage(LoadingStage.LoadingSoundbank) },
            ),
            listener = Reports(),
        )
    }

    private fun songSource(file: PlatformFile) = SongSource(file.name) {
        loadingProgress.onLoadingStage(LoadingStage.ReadingMidi)
        file.source().buffered().use { it.readByteArray() }
    }

    private fun resolveSoundbankPath(path: String): String {
        val context: Context = get()
        val directFile = File(path)
        if (directFile.exists()) {
            return directFile.absolutePath
        }

        val fallbackFile = File(context.filesDir, "soundbanks/${directFile.name}")
        return fallbackFile.absolutePath
    }

    /** Passes the session's reports on: progress to the loading screen, failures to the error log, the end to [onFinish]. */
    private inner class Reports : SessionListener {
        override fun bandProgress(index: Int, progress: Float) = loadingProgress.onLoadingProgress(progress)

        override fun songStarted(index: Int) = loadingProgress.onReady()

        override fun failed(failure: SessionFailure) {
            logger().error(failure.message, failure.cause)
            errorLog.addFailure(failure)
        }

        override fun finished() {
            Handler(Looper.getMainLooper()).post { onFinish() }
        }
    }
}

internal actual fun getCameraManager(context: PerformanceManager, events: SysExCollector<CameraMessage>): CameraManager = AndroidCameraManager(context, events)
