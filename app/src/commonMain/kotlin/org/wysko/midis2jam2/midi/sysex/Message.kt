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

/** A midis2jam2 control message, as specified in `docs/SYSEX.md`. */
sealed interface SysExMessage {
    val codec: MessageCodec<*>
    fun PayloadWriter.write()
}

abstract class MessageCodec<out T : SysExMessage>(val category: Category, val type: Int) {
    abstract fun PayloadReader.read(): T
}

/** An enum payload, with its value in the spec. */
interface SysExEnum {
    val value: Int
}

enum class Category(override val value: Int) : SysExEnum {
    Stage(0x00),
    Camera(0x01),
    Instrument(0x02),
}

enum class Visibility(override val value: Int) : SysExEnum {
    Normal(0x00),
    Hidden(0x01),
}

enum class Axis(override val value: Int) : SysExEnum {
    X(0x00),
    Y(0x01),
    Z(0x02),
    Pitch(0x03),
    Yaw(0x04),
    Roll(0x05),
}

data class Transform(val axis: Axis, val value: Float)

/** Instruments drawn as [program]; every instance of them when [instance] is null. */
data class InstrumentTarget(val program: Int, val instance: Int? = null)

class SysExFormatException(message: String) : IllegalArgumentException(message)
