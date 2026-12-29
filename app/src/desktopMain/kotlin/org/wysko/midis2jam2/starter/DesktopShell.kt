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

package org.wysko.midis2jam2.starter

import com.jme3.app.SimpleApplication
import com.jme3.scene.threadwarden.SceneGraphThreadWarden
import com.jme3.system.JmeContext
import com.jme3.system.Timer
import com.jme3.system.lwjgl.LwjglContext
import com.jme3.texture.FrameBuffer
import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.WindowMode
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.ManagerProfile
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.record.FixedStepTimer
import org.wysko.midis2jam2.record.OfflineRecordingOutput
import org.wysko.midis2jam2.record.RecordingSynthesizer
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.record.RecordingListener
import org.wysko.midis2jam2.record.RecordingManager
import org.wysko.midis2jam2.record.StopRecordingDialog
import org.wysko.midis2jam2.record.StopRecordingText
import org.wysko.midis2jam2.record.claimViewPortsForVideo
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SessionHost
import org.wysko.midis2jam2.session.releaseScene
import org.wysko.midis2jam2.session.reportEngineFailure
import org.wysko.midis2jam2.starter.configuration.Resolution
import kotlinx.coroutines.runBlocking
import midis2jam2.app.generated.resources.Res
import midis2jam2.app.generated.resources.arrange_dialog_cancel
import midis2jam2.app.generated.resources.arrange_dialog_save
import midis2jam2.app.generated.resources.arrange_object_awaiting
import midis2jam2.app.generated.resources.arrange_object_hidden
import midis2jam2.app.generated.resources.arrange_object_pitch
import midis2jam2.app.generated.resources.arrange_object_reset
import midis2jam2.app.generated.resources.arrange_object_roll
import midis2jam2.app.generated.resources.arrange_object_scale
import midis2jam2.app.generated.resources.arrange_object_x
import midis2jam2.app.generated.resources.arrange_object_y
import midis2jam2.app.generated.resources.arrange_object_yaw
import midis2jam2.app.generated.resources.arrange_object_z
import midis2jam2.app.generated.resources.record_stop_body
import midis2jam2.app.generated.resources.record_stop_confirm
import midis2jam2.app.generated.resources.record_stop_keep
import midis2jam2.app.generated.resources.record_stop_title
import org.jetbrains.compose.resources.getString
import midis2jam2.app.generated.resources.instrument_drum_kit
import org.wysko.midis2jam2.instrument.algorithmic.assignment.KitLooks
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Looks
import org.jetbrains.compose.resources.StringResource
import org.wysko.midis2jam2.arrange.ArrangementMenuDialog
import org.wysko.midis2jam2.arrange.ArrangementMenuText
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import org.wysko.midis2jam2.arrange.ArrangementObjectPositionText
import org.wysko.midis2jam2.arrange.ObjectPositionPanel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import com.jme3.system.AppSettings as JmeAppSettings

/**
 * The desktop's jME application, which hosts a [PerformanceSession]: the session plays the songs, and this gives it a
 * window to play them in.
 *
 * In a window ([ShellOptions.isWindowed]) it applies the steps only a window needs: the settings measured from the
 * screen, the borderless window on Windows, and the GLFW joystick workaround. Without one it runs on jME's headless
 * context, with those steps off and only the managers that work without a window, so the tests run what ships.
 *
 * In record mode ([ShellOptions.recording]) it records the run to a video: the window is the video's shape (its size
 * if it fits on the screen) and the frames are a fixed step apart, at the video's frame rate; the viewports are claimed
 * for the video before anything else is set up; and each song gets a [RecordingManager] (the shell's
 * [extras][extrasFor]), which completes the video when the song has played to its end and cancels it if the song is
 * torn down first, and a [StopRecordingDialog], which asks before closing the window throws the recording away.
 *
 * Stopping it ([stop], from any thread) ends the session, which stops the app once; so does its window's close button
 * ([requestClose]). Its window closing ([destroy]) ends the session too. An engine failure ([handleError]) is reported
 * by the session as the engine stopping, and ends it: jME's native error dialog never shows.
 */
internal class DesktopShell(
    private val session: PerformanceSession,
    private val options: ShellOptions = ShellOptions(),
) : SimpleApplication(), SessionHost {

    /** Released once the engine has ended ([destroy] has run), or if it never starts. */
    private val engineEnded = CountDownLatch(1)

    private val isDestroyed = AtomicBoolean(false)

    /** The engine's thread, once the app has begun initialising on it. */
    @Volatile
    private var engineThread: Thread? = null

    /** In record mode, the song's dialog asking whether to stop recording. */
    private var stopRecordingDialog: StopRecordingDialog? = null

    /** In a window, the window [launch] opened, as [performanceWindow] decided it. */
    private var window: PerformanceWindow? = null

    /** In record mode, the video's frame buffer, which the viewports draw into once claimed. */
    private var videoFrameBuffer: FrameBuffer? = null

    init {
        assetConfigLogger // quiets jME's warnings about loaders the app doesn't ship
        require(options.recording == null || session.mode == PerformanceMode.Record) {
            "A recording's session must be in record mode."
        }
    }

    override val app: SimpleApplication
        get() = this

    override val managerProfile: ManagerProfile
        get() = options.managerProfile

    /**
     * On, headless too: the post-processing is set up without fault on jME's null renderer, which draws nothing, so
     * its filters are made but never initialised.
     */
    override val isPostProcessed: Boolean
        get() = true

    override val ticksInstruments: Boolean
        get() = options.ticksInstruments

    /**
     * Opens the window (or the headless context) and returns; the session starts on the engine's thread once the app
     * has initialised. Call it once the session has [loaded][PerformanceSession.load]. If the run has ended by then, no
     * window opens.
     */
    fun launch() {
        if (session.hasEnded) {
            engineEnded.countDown()
            return
        }
        if (options.isWindowed) {
            val recording = options.recording?.options
            window = applyConfigurations(session.config, recording?.let { Resolution(it.width, it.height) })
            recording?.let(::configureForRecording)
        } else {
            applyHeadlessConfiguration()
        }
        options.timer?.let(::setTimer)
        start(if (options.isWindowed) JmeContext.Type.Display else JmeContext.Type.Headless)
    }

    /**
     * Draws as fast as frames can be encoded rather than at the screen's pace. (The window is already the video's shape, at its
     * size if it fits on the screen: [performanceWindow] sees to that.)
     */
    private fun configureForRecording(options: RecordOptions) {
        settings.apply {
            isVSync = false
            frameRate = -1
            title = "midis2jam2 — Recording"
        }
        setTimer(FixedStepTimer(options.fps))
    }

    private fun applyHeadlessConfiguration() {
        setSettings(
            JmeAppSettings(true).apply {
                audioRenderer = null
                frameRate = options.frameRate
                setUseJoysticks(session.config.settings.controlsSettings.isGamepadEnabled)
            }
        )
        setDisplayStatView(false)
        setDisplayFps(false)
        isPauseOnLostFocus = false
        isShowSettings = false
    }

    override fun simpleInitApp() {
        if (options.isWindowed) {
            installGlfwJoystickCallbackWorkaround()
            window?.let { window ->
                when {
                    window.mode == WindowMode.BorderlessFullscreen -> applyBorderlessWindow(context, window.monitor)
                    window.mode == WindowMode.Fullscreen && window.isOnOtherMonitor ->
                        applyFullscreenOn(context, window.monitor!!, window.size!!, settings.frequency)
                }
            }
        }
        // Before the run is set up, so the post-processing draws into the video, and the cameras are its size.
        options.recording?.let { videoFrameBuffer = claimViewPortsForVideo(this, it.options) }
        session.start(this)
    }

    /**
     * In record mode, a [RecordingManager] for each song, and the [StopRecordingDialog] that asks before closing the
     * window or Escape throws the recording away.
     */
    override fun extrasFor(performance: PerformanceManager): List<BaseManager> {
        val list = mutableListOf<BaseManager>()
        options.recording?.let {
            list.addAll(
                recordingManagers(it, performance)
            )
        }
        if (session.mode.isStaging) {
            list.addAll(stagingManagers(performance))
        }
        return list
    }

    fun recordingManagers(recording: ShellRecording, performance: PerformanceManager): List<BaseManager> {
        val dialog = StopRecordingDialog(performance, stopRecordingText())
        stopRecordingDialog = dialog
        return listOf(
            dialog,
            // Last, so it reads each frame after everything else has updated.
            RecordingManager(
                performance,
                recording.options,
                recording.synthesizer(),
                recording.listener,
                checkNotNull(videoFrameBuffer) { "The viewports weren't claimed for the video." },
            ),
        )
    }

    fun stagingManagers(performance: PerformanceManager): List<BaseManager> {
        val name = checkNotNull(performance.config.arrangementName) { "The stage must be arranged for a named arrangement" }
        val persistor = ArrangementLibrary.forUser().persistor(name)
        return listOf(
            ObjectPositionPanel(performance, arrangementObjectPositionText(), instrumentNames()),
            ArrangementMenuDialog(performance, arrangementMenuText(), persistor)
        )
    }

    override fun initialize() {
        engineThread = Thread.currentThread()
        super.initialize()
    }

    /**
     * jME's word that the engine failed: an exception on the engine thread (which LWJGL3's and the headless context's
     * uncaught-exception handlers bring here), a window that couldn't be created, and the like. Instead of jME's own
     * handling (its native error dialog), the session reports the engine stopped and ends the run, which stops the
     * app.
     *
     * A window's context destroys the app once it has been stopped, even after its thread failed. The headless context
     * doesn't, nor does any context whose window couldn't be created, so here the engine is let go of as [destroy]
     * would.
     */
    override fun handleError(errorMessage: String?, t: Throwable?) {
        reportEngineFailure(session, errorMessage, t)
        val engineThread = engineThread
        when {
            // The engine never started (its window couldn't be created): there is nothing to let go of.
            engineThread == null -> engineEnded.countDown()
            context.type == JmeContext.Type.Headless && Thread.currentThread() === engineThread -> destroy()
        }
    }

    /** Stops the app; only the session calls this, once. */
    override fun stopApp() = super.stop(false)

    /** Ends the session, which stops the app if it is running, and waits for the engine to end if [waitFor]. */
    override fun stop(waitFor: Boolean) {
        session.end()
        if (waitFor) engineEnded.await()
    }

    /**
     * The window's close button was pressed: ends the session, which stops the app. While recording, it asks first
     * ([StopRecordingDialog]), keeping the window open.
     */
    override fun requestClose(esc: Boolean) {
        val dialog = stopRecordingDialog?.takeIf { stateManager.hasState(it) && it.isInitialized }
        if (dialog == null) {
            session.end()
            return
        }
        // The window asks to close every frame until it's told not to.
        cancelWindowClose(context)
        dialog.open()
    }

    /**
     * Called once the engine ends: after a stop, or when the window is closed, which doesn't stop the app first. It
     * leaves the renderer alone: on LWJGL2 the GL context is already gone by now. Only the first call does anything.
     */
    override fun destroy() {
        if (!isDestroyed.compareAndSet(false, true)) return
        try {
            session.engineStopped()
        } finally {
            try {
                releaseScene()
                (context as? LwjglContext)?.systemListener = null
                // What jME's stop does, for an engine stopped without it (its window closed), so that the next app's
                // render thread may claim the scene graph when assertions are on.
                SceneGraphThreadWarden.reset()
                super.destroy()
            } finally {
                engineEnded.countDown()
            }
        }
    }
}

/**
 * How a [DesktopShell] runs.
 *
 * @property isWindowed Whether it opens a window. Without one it runs on jME's headless context, with the window-only
 * steps off.
 * @property timer The engine's timer, if not jME's own: a fixed-step timer makes every frame the same length, however
 * long it takes to draw.
 * @property frameRate The most frames a second the headless context draws (0 or less for no limit). A window's comes
 * from the settings.
 * @property ticksInstruments Whether each song's band is ticked every frame; off for a run whose band is ticked by hand.
 * @property managerProfile Which managers each song gets: by default all of them in a window, and those that work
 * without one headless.
 * @property recording Record mode: what to record, if the run is recorded to a video. The session must be in
 * [PerformanceMode.Record]. In a window, it sets the window's size and the timer; headless, they are left to the other
 * options.
 */
internal class ShellOptions(
    val isWindowed: Boolean = true,
    val timer: Timer? = null,
    val frameRate: Int = 60,
    val ticksInstruments: Boolean = true,
    val managerProfile: ManagerProfile = if (isWindowed) ManagerProfile.Full else ManagerProfile.Headless,
    val recording: ShellRecording? = null,
)

/**
 * What a run in record mode records, and how.
 *
 * @property options What to record: the file, the video's size and frame rate, its quality and encoder.
 * @property listener Hears how the recording goes, and how it ends.
 * @property synthesizer The synthesizer the audio is rendered with: the run's output's
 * ([OfflineRecordingOutput.synthesizer]). Asked for as each song starts, once the output is open.
 */
internal class ShellRecording(
    val options: RecordOptions,
    val listener: RecordingListener,
    val synthesizer: () -> RecordingSynthesizer,
)

/**
 * The stop-recording dialog's words, in the user's language. Looking them up reads the screen's density, which a
 * headless run (tests) doesn't have; there, or if the lookup fails any other way, they're in English, since a missing
 * translation mustn't stop a recording from starting.
 */
private fun stopRecordingText(): StopRecordingText = try {
    runBlocking {
        StopRecordingText(
            title = getString(Res.string.record_stop_title),
            body = getString(Res.string.record_stop_body),
            keep = getString(Res.string.record_stop_keep),
            stop = getString(Res.string.record_stop_confirm),
        )
    }
} catch (_: Exception) {
    StopRecordingText.English
}

/**
 * What every instrument the catalogue can build is called, in the user's language, by its name's resource. Empty if the
 * strings can't be looked up, as in a headless run; the instruments are then shown by their class names.
 */
private fun instrumentNames(): Map<StringResource, String> = try {
    val resources = Looks.byId.values.map { it.name } + KitLooks.auxiliaryNames.values + Res.string.instrument_drum_kit
    runBlocking { resources.distinct().associateWith { getString(it) } }
} catch (_: Exception) {
    emptyMap()
}

private fun arrangementObjectPositionText(): ArrangementObjectPositionText = try {
    runBlocking {
        ArrangementObjectPositionText(
            awaiting = getString(Res.string.arrange_object_awaiting),
            x = getString(Res.string.arrange_object_x),
            y = getString(Res.string.arrange_object_y),
            z = getString(Res.string.arrange_object_z),
            scale = getString(Res.string.arrange_object_scale),
            pitch = getString(Res.string.arrange_object_pitch),
            yaw = getString(Res.string.arrange_object_yaw),
            roll = getString(Res.string.arrange_object_roll),
            reset = getString(Res.string.arrange_object_reset),
            hidden = getString(Res.string.arrange_object_hidden),
        )
    }
} catch (_: Exception) {
    ArrangementObjectPositionText.English
}

private fun arrangementMenuText(): ArrangementMenuText = try {
    runBlocking {
        ArrangementMenuText(
            save = getString(Res.string.arrange_dialog_save),
            cancel = getString(Res.string.arrange_dialog_cancel),
        )
    }
} catch (_: Exception) {
    ArrangementMenuText.English
}
