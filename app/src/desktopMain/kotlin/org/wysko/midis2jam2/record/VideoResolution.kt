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

/**
 * The common sizes a recording can be made at: shortcuts, as any size within [RecordOptions]' limits can be recorded.
 *
 * Every one can be recorded on any screen: the video is drawn off-screen at its own size, and only the preview window
 * is fitted to the screen.
 *
 * @property label The name the command line knows it by (the part before any space).
 * @property shortLabel The name the record tab shows on its shortcut.
 */
enum class VideoResolution(val width: Int, val height: Int, val label: String, val shortLabel: String) {
    HD(1280, 720, "720p", "720p"),
    FullHd(1920, 1080, "1080p", "1080p"),
    Qhd(2560, 1440, "1440p", "1440p"),
    Uhd(3840, 2160, "2160p (4K)", "4K");

    companion object {
        /** The preset with these dimensions, if there is one. */
        fun of(width: Int, height: Int): VideoResolution? = entries.find { it.width == width && it.height == height }
    }
}
