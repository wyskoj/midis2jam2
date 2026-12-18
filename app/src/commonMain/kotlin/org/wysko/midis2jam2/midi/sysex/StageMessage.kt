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

import com.jme3.math.ColorRGBA

sealed interface StageMessage: SysExMessage {
    data class Display(val visibility: Visibility) : StageMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() = enum(visibility)

        companion object : MessageCodec<Display>(Category.Stage, 0x00) {
            override fun PayloadReader.read() = Display(enum(Visibility.entries))
        }
    }

    /** [rgb] is `0xRRGGBB`. */
    data class BackgroundColor(val rgb: Int) : StageMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() = color(rgb)

        val color: ColorRGBA by lazy { ColorRGBA().fromIntRGBA(rgb) }

        companion object : MessageCodec<BackgroundColor>(Category.Stage, 0x01) {
            override fun PayloadReader.read() = BackgroundColor(color())
        }
    }
}
