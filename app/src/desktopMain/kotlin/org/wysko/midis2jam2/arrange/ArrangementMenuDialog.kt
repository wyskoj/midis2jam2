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
import com.jme3.input.KeyInput
import com.jme3.input.event.KeyInputEvent
import com.jme3.math.Transform
import com.jme3.math.Vector3f
import com.jme3.scene.Geometry
import com.jme3.scene.Mesh
import com.jme3.scene.Spatial
import com.jme3.scene.VertexBuffer
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.manager.PlaybackManager
import org.wysko.midis2jam2.overlay.DialogBox
import org.wysko.midis2jam2.overlay.DialogPosition.BOTTOM_RIGHT
import org.wysko.midis2jam2.overlay.OverlayPanel
import org.wysko.midis2jam2.overlay.PanelLayout
import org.wysko.midis2jam2.record.isSinglePress
import org.wysko.midis2jam2.util.logger

/** The words [ArrangementMenuDialog] shows, in the user's language. */
data class ArrangementMenuText(val save: String, val cancel: String) {
    companion object {
        /** The words in English, for when the user's language can't be looked up. */
        val English = ArrangementMenuText(
            save = "Save Changes",
            cancel = "Discard Changes",
        )
    }
}

/**
 * The arrangement's menu: a button that plays or pauses the song (showing a play icon while it's paused and a pause
 * icon while it plays), then Save Changes and Discard Changes.
 */
class ArrangementMenuDialog(
    context: PerformanceManager,
    text: ArrangementMenuText,
    private val persistor: ArrangementPersistor,
) : OverlayPanel(
    context,
    title = null,
    body = null,
    buttons = listOf(
        // No words: its icon is drawn over it.
        Button("", Style.Text),
        Button(text.save, Style.Text),
        Button(text.cancel, Style.Destructive),
    ),
    position = BOTTOM_RIGHT
) {
    private lateinit var playIcon: Geometry
    private lateinit var pauseBars: List<Geometry>

    private val playback: PlaybackManager?
        get() = app.stateManager.getState(PlaybackManager::class.java)

    override fun initialize(app: Application) {
        super.initialize(app)
        playIcon = rectangle("PlayIcon", PRIMARY).apply { mesh = triangle() }
        pauseBars = List(2) { rectangle("PauseIcon$it", PRIMARY) }
        (listOf(playIcon) + pauseBars).forEach(::attachChild)
        open()
    }

    override fun layOutContent(layout: PanelLayout) {
        val box = buttonBoxes[PLAY_PAUSE]
        val centreX = box.x + box.width / 2
        val bottom = box.y + (box.height - ICON_SIZE) / 2
        // A touch right of centre, so the triangle looks centred rather than its bounds.
        place(playIcon, DialogBox(centreX - ICON_SIZE / 2 + 1f, bottom, ICON_SIZE * 0.85f, ICON_SIZE), z = 4f)
        val barWidth = (ICON_SIZE * 0.85f - PAUSE_GAP) / 2
        pauseBars.forEachIndexed { i, bar ->
            val x = centreX - ICON_SIZE * 0.85f / 2 + i * (barWidth + PAUSE_GAP)
            place(bar, DialogBox(x, bottom, barWidth, ICON_SIZE), z = 4f)
        }
    }

    var hasStaged = false

    override fun update(tpf: Float) {
        super.update(tpf)
        if (!hasStaged && playback?.isPlaying == true) {
            playback!!.pause()
            hasStaged = true
        }
    }

    override fun updateContent(tpf: Float) {
        val isPlaying = playback?.isPlaying == true
        playIcon.cullHint = if (isPlaying) Spatial.CullHint.Always else Spatial.CullHint.Inherit
        pauseBars.forEach { it.cullHint = if (isPlaying) Spatial.CullHint.Inherit else Spatial.CullHint.Always }
    }

    override fun onButton(index: Int) {
        when (index) {
            PLAY_PAUSE -> playback?.togglePlayPause()
            SAVE -> endArrangement(save = true)
            CANCEL -> endArrangement(save = false)
        }
    }

    override fun onKeyEvent(evt: KeyInputEvent) {
        when (true) {
            // Not if something else took it first, such as a field in the position panel cancelling its edit.
            (!evt.isConsumed && evt.isSinglePress(KeyInput.KEY_ESCAPE)) -> {
                evt.setConsumed()
                endArrangement(save = false)
            }
            else -> super.onKeyEvent(evt)
        }
    }

    fun endArrangement(save: Boolean) {
        if (save) saveArrangement()
        app.stop()
    }

    /** Instruments at their default position are removed from the saved arrangement. */
    private fun saveArrangement() {
        val changes = context.instruments.associate { instrument ->
            instrument.arrangementKey to instrument.takeUnless { it.arrangement.localTransform.isNearlyIdentity() }
                ?.let { SavedPlacement.of(it.arrangedTransform()) }
        }
        runCatching { persistor.update(changes) }
            .onFailure { logger().error("The arrangement could not be saved: ${it.message}") }
    }

    private fun Transform.isNearlyIdentity(): Boolean =
        translation.lengthSquared() < EPSILON &&
            1f - kotlin.math.abs(rotation.w) < EPSILON &&
            scale.distanceSquared(Vector3f.UNIT_XYZ) < EPSILON

    /** A unit triangle pointing right, to [place] over a box like [rectangle]'s square. */
    private fun triangle() = Mesh().apply {
        setBuffer(VertexBuffer.Type.Position, 3, floatArrayOf(0f, 0f, 0f, 1f, 0.5f, 0f, 0f, 1f, 0f))
        setBuffer(VertexBuffer.Type.Index, 3, shortArrayOf(0, 1, 2))
        updateBound()
    }

    private companion object {
        const val PLAY_PAUSE = 0
        const val SAVE = 1
        const val CANCEL = 2

        const val EPSILON = 1e-8f

        const val ICON_SIZE = 16f
        const val PAUSE_GAP = 4f
    }
}
