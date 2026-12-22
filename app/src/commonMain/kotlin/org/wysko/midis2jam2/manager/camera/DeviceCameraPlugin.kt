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

import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.midi.sysex.AnglePreset

/** The camera the user drives on this device, which SysEx can also steer. */
abstract class DeviceCameraPlugin(context: PerformanceManager) : CameraPlugin(context) {
    /** Goes to [preset]'s angle [variant]. Unlike the angle keys, choosing the same one again doesn't cycle. */
    abstract fun showPreset(preset: AnglePreset, variant: Int)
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
