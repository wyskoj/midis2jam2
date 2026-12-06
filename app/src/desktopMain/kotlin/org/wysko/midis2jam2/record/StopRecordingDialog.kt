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
import com.jme3.font.BitmapFont
import com.jme3.font.BitmapText
import com.jme3.input.KeyInput
import com.jme3.input.RawInputListener
import com.jme3.input.event.JoyAxisEvent
import com.jme3.input.event.JoyButtonEvent
import com.jme3.input.event.KeyInputEvent
import com.jme3.input.event.MouseButtonEvent
import com.jme3.input.event.MouseMotionEvent
import com.jme3.input.event.TouchEvent
import com.jme3.material.Material
import com.jme3.material.RenderState
import com.jme3.math.ColorRGBA
import com.jme3.renderer.Camera
import com.jme3.renderer.ViewPort
import com.jme3.renderer.queue.RenderQueue
import com.jme3.scene.Geometry
import com.jme3.scene.Node
import com.jme3.scene.Spatial
import com.jme3.scene.shape.Quad
import org.wysko.midis2jam2.manager.BaseManager
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.world.font.resolveBitmapFont

/** The words [StopRecordingDialog] shows, in the user's language. */
data class StopRecordingText(val title: String, val body: String, val keep: String, val stop: String) {
    companion object {
        /** The words in English, for when the user's language can't be looked up. */
        val English = StopRecordingText(
            title = "Stop recording?",
            body = "The video so far will be deleted.",
            keep = "Keep recording",
            stop = "Stop and delete",
        )
    }
}

/** A rectangle in the window, in pixels from its bottom-left corner. */
internal data class DialogBox(val x: Float, val y: Float, val width: Float, val height: Float) {
    operator fun contains(point: Pair<Float, Float>): Boolean =
        point.first in x..(x + width) && point.second in y..(y + height)
}

/**
 * Asks "Stop recording?" before a recording is thrown away by closing its window or pressing Escape.
 *
 * Closing the preview window by habit would otherwise delete a recording that may have been running for a long time.
 * The dialog is drawn over the preview only, in a view of its own that draws into the window after the video's frame
 * has been read and copied there, so it never appears in the video; and the recording goes on underneath it.
 *
 * **Keep recording** is the default: Enter and Escape choose it, so a reflexive key press can't delete the video.
 * Stopping takes a click on **Stop and delete**, or Tab to it and Enter. While the dialog is open it takes all input,
 * so nothing behind it moves. If the song ends meanwhile, the video is saved and the window closes as usual.
 *
 * The window's close button reaches [open] through the shell; Escape is caught here before jME's own Escape mapping,
 * which would end the run at once.
 */
class StopRecordingDialog(
    context: PerformanceManager,
    private val text: StopRecordingText,
) : BaseManager(context), RawInputListener {
    /** The dialog's two choices, in the order Tab visits them. */
    enum class Choice { Keep, Stop }

    /** Whether the dialog is showing. */
    var isOpen: Boolean = false
        private set

    /** The choice Enter would make. */
    var focused: Choice = Choice.Keep
        private set

    /** Where the buttons are in the window, for clicks; laid out again whenever the window's size changes. */
    internal var keepButton: DialogBox = DialogBox(0f, 0f, 0f, 0f)
        private set
    internal var stopButton: DialogBox = DialogBox(0f, 0f, 0f, 0f)
        private set

    /** The view the dialog is drawn in: the window itself, never the video's frame buffer. */
    internal lateinit var viewPort: ViewPort
        private set

    private val root = Node("Stop recording dialog").apply {
        queueBucket = RenderQueue.Bucket.Gui
        cullHint = Spatial.CullHint.Never
    }
    private lateinit var camera: Camera
    private lateinit var scrim: Geometry
    private lateinit var panel: Geometry
    private lateinit var keepFill: Geometry
    private lateinit var stopFill: Geometry
    private lateinit var focusRing: Geometry
    private lateinit var title: BitmapText
    private lateinit var body: BitmapText
    private lateinit var keepLabel: BitmapText
    private lateinit var stopLabel: BitmapText
    private var laidOutFor: Pair<Int, Int>? = null
    private var wasCursorVisible = true

    override fun initialize(app: Application) {
        super.initialize(app)
        val (width, height) = app.windowPixelSize()
        camera = Camera(width, height)
        viewPort = app.renderManager.createPostView("Stop recording dialog", camera).apply {
            setClearFlags(false, false, false)
            attachScene(root)
            isEnabled = false
        }
        val chars = (text.title + text.body + text.keep + text.stop).toSet()
        val titleFont = resolveBitmapFont(app.assetManager, app.assetManager.loadFont(TITLE_FONT), chars, TITLE_SIZE)
        val textFont = resolveBitmapFont(app.assetManager, app.assetManager.loadFont(TEXT_FONT), chars, TEXT_SIZE)

        scrim = rectangle("Scrim", SCRIM)
        panel = rectangle("Panel", SURFACE)
        focusRing = rectangle("Focus", ON_SURFACE)
        keepFill = rectangle("Keep", SURFACE_HIGHLIGHT)
        stopFill = rectangle("Stop", ERROR)
        title = label(titleFont, text.title, TITLE_SIZE, ON_SURFACE)
        body = label(textFont, text.body, TEXT_SIZE, ON_SURFACE_VARIANT)
        keepLabel = label(textFont, text.keep, TEXT_SIZE, PRIMARY)
        stopLabel = label(textFont, text.stop, TEXT_SIZE, ON_ERROR)
        listOf(scrim, panel, focusRing, keepFill, stopFill, title, body, keepLabel, stopLabel).forEach(root::attachChild)

        app.inputManager.addRawInputListener(this)
    }

    override fun cleanup(app: Application?) {
        this.app.inputManager.removeRawInputListener(this)
        if (isOpen) this.app.inputManager.isCursorVisible = wasCursorVisible
        this.app.renderManager.removePostView(viewPort)
    }

    override fun update(tpf: Float) {
        if (!isOpen) return
        val size = app.windowPixelSize()
        if (size != laidOutFor) layOut(size)
        keepFill.cullHint = if (focused == Choice.Keep) Spatial.CullHint.Never else Spatial.CullHint.Always
        val focusedBox = if (focused == Choice.Keep) keepButton else stopButton
        place(focusRing, focusedBox.grow(FOCUS_RING), z = 2f)
        root.updateLogicalState(tpf)
        root.updateGeometricState()
    }

    /** Shows the dialog, with Keep recording chosen; does nothing if it's already showing. */
    fun open() {
        if (isOpen) return
        isOpen = true
        focused = Choice.Keep
        laidOutFor = null
        wasCursorVisible = app.inputManager.isCursorVisible
        app.inputManager.isCursorVisible = true
        viewPort.isEnabled = true
    }

    /** Hides the dialog and lets the recording carry on. */
    fun keepRecording() {
        if (!isOpen) return
        isOpen = false
        app.inputManager.isCursorVisible = wasCursorVisible
        viewPort.isEnabled = false
    }

    /** Ends the run, which cancels the recording and deletes the partial video. */
    fun stopRecording() {
        keepRecording()
        app.stop()
    }

    private fun choose(choice: Choice) = when (choice) {
        Choice.Keep -> keepRecording()
        Choice.Stop -> stopRecording()
    }

    override fun onKeyEvent(evt: KeyInputEvent) {
        if (!isOpen) {
            if (evt.keyCode == KeyInput.KEY_ESCAPE && evt.isPressed && !evt.isRepeating) {
                evt.setConsumed()
                open()
            }
            return
        }
        evt.setConsumed()
        if (!evt.isPressed) return
        when (evt.keyCode) {
            KeyInput.KEY_ESCAPE -> keepRecording()
            KeyInput.KEY_RETURN, KeyInput.KEY_NUMPADENTER, KeyInput.KEY_SPACE -> choose(focused)
            KeyInput.KEY_TAB, KeyInput.KEY_LEFT, KeyInput.KEY_RIGHT ->
                focused = if (focused == Choice.Keep) Choice.Stop else Choice.Keep
        }
    }

    override fun onMouseButtonEvent(evt: MouseButtonEvent) {
        if (!isOpen) return
        evt.setConsumed()
        if (evt.isPressed || evt.buttonIndex != 0) return
        val point = evt.x.toFloat() to evt.y.toFloat()
        when (point) {
            in keepButton -> keepRecording()
            in stopButton -> stopRecording()
        }
    }

    override fun onMouseMotionEvent(evt: MouseMotionEvent) {
        if (isOpen) evt.setConsumed()
    }

    override fun beginInput() = Unit
    override fun endInput() = Unit
    override fun onJoyAxisEvent(evt: JoyAxisEvent) = Unit
    override fun onJoyButtonEvent(evt: JoyButtonEvent) = Unit
    override fun onTouchEvent(evt: TouchEvent) = Unit

    /** Places everything for a window of [size]: the panel centred, title and text on the left, buttons on the right. */
    private fun layOut(size: Pair<Int, Int>) {
        val (width, height) = size
        laidOutFor = size
        camera.resize(width, height, true)

        place(scrim, DialogBox(0f, 0f, width.toFloat(), height.toFloat()), z = 0f)
        val stopWidth = stopLabel.lineWidth + 2 * BUTTON_PADDING
        val keepWidth = keepLabel.lineWidth + 2 * BUTTON_PADDING
        // Wider than usual if a language's words need it.
        val panelWidth = maxOf(
            MIN_PANEL_WIDTH,
            keepWidth + BUTTON_GAP + stopWidth + 2 * PADDING,
            maxOf(title.lineWidth, body.lineWidth) + 2 * PADDING,
        )
        val panelBox = DialogBox((width - panelWidth) / 2f, (height - PANEL_HEIGHT) / 2f, panelWidth, PANEL_HEIGHT)
        place(panel, panelBox, z = 1f)

        val left = panelBox.x + PADDING
        val top = panelBox.y + panelBox.height - PADDING
        title.setLocalTranslation(left, top, 4f)
        body.setLocalTranslation(left, top - TITLE_LINE - GAP, 4f)

        val buttonsY = panelBox.y + PADDING
        stopButton = DialogBox(panelBox.x + panelBox.width - PADDING - stopWidth, buttonsY, stopWidth, BUTTON_HEIGHT)
        keepButton = DialogBox(stopButton.x - BUTTON_GAP - keepWidth, buttonsY, keepWidth, BUTTON_HEIGHT)
        place(stopFill, stopButton, z = 3f)
        place(keepFill, keepButton, z = 3f)
        centre(stopLabel, stopButton)
        centre(keepLabel, keepButton)
    }

    private fun centre(label: BitmapText, box: DialogBox) = label.setLocalTranslation(
        box.x + (box.width - label.lineWidth) / 2,
        box.y + (box.height + label.lineHeight) / 2,
        4f,
    )

    private fun place(geometry: Geometry, box: DialogBox, z: Float) {
        geometry.setLocalScale(box.width, box.height, 1f)
        geometry.setLocalTranslation(box.x, box.y, z)
    }

    private fun DialogBox.grow(by: Float) = DialogBox(x - by, y - by, width + 2 * by, height + 2 * by)

    private fun rectangle(name: String, color: ColorRGBA) = Geometry(name, Quad(1f, 1f)).apply {
        material = Material(app.assetManager, UNSHADED).apply {
            setColor("Color", color)
            additionalRenderState.blendMode = RenderState.BlendMode.Alpha
        }
    }

    private fun label(font: BitmapFont, string: String, size: Int, color: ColorRGBA) = BitmapText(font).apply {
        this.size = size.toFloat()
        this.color = color
        text = string
    }

    private companion object {
        const val UNSHADED = "Common/MatDefs/Misc/Unshaded.j3md"
        const val TITLE_FONT = "Assets/Fonts/Inter_24.fnt"
        const val TEXT_FONT = "Assets/Fonts/Inter.fnt"
        const val TITLE_SIZE = 24
        const val TEXT_SIZE = 14

        const val MIN_PANEL_WIDTH = 400f
        const val PANEL_HEIGHT = 172f
        const val PADDING = 24f
        const val TITLE_LINE = 32f
        const val GAP = 12f
        const val BUTTON_HEIGHT = 40f
        const val BUTTON_PADDING = 20f
        const val BUTTON_GAP = 8f
        const val FOCUS_RING = 2f

        // The app's dark scheme: the preview behind is dark whatever the theme.
        val SCRIM = ColorRGBA(0f, 0f, 0f, 0.5f)
        val SURFACE: ColorRGBA = rgb(0x282B24)
        val SURFACE_HIGHLIGHT: ColorRGBA = rgb(0x3A3E34)
        val ON_SURFACE: ColorRGBA = rgb(0xE2E3D8)
        val ON_SURFACE_VARIANT: ColorRGBA = rgb(0xC5C8BA)
        val PRIMARY: ColorRGBA = rgb(0xB1D18A)
        val ERROR: ColorRGBA = rgb(0xFFB4AB)
        val ON_ERROR: ColorRGBA = rgb(0x690005)

        // Gamma correction is off, so colours are given as they look.
        fun rgb(hex: Int): ColorRGBA = ColorRGBA(
            (hex shr 16 and 0xFF) / 255f,
            (hex shr 8 and 0xFF) / 255f,
            (hex and 0xFF) / 255f,
            1f,
        )
    }
}
