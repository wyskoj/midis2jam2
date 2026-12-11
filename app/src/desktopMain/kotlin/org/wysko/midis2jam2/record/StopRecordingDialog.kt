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

import com.jme3.input.KeyInput
import com.jme3.input.event.KeyInputEvent
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.overlay.DialogBox
import org.wysko.midis2jam2.overlay.ModalDialog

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
    text: StopRecordingText,
) : ModalDialog(
    context,
    title = text.title,
    body = text.body,
    buttons = listOf(Button(text.keep, Style.Text), Button(text.stop, Style.Destructive)),
) {
    /** The dialog's two choices, in the order Tab visits them. */
    enum class Choice { Keep, Stop }

    /** The choice Enter would make. */
    val focused: Choice
        get() = Choice.entries[focusedIndex]

    /** Where the buttons are in the window, for clicks. */
    internal val keepButton: DialogBox
        get() = buttonBoxes[Choice.Keep.ordinal]
    internal val stopButton: DialogBox
        get() = buttonBoxes[Choice.Stop.ordinal]

    /** Hides the dialog and lets the recording carry on. */
    fun keepRecording() = close()

    /** Ends the run, which cancels the recording and deletes the partial video. */
    fun stopRecording() {
        close()
        app.stop()
    }

    override fun onButton(index: Int) = when (Choice.entries[index]) {
        Choice.Keep -> keepRecording()
        Choice.Stop -> stopRecording()
    }

    override fun onEscape() = keepRecording()

    override fun onKeyEvent(evt: KeyInputEvent) {
        if (!isOpen && evt.isSinglePress(KeyInput.KEY_ESCAPE)) {
            evt.setConsumed()
            open()
            return
        }
        super.onKeyEvent(evt)
    }
}

fun KeyInputEvent.isSinglePress(key: Int): Boolean {
    return keyCode == key && isPressed && !isRepeating
}