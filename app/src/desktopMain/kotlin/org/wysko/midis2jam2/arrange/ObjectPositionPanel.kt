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

package org.wysko.midis2jam2.arrange

import com.jme3.app.Application
import com.jme3.collision.CollisionResults
import com.jme3.font.BitmapText
import com.jme3.input.KeyInput
import com.jme3.input.event.KeyInputEvent
import com.jme3.input.event.MouseButtonEvent
import com.jme3.math.Ray
import com.jme3.math.Vector2f
import com.jme3.scene.Geometry
import com.jme3.scene.Spatial
import org.jetbrains.compose.resources.StringResource
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.StandManager
import org.wysko.midis2jam2.overlay.DialogBox
import org.wysko.midis2jam2.overlay.DialogPosition.BOTTOM
import org.wysko.midis2jam2.overlay.OverlayPanel
import org.wysko.midis2jam2.overlay.PanelLayout
import java.util.Locale

data class ArrangementObjectPositionText(
    val awaiting: String,
    val x: String,
    val y: String,
    val z: String,
    val scale: String,
    val pitch: String,
    val yaw: String,
    val roll: String,
    val reset: String,
    val hidden: String,
) {
    /** The fields' labels, in the order they're shown. */
    val fieldLabels: List<String> get() = listOf(x, y, z, scale, pitch, yaw, roll)

    companion object {
        val English = ArrangementObjectPositionText(
            awaiting = "Waiting for selection...",
            x = "X",
            y = "Y",
            z = "Z",
            scale = "Scale",
            pitch = "Pitch",
            yaw = "Yaw",
            roll = "Roll",
            reset = "Reset",
            hidden = "Hidden",
        )
    }
}

/**
 * Shows the instrument the user clicked on, with a row of number fields for where it's put (offset, scale and turn)
 * and whether it's hidden, and a Reset button in the top-right corner that puts it back where it normally stands.
 *
 * Clicking a field edits it: Enter, Tab or a click elsewhere applies it, and Escape throws the edit away. While a field
 * is being edited it takes every key, so typing doesn't also move the camera.
 *
 * @param names What each instrument is called, in the user's language, by the name the catalogue gave it.
 */
class ObjectPositionPanel(
    context: PerformanceManager,
    text: ArrangementObjectPositionText,
    private val names: Map<StringResource, String>,
) : OverlayPanel(
    context,
    title = text.awaiting,
    body = null,
    position = BOTTOM,
    extraCharacters = names.values.joinToString("") + text.fieldLabels.joinToString("") + text.reset + text.hidden +
            FIELD_CHARS + CARET + HASH + SPACE,
) {
    private val fieldNames = text.fieldLabels
    private val resetName = text.reset
    private val hiddenName = text.hidden

    private var selected: Instrument? = null

    private val arrangements = mutableMapOf<Instrument, InstrumentArrangement>()

    private val fieldValues = MutableList(fieldNames.size) { i -> if (i == SCALE) 1f else 0f }
    private var fieldsEnabled = false

    private var editingIndex: Int? = null
    private var editBuffer = ""

    private var fieldBoxes: List<DialogBox> = emptyList()
    private var resetBox = DialogBox(0f, 0f, 0f, 0f)
    /** The hidden toggle's label and checkbox, either of which toggles it. */
    private var hiddenBox = DialogBox(0f, 0f, 0f, 0f)

    private lateinit var fieldRing: Geometry
    private lateinit var fieldLabels: List<BitmapText>
    private lateinit var fieldFills: List<Geometry>
    private lateinit var fieldTexts: List<BitmapText>
    private lateinit var resetFill: Geometry
    private lateinit var resetLabel: BitmapText
    private lateinit var hiddenLabel: BitmapText
    private lateinit var hiddenFill: Geometry
    private lateinit var hiddenCheck: Geometry

    /** Where the left button went down on the stage, while it's held: a release near it is a click, not a drag. */
    private var pressedAt: Vector2f? = null

    override fun initialize(app: Application) {
        super.initialize(app)
        fieldRing = rectangle("FieldFocus", PRIMARY)
        fieldLabels = fieldNames.map { label(textFont, it, TEXT_SIZE, ON_SURFACE_VARIANT) }
        fieldFills = fieldNames.map { rectangle(it, SURFACE_HIGHLIGHT) }
        fieldTexts = fieldValues.map { label(textFont, format(it), TEXT_SIZE, ON_SURFACE) }
        resetFill = rectangle(resetName, SURFACE_HIGHLIGHT)
        resetLabel = label(textFont, resetName, TEXT_SIZE, PRIMARY)
        hiddenLabel = label(textFont, hiddenName, TEXT_SIZE, ON_SURFACE_VARIANT)
        hiddenFill = rectangle(hiddenName, SURFACE_HIGHLIGHT)
        hiddenCheck = rectangle("HiddenCheck", PRIMARY)
        (listOf(fieldRing, resetFill, resetLabel, hiddenLabel, hiddenFill, hiddenCheck) + fieldLabels + fieldFills +
            fieldTexts).forEach(::attachChild)
        showResetButton(false)
        disableFields()
        open()
    }

    // region Layout

    override fun titleAccessoryWidth(): Float = GAP + resetButtonWidth()

    override fun contentSize(): Pair<Float, Float> {
        val width = fieldLabels.sumOf { (it.lineWidth + FIELD_LABEL_GAP + FIELD_WIDTH).toDouble() }.toFloat() +
            FIELD_GAP * fieldLabels.size + hiddenLabel.lineWidth + FIELD_LABEL_GAP + CHECKBOX_SIZE
        return width to FIELD_HEIGHT
    }

    override fun layOutContent(layout: PanelLayout) {
        // Reset at the end of the title's line, centred on it.
        val line = layout.titleLine
        val resetWidth = resetButtonWidth()
        resetBox = DialogBox(
            line.x + line.width - resetWidth,
            line.y + (line.height - RESET_HEIGHT) / 2,
            resetWidth,
            RESET_HEIGHT,
        )
        place(resetFill, resetBox, z = 3f)
        centre(resetLabel, resetBox)

        // The fields left to right, each label before its box.
        val row = layout.content
        var x = row.x
        fieldBoxes = fieldLabels.map { label ->
            label.setLocalTranslation(x, row.y + (row.height + label.lineHeight) / 2, 4f)
            x += label.lineWidth + FIELD_LABEL_GAP
            DialogBox(x, row.y, FIELD_WIDTH, row.height).also { x += FIELD_WIDTH + FIELD_GAP }
        }
        fieldBoxes.forEachIndexed { i, box ->
            place(fieldFills[i], box, z = 3f)
            fieldTexts[i].setLocalTranslation(box.x + FIELD_PADDING, box.y + (box.height + fieldTexts[i].lineHeight) / 2, 4f)
        }

        // The hidden toggle after the fields.
        hiddenLabel.setLocalTranslation(x, row.y + (row.height + hiddenLabel.lineHeight) / 2, 4f)
        val checkbox = DialogBox(
            x + hiddenLabel.lineWidth + FIELD_LABEL_GAP,
            row.y + (row.height - CHECKBOX_SIZE) / 2,
            CHECKBOX_SIZE,
            CHECKBOX_SIZE,
        )
        hiddenBox = DialogBox(x, row.y, checkbox.x + checkbox.width - x, row.height)
        place(hiddenFill, checkbox, z = 3f)
        place(hiddenCheck, checkbox.grow(-CHECK_INSET), z = 4f)
    }

    override fun updateContent(tpf: Float) {
        val editing = editingIndex
        fieldRing.cullHint = if (editing == null) Spatial.CullHint.Always else Spatial.CullHint.Inherit
        if (editing != null && editing in fieldBoxes.indices) place(fieldRing, fieldBoxes[editing].grow(FOCUS_RING), z = 2f)
    }

    private fun resetButtonWidth() = resetLabel.lineWidth + 2 * RESET_PADDING

    private fun shouldShowResetButton(): Boolean {
        selected?.let { instrument ->
            arrangementOf(instrument)?.let { InstrumentArrangement(it.pivot) }
        }?.run {
            listOf(offset.x, offset.y, offset.z, scale, pitch, yaw, roll).forEachIndexed { index, f ->
                if (fieldValues[index] != f) return true
            }
        }
        return selected?.arrangementHidden == true
    }

    private fun updateResetButton() {
        showResetButton(shouldShowResetButton())
    }

    private fun showResetButton(shown: Boolean) {
        val hint = if (shown) Spatial.CullHint.Inherit else Spatial.CullHint.Always
        resetFill.cullHint = hint
        resetLabel.cullHint = hint
    }

    // endregion

    // region Input

    override fun onMouseButtonEvent(evt: MouseButtonEvent) {
        val point = evt.x.toFloat() to evt.y.toFloat()
        // Pressing anywhere but a field finishes the edit in progress.
        if (isOpen && evt.isPressed && editingIndex != null && fieldBoxes.none { point in it }) commitEditing()
        super.onMouseButtonEvent(evt)

        // A click on the stage, not the panel, selects the instrument under it.
        if (evt.isConsumed || evt.buttonIndex != 0) return
        val at = Vector2f(evt.x.toFloat(), evt.y.toFloat())
        if (evt.isPressed) {
            pressedAt = at
            return
        }
        val from = pressedAt ?: return
        pressedAt = null
        if (from.distance(at) <= CLICK_BOUNCE) selectInstrument(at)
    }

    override fun onPanelClick(point: Pair<Float, Float>) {
        if (selected != null && point in resetBox) {
            reset()
            return
        }
        if (fieldsEnabled && point in hiddenBox) {
            toggleHidden()
            return
        }
        val field = fieldBoxes.indexOfFirst { point in it }
        if (field >= 0 && fieldsEnabled) {
            startEditing(field)
            return
        }
        super.onPanelClick(point)
    }

    override fun onKeyEvent(evt: KeyInputEvent) {
        val index = editingIndex ?: return super.onKeyEvent(evt)
        // The field takes every key while it's being edited, so nothing else (the camera, say) reacts to typing.
        evt.setConsumed()
        if (!evt.isPressed) return
        when (evt.keyCode) {
            KeyInput.KEY_RETURN, KeyInput.KEY_NUMPADENTER -> commitEditing()
            KeyInput.KEY_ESCAPE -> cancelEditing()
            KeyInput.KEY_TAB -> startEditing((index + 1) % fieldNames.size)
            KeyInput.KEY_BACK -> editBuffer = editBuffer.dropLast(1)
            else -> if (evt.keyChar in FIELD_CHARS) editBuffer += evt.keyChar
        }
        if (editingIndex == index) showField(index)
    }

    override fun onClosing() = cancelEditing()

    // endregion

    // region Fields

    private fun setField(index: Int, value: Float) {
        fieldValues[index] = value
        if (editingIndex != index) showField(index)
    }

    private fun showField(index: Int) {
        if (!::fieldTexts.isInitialized) return
        fieldTexts[index].text = if (index == editingIndex) editBuffer + CARET else format(fieldValues[index])
        fieldTexts[index].cullHint = Spatial.CullHint.Never
    }

    private fun disableFields() {
        cancelEditing()
        fieldsEnabled = false
        fieldTexts.forEach { it.cullHint = Spatial.CullHint.Always }
        showHidden(false)
    }

    private fun showHidden(hidden: Boolean) {
        if (::hiddenCheck.isInitialized) {
            hiddenCheck.cullHint = if (hidden) Spatial.CullHint.Inherit else Spatial.CullHint.Always
        }
    }

    private fun startEditing(index: Int) {
        if (editingIndex == index) return
        commitEditing()
        editingIndex = index
        editBuffer = format(fieldValues[index])
        showField(index)
    }

    private fun commitEditing() {
        val index = editingIndex ?: return
        editingIndex = null
        showField(index)
        onFieldCommit(index, editBuffer)
    }

    private fun cancelEditing() {
        val index = editingIndex ?: return
        editingIndex = null
        showField(index)
    }

    // endregion

    // region Arrangement

    private fun selectInstrument(at: Vector2f) {
        val cam = app.camera
        val origin = cam.getWorldCoordinates(at, 0f)
        val direction = cam.getWorldCoordinates(at, 1f).subtractLocal(origin).normalizeLocal()

        val results = CollisionResults()
        context.root.collideWith(Ray(origin, direction), results)
        val hit = results.closestCollision?.geometry
        val instrument = hit?.let { h -> context.instruments.firstOrNull { h in it } }
        selected = instrument
        setTitle(instrument?.let {
            (it.name?.let(names::get) ?: it.javaClass.simpleName)+ (it.namedIndex?.let { index -> " #{${index+1}}" } ?: "")
        } ?: title.orEmpty())
        updateArrangement()
    }

    /** Applies what the user typed in field [index] to the selected instrument; anything but a number is ignored. */
    private fun onFieldCommit(index: Int, text: String) {
        val instrument = selected
        val value = text.toFloatOrNull()
        val current = instrument?.let(::arrangementOf)
        if (instrument != null && current != null && value != null) {
            val updated = when (index) {
                X, Y, Z -> current.copy(offset = current.offset.clone().apply { set(index, value) })
                SCALE -> if (value > 0f) current.copy(scale = value) else current
                PITCH -> current.copy(pitch = value)
                YAW -> current.copy(yaw = value)
                ROLL -> current.copy(roll = value)
                else -> current
            }
            arrangements[instrument] = updated
            instrument.arrangement.localTransform = updated.toTransform()
        }
        updateArrangement()
    }

    private fun toggleHidden() {
        val instrument = selected ?: return
        instrument.arrangementHidden = !instrument.arrangementHidden
        updateArrangement()
    }

    /** Puts the selected instrument back where it normally stands, shown. */
    private fun reset() {
        val instrument = selected ?: return
        val current = arrangementOf(instrument) ?: return
        instrument.arrangementHidden = false
        // The pivot is in the instrument's own unarranged space, so it still holds once the arrangement is undone; it's
        // kept rather than measured again, because the bounds won't catch up with the reset until the next frame.
        val reset = InstrumentArrangement(current.pivot)
        arrangements[instrument] = reset
        instrument.arrangement.localTransform = reset.toTransform()
        updateArrangement()
    }

    private fun updateArrangement() {
        val values = selected?.let(::arrangementOf)?.run {
            listOf(offset.x, offset.y, offset.z, scale, pitch, yaw, roll)
        }
        if (values == null) {
            disableFields()
            updateResetButton()
            return
        }
        fieldsEnabled = true
        values.forEachIndexed { i, value -> setField(i, value) }
        showHidden(selected?.arrangementHidden == true)
        updateResetButton()
    }

    /**
     * [instrument]'s arrangement: as the user left it, or else measured from it now. Null only if it has nothing
     * visible to measure.
     */
    private fun arrangementOf(instrument: Instrument): InstrumentArrangement? =
        arrangements[instrument] ?: InstrumentArrangement.measure(instrument.arrangement, standFor(instrument))
            ?.also { arrangements[instrument] = it }

    private fun standFor(instrument: Instrument) =
        app.stateManager.getState(StandManager::class.java)?.standFor(instrument)

    /** Two decimal places at most, always with a dot, whatever the system's locale. */
    private fun format(value: Float): String =
        "%.2f".format(Locale.ROOT, value).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }

    // endregion

    private companion object {
        const val CLICK_BOUNCE = 4f

        const val X = 0
        const val Y = 1
        const val Z = 2
        const val SCALE = 3
        const val PITCH = 4
        const val YAW = 5
        const val ROLL = 6

        const val FIELD_WIDTH = 72f
        const val FIELD_HEIGHT = 32f
        const val FIELD_GAP = 16f
        const val FIELD_LABEL_GAP = 8f
        const val FIELD_PADDING = 8f
        const val RESET_HEIGHT = 28f
        const val RESET_PADDING = 12f
        const val CHECKBOX_SIZE = 20f
        const val CHECK_INSET = 5f

        /** What can be typed into a field: enough for a signed decimal number. */
        const val FIELD_CHARS = "0123456789.-"
        const val CARET = "|"
        const val HASH = "#"
        const val SPACE = " "
    }
}
