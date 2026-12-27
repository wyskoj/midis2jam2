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

import org.wysko.kmidi.midi.event.Event
import org.wysko.kmidi.midi.event.SysexEvent

object SysEx {
    const val START_BYTE: Byte = 0xF0.toByte()
    const val END_BYTE: Byte = 0xF7.toByte()
    const val NON_COMMERCIAL_MANUFACTURER_ID: Byte = 0x7D
    val M2J_DEVICE_ID = byteArrayOf(0x4D, 0x32, 0x4A) // "M2J"

//    const val VERSION_DEVELOPER: Byte = 0x00
    const val VERSION_1: Byte = 0x01

    private val HEADER = byteArrayOf(NON_COMMERCIAL_MANUFACTURER_ID) + M2J_DEVICE_ID

    private val codecs: Map<Pair<Int, Int>, MessageCodec<*>> = listOf(
        StageMessage.Display,
        StageMessage.BackgroundColor,
        CameraMessage.View,
        CameraMessage.Move,
        CameraMessage.PanSpeed,
        CameraMessage.Zoom,
        InstrumentMessage.Display,
        InstrumentMessage.Visualisation,
        InstrumentMessage.Position,
        InstrumentMessage.Scale,
    ).associateBy { it.category.value to it.type }

    /**
     * Decodes [data], which may or may not carry its `F0` and `F7`.
     * Returns null if it isn't a midis2jam2 message.
     *
     * @throws SysExFormatException if it is one, but malformed.
     */
    fun decode(data: ByteArray): SysExMessage? {
        val start = if (data.firstOrNull() == START_BYTE) 1 else 0
        val end = if (data.size > start && data.last() == END_BYTE) data.size - 1 else data.size
        val body = data.copyOfRange(start, end)

        if (body.size < HEADER.size || !body.copyOf(HEADER.size).contentEquals(HEADER)) return null
        if (body.any { it < 0 }) throw SysExFormatException("Data bytes must be 7-bit")
        if (body.size < HEADER.size + 3) throw SysExFormatException("Missing version, category or message type")

        val version = body[HEADER.size]
        if (version != VERSION_1) throw SysExFormatException("Unsupported version $version")

        val category = body[HEADER.size + 1].toInt()
        val type = body[HEADER.size + 2].toInt()
        val codec = codecs[category to type] ?: throw SysExFormatException("Unknown message type $category/$type")

        val reader = PayloadReader(body, HEADER.size + 3)
        val message = with(codec) { reader.read() }
        if (reader.remaining > 0) throw SysExFormatException("${reader.remaining} unexpected trailing bytes")
        return message
    }

    /** Encodes [message] with its `F0` and `F7`. */
    fun encode(message: SysExMessage): ByteArray {
        val payload = PayloadWriter().apply { with(message) { write() } }.toByteArray()
        val type = byteArrayOf(message.codec.category.value.toByte(), message.codec.type.toByte())
        return byteArrayOf(START_BYTE) + HEADER + VERSION_1 + type + payload + END_BYTE
    }
}
