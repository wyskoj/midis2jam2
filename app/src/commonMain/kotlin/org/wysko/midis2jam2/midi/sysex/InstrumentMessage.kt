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

import kotlin.math.absoluteValue

sealed interface InstrumentMessage : SysExMessage {
    /** `cc pp ii? ss`. Every instance when [instance] is null. */
    data class Display(
        val channel: Int,
        val program: Int,
        val instance: Int?,
        val visibility: Visibility,
    ) : InstrumentMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() {
            simple(channel)
            simple(program)
            optional(instance)
            enum(visibility)
        }

        companion object : MessageCodec<Display>(Category.Instrument, 0x00) {
            override fun PayloadReader.read() = Display(simple(), simple(), optional(restLength = 1), enum(Visibility.entries))
        }
    }

    /** `cc pp yy`: draws the instrument as program [drawAs]. */
    data class Visualisation(val channel: Int, val program: Int, val drawAs: Int) : InstrumentMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() {
            simple(channel)
            simple(program)
            simple(drawAs)
        }

        companion object : MessageCodec<Visualisation>(Category.Instrument, 0x01) {
            override fun PayloadReader.read() = Visualisation(simple(), simple(), simple())
        }
    }

    data class Position(val target: InstrumentTarget, val transform: Transform) : InstrumentMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() {
            target(target)
            transform(transform)
        }

        companion object : MessageCodec<Position>(Category.Instrument, 0x02) {
            override fun PayloadReader.read() = Position(target(restLength = 6), transform())
        }
    }

    /** The sign of [scale] is ignored. */
    data class Scale(val target: InstrumentTarget, val scale: Float) : InstrumentMessage {
        override val codec get() = Companion
        override fun PayloadWriter.write() {
            target(target)
            float(scale)
        }

        companion object : MessageCodec<Scale>(Category.Instrument, 0x03) {
            override fun PayloadReader.read() = Scale(target(restLength = 5), float().absoluteValue)
        }
    }
}
