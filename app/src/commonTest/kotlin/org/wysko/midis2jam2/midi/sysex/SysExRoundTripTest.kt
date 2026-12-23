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

class SysExRoundTripTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()

    private val header = bytes(0x7D, 0x4D, 0x32, 0x4A)

    private val messages: List<SysExMessage> = buildList {
        Visibility.entries.forEach { add(StageMessage.Display(it)) }
        listOf(0x000000, 0xFFFFFF, 0x123456).forEach { add(StageMessage.BackgroundColor(it)) }

        CameraMode.entries.forEach { add(CameraMessage.View(CameraView.Mode(it))) }
        AnglePreset.entries.forEach { preset ->
            add(CameraMessage.View(CameraView.Preset(preset)))
            repeat(preset.variants) { add(CameraMessage.View(CameraView.Preset(preset, it))) }
        }
        listOf(0x00, 0x7F).forEach { add(CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(it)))) }
        add(CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(0x00, 0x7F))))
        listOf(0x00, 0x38).forEach { add(CameraMessage.View(CameraView.PercussionSubject(InstrumentTarget(it)))) }
        Axis.entries.forEach { add(CameraMessage.Move(Transform(it, -12.5f))) }
        listOf(0f, 1f).forEach { add(CameraMessage.PanSpeed(it)) }
        Lens.entries.forEach { add(CameraMessage.Zoom(it, 1f)) }

        Visibility.entries.forEach {
            add(InstrumentMessage.Display(0x7F, 0x00, null, it))
            add(InstrumentMessage.Display(0x00, 0x7F, 0x7F, it))
        }
        add(InstrumentMessage.Visualisation(0x7F, 0x7F, 0x00))
        Axis.entries.forEach {
            add(InstrumentMessage.Position(InstrumentTarget(0x7F), Transform(it, 1e6f)))
            add(InstrumentMessage.Position(InstrumentTarget(0x00, 0x7F), Transform(it, -1e-6f)))
        }
        add(InstrumentMessage.Scale(InstrumentTarget(0x01), 0f))
        add(InstrumentMessage.Scale(InstrumentTarget(0x01, 0x05), Float.MAX_VALUE))
    }

    @Test
    fun `every message survives encoding and decoding`() {
        messages.forEach { assertEquals(it, SysEx.decode(SysEx.encode(it)), "Round-tripping $it") }
    }

    @Test
    fun `every message type has its own category and type`() {
        val keys = messages.map { it.codec.category to it.codec.type }.distinct()
        val classes = messages.map { it::class }.distinct()
        assertEquals(classes.size, keys.size)
    }

    @Test
    fun `encoded messages are framed and 7-bit inside`() {
        messages.forEach { message ->
            val data = SysEx.encode(message)
            assertEquals(SysEx.START_BYTE, data.first())
            assertEquals(SysEx.END_BYTE, data.last())
            assertContentEquals(header, data.copyOfRange(1, 5))
            assertEquals(SysEx.VERSION_1, data[5])
            assertEquals(message.codec.category.value.toByte(), data[6])
            assertEquals(message.codec.type.toByte(), data[7])
            data.copyOfRange(1, data.size - 1).forEach { assertEquals(0, it.toInt() and 0x80, "Byte of $message") }
        }
    }

    @Test
    fun `decodes with only one of F0 or F7`() {
        val expected = StageMessage.Display(Visibility.Hidden)
        assertEquals(expected, SysEx.decode(bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4A, 0x01, 0x00, 0x00, 0x01)))
        assertEquals(expected, SysEx.decode(bytes(0x7D, 0x4D, 0x32, 0x4A, 0x01, 0x00, 0x00, 0x01, 0xF7)))
    }

    @Test
    fun `ignores framing alone and partial headers`() {
        assertNull(SysEx.decode(bytes(0xF0)))
        assertNull(SysEx.decode(bytes(0xF7)))
        assertNull(SysEx.decode(bytes(0xF0, 0xF7)))
        assertNull(SysEx.decode(bytes(0xF0, 0x7D, 0x4D, 0x32, 0xF7)))
        assertNull(SysEx.decode(bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4B, 0x01, 0x00, 0x00, 0x01, 0xF7)))
    }

    @Test
    fun `rejects a header with nothing after it`() {
        assertFailsWith<SysExFormatException> { SysEx.decode(bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4A, 0xF7)) }
        assertFailsWith<SysExFormatException> { SysEx.decode(bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4A, 0x01, 0x00, 0xF7)) }
    }

    @Test
    fun `rejects the developer version`() {
        assertFailsWith<SysExFormatException> {
            SysEx.decode(bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4A, 0x00, 0x00, 0x00, 0x01, 0xF7))
        }
    }

    @Test
    fun `rejects an F7 in the middle`() {
        assertFailsWith<SysExFormatException> {
            SysEx.decode(bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4A, 0x01, 0x00, 0xF7, 0x01, 0xF7))
        }
    }

    @Test
    fun `refuses to encode out-of-range values`() {
        listOf(
            StageMessage.BackgroundColor(0x1000000),
            CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(0x80))),
            CameraMessage.PanSpeed(1.5f),
            CameraMessage.Zoom(Lens.Wide, -0.1f),
            InstrumentMessage.Display(0x80, 0x00, null, Visibility.Normal),
            InstrumentMessage.Visualisation(0x00, 0x00, 0x80),
            InstrumentMessage.Position(InstrumentTarget(0x00, 0x80), Transform(Axis.X, 0f)),
        ).forEach { message ->
            assertFailsWith<IllegalArgumentException>("Encoding $message") { SysEx.encode(message) }
        }
    }

    @Test
    fun `percent payloads round-trip to the nearest 127th`() {
        val decoded = SysEx.decode(SysEx.encode(CameraMessage.PanSpeed(0.5f))) as CameraMessage.PanSpeed
        assertEquals(64 / 127f, decoded.speed)
    }

    @Test
    fun `negative scales decode as positive`() {
        val decoded = SysEx.decode(SysEx.encode(InstrumentMessage.Scale(InstrumentTarget(0x00), -3f)))
        assertEquals(InstrumentMessage.Scale(InstrumentTarget(0x00), 3f), decoded)
    }
}
