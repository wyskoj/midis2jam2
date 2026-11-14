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
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameRecorder
import org.wysko.midis2jam2.util.logger
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * What compresses a recording's video. All of them make H.264.
 *
 * The hardware encoders are much quicker and leave the CPU free for drawing, at the cost of somewhat bigger files
 * for the same quality. Whether one works depends on the computer's graphics hardware and drivers, so see
 * [isAvailable].
 */
@Serializable
enum class VideoEncoderType(internal val codecName: String?) {
    /** The first hardware encoder that works here, or [Software] if none do. */
    Automatic(null),

    /** x264, on the CPU. Works everywhere. */
    Software("libx264"),

    /** NVIDIA's NVENC, on GeForce and RTX graphics cards. */
    Nvenc("h264_nvenc"),

    /** Intel's Quick Sync Video, on Intel graphics. */
    QuickSync("h264_qsv"),
    ;

    /** The name this encoder goes by on the command line. */
    val cliName: String
        get() = when (this) {
            Automatic -> "auto"
            Software -> "software"
            Nvenc -> "nvenc"
            QuickSync -> "qsv"
        }

    /**
     * Whether this encoder works on this computer. Tries it the first time it's asked, which can take a moment, so
     * don't ask on a UI thread.
     */
    fun isAvailable(): Boolean = when (this) {
        Automatic, Software -> true
        else -> availability.computeIfAbsent(this, ::probe)
    }

    /**
     * The encoder to use when this one is chosen: [Automatic] picks the first hardware encoder that works, and a
     * hardware encoder that doesn't work here falls back to [Software]. Can take a moment, like [isAvailable].
     */
    fun resolve(): VideoEncoderType = when {
        this == Automatic -> HARDWARE.firstOrNull { it.isAvailable() } ?: Software
        isAvailable() -> this
        else -> Software.also { logger().warn("The $name video encoder isn't available, so the CPU will be used.") }
    }

    internal companion object {
        /** The hardware encoders, in the order [Automatic] prefers them. */
        val HARDWARE: List<VideoEncoderType> = listOf(Nvenc, QuickSync)

        private val availability = ConcurrentHashMap<VideoEncoderType, Boolean>()

        private const val PROBE_WIDTH = 256
        private const val PROBE_HEIGHT = 256

        /** Encodes a few blank frames to a scratch file: opening the encoder alone doesn't prove it can encode. */
        private fun probe(type: VideoEncoderType): Boolean {
            val file = File.createTempFile("midis2jam2-encoder-probe", ".mp4")
            return try {
                VideoEncoder(file, PROBE_WIDTH, PROBE_HEIGHT, fps = 30, crf = 23, audio = null, type).use { encoder ->
                    val frame = ByteBuffer.allocateDirect(PROBE_WIDTH * PROBE_HEIGHT * 4)
                    repeat(3) { encoder.writeFrame(frame) }
                    encoder.finish()
                }
                true
            } catch (e: Exception) {
                type.logger().debug("The ${type.name} video encoder isn't available: ${e.message}")
                false
            } finally {
                file.delete()
            }
        }
    }
}

/** Sets up [recorder] to encode with [type] at [crf] (or its nearest equivalent). */
internal fun configureEncoder(recorder: FFmpegFrameRecorder, type: VideoEncoderType, crf: Int) = with(recorder) {
    videoCodecName = requireNotNull(type.codecName) { "Resolve the encoder before using it." }
    when (type) {
        VideoEncoderType.Automatic -> error("Resolve the encoder before using it.")

        VideoEncoderType.Software -> {
            pixelFormat = avutil.AV_PIX_FMT_YUV420P
            setVideoOption("crf", crf.toString())
            setVideoOption("preset", "medium")
        }

        // Constant quality: "cq" means about what "crf" does, as long as no bitrate is set.
        VideoEncoderType.Nvenc -> {
            pixelFormat = avutil.AV_PIX_FMT_YUV420P
            videoBitrate = 0
            setVideoOption("rc", "vbr")
            setVideoOption("cq", crf.toString())
            setVideoOption("preset", "p5")
            setVideoOption("tune", "hq")
        }

        // Intelligent constant quality: "global_quality" with no bitrate.
        VideoEncoderType.QuickSync -> {
            pixelFormat = avutil.AV_PIX_FMT_NV12
            videoBitrate = 0
            setVideoOption("global_quality", crf.toString())
            setVideoOption("preset", "medium")
        }
    }
}
