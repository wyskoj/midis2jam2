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

package org.wysko.midis2jam2.manager

import com.jme3.app.Application
import com.jme3.font.BitmapText
import com.jme3.math.ColorRGBA
import com.jme3.scene.Spatial
import org.wysko.midis2jam2.midi.XG_DISPLAY_COLUMNS
import org.wysko.midis2jam2.midi.XgDisplayScreen
import org.wysko.midis2jam2.midi.XgDisplayTimeline
import org.wysko.midis2jam2.util.loc
import org.wysko.midis2jam2.util.v3
import org.wysko.midis2jam2.world.font.evenlySpaced
import org.wysko.midis2jam2.world.lyric.CURRENT_LINE_TOP
import org.wysko.midis2jam2.world.lyric.LYRICS_FONT_BASE_SIZE

/**
 * Shows the text a file sends to a Yamaha XG synthesizer's display (its Display Letter messages), two rows of
 * characters in evenly spaced cells, at the top of the screen or beneath the lyrics if there are any.
 *
 * Only attached when the file has such messages and lyrics are turned on.
 */
internal class XgDisplayManager(
    context: PerformanceManager,
    private val timeline: XgDisplayTimeline,
) : BaseManager(context) {

    /** The text on screen, once this manager has initialised. */
    internal lateinit var text: BitmapText
        private set

    /** The width of a character's cell, as a fraction of the text's size. */
    private var cellWidth = 0f

    /** What is showing, or `null` when nothing is. */
    internal var screen: XgDisplayScreen? = null
        private set

    private val preferredSize =
        (LYRICS_FONT_BASE_SIZE * context.config.settings.onScreenElementsSettings.lyricsSettings.lyricsSize).toFloat()

    override fun initialize(app: Application) {
        super.initialize(app)
        val font = app.assetManager.loadFont("Assets/Fonts/Inter.fnt").evenlySpaced()
        cellWidth = font.charSet.getCharacter(' '.code).xAdvance.toFloat() / font.charSet.renderedSize
        text = BitmapText(font).apply {
            color = ColorRGBA.White
            cullHint = Spatial.CullHint.Always
        }
        this.app.guiNode.attachChild(text)
    }

    override fun update(tpf: Float) {
        super.update(tpf)
        screen = timeline.screenAt(context.time)
        text.cullHint = if (screen == null) Spatial.CullHint.Always else Spatial.CullHint.Inherit
        screen?.let { show(it) }
    }

    /** Puts [screen] on the text. Each change makes jME lay the text out again, so only what differs is set. */
    private fun show(screen: XgDisplayScreen) {
        // jME ignores the offset of the first character on a line, which would move the row with the letter it starts
        // with, so each row starts with a blank cell.
        text.text = " ${screen.upperRow}\n ${screen.lowerRow}"

        val camera = app.viewPort.camera
        val size = preferredSize.coerceAtMost(camera.width / (XG_DISPLAY_COLUMNS * cellWidth))
        if (text.size != size) text.size = size

        val alpha = context.fade.fadeValue
        if (text.color.a != alpha) text.color = ColorRGBA(1f, 1f, 1f, alpha)

        val cell = cellWidth * size
        text.loc = v3(
            (camera.width - XG_DISPLAY_COLUMNS * cell) / 2 - cell,
            context.lyrics?.controller?.bottom ?: (camera.height * CURRENT_LINE_TOP),
            0f,
        )
    }

    override fun cleanup(app: Application?) {
        text.removeFromParent()
        super.cleanup(app)
    }
}
