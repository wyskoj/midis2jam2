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

package org.wysko.midis2jam2.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import midis2jam2.app.generated.resources.Res
import midis2jam2.app.generated.resources.do_not_disturb_on
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.painterResource
import org.wysko.midis2jam2.instrument.algorithmic.assignment.Look
import org.wysko.midis2jam2.util.resourceToBytes

/** The width of a thumbnail, as a multiple of its height. The build renders them in this shape. */
internal const val THUMBNAIL_ASPECT_RATIO: Float = 3f / 2f

// The squares of the default background, which are the same in light and dark themes.
private const val CHECKERBOARD_COLUMNS = 6
private const val CHECKERBOARD_ROWS = 4
private val CheckerboardDark = Color(0xFF131313)
private val CheckerboardLight = Color(0xFF171717)
private val OnCheckerboard = Color(0xFFC5C8BA)

/** The thumbnails read so far, by look id. They stay, so scrolling back to one doesn't make it flicker. */
private val thumbnails = mutableStateMapOf<String, ImageBitmap>()

/**
 * The picture of [look] that the build rendered from its model, on the app's default background.
 *
 * It has no content description, since the look's name is always beside it.
 */
@Composable
internal fun LookThumbnail(look: Look, modifier: Modifier = Modifier) {
    LaunchedEffect(look) {
        if (look != nothing && look.id !in thumbnails) {
            withContext(Dispatchers.Default) {
                resourceToBytes("/thumbnails/${look.id}.png")?.decodeToImageBitmap()
            }?.let { thumbnails[look.id] = it }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .aspectRatio(THUMBNAIL_ASPECT_RATIO)
            .clip(RoundedCornerShape(8.dp))
            .drawBehind {
                drawRect(CheckerboardDark)
                val square = Size(size.width / CHECKERBOARD_COLUMNS, size.height / CHECKERBOARD_ROWS)
                for (row in 0 until CHECKERBOARD_ROWS) for (column in row % 2 until CHECKERBOARD_COLUMNS step 2) {
                    drawRect(CheckerboardLight, Offset(column * square.width, row * square.height), square)
                }
            },
    ) {
        if (look == nothing) {
            Icon(painterResource(Res.drawable.do_not_disturb_on), contentDescription = null, tint = OnCheckerboard)
        } else {
            thumbnails[look.id]?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    // Shown smaller than it is, which makes the default quality jagged.
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
}
