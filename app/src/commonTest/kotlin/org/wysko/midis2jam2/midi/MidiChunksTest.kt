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

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class MidiChunksTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()

    @Test
    fun `splits ints into big-endian 7-bit chunks`() {
        assertContentEquals(bytes(0x00), 0.toMidiChunks(1))
        assertContentEquals(bytes(0x7F), 0x7F.toMidiChunks(1))
        assertContentEquals(bytes(0x01, 0x00), 0x80.toMidiChunks(2))
        assertContentEquals(bytes(0x7F, 0x7F), 0x3FFF.toMidiChunks(2))
        assertContentEquals(bytes(0x00, 0x00, 0x7F), 0x7F.toMidiChunks(3))
        assertContentEquals(bytes(0x07, 0x7F, 0x7F, 0x7F), 0xFFFFFF.toMidiChunks(4))
        assertContentEquals(bytes(0x05, 0x05, 0x0D, 0x7F), 0xA146FF.toMidiChunks(4))
    }

    @Test
    fun `zero count gives no chunks`() {
        assertContentEquals(bytes(), 0x7F.toMidiChunks(0))
    }

    @Test
    fun `drops bits that don't fit`() {
        assertContentEquals(bytes(0x00), 0x80.toMidiChunks(1))
        assertContentEquals(bytes(0x7F), 0xFF.toMidiChunks(1))
    }

    @Test
    fun `joins 7-bit chunks into ints`() {
        assertEquals(0, Int.fromMidiChunks(bytes(0x00), 0, 1))
        assertEquals(0x80, Int.fromMidiChunks(bytes(0x01, 0x00), 0, 2))
        assertEquals(0xFFFFFF, Int.fromMidiChunks(bytes(0x07, 0x7F, 0x7F, 0x7F), 0, 4))
        assertEquals(0xA146FF, Int.fromMidiChunks(bytes(0x05, 0x05, 0x0D, 0x7F), 0, 4))
    }

    @Test
    fun `joins from an offset and stops after count`() {
        val data = bytes(0xF0, 0x01, 0x00, 0x7F, 0xF7)
        assertEquals(0x80, Int.fromMidiChunks(data, 1, 2))
        assertEquals(0x7F, Int.fromMidiChunks(data, 3, 1))
    }

    @Test
    fun `ignores the high bit when joining`() {
        assertEquals(0x7F, Int.fromMidiChunks(bytes(0xFF), 0, 1))
        assertEquals(0x00, Int.fromMidiChunks(bytes(0x80), 0, 1))
    }

    @Test
    fun `round-trips every chunk count`() {
        listOf(1 to 0x55, 2 to 0x2AAA, 3 to 0x1FFFFF, 4 to 0x0ABCDEF, 5 to -1, 5 to Int.MIN_VALUE, 5 to Int.MAX_VALUE)
            .forEach { (count, value) ->
                val chunks = value.toMidiChunks(count)
                assertEquals(count, chunks.size)
                assertEquals(value, Int.fromMidiChunks(chunks, 0, count), "Round-tripping $value in $count chunks")
            }
    }

    @Test
    fun `round-trips arbitrary floats bit for bit`() {
        listOf(Float.NaN, 3.14159f, -273.15f, 1e-30f, -1e30f, Float.MIN_VALUE * 3).forEach { float ->
            assertEquals(float.toRawBits(), Float.fromMidiChunks(float.toMidiChunks()).toRawBits(), "Round-tripping $float")
        }
    }
}
