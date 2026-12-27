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

class MidiFloatTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()

    private val cases: List<Pair<Float, ByteArray>> = listOf(
        0.0f to bytes(0x00, 0x00, 0x00, 0x00, 0x00),
        -0.0f to bytes(0x08, 0x00, 0x00, 0x00, 0x00),
        1.0f to bytes(0x03, 0x7C, 0x00, 0x00, 0x00),
        -1.0f to bytes(0x0B, 0x7C, 0x00, 0x00, 0x00),
        0.5f to bytes(0x03, 0x78, 0x00, 0x00, 0x00),
        2.0f to bytes(0x04, 0x00, 0x00, 0x00, 0x00),
        0.1f to bytes(0x03, 0x6E, 0x33, 0x19, 0x4D),
        Float.MIN_VALUE to bytes(0x00, 0x00, 0x00, 0x00, 0x01),
        Float.MAX_VALUE to bytes(0x07, 0x7B, 0x7F, 0x7F, 0x7F),
        Float.POSITIVE_INFINITY to bytes(0x07, 0x7C, 0x00, 0x00, 0x00),
        Float.NEGATIVE_INFINITY to bytes(0x0F, 0x7C, 0x00, 0x00, 0x00),
    )

    @Test
    fun `pads 32-bit floats to 5 7-bit chunks`() {
        cases.forEach { (float, expected) ->
            assertContentEquals(expected, float.toMidiChunks(), "Encoding $float")
        }
    }

    @Test
    fun `decodes 5 7-bit chunks to 32-bit floats`() {
        cases.forEach { (expected, chunks) ->
            assertEquals(expected.toRawBits(), Float.fromMidiChunks(chunks).toRawBits(), "Decoding $expected")
        }
    }

    @Test
    fun `decodes from an offset`() {
        val message = bytes(0xF0, 0x7D) + bytes(0x03, 0x7C, 0x00, 0x00, 0x00) + bytes(0xF7)
        assertEquals(1.0f, Float.fromMidiChunks(message, offset = 2))
    }

    @Test
    fun `chunks are all 7-bit`() {
        cases.forEach { (float, _) ->
            float.toMidiChunks().forEach { assertEquals(0, it.toInt() and 0x80, "Chunk of $float") }
        }
    }
}
