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

import kotlinx.serialization.Serializable

/**
 * What to record, and how.
 *
 * @property outputPath Where the MP4 is written.
 * @property soundbankPath The soundbank FluidSynth renders the audio with, or `null` for GeneralUser GS.
 */
@Serializable
data class RecordOptions(
    val outputPath: String,
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 60,
    val quality: VideoQuality = VideoQuality.High,
    val encoder: VideoEncoderType = VideoEncoderType.Automatic,
    val soundbankPath: String? = null,
) {
    init {
        require(isValidDimension(width) && isValidDimension(height)) {
            "The resolution must be even numbers from $MIN_DIMENSION to $MAX_DIMENSION, but was ${width}x$height."
        }
        require(fps in FRAME_RATES) { "The frame rate must be one of $FRAME_RATES, but was $fps." }
    }

    companion object {
        /** The frame rates a recording can be made at. */
        val FRAME_RATES: List<Int> = listOf(24, 25, 30, 50, 60, 120, 144, 240)

        /** The narrowest or shortest a video can be, so a mistyped size doesn't make a postage stamp. */
        const val MIN_DIMENSION: Int = 128

        /** The widest or tallest a video can be: 8K. Past it, GPUs run out of frame buffer and frames of memory. */
        const val MAX_DIMENSION: Int = 7680

        /** Whether a video can be [value] pixels wide (or tall): even, as H.264 needs, and within the limits. */
        fun isValidDimension(value: Int): Boolean = value in MIN_DIMENSION..MAX_DIMENSION && value % 2 == 0
    }
}

/**
 * How much the video is compressed, as an H.264 constant rate factor: lower is better and larger.
 */
@Serializable
enum class VideoQuality(val crf: Int) {
    Low(28),
    Medium(23),
    High(18),
    Maximum(12),
}
