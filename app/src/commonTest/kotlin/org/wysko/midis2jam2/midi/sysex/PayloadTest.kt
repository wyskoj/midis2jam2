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

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PayloadTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()

    private fun reader(vararg values: Int) = PayloadReader(bytes(*values))

    private fun written(block: PayloadWriter.() -> Unit) = PayloadWriter().apply(block).toByteArray()

    @Test
    fun `reads each type in order`() {
        val reader = reader(
            0x12,
            0x7F,
            0x04,
            0x03, 0x7C, 0x00, 0x00, 0x00,
            0x05, 0x05, 0x0D, 0x7F,
        )
        assertEquals(12, reader.remaining)
        assertEquals(0x12, reader.simple())
        assertEquals(1f, reader.percent())
        assertEquals(Axis.Yaw, reader.enum(Axis.entries))
        assertEquals(1f, reader.float())
        assertEquals(0xA146FF, reader.color())
        assertEquals(0, reader.remaining)
    }

    @Test
    fun `starts from the given position`() {
        assertEquals(0x22, PayloadReader(bytes(0x11, 0x22), position = 1).simple())
    }

    @Test
    fun `reads percent as value over 127`() {
        assertEquals(0f, reader(0x00).percent())
        assertEquals(64 / 127f, reader(0x40).percent())
    }

    @Test
    fun `rejects reserved enum values`() {
        assertFailsWith<SysExFormatException> { reader(0x06).enum(Axis.entries) }
    }

    @Test
    fun `rejects colours with padding bits set`() {
        assertEquals(0xFFFFFF, reader(0x07, 0x7F, 0x7F, 0x7F).color())
        listOf(0x08, 0x10, 0x20, 0x40, 0x7F).forEach { first ->
            assertFailsWith<SysExFormatException>("First chunk $first") { reader(first, 0x00, 0x00, 0x00).color() }
        }
    }

    @Test
    fun `rejects reading past the end`() {
        assertFailsWith<SysExFormatException> { reader().simple() }
        assertFailsWith<SysExFormatException> { reader(0x03, 0x7C, 0x00, 0x00).float() }
        assertFailsWith<SysExFormatException> { reader(0x05, 0x05, 0x0D).color() }
    }

    @Test
    fun `a failed read doesn't advance`() {
        val reader = reader(0x01, 0x02)
        assertFailsWith<SysExFormatException> { reader.float() }
        assertEquals(2, reader.remaining)
        assertEquals(0x01, reader.simple())
    }

    @Test
    fun `optional is read only when more than the rest is left`() {
        val present = reader(0x05, 0x01)
        assertEquals(0x05, present.optional(restLength = 1))
        assertEquals(1, present.remaining)

        val absent = reader(0x01)
        assertNull(absent.optional(restLength = 1))
        assertEquals(1, absent.remaining)
    }

    @Test
    fun `reads targets with and without an instance`() {
        assertEquals(InstrumentTarget(0x08, 0x02), reader(0x08, 0x02, 0x00).target(restLength = 1))
        assertEquals(InstrumentTarget(0x08), reader(0x08, 0x00).target(restLength = 1))
    }

    @Test
    fun `reads transforms`() {
        assertEquals(Transform(Axis.Z, -1f), reader(0x02, 0x0B, 0x7C, 0x00, 0x00, 0x00).transform())
    }

    @Test
    fun `writes each type in order`() {
        val data = written {
            simple(0x12)
            percent(1f)
            enum(Axis.Yaw)
            float(1f)
            color(0xA146FF)
        }
        assertContentEquals(
            bytes(0x12, 0x7F, 0x04, 0x03, 0x7C, 0x00, 0x00, 0x00, 0x05, 0x05, 0x0D, 0x7F),
            data,
        )
    }

    @Test
    fun `writes nothing when empty`() {
        assertContentEquals(bytes(), written { })
    }

    @Test
    fun `rounds percent to the nearest step`() {
        assertContentEquals(bytes(0x00), written { percent(0f) })
        assertContentEquals(bytes(0x40), written { percent(0.5f) })
        assertContentEquals(bytes(0x01), written { percent(0.006f) })
    }

    @Test
    fun `skips absent optionals`() {
        assertContentEquals(bytes(0x08), written { target(InstrumentTarget(0x08)) })
        assertContentEquals(bytes(0x08, 0x00), written { target(InstrumentTarget(0x08, 0x00)) })
        assertContentEquals(bytes(), written { optional(null) })
    }

    @Test
    fun `rejects values that don't fit`() {
        listOf<Pair<String, PayloadWriter.() -> Unit>>(
            "simple above 7 bits" to { simple(0x80) },
            "negative simple" to { simple(-1) },
            "percent above 1" to { percent(1.01f) },
            "negative percent" to { percent(-0.01f) },
            "NaN percent" to { percent(Float.NaN) },
            "colour above 24 bits" to { color(0x1000000) },
            "negative colour" to { color(-1) },
            "optional above 7 bits" to { optional(0x80) },
        ).forEach { (reason, write) ->
            assertFailsWith<IllegalArgumentException>(reason) { written(write) }
        }
    }

    @Test
    fun `written bytes are all 7-bit`() {
        val data = written {
            simple(0x7F)
            percent(1f)
            float(Float.NEGATIVE_INFINITY)
            color(0xFFFFFF)
            transform(Transform(Axis.Roll, -Float.MAX_VALUE))
        }
        data.forEach { assertEquals(0, it.toInt() and 0x80) }
    }

    @Test
    fun `reader reads back what writer wrote`() {
        val data = written {
            simple(0x33)
            enum(Visibility.Hidden)
            float(-2.5f)
            color(0x00FF00)
            target(InstrumentTarget(0x10, 0x03))
            transform(Transform(Axis.Pitch, 0.25f))
        }
        with(PayloadReader(data)) {
            assertEquals(0x33, simple())
            assertEquals(Visibility.Hidden, enum(Visibility.entries))
            assertEquals(-2.5f, float())
            assertEquals(0x00FF00, color())
            assertEquals(InstrumentTarget(0x10, 0x03), target(restLength = 6))
            assertEquals(Transform(Axis.Pitch, 0.25f), transform())
            assertEquals(0, remaining)
        }
    }
}
