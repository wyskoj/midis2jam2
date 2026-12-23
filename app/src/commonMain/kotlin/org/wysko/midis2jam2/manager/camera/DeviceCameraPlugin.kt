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

package org.wysko.midis2jam2.manager.camera

import com.jme3.math.Quaternion
import com.jme3.math.Vector3f
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.camera.cinematic.InstrumentFraming
import org.wysko.midis2jam2.manager.camera.cinematic.framing.CameraPose
import org.wysko.midis2jam2.manager.camera.cinematic.framing.PreferredViews
import org.wysko.midis2jam2.manager.camera.cinematic.framing.PreferredViews.canUseDefaultShot
import org.wysko.midis2jam2.midi.sysex.AnglePreset

/** The camera the user drives on this device, which SysEx can also steer. */
abstract class DeviceCameraPlugin(context: PerformanceManager) : CameraPlugin(context) {
    /** Goes to [preset]'s angle [variant]. Unlike the angle keys, choosing the same one again doesn't cycle. */
    abstract fun showPreset(preset: AnglePreset, variant: Int)

    /** The instrument asked for before this was initialised, shown by [showPendingInstrument]. */
    private var pendingInstrument: Instrument? = null

    /**
     * Films [instrument] from its hand-placed [AutoCamPosition] if it has one and stands where it expects, otherwise as
     * the smart auto-cam would. Before this is initialised, waits until it is.
     */
    fun showInstrument(instrument: Instrument) {
        if (!isInitialized) {
            pendingInstrument = instrument
            return
        }
        val (location, rotation) = shotOf(instrument) ?: return
        moveTo(instrument, location, rotation)
    }

    /** Puts the camera at [location], looking along [rotation], to film [instrument]. */
    protected abstract fun moveTo(instrument: Instrument, location: Vector3f, rotation: Quaternion)

    /** Shows the instrument asked for before initialisation, if any. Call at the end of `initialize`. */
    protected fun showPendingInstrument() {
        pendingInstrument?.let {
            pendingInstrument = null
            showInstrument(it)
        }
    }

    private fun shotOf(instrument: Instrument): Pair<Vector3f, Quaternion>? =
        instrument.takeIf { it.canUseDefaultShot() }?.let(PreferredViews::preferenceFor)
            ?.let { it.location to it.rotation }
            ?: smartShotOf(instrument)?.let { it.location to it.rotation }

    /** A still shot of [instrument] as the smart auto-cam would film it, or `null` if it has nothing to frame. */
    private fun smartShotOf(instrument: Instrument): CameraPose? = InstrumentFraming.shot(
        instrument,
        context.instruments,
        context.config.settings.cameraSettings.defaultFieldOfView.coerceIn(FOV_VALID_RANGE),
        application.camera.width.toFloat() / application.camera.height.coerceAtLeast(1),
    )
}

/** The angle category (the `camera_angle_N` key) that a preset picks. */
internal val AnglePreset.category: Int
    get() = when (this) {
        AnglePreset.Stage -> 1
        AnglePreset.Keyboard -> 2
        AnglePreset.DrumKit -> 3
        AnglePreset.Bass -> 4
        AnglePreset.Overhead -> 5
        AnglePreset.Guitar -> 6
    }
