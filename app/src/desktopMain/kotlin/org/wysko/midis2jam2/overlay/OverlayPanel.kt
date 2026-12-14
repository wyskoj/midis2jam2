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

package org.wysko.midis2jam2.overlay

import com.jme3.app.Application
import com.jme3.font.BitmapFont
import com.jme3.font.BitmapText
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
import org.wysko.midis2jam2.record.windowPixelSize
import org.wysko.midis2jam2.world.font.resolveBitmapFont

/** A rectangle in the window, in pixels from its bottom-left corner. */
data class DialogBox(val x: Float, val y: Float, val width: Float, val height: Float) {
    operator fun contains(point: Pair<Float, Float>): Boolean =
        point.first in x..(x + width) && point.second in y..(y + height)

    internal fun grow(by: Float) = DialogBox(x - by, y - by, width + 2 * by, height + 2 * by)
}

enum class DialogPosition {
    CENTER,
    BOTTOM,
    BOTTOM_RIGHT
    ;

    internal val PADDING = 24f
    fun placement(width: Float, height: Float, dialogWidth: Float, dialogHeight: Float): Pair<Float, Float> {
        return when (this) {
            CENTER -> Pair((width - dialogWidth) / 2f, (height - dialogHeight) / 2f)
            BOTTOM -> Pair((width - dialogWidth) / 2f, PADDING)
            BOTTOM_RIGHT -> Pair(width - dialogWidth - PADDING, PADDING)
        }
    }
}

/**
 * Where a panel's parts went, for a subclass to place its own content by: see [OverlayPanel.layOutContent].
 *
 * @property window The whole window.
 * @property panel The panel itself.
 * @property titleLine The line the title is on, inside the panel's padding: anything beside the title goes at its end.
 * @property content The space between the text and the buttons, as big as [OverlayPanel.contentSize] asked for.
 */
data class PanelLayout(val window: DialogBox, val panel: DialogBox, val titleLine: DialogBox, val content: DialogBox)

/**
 * A small panel drawn over the performance window: an optional title and line of text, room for a subclass's own
 * content under them, and an optional row of buttons along the bottom.
 *
 * It's drawn in a view of its own that draws into the window last, after the video's frame has been read and copied
 * there, so it never appears in a recording. The panel is placed at [position] and laid out again whenever the
 * window's size changes, and grows wider if a language's words need it.
 *
 * On its own a panel takes only clicks on itself, leaving the rest of the input (moving the camera, say) to the
 * performance; [ModalDialog] takes all of it. A subclass adds its own content through the hooks: [contentSize] and
 * [titleAccessoryWidth] to say how much room it needs, [layOutContent] to place it, [updateContent] to change it each
 * frame, and [onPanelClick] for clicks on it.
 *
 * @param buttons The buttons, left to right; none for a panel without any. Clicking one calls [onButton].
 * @param position The position in the window the panel is placed at.
 * @param extraCharacters Characters the panel may show beyond its title, text and buttons (later titles through
 * [setTitle], a subclass's own words), so that its fonts are built with them.
 */
abstract class OverlayPanel(
    context: PerformanceManager,
    protected val title: String?,
    protected val body: String?,
    protected val buttons: List<Button> = emptyList(),
    protected val position: DialogPosition = DialogPosition.CENTER,
    protected val extraCharacters: String = "",
) : BaseManager(context), RawInputListener {

    data class Button(val label: String, val style: Style)
    enum class Style {
        Text,
        Destructive,
    }

    /** Whether the panel is showing. */
    var isOpen: Boolean = false
        private set

    /** Where each button is in the window, for clicks; laid out again whenever the window's size changes. */
    internal var buttonBoxes: List<DialogBox> = buttons.map { DialogBox(0f, 0f, 0f, 0f) }
        private set

    /** Where the panel is in the window; laid out again whenever the window's size changes. */
    internal var panelBox = DialogBox(0f, 0f, 0f, 0f)
        private set

    /** The view the panel is drawn in: the window itself, never the video's frame buffer. */
    internal lateinit var viewPort: ViewPort
        private set

    /** The font for everything but the title, with every character the panel may show. */
    protected lateinit var textFont: BitmapFont
        private set

    /** Each button's background, in the order of [buttons]. */
    protected lateinit var buttonFills: List<Geometry>
        private set

    private val root = Node(javaClass.simpleName).apply {
        queueBucket = RenderQueue.Bucket.Gui
        cullHint = Spatial.CullHint.Never
    }
    private lateinit var camera: Camera
    private lateinit var panel: Geometry
    private lateinit var titleText: BitmapText
    private lateinit var bodyText: BitmapText
    private lateinit var buttonLabels: List<BitmapText>
    private var laidOutFor: Pair<Int, Int>? = null
    private var wasCursorVisible = true

    /** Store of button presses where the down press started inside the panel */
    private val pressed = mutableMapOf<Int, Boolean>()

    /** A button was pressed while the panel was open. */
    protected open fun onButton(index: Int) = Unit

    /** How much room the subclass's content needs between the text and the buttons, as width to height. */
    protected open fun contentSize(): Pair<Float, Float> = 0f to 0f

    /** How much room the subclass needs at the end of the title's line (for a button there, say). */
    protected open fun titleAccessoryWidth(): Float = 0f

    /** Places the subclass's content, once the panel's own parts are placed by [layout]. */
    protected open fun layOutContent(layout: PanelLayout) = Unit

    /** Changes the subclass's content for this frame, before it's drawn. */
    protected open fun updateContent(tpf: Float) = Unit

    /** The panel was just opened. */
    protected open fun onOpened() = Unit

    /** The panel is about to close. */
    protected open fun onClosing() = Unit

    protected open fun onPanelClick(point: Pair<Float, Float>) {
        val index = buttonBoxes.indexOfFirst { point in it }
        if (index >= 0) onButton(index)
    }

    override fun initialize(app: Application) {
        super.initialize(app)
        val (width, height) = app.windowPixelSize()
        camera = Camera(width, height)
        viewPort = app.renderManager.createPostView(root.name, camera).apply {
            setClearFlags(false, false, false)
            attachScene(root)
            isEnabled = false
        }
        val chars = (listOfNotNull(title, body, extraCharacters) + buttons.map { it.label }).joinToString("").toSet()
        val titleFont = resolveBitmapFont(app.assetManager, app.assetManager.loadFont(TITLE_FONT), chars, TITLE_SIZE)
        textFont = resolveBitmapFont(app.assetManager, app.assetManager.loadFont(TEXT_FONT), chars, TEXT_SIZE)

        panel = rectangle("Panel", SURFACE)
        titleText = label(titleFont, title.orEmpty(), TITLE_SIZE, ON_SURFACE)
        bodyText = label(textFont, body.orEmpty(), TEXT_SIZE, ON_SURFACE_VARIANT)
        buttonFills = buttons.map {
            when (it.style) {
                Style.Text -> rectangle(it.label, SURFACE_HIGHLIGHT)
                Style.Destructive -> rectangle(it.label, ERROR)
            }
        }
        buttonLabels = buttons.map {
            when (it.style) {
                Style.Text -> label(textFont, it.label, TEXT_SIZE, PRIMARY)
                Style.Destructive -> label(textFont, it.label, TEXT_SIZE, ON_ERROR)
            }
        }
        (listOf(panel, titleText, bodyText) + buttonFills + buttonLabels).forEach(root::attachChild)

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
        updateContent(tpf)
        root.updateLogicalState(tpf)
        root.updateGeometricState()
    }

    /** Draws [child] as part of the panel; it's placed in window pixels, in front of the panel at a z above 1. */
    protected fun attachChild(child: Spatial) {
        root.attachChild(child)
    }

    /** Lays the panel out again on the next frame, for content whose size has changed. */
    protected fun relayout() {
        laidOutFor = null
    }

    /** Shows [text] as the title, laying the panel out again to fit it. Its characters must be in [extraCharacters]. */
    protected fun setTitle(text: String) {
        titleText.text = text
        relayout()
    }

    /** Shows the panel; does nothing if it's already showing. */
    fun open() {
        if (isOpen) return
        isOpen = true
        relayout()
        wasCursorVisible = app.inputManager.isCursorVisible
        app.inputManager.isCursorVisible = true
        viewPort.isEnabled = true
        onOpened()
    }

    /** Hides the panel. */
    fun close() {
        if (!isOpen) return
        onClosing()
        isOpen = false
        app.inputManager.isCursorVisible = wasCursorVisible
        viewPort.isEnabled = false
    }

    /** Captures mouse button presses on the panel */
    override fun onMouseButtonEvent(evt: MouseButtonEvent) {
        if (!isOpen) return
        val point = evt.x.toFloat() to evt.y.toFloat()
        if (evt.isPressed) {
            pressed[evt.buttonIndex] = point in panelBox
            if (pressed[evt.buttonIndex] != true) return
        } else if (pressed.remove(evt.buttonIndex) != true) {
            return
        }
        evt.setConsumed()
        if (!evt.isPressed && evt.buttonIndex == 0) onPanelClick(point)
    }

    override fun onKeyEvent(evt: KeyInputEvent) = Unit
    override fun onMouseMotionEvent(evt: MouseMotionEvent) = Unit
    override fun beginInput() = Unit
    override fun endInput() = Unit
    override fun onJoyAxisEvent(evt: JoyAxisEvent) = Unit
    override fun onJoyButtonEvent(evt: JoyButtonEvent) = Unit
    override fun onTouchEvent(evt: TouchEvent) = Unit

    /**
     * Places everything for a window of [size]: the panel at [position], the title and text at its top left, the
     * subclass's content under them, and the buttons at the bottom right.
     */
    private fun layOut(size: Pair<Int, Int>) {
        val (width, height) = size
        laidOutFor = size
        camera.resize(width, height, true)

        val textHeight = when {
            title != null && body != null -> TITLE_LINE + GAP + BODY_LINE
            title != null -> TITLE_LINE
            body != null -> BODY_LINE
            else -> 0f
        }
        val (contentWidth, contentHeight) = contentSize()
        val gapAboveContent = if (contentHeight > 0f && textHeight > 0f) GAP else 0f
        val buttonWidths = buttonLabels.map { it.lineWidth + 2 * BUTTON_PADDING }
        val buttonsWidth = if (buttons.isEmpty()) 0f else buttonWidths.sum() + BUTTON_GAP * (buttons.size - 1)
        val buttonsHeight = when {
            buttons.isEmpty() -> 0f
            textHeight + contentHeight > 0f -> GAP_ABOVE_BUTTONS + BUTTON_HEIGHT
            else -> BUTTON_HEIGHT
        }
        val accessoryWidth = titleAccessoryWidth()
        val panelHeight = PADDING + textHeight + gapAboveContent + contentHeight + buttonsHeight + PADDING
        // Wider than usual if a language's words need it.
        val panelWidth = maxOf(
            MIN_PANEL_WIDTH,
            buttonsWidth + 2 * PADDING,
            contentWidth + 2 * PADDING,
            maxOf(titleText.lineWidth + accessoryWidth, bodyText.lineWidth) + 2 * PADDING,
        )
        val (panelX, panelY) = position.placement(width.toFloat(), height.toFloat(), panelWidth, panelHeight)
        panelBox = DialogBox(panelX, panelY, panelWidth, panelHeight)
        place(panel, panelBox, z = 1f)

        val left = panelBox.x + PADDING
        val top = panelBox.y + panelBox.height - PADDING
        val innerWidth = panelBox.width - 2 * PADDING
        titleText.setLocalTranslation(left, top, 4f)
        bodyText.setLocalTranslation(left, if (title != null) top - TITLE_LINE - GAP else top, 4f)

        // Right-aligned, in order.
        val buttonsY = panelBox.y + PADDING
        var x = panelBox.x + panelBox.width - PADDING - buttonsWidth
        buttonBoxes = buttonWidths.map { buttonWidth ->
            DialogBox(x, buttonsY, buttonWidth, BUTTON_HEIGHT).also { x += buttonWidth + BUTTON_GAP }
        }
        buttonBoxes.forEachIndexed { i, box ->
            place(buttonFills[i], box, z = 3f)
            centre(buttonLabels[i], box)
        }

        layOutContent(
            PanelLayout(
                window = DialogBox(0f, 0f, width.toFloat(), height.toFloat()),
                panel = panelBox,
                titleLine = DialogBox(left, top - TITLE_LINE, innerWidth, TITLE_LINE),
                content = DialogBox(left, top - textHeight - gapAboveContent - contentHeight, innerWidth, contentHeight),
            ),
        )
    }

    /** Places [label] in the middle of [box]. */
    protected fun centre(label: BitmapText, box: DialogBox) = label.setLocalTranslation(
        box.x + (box.width - label.lineWidth) / 2,
        box.y + (box.height + label.lineHeight) / 2,
        4f,
    )

    /** Stretches the unit square [geometry] over [box], at depth [z]. */
    protected fun place(geometry: Geometry, box: DialogBox, z: Float) {
        geometry.setLocalScale(box.width, box.height, 1f)
        geometry.setLocalTranslation(box.x, box.y, z)
    }

    /** A unit square of [color], to [place] over a box. */
    protected fun rectangle(name: String, color: ColorRGBA) = Geometry(name, Quad(1f, 1f)).apply {
        material = Material(app.assetManager, UNSHADED).apply {
            setColor("Color", color)
            additionalRenderState.blendMode = RenderState.BlendMode.Alpha
        }
    }

    /** Words in [font] at [size], coloured [color]. */
    protected fun label(font: BitmapFont, string: String, size: Int, color: ColorRGBA) = BitmapText(font).apply {
        this.size = size.toFloat()
        this.color = color
        text = string
    }

    protected companion object {
        const val UNSHADED = "Common/MatDefs/Misc/Unshaded.j3md"
        const val TITLE_FONT = "Assets/Fonts/Inter_24.fnt"
        const val TEXT_FONT = "Assets/Fonts/Inter.fnt"
        const val TITLE_SIZE = 24
        const val TEXT_SIZE = 14

        const val MIN_PANEL_WIDTH = 50f
        const val PADDING = 24f
        const val TITLE_LINE = 32f
        const val BODY_LINE = 20f
        const val GAP = 12f
        const val GAP_ABOVE_BUTTONS = 20f
        const val BUTTON_HEIGHT = 40f
        const val BUTTON_PADDING = 20f
        const val BUTTON_GAP = 8f
        const val FOCUS_RING = 2f

        // The app's dark scheme: the preview behind is dark whatever the theme.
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
