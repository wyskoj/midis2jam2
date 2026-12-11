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
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.overlay.DialogPosition.BOTTOM_RIGHT
import org.wysko.midis2jam2.overlay.OverlayPanel
import org.wysko.midis2jam2.record.isSinglePress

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

class ArrangementMenuDialog(
    context: PerformanceManager,
    text: ArrangementMenuText,
) : OverlayPanel(
    context,
    title = null,
    body = null,
    buttons = listOf(Button(text.save, Style.Text), Button(text.cancel, Style.Destructive)),
    position = BOTTOM_RIGHT
) {
    override fun initialize(app: Application) {
        super.initialize(app)
        open()
    }

    override fun onButton(index: Int) = endArrangement(save = index == SAVE)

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
        // TODO: save the arrangement when [save].
        app.stop()
    }

    private companion object {
        const val SAVE = 0
    }
}
