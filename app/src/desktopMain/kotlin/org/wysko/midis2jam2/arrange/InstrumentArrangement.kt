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

import com.jme3.bounding.BoundingBox
import com.jme3.bounding.BoundingSphere
import com.jme3.bounding.BoundingVolume
import com.jme3.math.FastMath.DEG_TO_RAD
import com.jme3.math.FastMath.RAD_TO_DEG
import com.jme3.math.Quaternion
import com.jme3.math.Transform
import com.jme3.math.Vector3f
import com.jme3.scene.Node
import com.jme3.scene.Spatial

/**
 * @property pivot The point the instrument scales and turns about, in its own unarranged space
 * @property offset How far the instrument is moved from where it normally stands.
 * @property scale How much bigger than normal the instrument is.
 * @property pitch Turn about the x-axis, in degrees.
 * @property yaw Turn about the y-axis, in degrees.
 * @property roll Turn about the z-axis, in degrees.
 */
data class InstrumentArrangement(
    val pivot: Vector3f,
    val offset: Vector3f = Vector3f(),
    val scale: Float = 1f,
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val roll: Float = 0f,
) {
    /** The arrangement node's transform: scaled by [scale] and turned about [pivot], then moved by [offset] */
    fun toTransform(): Transform {
        val rotation = Quaternion().fromAngles(pitch * DEG_TO_RAD, yaw * DEG_TO_RAD, roll * DEG_TO_RAD)
        val translation = offset.add(pivot).subtractLocal(rotation.mult(pivot).multLocal(scale))
        return Transform(translation, rotation, Vector3f(scale, scale, scale))
    }

    companion object {
        /** The arrangement [node] has now, with its pivot measured from what's visible of it and of [stand] */
        fun measure(node: Spatial, stand: Spatial?): InstrumentArrangement? {
            val bound = listOfNotNull(node.visibleWorldBound(), stand?.visibleWorldBound()).merged() ?: return null
            val bottomCentre = bound.center.clone().apply {
                y -= when (bound) {
                    is BoundingBox -> bound.yExtent
                    is BoundingSphere -> bound.radius
                    else -> 0f
                }
            }
            val pivot = node.worldToLocal(bottomCentre, null)
            val transform = node.localTransform
            val scale = transform.scale.x
            val (pitch, yaw, roll) = transform.rotation.toAngles(null).map { it * RAD_TO_DEG }
            val offset = transform.translation.add(transform.rotation.mult(pivot).multLocal(scale)).subtractLocal(pivot)
            return InstrumentArrangement(pivot, offset, scale, pitch, yaw, roll)
        }
    }
}

private fun Spatial.visibleWorldBound(): BoundingVolume? = when {
    localCullHint == Spatial.CullHint.Always -> null
    this is Node -> children.mapNotNull { it.visibleWorldBound() }.merged()
    else -> worldBound
}

private fun List<BoundingVolume>.merged(): BoundingVolume? =
    fold(null as BoundingVolume?) { merged, bound -> merged?.mergeLocal(bound) ?: bound.clone() }
