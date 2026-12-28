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

package org.wysko.midis2jam2.tools.thumbnails

import com.jme3.app.state.AbstractAppState
import com.jme3.bounding.BoundingBox
import com.jme3.math.ColorRGBA
import com.jme3.math.FastMath
import com.jme3.math.Quaternion
import com.jme3.math.Vector3f
import com.jme3.renderer.Camera
import com.jme3.renderer.RenderManager
import com.jme3.renderer.ViewPort
import com.jme3.scene.Geometry
import com.jme3.scene.Node
import com.jme3.scene.Spatial
import com.jme3.texture.FrameBuffer
import com.jme3.texture.Image
import com.jme3.texture.Texture2D
import com.jme3.util.BufferUtils
import org.wysko.kmidi.midi.event.MidiEvent
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Look
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Looks
import org.wysko.midis2jam2.instrument.family.animusic.SpaceLaser
import org.wysko.midis2jam2.instrument.family.brass.StageHorns
import org.wysko.midis2jam2.instrument.family.ensemble.ApplauseChoir
import org.wysko.midis2jam2.instrument.family.ensemble.StageChoir
import org.wysko.midis2jam2.instrument.family.ensemble.StageStrings
import org.wysko.midis2jam2.instrument.family.soundeffects.BirdTweet
import org.wysko.midis2jam2.instrument.family.soundeffects.Helicopter
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.camera.cinematic.framing.PreferredViews
import org.wysko.midis2jam2.midi.portedEventsInPlayOrder
import org.wysko.midis2jam2.world.LightingSetup
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The size of a thumbnail. */
private const val WIDTH = 240
private const val HEIGHT = 160

/** The empty border around an instrument, in the thumbnail. */
private const val MARGIN = 8

/** How many times bigger than a thumbnail the scene is drawn, to be scaled down smoothly. */
private const val OVERSAMPLE = 4
private const val DRAWN_WIDTH = WIDTH * OVERSAMPLE
private const val DRAWN_HEIGHT = HEIGHT * OVERSAMPLE
private const val ASPECT = WIDTH.toFloat() / HEIGHT
private const val SAMPLES = 4

/** How far up a space laser's picture goes from its foot, of the height drawn: its beam goes on up for ever. */
private const val LASER_HEIGHT = 0.875f

private const val NEAR = 1f
private const val FAR = 6000f
private const val FIELD_OF_VIEW = 30f

/** Where the audience is, for a look with no preferred view of its own. */
private val AUDIENCE = Vector3f(-2f, 92f, 134f)

private val FRAME = 16.milliseconds

/** When in the song a look is pictured: a moment into its last note. */
private val POSE = 2.4.seconds

/** The helicopter is pictured later than the rest, once it has flown up. */
private val HELICOPTER_POSE = 3.9.seconds

/** The singers of a choir's twelve who are pictured. With all of them, they would be too small to make out. */
private val SINGERS_SHOWN = 3..7

/** Frames drawn before the pictures are taken, for the engine to get going. */
private const val WARM_UP_FRAMES = 3

/**
 * Pictures every look, once the performance is up, and then calls [onDone] with the exit code for the process: `0`, or
 * `1` if a look couldn't be pictured.
 *
 * Each look is built as the app builds it, plays a moment of the song, and is drawn on a transparent background from
 * the angle the auto-cam films it from. The looks that hide behind the stage are drawn behind it, so their lower
 * halves stay hidden.
 */
internal class ThumbnailRenderer(
    private val performance: PerformanceManager,
    private val folder: File,
    private val onDone: (Int) -> Unit,
) : AbstractAppState() {

    private val drawn = FrameBuffer(DRAWN_WIDTH, DRAWN_HEIGHT, SAMPLES).apply {
        setDepthTarget(FrameBuffer.FrameBufferTarget.newTarget(Image.Format.Depth24))
        addColorTarget(FrameBuffer.FrameBufferTarget.newTarget(Image.Format.RGBA8))
    }

    /** [drawn] with its samples combined, which is what can be read back. */
    private val resolved = FrameBuffer(DRAWN_WIDTH, DRAWN_HEIGHT, 1).apply {
        val texture = Texture2D(DRAWN_WIDTH, DRAWN_HEIGHT, Image.Format.RGBA8)
        addColorTarget(FrameBuffer.FrameBufferTarget.newTarget(texture))
    }

    private val events = performance.sequence.smf.portedEventsInPlayOrder().map { it.event }.filterIsInstance<MidiEvent>()
    private val stage: Node by lazy { performance.stage.stageNode.clone(false) as Node }
    private var frames = 0

    override fun render(renderManager: RenderManager) {
        if (++frames != WARM_UP_FRAMES) return

        // The first picture drawn comes out empty, so it isn't one of the looks.
        draw(renderManager, cameraAt(AUDIENCE, Vector3f.ZERO, FIELD_OF_VIEW), stage)

        val looks = Looks.byId.values.filter { it.id != Looks.NONE }
        val failures = looks.mapNotNull { look ->
            runCatching {
                ImageIO.write(withContrastEdge(picture(renderManager, look)), "png", File(folder, "${look.id}.png"))
            }.exceptionOrNull()?.let { look to it }
        }
        failures.forEach { (look, failure) ->
            System.err.println("No thumbnail for $look:")
            failure.printStackTrace()
        }
        println("Rendered ${looks.size - failures.size} of ${looks.size} thumbnails.")
        onDone(if (failures.isEmpty()) 0 else 1)
    }

    private fun picture(renderManager: RenderManager, look: Look): BufferedImage {
        val instrument = posed(look)
        val bounds = Bounds(instrument.root)
        val picture = if (instrument.isBehindStage) {
            val camera = cropped(renderManager, instrument, bounds)
            val image = draw(renderManager, camera, stage, instrument.root)
            image to Rectangle(0, 0, DRAWN_WIDTH, DRAWN_HEIGHT)
        } else {
            val image = draw(renderManager, steppedBack(viewOf(instrument, bounds), bounds), instrument.root)
            val tallest = if (instrument is SpaceLaser) (DRAWN_HEIGHT * LASER_HEIGHT).toInt() else DRAWN_HEIGHT
            image to image.filledPart(tallest)
        }
        val margin = if (instrument.isBehindStage) 0 else MARGIN
        return picture.first.scaledToThumbnail(picture.second, margin)
    }

    /** [look]'s instrument, partway through playing, off the stage. */
    private fun posed(look: Look): Instrument {
        fun playing(channel: Int) =
            checkNotNull(look.build(performance, events.filter { it.channel.toInt() == channel })) { "$look builds nothing" }

        val instrument = playing(NOTE_CHANNEL).let {
            if (!it.isBehindStage) return@let it
            it.root.removeFromParent()
            playing(CHORD_CHANNEL)
        }
        val pose = if (instrument is Helicopter) HELICOPTER_POSE else POSE
        var time = Duration.ZERO
        while (time < pose) {
            time += FRAME
            instrument.tick(time, FRAME)
        }
        if (instrument is StageChoir || instrument is ApplauseChoir) {
            val singers = instrument.geometry.children.toList()
            (singers - singers.slice(SINGERS_SHOWN)).forEach { it.removeFromParent() }
        }
        instrument.root.removeFromParent()
        instrument.root.updateLogicalState(0f)
        instrument.root.updateGeometricState()
        return instrument
    }

    /** Where to look at [instrument] from. */
    private fun viewOf(instrument: Instrument, bounds: Bounds): Vector3f = when (instrument) {
        // The auto-cam stands so close to these that the nearest one looms. This is well back, and nearly head on.
        is BirdTweet, is StageStrings, is StageChoir, is ApplauseChoir -> {
            val inward = Vector3f(-bounds.center.x, 0f, -bounds.center.z).normalizeLocal()
            val turned = Quaternion().fromAngles(0f, 11 * FastMath.DEG_TO_RAD, 0f).mult(inward)
            bounds.center.add(turned.mult(260f)).add(0f, 45f, 0f)
        }

        else -> PreferredViews.positionFor(instrument) ?: AUDIENCE
    }

    /** A camera looking from the direction of [view], as close as it can be with everything in [bounds] in the picture. */
    private fun steppedBack(view: Vector3f, bounds: Bounds): Camera {
        val direction = view.subtract(bounds.center).normalizeLocal()
        return generateSequence(bounds.size / 2) { it * 1.04f }
            .map { cameraAt(bounds.center.add(direction.mult(it)), bounds.center, FIELD_OF_VIEW) }
            .first { bounds.isInPicture(it) }
    }

    /**
     * A camera at the view of an [instrument] that hides behind the stage, cropped to the part of it that shows.
     *
     * It doesn't move closer or further, since what the stage hides depends on where it is seen from.
     */
    private fun cropped(renderManager: RenderManager, instrument: Instrument, bounds: Bounds): Camera {
        val view = viewOf(instrument, bounds)
        val camera = generateSequence(10f) { it * 1.05f }
            .map { cameraAt(view, bounds.center, it) }
            .first { bounds.isInPicture(it) }

        val alone = draw(renderManager, camera, instrument.root)
        val stageAlone = draw(renderManager, camera, stage)
        val together = draw(renderManager, camera, stage, instrument.root)
        val showing = boxOf { x, y ->
            alone.alphaAt(x, y) > 128 && stageAlone.getRGB(x, y) != together.getRGB(x, y)
        }

        // Some room around it, and more of the stage below it than space above it.
        val width = max(showing.width * 1.12f, showing.height * 1.35f * ASPECT)
        val height = width / ASPECT
        val x = showing.x + showing.width / 2f
        val y = showing.y + showing.height / 2f +
            if (height > 2 * showing.height) -0.06f * height else 0.1f * showing.height
        val right = camera.frustumRight
        val top = camera.frustumTop
        camera.setFrustum(
            NEAR,
            FAR,
            ((x - width / 2) / DRAWN_WIDTH * 2 - 1) * right,
            ((x + width / 2) / DRAWN_WIDTH * 2 - 1) * right,
            (1 - (y - height / 2) / DRAWN_HEIGHT * 2) * top,
            (1 - (y + height / 2) / DRAWN_HEIGHT * 2) * top,
        )
        camera.update()
        return camera
    }

    private fun cameraAt(position: Vector3f, target: Vector3f, fieldOfView: Float) =
        Camera(DRAWN_WIDTH, DRAWN_HEIGHT).apply {
            setFrustumPerspective(fieldOfView, ASPECT, NEAR, FAR)
            location = position
            lookAt(target, Vector3f.UNIT_Y)
            update()
        }

    /** What [camera] sees of [spatials], lit as on stage, on a transparent background. */
    private fun draw(renderManager: RenderManager, camera: Camera, vararg spatials: Spatial): BufferedImage {
        val scene = Node("Thumbnail").apply {
            LightingSetup.setupLights(this)
            spatials.forEach(::attachChild)
            updateLogicalState(0f)
            updateGeometricState()
        }
        val viewPort = ViewPort("Thumbnail", camera).apply {
            setClearFlags(true, true, true)
            backgroundColor = ColorRGBA(0f, 0f, 0f, 0f)
            outputFrameBuffer = drawn
            attachScene(scene)
        }
        renderManager.renderViewPort(viewPort, 0f)
        renderManager.renderer.copyFrameBuffer(drawn, resolved, true, false)
        val pixels = BufferUtils.createByteBuffer(DRAWN_WIDTH * DRAWN_HEIGHT * 4)
        renderManager.renderer.readFrameBuffer(resolved, pixels)

        val image = BufferedImage(DRAWN_WIDTH, DRAWN_HEIGHT, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until DRAWN_HEIGHT) for (x in 0 until DRAWN_WIDTH) {
            // The buffer is RGBA, from the bottom row up.
            val at = ((DRAWN_HEIGHT - 1 - y) * DRAWN_WIDTH + x) * 4
            fun channel(offset: Int) = pixels.get(at + offset).toInt() and 0xFF
            image.setRGB(x, y, (channel(3) shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2))
        }
        return image
    }
}

/** Whether this stands behind the stage, which hides its lower half. */
private val Instrument.isBehindStage: Boolean
    get() = this is StageStrings || this is StageChoir || this is ApplauseChoir || this is StageHorns || this is BirdTweet

/** The corners of the boxes around everything that shows of an instrument, except its shadow and a laser's beam. */
private class Bounds(root: Spatial) {
    private val corners = buildList { collect(root) }.also { check(it.isNotEmpty()) { "Nothing of it shows" } }
    private val low = corners.reduce { a, b -> Vector3f(min(a.x, b.x), min(a.y, b.y), min(a.z, b.z)) }
    private val high = corners.reduce { a, b -> Vector3f(max(a.x, b.x), max(a.y, b.y), max(a.z, b.z)) }

    val center: Vector3f = low.add(high).mult(0.5f)
    val size: Float = high.distance(low)

    /** Whether all of it is in [camera]'s picture, clear of the edges. */
    fun isInPicture(camera: Camera): Boolean = corners.all {
        val point = camera.getScreenCoordinates(it)
        point.x in DRAWN_WIDTH * 0.05f..DRAWN_WIDTH * 0.95f && point.y in DRAWN_HEIGHT * 0.05f..DRAWN_HEIGHT * 0.95f &&
            point.z < 1f
    }

    private fun MutableList<Vector3f>.collect(spatial: Spatial) {
        if (spatial.cullHint == Spatial.CullHint.Always || spatial.getUserData<Boolean>("bounding_box") == false) return
        if (spatial.name?.contains("Shadow", ignoreCase = true) == true || spatial.name == "Beam") return
        when (spatial) {
            is Node -> spatial.children.forEach { collect(it) }
            // Not its subclasses: a particle emitter's box is far bigger than what shows of it.
            is Geometry -> if (spatial.javaClass == Geometry::class.java) {
                val box = spatial.worldBound as? BoundingBox ?: return
                for (x in SIDES) for (y in SIDES) for (z in SIDES) {
                    add(box.center.add(box.xExtent * x, box.yExtent * y, box.zExtent * z))
                }
            }
        }
    }

    private companion object {
        val SIDES = listOf(-1, 1)
    }
}

private fun BufferedImage.alphaAt(x: Int, y: Int): Int = getRGB(x, y) ushr 24

/** The smallest box around the pixels of a drawn picture that [isFilled] picks. */
private fun boxOf(isFilled: (x: Int, y: Int) -> Boolean): Rectangle {
    var left = DRAWN_WIDTH
    var right = -1
    var top = DRAWN_HEIGHT
    var bottom = -1
    for (y in 0 until DRAWN_HEIGHT) for (x in 0 until DRAWN_WIDTH) {
        if (!isFilled(x, y)) continue
        left = min(left, x)
        right = max(right, x)
        top = min(top, y)
        bottom = max(bottom, y)
    }
    check(right >= 0) { "The picture is empty" }
    return Rectangle(left, top, right + 1 - left, bottom + 1 - top)
}

/** The part of this picture with something in it, going up at most [tallest] pixels from its foot. */
private fun BufferedImage.filledPart(tallest: Int): Rectangle {
    val box = boxOf { x, y -> alphaAt(x, y) > 40 }
    val height = min(box.height, tallest)
    return Rectangle(box.x, box.y + box.height - height, box.width, height)
}

/** [part] of this picture, as big as it can be in the middle of a thumbnail with [margin] around it. */
private fun BufferedImage.scaledToThumbnail(part: Rectangle, margin: Int): BufferedImage {
    val scale = min((WIDTH - 2f * margin) / part.width, (HEIGHT - 2f * margin) / part.height)
    val width = (part.width * scale).toInt()
    val height = (part.height * scale).toInt()
    val scaled = getSubimage(part.x, part.y, part.width, part.height)
        .getScaledInstance(width, height, java.awt.Image.SCALE_AREA_AVERAGING)
    return BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().apply {
            drawImage(scaled, (WIDTH - width) / 2, (HEIGHT - height) / 2, null)
            dispose()
        }
    }
}
