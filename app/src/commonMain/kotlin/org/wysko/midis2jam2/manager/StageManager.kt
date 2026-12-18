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
import org.wysko.midis2jam2.assets.Models
import com.jme3.app.Application
import com.jme3.app.SimpleApplication
import com.jme3.renderer.queue.RenderQueue
import com.jme3.scene.Node
import com.jme3.scene.Spatial
import currentPlatform
import org.wysko.midis2jam2.manager.CollectorsManager.Companion.registerCollector
import org.wysko.midis2jam2.midi.sysex.StageMessage
import org.wysko.midis2jam2.midi.sysex.SysExCollector
import org.wysko.midis2jam2.midi.sysex.SysExEvent
import org.wysko.midis2jam2.midi.sysex.Visibility
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.world.background.BackgroundController

class StageManager(
    context: PerformanceManager,
    val config: PerformanceConfig,
    /** The SysEx stage events embedded in the midi performance */
    val stageEventsCollector: SysExCollector<StageMessage>,
    /**
     * Told of each failure that doesn't stop the performance (a background that can't be used, which is replaced by
     * the default one): a message for the user, and its cause.
     */
    private val onError: (message: String, cause: Throwable) -> Unit,
) : BaseManager(context) {
    val stageNode: Node = Node()
    lateinit var backgroundController: BackgroundController

    override fun initialize(app: Application) {
        super.initialize(app)
        context.registerCollector(stageEventsCollector)
        stageNode.attachChild(context.model(Models.Stage.Stage).apply {
            shadowMode = RenderQueue.ShadowMode.Receive
        })
        backgroundController = BackgroundController(
            context,
            settings = config.settings.backgroundSettings,
            platform = currentPlatform,
            onError = onError
        )
    }

    override fun onEnable() {
        (application as SimpleApplication).rootNode.attachChild(stageNode)
    }

    override fun onDisable() {
        (application as SimpleApplication).rootNode.detachChild(stageNode)
    }

    override fun update(tpf: Float) {
        super.update(tpf)
        stageEventsCollector.advanceAndCollect(context.time)?.forEach(::handleEvent)
    }

    fun handleEvent(event: SysExEvent<StageMessage>) {
        when (event.message) {
            is StageMessage.Display -> {
                stageNode.cullHint = when (event.message.visibility) {
                    Visibility.Normal -> Spatial.CullHint.Inherit
                    Visibility.Hidden -> Spatial.CullHint.Always
                }
            }
            is StageMessage.BackgroundColor -> {
                backgroundController.setBackgroundColor(event.message.color)
            }
        }
    }

    companion object {
        val PerformanceManager.stageManager: StageManager
            get() = stage
    }
}