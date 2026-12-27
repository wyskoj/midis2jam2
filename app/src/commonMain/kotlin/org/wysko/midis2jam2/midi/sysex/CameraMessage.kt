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

package org.wysko.midis2jam2.midi.sysex

sealed interface CameraMessage : SysExMessage {
    data class View(val view: CameraView) : CameraMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() = when (view) {
            is CameraView.Mode -> { simple(0x00); enum(view.mode) }
            is CameraView.Preset -> { simple(0x01); enum(view.preset); optional(view.variant) }
            is CameraView.MelodicSubject -> { simple(0x02); target(view.target) }
            is CameraView.PercussionSubject -> { simple(0x03); target(view.target) }
        }

        companion object : MessageCodec<View>(Category.Camera, 0x00) {
            override fun PayloadReader.read() = View(
                when (val group = simple()) {
                    0x00 -> CameraView.Mode(enum(CameraMode.entries))
                    0x01 -> preset(enum(AnglePreset.entries), optional(0))
                    0x02 -> CameraView.MelodicSubject(target(restLength = 0))
                    0x03 -> CameraView.PercussionSubject(InstrumentTarget(simple()))
                    else -> throw SysExFormatException("Reserved camera view group $group")
                }
            )

            private fun preset(preset: AnglePreset, variant: Int?): CameraView.Preset {
                if (variant != null && variant >= preset.variants) {
                    throw SysExFormatException("Reserved variant $variant of $preset")
                }
                return CameraView.Preset(preset, variant)
            }
        }
    }

    data class Move(val transform: Transform) : CameraMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() = transform(transform)

        companion object : MessageCodec<Move>(Category.Camera, 0x01) {
            override fun PayloadReader.read() = Move(transform())
        }
    }

    /** 0 cuts instantly; 1 pans as slowly as possible. */
    data class PanSpeed(val speed: Float) : CameraMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() = percent(speed)

        companion object : MessageCodec<PanSpeed>(Category.Camera, 0x02) {
            override fun PayloadReader.read() = PanSpeed(percent())
        }
    }

    /** An [amount] of 0 resets the zoom. */
    data class Zoom(val lens: Lens, val amount: Float) : CameraMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() {
            enum(lens)
            percent(amount)
        }

        companion object : MessageCodec<Zoom>(Category.Camera, 0x03) {
            override fun PayloadReader.read() = Zoom(enum(Lens.entries), percent())
        }
    }
}

sealed interface CameraView {
    data class Mode(val mode: CameraMode) : CameraView

    /** One of [preset]'s angles: [variant] 0 is A, 1 is B, and so on; its first without one. */
    data class Preset(val preset: AnglePreset, val variant: Int? = null) : CameraView

    /** Focuses on the melodic instrument playing [InstrumentTarget.program]. */
    data class MelodicSubject(val target: InstrumentTarget) : CameraView

    /** Focuses on the percussion instrument playing [InstrumentTarget.program]. */
    data class PercussionSubject(val target: InstrumentTarget) : CameraView
}

enum class CameraMode(override val value: Int) : SysExEnum {
    DeviceCam(0x00),
    AutoCamClassic(0x01),
    AutoCamSmartNormal(0x02),
    AutoCamSmartRelaxed(0x03),
    AutoCamSmartEnergetic(0x04),
    RotatingCam(0x0A),
}

/** The angle-key categories, and how many angles ([variants]) each has. */
enum class AnglePreset(override val value: Int, val variants: Int) : SysExEnum {
    Stage(0x01, 3),
    Keyboard(0x02, 2),
    DrumKit(0x03, 2),
    Bass(0x04, 2),
    Overhead(0x05, 1),
    Guitar(0x06, 1),
}

enum class Lens(override val value: Int) : SysExEnum {
    Wide(0x00),
    Long(0x01),
}
