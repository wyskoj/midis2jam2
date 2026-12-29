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

package org.wysko.midis2jam2.tools.thumbnails

import java.awt.image.BufferedImage
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The lighter color of the default background's checkerboard, which thumbnails are shown on. */
private const val BACKGROUND = 0x171717

/** An outline at or under this contrast ratio against the background gets the whole edge... */
private const val FULL_EDGE = 1.25

/** ...and one at or over this gets none. Between them it fades, so there's no visible place where the edge stops. */
private const val NO_EDGE = 2.0

private const val EDGE_COLOR = 0xE1E4D5
private const val EDGE_OPACITY = 0.45

/** How far in from the outline to look at the picture's own colors, in pixels. */
private const val RIM = 2

/**
 * Draws a soft light edge behind [picture], only along the parts of its outline too dark to stand out from the
 * background.
 */
internal fun withContrastEdge(picture: BufferedImage): BufferedImage {
    val w = picture.width
    val h = picture.height
    val solid = BooleanArray(w * h) { picture.getRGB(it % w, it / w) ushr 24 > 128 }
    fun near(x: Int, y: Int, reach: Int, test: (Int) -> Boolean): Boolean =
        (max(0, y - reach)..min(h - 1, y + reach)).any { ny ->
            (max(0, x - reach)..min(w - 1, x + reach)).any { nx -> test(ny * w + nx) }
        }

    val rim = DoubleArray(w * h) // 1 on the outline
    val faint = DoubleArray(w * h) // how much of the edge each part of the outline needs
    val halo = DoubleArray(w * h) // 1 on the picture and a pixel around it
    for (i in 0 until w * h) {
        val x = i % w
        val y = i / w
        if (near(x, y, 1) { solid[it] }) halo[i] = 1.0
        if (!solid[i] || !near(x, y, RIM) { !solid[it] }) continue
        rim[i] = 1.0
        faint[i] = ((NO_EDGE - contrast(picture.getRGB(x, y), BACKGROUND)) / (NO_EDGE - FULL_EDGE)).coerceIn(0.0, 1.0)
    }
    val rimNear = blur(rim, w, h, 3.0)
    val faintNear = blur(faint, w, h, 3.0)
    val softHalo = blur(halo, w, h, 1.5)

    val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    for (i in 0 until w * h) {
        val need = if (rimNear[i] > 1e-4) faintNear[i] / rimNear[i] else 0.0
        val alpha = (min(1.0, softHalo[i] * 1.3) * need * EDGE_OPACITY * 255).toInt()
        out.setRGB(i % w, i / w, (alpha shl 24) or EDGE_COLOR)
    }
    out.createGraphics().apply { drawImage(picture, 0, 0, null); dispose() }
    return out
}

/** The WCAG contrast ratio of two colors, from 1 (the same) to 21. */
internal fun contrast(a: Int, b: Int): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

private fun luminance(rgb: Int): Double {
    fun channel(shift: Int): Double {
        val c = (rgb shr shift and 255) / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}

/** [values], a [w] by [h] picture, blurred with a Gaussian of [sigma] pixels. */
private fun blur(values: DoubleArray, w: Int, h: Int, sigma: Double): DoubleArray {
    val reach = (sigma * 3).toInt()
    val weights = DoubleArray(2 * reach + 1) { exp(-(it - reach).toDouble().pow(2) / (2 * sigma * sigma)) }
    val total = weights.sum()
    val across = DoubleArray(w * h) { i ->
        (-reach..reach).sumOf { d -> if (i % w + d in 0 until w) weights[d + reach] * values[i + d] else 0.0 } / total
    }
    return DoubleArray(w * h) { i ->
        (-reach..reach).sumOf { d -> if (i / w + d in 0 until h) weights[d + reach] * across[i + d * w] else 0.0 } / total
    }
}
