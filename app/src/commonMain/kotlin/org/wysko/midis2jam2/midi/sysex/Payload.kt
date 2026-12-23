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

import org.wysko.midis2jam2.midi.fromMidiChunks
import org.wysko.midis2jam2.midi.toMidiChunks
import kotlin.math.roundToInt

/** Reads payload types in order. Expects every byte to already be 7-bit. */
class PayloadReader(private val bytes: ByteArray, private var position: Int = 0) {
    val remaining: Int get() = bytes.size - position

    fun simple(): Int = take(1) { bytes[it].toInt() }

    fun percent(): Float = simple() / 127f

    fun <E : SysExEnum> enum(entries: List<E>): E =
        simple().let { value -> entries.firstOrNull { it.value == value } ?: throw SysExFormatException("Reserved value $value") }

    fun float(): Float = take(5) { Float.fromMidiChunks(bytes, it) }

    fun color(): Int = take(4) { Int.fromMidiChunks(bytes, it, 4) }
        .also { if (it > 0xFFFFFF) throw SysExFormatException("Colour padding bits must be 0") }

    /** Reads a `?` byte, which is only there if more than [restLength] bytes follow it. */
    fun optional(restLength: Int): Int? = if (remaining > restLength) simple() else null

    fun transform(): Transform = Transform(enum(Axis.entries), float())

    /** Reads `xx ii?`, where [restLength] bytes follow `ii`. */
    fun target(restLength: Int): InstrumentTarget = InstrumentTarget(simple(), optional(restLength))

    private inline fun <T> take(count: Int, read: (offset: Int) -> T): T {
        if (remaining < count) throw SysExFormatException("Payload too short")
        return read(position).also { position += count }
    }
}

/** Writes payload types in order, mirroring [PayloadReader]. */
class PayloadWriter {
    private val bytes = mutableListOf<Byte>()

    fun simple(value: Int) {
        require(value in 0..0x7F) { "$value isn't 7-bit" }
        bytes += value.toByte()
    }

    fun percent(value: Float) {
        require(value in 0f..1f) { "$value isn't a percentage" }
        simple((value * 127).roundToInt())
    }

    fun enum(value: SysExEnum) = simple(value.value)

    fun float(value: Float) {
        bytes += value.toMidiChunks().asList()
    }

    fun color(rgb: Int) {
        require(rgb in 0..0xFFFFFF) { "$rgb isn't a 24-bit colour" }
        bytes += rgb.toMidiChunks(4).asList()
    }

    fun optional(value: Int?) {
        value?.let(::simple)
    }

    fun transform(value: Transform) {
        enum(value.axis)
        float(value.value)
    }

    fun target(value: InstrumentTarget) {
        simple(value.program)
        optional(value.instance)
    }

    fun toByteArray(): ByteArray = bytes.toByteArray()
}
