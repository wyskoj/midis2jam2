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

package org.wysko.midis2jam2.record

import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Protects how a recording of any size gets encoded and previewed.
 *
 * Hardware encoders are only tried at a small size, and each has a largest size it can encode, so a big custom size
 * can find that the encoder Automatic picked won't open. That must not cost the recording: Automatic falls back to the
 * CPU. And a video bigger than the screen is previewed in a smaller window, which must show all of it, undistorted.
 */
class RecordingSizeTest {
    @Test
    @Spec("record.encoder.automatic-size-fallback")
    fun `automatic falls back to the CPU when its hardware encoder can't open at the size`() {
        val tried = mutableListOf<VideoEncoderType>()

        val opened = openEncoderFor(VideoEncoderType.Automatic, VideoEncoderType.Nvenc, 7680, 4320) { type ->
            tried += type
            if (type == VideoEncoderType.Nvenc) error("Frame dimension exceeds the maximum") else type
        }

        assertEquals(VideoEncoderType.Software, opened)
        assertEquals(listOf(VideoEncoderType.Nvenc, VideoEncoderType.Software), tried)
    }

    @Test
    @Spec("record.encoder.automatic-size-fallback")
    fun `an encoder chosen by name that can't open at the size says so, naming the size`() {
        val failure = assertFailsWith<RecordingException> {
            openEncoderFor(VideoEncoderType.Nvenc, VideoEncoderType.Nvenc, 7680, 4320) { error("Too big") }
        }

        assertTrue("7680x4320" in failure.message.orEmpty(), "The message should name the size: ${failure.message}")
    }

    @Test
    fun `an encoder that opens is used, and a failing CPU encoder isn't retried`() {
        assertEquals(
            VideoEncoderType.Nvenc,
            openEncoderFor(VideoEncoderType.Automatic, VideoEncoderType.Nvenc, 1920, 1080) { it },
        )
        var attempts = 0
        assertFailsWith<IllegalStateException> {
            openEncoderFor(VideoEncoderType.Automatic, VideoEncoderType.Software, 1920, 1080) {
                attempts++
                error("No")
            }
        }
        assertEquals(1, attempts)
    }

    @Test
    @Spec("record.size.any-screen")
    fun `the preview fills the window with the video's shape, centred`() {
        assertEquals(PreviewArea(0, 0, 1280, 720), previewArea(3840, 2160, 1280, 720), "Same shape: fills it")
        assertEquals(PreviewArea(0, 140, 1280, 720), previewArea(3840, 2160, 1280, 1000), "Taller window: bars above and below")
        val portrait = previewArea(1080, 1920, 1000, 1000)
        assertEquals(1000, portrait.height, "A portrait video fills the window's height")
        assertEquals(563, portrait.width, "...at its own shape")
        assertEquals((1000 - 563) / 2, portrait.x, "...centred")
    }
}
