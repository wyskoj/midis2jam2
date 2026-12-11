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
import com.jme3.input.KeyInput
import com.jme3.input.event.KeyInputEvent
import com.jme3.input.event.MouseButtonEvent
import com.jme3.input.event.MouseMotionEvent
import com.jme3.math.ColorRGBA
import com.jme3.scene.Geometry
import com.jme3.scene.Spatial
import org.wysko.midis2jam2.manager.PerformanceManager

/**
 * An [OverlayPanel] that asks something: while it's open it takes all input, so nothing behind it moves, and the rest
 * of the window is darkened if [dimsBehind].
 *
 * One button is always focused, [defaultFocus] each time the dialog opens: Tab and the arrow keys move the focus, and
 * Enter or Space press the focused button. Escape calls [onEscape].
 *
 * @param buttons The buttons, left to right, which is also the order Tab visits them.
 * @param defaultFocus The index of the button focused each time the dialog opens.
 * @param dimsBehind Whether the rest of the window is darkened while the dialog is open.
 */
abstract class ModalDialog(
    context: PerformanceManager,
    title: String?,
    body: String?,
    buttons: List<Button>,
    protected val defaultFocus: Int = 0,
    position: DialogPosition = DialogPosition.CENTER,
    extraCharacters: String = "",
    private val dimsBehind: Boolean = true,
) : OverlayPanel(context, title, body, buttons, position, extraCharacters) {
    init {
        require(buttons.isEmpty() || defaultFocus in buttons.indices) {
            "The default focus $defaultFocus isn't one of the buttons."
        }
    }

    /** The index of the button Enter would press; meaningless if there are no buttons. */
    var focusedIndex: Int = defaultFocus
        private set

    private lateinit var scrim: Geometry
    private lateinit var focusRing: Geometry

    /** Escape was pressed while the dialog was open. */
    protected open fun onEscape() = Unit

    override fun initialize(app: Application) {
        super.initialize(app)
        scrim = rectangle("Scrim", SCRIM)
        focusRing = rectangle("Focus", ON_SURFACE)
        if (dimsBehind) attachChild(scrim)
        if (buttons.isNotEmpty()) attachChild(focusRing)
    }

    override fun onOpened() {
        focusedIndex = defaultFocus
    }

    override fun layOutContent(layout: PanelLayout) {
        place(scrim, layout.window, z = 0f)
    }

    override fun updateContent(tpf: Float) {
        if (buttons.isEmpty()) return
        // A plain button is filled in only while it's focused.
        buttons.forEachIndexed { i, button ->
            if (button.style == Style.Text) {
                buttonFills[i].cullHint = if (i == focusedIndex) Spatial.CullHint.Inherit else Spatial.CullHint.Always
            }
        }
        place(focusRing, buttonBoxes[focusedIndex].grow(FOCUS_RING), z = 2f)
    }

    override fun onKeyEvent(evt: KeyInputEvent) {
        if (!isOpen) return
        evt.setConsumed()
        if (!evt.isPressed) return
        if (evt.keyCode == KeyInput.KEY_ESCAPE) {
            onEscape()
            return
        }
        if (buttons.isEmpty()) return
        when (evt.keyCode) {
            KeyInput.KEY_RETURN, KeyInput.KEY_NUMPADENTER, KeyInput.KEY_SPACE -> onButton(focusedIndex)
            KeyInput.KEY_TAB, KeyInput.KEY_RIGHT -> focusedIndex = (focusedIndex + 1) % buttons.size
            KeyInput.KEY_LEFT -> focusedIndex = (focusedIndex - 1 + buttons.size) % buttons.size
        }
    }

    override fun onMouseButtonEvent(evt: MouseButtonEvent) {
        super.onMouseButtonEvent(evt)
        if (isOpen) evt.setConsumed()
    }

    override fun onMouseMotionEvent(evt: MouseMotionEvent) {
        if (isOpen) evt.setConsumed()
    }

    private companion object {
        val SCRIM = ColorRGBA(0f, 0f, 0f, 0.5f)
    }
}
