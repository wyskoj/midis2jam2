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

import com.jme3.material.Material
import com.jme3.material.RenderState.BlendMode
import com.jme3.math.ColorRGBA
import com.jme3.renderer.queue.RenderQueue.Bucket
import com.jme3.scene.Geometry
import com.jme3.scene.Spatial
import java.util.IdentityHashMap

/**
 * Shows hidden instruments see-through while arranging, so they stay on stage to be selected again.
 *
 * Each material is swapped for a see-through copy rather than changed, as materials can be shared with instruments
 * that aren't hidden.
 */
class ArrangementGhosts {
    private val ghostOf = IdentityHashMap<Material, Material>()
    private val originalOf = IdentityHashMap<Material, Material>()
    private val bucketOf = IdentityHashMap<Geometry, Bucket>()

    /**
     * Makes everything under [node] see-through if [ghosted], or puts it back if not. Run every frame, as instruments
     * swap materials as they play.
     */
    fun update(node: Spatial, ghosted: Boolean) = node.depthFirstTraversal { spatial ->
        val geometry = spatial as? Geometry ?: return@depthFirstTraversal
        val material = geometry.material ?: return@depthFirstTraversal
        if (ghosted) {
            if (material in originalOf) return@depthFirstTraversal
            val ghost = ghostOf(material) ?: return@depthFirstTraversal
            bucketOf.putIfAbsent(geometry, geometry.localQueueBucket)
            geometry.material = ghost
            geometry.queueBucket = Bucket.Transparent
        } else {
            val original = originalOf[material] ?: return@depthFirstTraversal
            geometry.material = original
            geometry.queueBucket = bucketOf.remove(geometry) ?: Bucket.Inherit
        }
    }

    /** A see-through copy of [original], or `null` if its kind of material can't fade. */
    private fun ghostOf(original: Material): Material? = ghostOf[original] ?: run {
        val ghost = original.clone()
        val params = original.materialDef
        when {
            params.getMaterialParam(DIFFUSE) != null && params.getMaterialParam(USE_MATERIAL_COLORS) != null -> {
                if (original.getParamValue<Boolean>(USE_MATERIAL_COLORS) == true) {
                    ghost.setColor(DIFFUSE, faded(original.getParamValue(DIFFUSE)))
                } else {
                    // Lit as without material colours: white ambient and diffuse, no specular.
                    ghost.setBoolean(USE_MATERIAL_COLORS, true)
                    ghost.setColor(AMBIENT, ColorRGBA.White)
                    ghost.setColor(DIFFUSE, faded(null))
                }
            }
            params.getMaterialParam(COLOR) != null -> ghost.setColor(COLOR, faded(original.getParamValue(COLOR)))
            else -> return null
        }
        ghost.additionalRenderState.blendMode = BlendMode.Alpha
        ghostOf[original] = ghost
        originalOf[ghost] = original
        ghost
    }

    private fun faded(color: ColorRGBA?) = (color ?: ColorRGBA.White).clone().apply { a *= ALPHA }

    private companion object {
        const val ALPHA = 0.3f

        const val USE_MATERIAL_COLORS = "UseMaterialColors"
        const val DIFFUSE = "Diffuse"
        const val AMBIENT = "Ambient"
        const val COLOR = "Color"
    }
}
