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

package org.wysko.midis2jam2.manager.camera

import com.jme3.app.Application
import com.jme3.input.controls.ActionListener
import org.wysko.midis2jam2.domain.settings.AppSettings.CameraSettings.AutoCamMode
import org.wysko.midis2jam2.domain.settings.AppSettings.CameraSettings.CinematicSettings.CinematicPacing
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.instrument.algorithmic.assignment.PERCUSSION_SUBJECTS
import org.wysko.midis2jam2.instrument.algorithmic.assignment.VoiceResolver
import org.wysko.midis2jam2.instrument.algorithmic.assignment.kitLookId
import org.wysko.midis2jam2.instrument.family.percussion.drumset.DrumSet
import org.wysko.midis2jam2.manager.ActionsManager
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.CollectorsManager.Companion.registerCollector
import org.wysko.midis2jam2.manager.camera.cinematic.CinematicCamPlugin
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.midi.sysex.AnglePreset
import org.wysko.midis2jam2.midi.sysex.CameraMessage
import org.wysko.midis2jam2.midi.sysex.CameraMessage.View
import org.wysko.midis2jam2.midi.sysex.CameraMode
import org.wysko.midis2jam2.midi.sysex.CameraView
import org.wysko.midis2jam2.midi.sysex.InstrumentTarget
import org.wysko.midis2jam2.midi.sysex.SysExCollector
import org.wysko.midis2jam2.midi.sysex.SysExEvent
import org.wysko.midis2jam2.util.logger

abstract class CameraManager(
    context: PerformanceManager,
    val cameraEvents: SysExCollector<CameraMessage>,
) : BaseManager(context), ActionListener {
    /** Every attached camera; auto-cams picked by SysEx are added as they are first needed. */
    protected val cameraPlugins: MutableList<CameraPlugin> = mutableListOf()
    protected lateinit var currentCameraPlugin: CameraPlugin

    /** The camera the auto-cam key turns on: the one chosen in the settings, until SysEx picks another. */
    protected lateinit var autoCamPlugin: CameraPlugin

    /** The smart auto-cam, if it is the current auto-cam and this has made it. */
    val cinematic: CinematicCamPlugin?
        get() = if (::autoCamPlugin.isInitialized) autoCamPlugin as? CinematicCamPlugin else null

    protected abstract fun createDeviceCameraPlugin(): DeviceCameraPlugin

    /** The camera the user drives on this device. Lazy, as the subclass that makes it isn't ready during construction. */
    protected val deviceCameraPlugin: DeviceCameraPlugin by lazy { createDeviceCameraPlugin() }
    protected abstract fun getDeviceCameraActions(): Array<String>

    protected val cameraStateListeners: MutableSet<CameraStateListener> = mutableSetOf()

    override fun initialize(app: Application) {
        super.initialize(app)
        context.registerCollector(cameraEvents)
        autoCamPlugin = when (context.config.settings.cameraSettings.autoCamMode) {
            AutoCamMode.Smart -> CinematicCamPlugin(context)
            AutoCamMode.Classic -> ClassicAutoCamPlugin(context)
            AutoCamMode.Legacy -> StandardAutoCamPlugin(context)
        }
        cameraPlugins += listOf(deviceCameraPlugin, autoCamPlugin, RotatingCameraPlugin(context))
        app.stateManager.attachAll(cameraPlugins)
        currentCameraPlugin = when (context.config.settings.cameraSettings.isStartAutocamWithSong) {
            true -> {
                cameraStateListeners.forEach { it.onAutoCameraEnabled() }
                autoCamPlugin
            }

            else -> deviceCameraPlugin
        }
        cameraPlugins.forEach { it.isEnabled = it == currentCameraPlugin }
        application.inputManager.addListener(
            this,
            ActionsManager.ACTION_CAMERA_PLUGIN_AUTO,
            ActionsManager.ACTION_CAMERA_PLUGIN_ROTATING,
            *getDeviceCameraActions(),
        )
    }

    override fun onAction(name: String, isPressed: Boolean, tpf: Float) {
        if (!isPressed) return
        when (name) {
            ActionsManager.ACTION_CAMERA_PLUGIN_AUTO -> switchToAutoCam()
            ActionsManager.ACTION_CAMERA_PLUGIN_ROTATING -> setCurrentCameraPlugin<RotatingCameraPlugin>()
        }
    }

    /**
     * Hands the camera to the auto-cam. If the smart auto-cam already has it, it plans a different edit of the song
     * instead.
     */
    fun switchToAutoCam() {
        (currentCameraPlugin as? CinematicCamPlugin)?.reroll()
        activate(autoCamPlugin)
    }

    override fun cleanup(app: Application?) {
        val safeApp = app ?: return
        safeApp.inputManager.removeListener(this)
        cameraPlugins.reversed().forEach(safeApp.stateManager::detach)
        cameraStateListeners.clear()
    }

    fun registerCameraStateListener(listener: CameraStateListener) {
        cameraStateListeners.add(listener)
    }

    protected inline fun <reified T> setCurrentCameraPlugin() {
        activate(cameraPlugins.first { it is T })
    }

    /** Hands the camera to [plugin], and tells the listeners which mode that is. */
    protected fun activate(plugin: CameraPlugin) {
        // The free camera takes over the field of view from where it is, and eases or snaps it as it does the
        // position. The others leave it alone, so give back the user's.
        (currentCameraPlugin as? CinematicCamPlugin)?.takeIf { plugin !== deviceCameraPlugin }
            ?.restoreFieldOfView()
        currentCameraPlugin = plugin
        cameraPlugins.forEach { it.isEnabled = it == currentCameraPlugin }

        when {
            plugin === autoCamPlugin -> cameraStateListeners.forEach { it.onAutoCameraEnabled() }
            plugin is RotatingCameraPlugin -> cameraStateListeners.forEach { it.onRotatingCameraEnabled() }
            else -> cameraStateListeners.forEach { it.onFreeCameraEnabled() }
        }
    }

    override fun update(tpf: Float) {
        super.update(tpf)
        cameraEvents.advanceAndCollect(context.time)?.forEach(::handleEvent)
    }

    fun handleEvent(event: SysExEvent<CameraMessage>) {
        logger().debug("CameraManager: Handling SysEx camera event: $event")
        when (event.message) {
            is View -> handleCameraView(event.message.view)
            else -> Unit
        }
    }

    fun handleCameraView(view: CameraView) {
        when (view) {
            is CameraView.Mode -> switchMode(view.mode)
            is CameraView.Preset -> showPreset(view.preset, view.variant ?: 0)
            is CameraView.MelodicSubject -> showMelodicInstrument(view.target)
            is CameraView.PercussionSubject -> showPercussionInstrument(view.target)
        }
    }

    fun switchMode(mode: CameraMode) {
        when (mode) {
            CameraMode.DeviceCam -> activate(deviceCameraPlugin)
            CameraMode.AutoCamClassic -> activateAutoCam(pluginOf { ClassicAutoCamPlugin(context) })
            CameraMode.AutoCamSmartNormal -> activateSmartAutoCam(CinematicPacing.Normal)
            CameraMode.AutoCamSmartRelaxed -> activateSmartAutoCam(CinematicPacing.Relaxed)
            CameraMode.AutoCamSmartEnergetic -> activateSmartAutoCam(CinematicPacing.Energetic)
            CameraMode.RotatingCam -> setCurrentCameraPlugin<RotatingCameraPlugin>()
        }
    }

    private fun activateSmartAutoCam(pacing: CinematicPacing) {
        val cinematic = pluginOf { CinematicCamPlugin(context) }
        cinematic.pacing = pacing
        activateAutoCam(cinematic)
    }

    /** Makes [plugin] the auto-cam, so the auto-cam key turns it on from now on too, and hands it the camera. */
    private fun activateAutoCam(plugin: CameraPlugin) {
        autoCamPlugin = plugin
        activate(plugin)
    }

    /** The attached plugin of type [T], attaching one from [create] if there isn't one yet. */
    private inline fun <reified T : CameraPlugin> pluginOf(create: () -> T): T =
        cameraPlugins.filterIsInstance<T>().firstOrNull() ?: create().also {
            it.isEnabled = false
            cameraPlugins += it
            application.stateManager.attach(it)
        }

    /** Hands the camera to the device camera, then sends it to [preset]. In that order, or it keeps its old spot. */
    fun showPreset(preset: AnglePreset, variant: Int) {
        activate(deviceCameraPlugin)
        deviceCameraPlugin.showPreset(preset, variant)
    }

    /** Films the [target] instance of the instruments drawn with General MIDI program [InstrumentTarget.program]'s look. */
    fun showMelodicInstrument(target: InstrumentTarget) {
        val lookId = VoiceResolver().melodic(target.program)?.id
        val instrument = lookId?.let { context.instruments.findByLookId(it, target.instance) }
        showSubject(target, instrument)
    }

    /** Films the drum set on stage for value 0, otherwise the [target] instance of a kit's percussion instrument. */
    fun showPercussionInstrument(target: InstrumentTarget) {
        val instrument = when (target.program) {
            0 -> context.drumSetVisibility.currentlyVisibleDrumSet
                ?: context.instruments.filterIsInstance<DrumSet>().firstOrNull()
            else -> PERCUSSION_SUBJECTS[target.program]?.let(::kitLookId)
                ?.let { id -> context.instruments.findByLookId(id, target.instance) }
        }
        showSubject(target, instrument)
    }

    private fun showSubject(target: InstrumentTarget, instrument: Instrument?) {
        if (instrument == null) {
            logger().warn("CameraManager: No instrument on stage matches subject $target")
            return
        }
        activate(deviceCameraPlugin)
        deviceCameraPlugin.showInstrument(instrument)
    }

    fun List<Instrument>.findByLookId(lookId: String, instance: Int?): Instrument? {
        return filter { it.lookId == lookId }.getOrNull(instance ?: 0)
    }
}
