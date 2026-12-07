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

import com.jme3.app.Application
import com.jme3.app.SimpleApplication
import com.jme3.math.ColorRGBA
import com.jme3.post.SceneProcessor
import com.jme3.profile.AppProfiler
import com.jme3.renderer.RenderManager
import com.jme3.renderer.Renderer
import com.jme3.renderer.ViewPort
import com.jme3.renderer.queue.RenderQueue
import com.jme3.system.JmeContext
import com.jme3.texture.FrameBuffer
import com.jme3.texture.FrameBuffer.FrameBufferTarget
import com.jme3.texture.Image
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.OUTRO
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.util.logger
import java.io.File
import kotlin.math.roundToInt

/**
 * Hears how a recording is going.
 */
interface RecordingListener {
    /** [framesCaptured] of about [expectedFrames] frames are in the video. */
    fun onProgress(framesCaptured: Long, expectedFrames: Long)

    /** The video is complete and written to [file]. */
    fun onFinished(file: File)

    /** The performance was closed before the video was complete; the partial file has been deleted. */
    fun onCancelled()

    /** The recording failed; the partial file has been deleted. */
    fun onFailed(exception: RecordingException)
}

/**
 * Records the performance to a video file.
 *
 * The scene and the GUI are drawn into an off-screen frame buffer the size of the video, which is read back each
 * frame and then copied to the window as a preview. Reading back our own frame buffer rather than the window's means
 * the video is right even when the window is covered or partly off-screen.
 *
 * The cameras are kept at the video's size too, whatever size the window ends up. The window is smaller than the video
 * when the video doesn't fit on the screen, and Windows shrinks a window that doesn't fit on the display; a camera sized
 * to the window would leave rows of the video unpainted (#471). So a video of any size can be recorded on any screen:
 * only the preview is scaled down to the window ([previewArea]).
 *
 * This must be attached with a [FixedStepTimer] installed, and with the [frameBuffer]
 * the viewports were claimed with ([claimViewPortsForVideo]) before anything was laid out against the cameras. The
 * video is completed when the song has played to its end ([songFinished]), and cancelled if the manager is cleaned up
 * before then (the performance was closed early).
 */
class RecordingManager(
    context: PerformanceManager,
    private val options: RecordOptions,
    private val synthesizer: RecordingSynthesizer,
    private val listener: RecordingListener,
    /** The video's frame buffer, which the scene and the GUI draw into ([claimViewPortsForVideo]). */
    private val frameBuffer: FrameBuffer,
) : BaseManager(context) {
    private val output = File(options.outputPath)
    private lateinit var timeline: RecordingTimeline
    private val capture = Capture()
    private var pipeline: EncodingPipeline? = null
    private var isCaptureFrame = false
    private var isDone = false

    override fun initialize(app: Application) {
        super.initialize(app)
        timeline = RecordingTimeline(options.fps, context.playback.duration + OUTRO)
        this.app.guiViewPort.addProcessor(capture)
    }

    override fun update(tpf: Float) {
        if (isDone) return
        val time = context.time
        isCaptureFrame = timeline.onFrame(time)
        if (!isCaptureFrame) return

        if (pipeline == null) startEncoding()
        val expected = timeline.expectedFrames ?: return
        if (timeline.framesCaptured % options.fps == 1L) {
            listener.onProgress(timeline.framesCaptured, expected)
            val percent = (timeline.framesCaptured * 100 / expected).coerceAtMost(100)
            app.context.setTitle("midis2jam2 — Recording $percent%")
        }
    }

    /** The song has played to the end of its outro, so the video is complete. */
    override fun songFinished() = complete()

    /** Finishes the video, if it hasn't finished or been cancelled. */
    fun complete() {
        if (isDone) return
        isDone = true
        val pipeline = pipeline
        if (pipeline == null) {
            discard(RecordingException("The performance ended before anything was recorded."))
            return
        }
        try {
            pipeline.finish()
            listener.onFinished(output)
        } catch (e: RecordingException) {
            discard(e)
        }
    }

    override fun cleanup(app: Application?) {
        this.app.guiViewPort.removeProcessor(capture)
        cancel()
    }

    /**
     * Abandons the recording, if it hasn't finished, and deletes the partial file. Happens when the performance is
     * closed early.
     */
    fun cancel() {
        if (isDone) return
        isDone = true
        pipeline?.abort()
        output.delete()
        listener.onCancelled()
    }

    private fun startEncoding() {
        synthesizer.queue(context.sequence)
        val audio = synthesizer.withLeadingSilence(timeline.audioDelay)
        pipeline = EncodingPipeline(options.width, options.height) {
            val (width, height) = options.width to options.height
            openEncoderFor(options.encoder, options.encoder.resolve(), width, height) { type ->
                VideoEncoder(output, width, height, options.fps, options.quality.crf, audio, type).apply { open() }
            }
        }
    }

    private fun fail(exception: RecordingException) {
        isDone = true
        discard(exception)
        app.stop()
    }

    private fun discard(exception: RecordingException) {
        logger().error("Recording failed.", exception)
        pipeline?.abort()
        output.delete()
        listener.onFailed(exception)
    }

    /** Reads each finished frame back for the encoder, then shows it in the window. */
    private inner class Capture : SceneProcessor {
        private lateinit var renderManager: RenderManager

        override fun initialize(rm: RenderManager, vp: ViewPort) {
            renderManager = rm
        }

        override fun isInitialized(): Boolean = ::renderManager.isInitialized

        override fun postFrame(out: FrameBuffer?) {
            val renderer = renderManager.renderer
            if (isCaptureFrame && !isDone) {
                try {
                    pipeline?.submit { renderer.readFrameBuffer(frameBuffer, it) }
                } catch (e: RecordingException) {
                    fail(e)
                }
            }
            showPreview(renderer)
        }

        /**
         * Copies the frame into the window, scaled to fit it with its shape kept: the window is smaller than the video
         * when the video doesn't fit on the screen, and can be resized. The rest of the window is cleared to black.
         */
        private fun showPreview(renderer: Renderer) {
            val (windowWidth, windowHeight) = app.windowPixelSize()
            if (windowWidth <= 0 || windowHeight <= 0) return // Minimized.
            renderer.setFrameBuffer(null)
            renderer.setViewPort(0, 0, windowWidth, windowHeight)
            renderer.setBackgroundColor(ColorRGBA.Black)
            renderer.clearBuffers(true, false, false)
            val area = previewArea(options.width, options.height, windowWidth, windowHeight)
            // A copy to the screen lands in the renderer's viewport, scaling to fill it.
            renderer.setViewPort(area.x, area.y, area.width, area.height)
            renderer.copyFrameBuffer(frameBuffer, null, true, false)
        }

        /**
         * The window changed size. The filter post-processor has just resized the scene camera to match it, so put
         * everything back to the video's size. (The GUI processor runs last, after the scene's.)
         */
        override fun reshape(vp: ViewPort, w: Int, h: Int) {
            if (w != options.width || h != options.height) renderManager.notifyReshape(options.width, options.height)
        }

        override fun preFrame(tpf: Float) = Unit
        override fun postQueue(rq: RenderQueue) = Unit
        override fun cleanup() = Unit
        override fun setProfiler(profiler: AppProfiler?) = Unit
    }
}

/**
 * The size of [this] app's window in pixels, as drawn into (which can differ from its size on the desktop where the
 * display is scaled). A headless context has no window, so it's the size the context was set up with.
 */
internal fun Application.windowPixelSize(): Pair<Int, Int> = when (context.type) {
    JmeContext.Type.Display, JmeContext.Type.Canvas -> context.framebufferWidth to context.framebufferHeight
    else -> context.settings.width to context.settings.height
}

/** Where in a window the preview is drawn, in pixels from its bottom-left corner. */
internal data class PreviewArea(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Where a [videoWidth] by [videoHeight] video is shown in a [windowWidth] by [windowHeight] window: as large as fits with
 * its shape kept, centred, so a window of another shape gets black bars rather than a stretched picture.
 */
internal fun previewArea(videoWidth: Int, videoHeight: Int, windowWidth: Int, windowHeight: Int): PreviewArea {
    val scale = minOf(windowWidth.toDouble() / videoWidth, windowHeight.toDouble() / videoHeight)
    val width = (videoWidth * scale).roundToInt().coerceIn(1, windowWidth)
    val height = (videoHeight * scale).roundToInt().coerceIn(1, windowHeight)
    return PreviewArea((windowWidth - width) / 2, (windowHeight - height) / 2, width, height)
}

/**
 * Points [app]'s scene and GUI at a frame buffer the size of the video in [options], and sizes their cameras to the
 * video; returns the frame buffer, for the [RecordingManager]. Call once, at the start of `simpleInitApp`, before the
 * filter post-processor is added and before anything reads the cameras' size.
 */
fun claimViewPortsForVideo(app: SimpleApplication, options: RecordOptions): FrameBuffer {
    val frameBuffer = FrameBuffer(options.width, options.height, 1).apply {
        addColorTarget(FrameBufferTarget.newTarget(Image.Format.RGBA8))
        setDepthTarget(FrameBufferTarget.newTarget(Image.Format.Depth))
    }
    // Before the first frame, so the filter post-processor picks it up as its output when it initializes.
    app.viewPort.outputFrameBuffer = frameBuffer
    app.guiViewPort.outputFrameBuffer = frameBuffer
    // The cameras were made at the window's size, which isn't the video's if the window had to shrink.
    app.camera.resize(options.width, options.height, true)
    app.guiViewPort.camera.resize(options.width, options.height, true)
    return frameBuffer
}
