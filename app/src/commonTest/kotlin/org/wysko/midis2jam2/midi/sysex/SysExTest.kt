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

class SysExTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()

    /** A full v1 message: header, then category, type and payload, then `F7`. */
    private fun m2j(vararg body: Int) = bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4A, 0x01, *body, 0xF7)

    // The examples from docs/SYSEX.md
    private val cases: List<Pair<SysExMessage, ByteArray>> = listOf(
        StageMessage.Display(Visibility.Hidden) to m2j(0x00, 0x00, 0x01),
        StageMessage.BackgroundColor(0xA146FF) to m2j(0x00, 0x01, 0x05, 0x05, 0x0D, 0x7F),
        CameraMessage.View(CameraView.Mode(CameraMode.RotatingCam)) to m2j(0x01, 0x00, 0x00, 0x0A),
        CameraMessage.View(CameraView.Preset(AnglePreset.DrumKit)) to m2j(0x01, 0x00, 0x01, 0x03),
        CameraMessage.View(CameraView.Preset(AnglePreset.Keyboard, 1)) to m2j(0x01, 0x00, 0x01, 0x02, 0x01),
        CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(0x20))) to m2j(0x01, 0x00, 0x02, 0x20),
        CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(0x00, 0x01))) to m2j(0x01, 0x00, 0x02, 0x00, 0x01),
        CameraMessage.View(CameraView.PercussionSubject(InstrumentTarget(0x00))) to m2j(0x01, 0x00, 0x03, 0x00),
        CameraMessage.View(CameraView.PercussionSubject(InstrumentTarget(0x38))) to m2j(0x01, 0x00, 0x03, 0x38),
        CameraMessage.Move(Transform(Axis.Yaw, 1.0f)) to m2j(0x01, 0x01, 0x04, 0x03, 0x7C, 0x00, 0x00, 0x00),
        CameraMessage.PanSpeed(1.0f) to m2j(0x01, 0x02, 0x7F),
        CameraMessage.Zoom(Lens.Long, 0f) to m2j(0x01, 0x03, 0x01, 0x00),
        InstrumentMessage.Display(0x03, 0x30, null, Visibility.Hidden) to m2j(0x02, 0x00, 0x03, 0x30, 0x01),
        InstrumentMessage.Display(0x03, 0x30, 0x01, Visibility.Hidden) to m2j(0x02, 0x00, 0x03, 0x30, 0x01, 0x01),
        InstrumentMessage.Visualisation(0x02, 0x08, 0x02) to m2j(0x02, 0x01, 0x02, 0x08, 0x02),
        InstrumentMessage.Position(InstrumentTarget(0x00), Transform(Axis.X, 1.0f))
            to m2j(0x02, 0x02, 0x00, 0x00, 0x03, 0x7C, 0x00, 0x00, 0x00),
        InstrumentMessage.Position(InstrumentTarget(0x00, 0x02), Transform(Axis.X, 1.0f))
            to m2j(0x02, 0x02, 0x00, 0x02, 0x00, 0x03, 0x7C, 0x00, 0x00, 0x00),
        InstrumentMessage.Scale(InstrumentTarget(0x08), 0.5f) to m2j(0x02, 0x03, 0x08, 0x03, 0x78, 0x00, 0x00, 0x00),
        InstrumentMessage.Scale(InstrumentTarget(0x00, 0x01), 1.0f) to m2j(0x02, 0x03, 0x00, 0x01, 0x03, 0x7C, 0x00, 0x00, 0x00),
        InstrumentMessage.Scale(InstrumentTarget(0x00, 0x00), 2.0f) to m2j(0x02, 0x03, 0x00, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00),
    )

    @Test
    fun `decodes the spec examples`() {
        cases.forEach { (message, data) -> assertEquals(message, SysEx.decode(data)) }
    }

    @Test
    fun `encodes the spec examples`() {
        cases.forEach { (message, data) -> assertContentEquals(data, SysEx.encode(message), "Encoding $message") }
    }

    @Test
    fun `decodes without F0 and F7`() {
        assertEquals(StageMessage.Display(Visibility.Hidden), SysEx.decode(bytes(0x7D, 0x4D, 0x32, 0x4A, 0x01, 0x00, 0x00, 0x01)))
    }

    @Test
    fun `ignores other manufacturers and devices`() {
        assertNull(SysEx.decode(bytes(0xF0, 0x7E, 0x7F, 0x09, 0x01, 0xF7)))
        assertNull(SysEx.decode(bytes(0xF0, 0x7D, 0x01, 0x02, 0xF7)))
        assertNull(SysEx.decode(bytes()))
    }

    @Test
    fun `scale ignores the sign`() {
        assertEquals(
            InstrumentMessage.Scale(InstrumentTarget(0x00), 1.0f),
            SysEx.decode(m2j(0x02, 0x03, 0x00, 0x0B, 0x7C, 0x00, 0x00, 0x00)),
        )
    }

    @Test
    fun `rejects malformed messages`() {
        listOf(
            "short payload" to m2j(0x00, 0x01, 0x05, 0x05),
            "trailing bytes" to m2j(0x00, 0x00, 0x01, 0x00, 0x00),
            "reserved enum" to m2j(0x00, 0x00, 0x02),
            "reserved view group" to m2j(0x01, 0x00, 0x04, 0x00),
            "reserved preset variant" to m2j(0x01, 0x00, 0x01, 0x06, 0x01),
            "unknown category" to m2j(0x03, 0x00),
            "unknown type" to m2j(0x00, 0x7F),
            "missing type" to m2j(0x00),
            "8-bit data" to m2j(0x00, 0x00, 0x81),
            "unsupported version" to bytes(0xF0, 0x7D, 0x4D, 0x32, 0x4A, 0x02, 0x00, 0x00, 0x01, 0xF7),
        ).forEach { (reason, data) ->
            assertFailsWith<SysExFormatException>(reason) { SysEx.decode(data) }
        }
    }
}
