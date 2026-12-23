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

package org.wysko.midis2jam2.midi

fun Int.toMidiChunks(count: Int): ByteArray =
    ByteArray(count) { i -> ((this ushr (7 * (count - 1 - i))) and 0x7F).toByte() }

fun Int.Companion.fromMidiChunks(bytes: ByteArray, offset: Int, count: Int): Int {
    var value = 0
    for (i in 0 until count) value = (value shl 7) or (bytes[offset + i].toInt() and 0x7F)
    return value
}

fun Float.toMidiChunks(): ByteArray = toRawBits().toMidiChunks(5)

fun Float.Companion.fromMidiChunks(bytes: ByteArray, offset: Int = 0): Float =
    Float.fromBits(Int.fromMidiChunks(bytes, offset, 5))
