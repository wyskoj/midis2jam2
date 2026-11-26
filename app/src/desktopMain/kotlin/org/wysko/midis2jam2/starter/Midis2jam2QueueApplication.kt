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

package org.wysko.midis2jam2.starter

import Platform
import ch.qos.logback.core.util.EnvUtil.isWindows
import com.jme3.app.SimpleApplication
import org.koin.mp.KoinPlatformTools
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.DesktopPlaylistPerformanceManager
import org.wysko.midis2jam2.domain.ErrorLogService
import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.WindowMode
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.instantiateManagers
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.Transport
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.world.AssetLoader
import javax.sound.midi.Synthesizer

internal class Midis2jam2QueueApplication(
    private val sequences: List<TimeBasedSequence>,
    private val fileNames: List<String>,
    private val config: PerformanceConfig,
    private val onTrackStart: (Int) -> Unit,
    private val onPlaylistFinish: () -> Unit,
    private val synthesizer: Synthesizer?,
    private val midiPorts: MidiPorts,
) : SimpleApplication() {
    private data class TrackRuntimeBundle(
        val performanceManager: DesktopPlaylistPerformanceManager,
        val managers: List<BaseManager>,
        val assetLoader: AssetLoader,
    )

    private val errorLogService = KoinPlatformTools.defaultContext().get().get<ErrorLogService>()

    /**
     * The one transport the whole playlist plays on, made for the first song and given each next one, so the devices
     * stay open between songs. Each song starts paused at the start of its intro, after device preparation, until its
     * band is on screen.
     */
    private var transport: Transport? = null
    private var currentSongIndex = -1
    private var currentRuntimeBundle: TrackRuntimeBundle? = null
    private var isAdvancing = false
    private var isStopping = false
    private var isShutDown = false
    private var hasFinished = false

    override fun simpleInitApp() {
        if (config.settings.graphicsSettings.windowMode ==
            WindowMode.BorderlessFullscreen && isWindows()
        ) {
            applyBorderlessWindow(context)
        }
        setupState(config, platform = Platform.Desktop)
        playFrom(0)
    }

    private fun playFrom(startIndex: Int) {
        var index = startIndex
        while (index in sequences.indices) {
            if (loadSong(index)) {
                return
            }
            index++
        }
        stop()
    }

    private fun loadSong(index: Int): Boolean = runCatching {
        teardownCurrentRuntime()

        // A queue never loops: the next song follows instead.
        val transport = this.transport?.apply {
            pause()
            swapSong(sequences[index])
        } ?: config.liveTransport(sequences[index], midiPorts, isLooping = false).also { this.transport = it }

        val performanceManager = DesktopPlaylistPerformanceManager(
            fileName = fileNames[index],
            transport = transport,
            midiFile = sequences[index],
            onClose = {},
            config = config
        )
        val assetLoader = AssetLoader()
        val managers = instantiateManagers(
            config = config,
            sequence = sequences[index],
            transport = transport,
            onPlaybackComplete = { onTrackCompleted() },
        )

        stateManager.attach(assetLoader)
        stateManager.attach(performanceManager)
        stateManager.attachAll(*managers.toTypedArray())
        rootNode.attachChild(performanceManager.root)

        currentRuntimeBundle = TrackRuntimeBundle(
            performanceManager = performanceManager,
            managers = managers,
            assetLoader = assetLoader,
        )
        currentSongIndex = index
        onTrackStart(index)
        true
    }.getOrElse { error ->
        errorLogService.addError(
            message = "There was an error loading queued track \"${fileNames.getOrNull(index) ?: index}\". Skipping track.",
            stackTrace = error.stackTraceToString(),
        )
        false
    }

    private fun onTrackCompleted() {
        if (isStopping || isAdvancing) return
        isAdvancing = true
        try {
            playFrom(currentSongIndex + 1)
        } finally {
            isAdvancing = false
        }
    }

    private fun teardownCurrentRuntime() {
        currentRuntimeBundle?.let { bundle ->
            bundle.managers.reversed().forEach(stateManager::detach)
            stateManager.detach(bundle.performanceManager)
            stateManager.detach(bundle.assetLoader)
            rootNode.detachChild(bundle.performanceManager.root)
        }
        currentRuntimeBundle = null
    }

    override fun stop() {
        if (isStopping) return
        isStopping = true
        shutdownRuntime()
        super.stop()
    }

    override fun destroy() {
        shutdownRuntime()
        super.destroy()
    }

    private fun shutdownRuntime() {
        if (isShutDown) return
        isShutDown = true
        teardownCurrentRuntime()
        transport?.close()
        if (!hasFinished) {
            hasFinished = true
            onPlaylistFinish()
        }
    }
}
