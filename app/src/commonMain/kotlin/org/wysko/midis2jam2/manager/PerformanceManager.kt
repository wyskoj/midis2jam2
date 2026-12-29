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

package org.wysko.midis2jam2.manager

import com.jme3.app.Application
import com.jme3.app.SimpleApplication
import com.jme3.app.state.AbstractAppState
import com.jme3.app.state.AppStateManager
import com.jme3.asset.AssetLoadException
import com.jme3.asset.AssetNotFoundException
import com.jme3.scene.Node
import currentPlatform
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.instrument.algorithmic.InstrumentAssignment
import org.wysko.midis2jam2.manager.CollectorsManager.Companion.registerCollector
import org.wysko.midis2jam2.manager.camera.CameraManager
import org.wysko.midis2jam2.session.RunState
import org.wysko.midis2jam2.session.SongNavigation
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.util.logger
import org.wysko.midis2jam2.world.AssetLoader
import org.wysko.midis2jam2.world.assetLoader
import org.wysko.midis2jam2.world.background.BackgroundController
import org.wysko.midis2jam2.world.background.BackgroundFactory
import org.wysko.midis2jam2.world.background.BackgroundImageFormatException
import org.wysko.midis2jam2.world.background.BackgroundImageMissingException
import org.wysko.midis2jam2.world.model
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One song's performance: its band (the [instruments]) and the [root] node they hang from.
 *
 * It is made with everything the band needs: the [app], the song ([sequence] and [fileName]), the [config], the
 * [assets] the band is loaded with, and the song's [collectors]. The band is then built with [buildBand], and only
 * after that is this attached, so what is attached alongside it (the drum-set visibility, for one) finds the band
 * already there.
 *
 * It is also what the song's managers are handed (see [BaseManager]): once they are made it holds a reference to each
 * one the others need ([playback], [stage], and so on), set by [register].
 *
 * Once attached, it sets up the background, and each frame it reads the time and ticks the band with it. It leaves
 * the transport and the app alone: whoever made it owns those, and ends them.
 */
class PerformanceManager(
    val app: SimpleApplication,
    val sequence: TimeBasedSequence,
    val fileName: String,
    val config: PerformanceConfig,
    /** Loads the band's models, materials and textures. Instruments reach it as [assetLoader] and [model]. */
    val assets: AssetLoader,
    /** The song's collectors, moved by the playback when it seeks or loops. Instruments join with [registerCollector]. */
    val collectors: CollectorsManager,
    /**
     * Told of each failure that doesn't stop the performance (a background that can't be used, which is replaced by
     * the default one): a message for the user, and its cause.
     */
    private val onError: (message: String, cause: Throwable) -> Unit,
    /**
     * Whether this ticks the band each frame. Off for a run that ticks it by hand: the tests, which drive the band's
     * time themselves so that a slow machine can't change the result.
     */
    private val ticksInstruments: Boolean = true,
    /** What outlives this song: the state of the whole run, the same for each of its songs. */
    val run: RunState = RunState(),
    /** Where this song is in its run, and how to move to another: ask it from an input handler. */
    val navigation: SongNavigation = SongNavigation.None,
) : AbstractAppState() {
    val root: Node = Node()

    private var band: List<Instrument>? = null

    private var playbackManager: PlaybackManager? = null
    private var drumSetVisibilityManager: DrumSetVisibilityManager? = null
    private var stageManager: StageManager? = null
    private var fadeManager: FadeManager? = null
    private var cameraManager: CameraManager? = null

    /**
     * The song's debug text, or `null` where it isn't made (a headless performance has none) or before the managers
     * are.
     */
    var debugText: DebugTextManager? = null
        private set

    /**
     * The song's fretting readout switch, or `null` until the managers are made, so that a band shown without
     * managers has no readout.
     */
    var frettingDebug: FrettingDebugManager? = null
        private set

    /** The song's lyric display, or `null` where it isn't made: the song has no lyrics, or they are turned off. */
    var lyrics: LyricManager? = null
        private set

    /** The song's playback. Fails if the managers haven't been made yet (see [register]). */
    val playback: PlaybackManager get() = handed(playbackManager, "playback")

    /** The song's drum-set visibility. Fails if the managers haven't been made yet (see [register]). */
    val drumSetVisibility: DrumSetVisibilityManager get() = handed(drumSetVisibilityManager, "drum-set visibility")

    /** The song's stage. Fails if the managers haven't been made yet (see [register]). */
    val stage: StageManager get() = handed(stageManager, "stage")

    /** The song's fade. Fails if the managers haven't been made yet (see [register]). */
    val fade: FadeManager get() = handed(fadeManager, "fade")

    /** The song's camera. Fails if the managers haven't been made yet (see [register]). */
    val camera: CameraManager get() = handed(cameraManager, "camera")

    /** Where the band is in the song on this frame, as [playback] read it. */
    val time: Duration get() = playback.time

    /**
     * Takes [manager] as the song's, if it is one the others look for, so that they reach it through this. The
     * managers are made together by [instantiateManagers], which does this for each; a manager replaced on its own
     * is registered again in the same way.
     */
    fun register(manager: BaseManager) {
        when (manager) {
            is PlaybackManager -> playbackManager = manager
            is DrumSetVisibilityManager -> drumSetVisibilityManager = manager
            is StageManager -> stageManager = manager
            is FadeManager -> fadeManager = manager
            is CameraManager -> cameraManager = manager
            is DebugTextManager -> debugText = manager
            is FrettingDebugManager -> frettingDebug = manager
            is LyricManager -> lyrics = manager
            else -> Unit
        }
    }

    private fun <T> handed(manager: T?, name: String): T = checkNotNull(manager) {
        "The $name manager of \"$fileName\" was read before the managers were made (see instantiateManagers)."
    }

    /** The band. Fails if it hasn't been [built][buildBand] yet. */
    val instruments: List<Instrument>
        get() = checkNotNull(band) { "The band for \"$fileName\" was read before it was built (see buildBand)." }

    /**
     * Builds the band for the song, telling [onProgress] how far it has got (from 0 to 1). Called once, on the render
     * thread, before this is attached: a band that can't be built fails here, before anything of the song is attached.
     */
    fun buildBand(onProgress: (Float) -> Unit = {}) {
        check(band == null) { "The band for \"$fileName\" has already been built." }
        val built = InstrumentAssignment.assign(this, sequence, onProgress)
        // The keys are numbered across the whole band, so they're fixed before any instrument is dropped.
        band = built
        built.forEach(Instrument::fixArrangementKey)
        if (!config.isArranging) band = withoutHidden(built)
    }

    /** Drops the instruments the arrangement hides; the song still sounds, as playback doesn't depend on the band. */
    private fun withoutHidden(built: List<Instrument>): List<Instrument> {
        val hidden = config.arrangement.instruments.filterValues { it.hidden == true }.keys
        if (hidden.isEmpty()) return built
        val (dropped, kept) = built.partition { it.arrangementKey in hidden }
        dropped.forEach { root.detachChild(it.arrangement) }
        return kept
    }

    override fun initialize(stateManager: AppStateManager, app: Application) {
        checkNotNull(band) { "The band for \"$fileName\" must be built (buildBand) before the performance is attached." }
        super.initialize(stateManager, app)
        setUpBackground()
    }

    /**
     * Shows the background the settings chose. One that can't be used is replaced by the default one, and the reason
     * is reported to [onError].
     */
    private fun setUpBackground() {
        try {
            BackgroundController.configureBackground(this, config, root, currentPlatform)
        } catch (e: BackgroundImageMissingException) {
            fallBackToDefaultBackground(e.message ?: "Not all cubemap background images have been assigned.", e)
        } catch (e: BackgroundImageFormatException) {
            fallBackToDefaultBackground(e.message ?: "There was an error loading the images for the background.", e)
        } catch (e: IllegalArgumentException) {
            fallBackToDefaultBackground(
                when (e.message) {
                    "Image width and height must be the same" -> "The background images must be square."
                    else -> e.message ?: "There was an error loading the images for the background."
                },
                e,
            )
        } catch (e: AssetNotFoundException) {
            fallBackToDefaultBackground(
                "One or more background images could not be found. Please check your background settings.",
                e,
            )
        } catch (e: AssetLoadException) {
            fallBackToDefaultBackground(
                "There was an error loading the background images. Did you remember to assign them in the settings?",
                e,
            )
        }
    }

    private fun fallBackToDefaultBackground(message: String, cause: Throwable) {
        logger().warn(message)
        onError(message, cause)
        root.attachChild(BackgroundFactory.Default(app.assetManager).create())
    }

    /**
     * Starts the frame by reading the performance's time ([PlaybackManager.startFrame]), then ticks the band with it,
     * unless it is [ticked by hand][ticksInstruments]. This is attached before the managers, so it is updated first,
     * and the band and the managers all see the time of this frame rather than the one before. A song with no
     * playback running has no time to read.
     */
    override fun update(tpf: Float) {
        super.update(tpf)
        playbackManager?.takeIf { it.isInitialized && it.isEnabled }?.startFrame(tpf)
        if (ticksInstruments) {
            val delta = tpf.toDouble().seconds
            instruments.forEach { it.tick(time, delta) }
        }
    }
}
