/*
 * Copyright (C) 2025 Jacob Wysko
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

import org.wysko.midis2jam2.world.model
import org.wysko.midis2jam2.assets.ModelAsset
import com.charleskorn.kaml.Yaml
import com.jme3.app.Application
import com.jme3.math.Transform
import com.jme3.scene.Spatial
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import org.wysko.midis2jam2.datastructure.Vector3fAsStruct
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.util.*

class StandManager(context: PerformanceManager) : BaseManager(context) {
    @Serializable
    private data class StandConfiguration(
        /** The stand's converted model, as its path under `sharedAssets/models` (`Stands/PianoStand`). */
        val model: String,
        val position: Vector3fAsStruct,
        val rotation: Vector3fAsStruct,
        val scale: Float,
        val instrumentType: KClassAsString
    )

    private lateinit var configurations: List<StandConfiguration>
    private val stands: MutableMap<StandConfiguration, Spatial> = mutableMapOf()

    /** Each stand's transform as configured, before any arrangement is applied on top of it. */
    private val baseTransforms: MutableMap<StandConfiguration, Transform> = mutableMapOf()

    override fun initialize(app: Application) {
        super.initialize(app)

        configurations = Yaml.default.decodeFromString<List<StandConfiguration>>(resourceToString("/stands.yaml"))
        for (configuration in configurations) {
            stands[configuration] = context.model(ModelAsset("Assets/Models/${configuration.model}.j3o")).apply {
                loc = configuration.position
                rot = configuration.rotation
                scale(configuration.scale)
                baseTransforms[configuration] = localTransform.clone()
            }
        }
    }

    override fun update(tpf: Float) {
        configurations.forEach { config ->
            val stand = stands[config] ?: return@forEach
            val owner = ownerOf(config)
            stand.cullHint = (owner != null).ch
            // Follow the owner's arrangement, so moving or scaling the instrument carries its stand with it.
            val base = baseTransforms[config] ?: return@forEach
            stand.localTransform = base.clone().combineWithParent(owner?.arrangement?.localTransform ?: Transform.IDENTITY)
        }
    }

    /** The stand under [instrument], if it has one and is the instrument the stand is currently following. */
    fun standFor(instrument: Instrument): Spatial? =
        configurations.firstOrNull { ownerOf(it) === instrument }?.let(stands::get)

    /** The instrument a stand belongs to: the first visible instrument of its type. */
    private fun ownerOf(configuration: StandConfiguration): Instrument? =
        context.instruments.firstOrNull { it::class == configuration.instrumentType && it.isVisible }

    override fun onEnable() {
        stands.forEach { (_, spatial) -> app.rootNode.attachChild(spatial) }
    }

    override fun onDisable() {
        stands.forEach { (_, spatial) -> app.rootNode.detachChild(spatial) }
    }
}