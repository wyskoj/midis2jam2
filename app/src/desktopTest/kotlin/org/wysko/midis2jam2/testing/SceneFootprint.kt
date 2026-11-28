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

package org.wysko.midis2jam2.testing

import com.jme3.app.SimpleApplication
import com.jme3.app.state.AppState
import com.jme3.input.InputManager

/**
 * What a running performance has hung on the engine: the things every manager must leave as it found them.
 *
 * Two snapshots taken at the same point of two different songs are equal when the first song left nothing behind. The
 * snapshot says nothing about how the songs were swapped, so it works for any way of doing that.
 *
 * Read it on the engine thread ([HeadlessPerformance.onEngineThread]). jMonkeyEngine keeps no public count of the
 * listeners on an input mapping or of the attached states, so those are read by reflection.
 */
data class SceneFootprint(
    /** The number of children of the root node. */
    val rootChildren: Int,
    /** The number of children of the GUI node. */
    val guiChildren: Int,
    /** For each input mapping, how many listeners it has. */
    val mappingListeners: Map<String, Int>,
    /** The number of raw input listeners. */
    val rawInputListeners: Int,
    /** The number of processors (post-processing filters among them) on the main viewport. */
    val viewPortProcessors: Int,
    /** The number of processors on the GUI viewport. */
    val guiViewPortProcessors: Int,
    /** How many app states of each class are attached, counting those waiting to initialise or clean up. */
    val states: Map<String, Int>,
) {

    /** What differs between this and [other], one line per difference (`other -> this`), or empty if they match. */
    fun differencesFrom(other: SceneFootprint): List<String> = buildList {
        fun compare(what: String, mine: Int, theirs: Int) {
            if (mine != theirs) add("$what: $theirs -> $mine")
        }

        fun compareCounts(what: String, mine: Map<String, Int>, theirs: Map<String, Int>) {
            (mine.keys + theirs.keys).sorted().forEach { key -> compare("$what $key", mine[key] ?: 0, theirs[key] ?: 0) }
        }

        compare("children of the root node", rootChildren, other.rootChildren)
        compare("children of the GUI node", guiChildren, other.guiChildren)
        compareCounts("listeners on input mapping", mappingListeners, other.mappingListeners)
        compare("raw input listeners", rawInputListeners, other.rawInputListeners)
        compare("processors on the main viewport", viewPortProcessors, other.viewPortProcessors)
        compare("processors on the GUI viewport", guiViewPortProcessors, other.guiViewPortProcessors)
        compareCounts("attached app states of class", states, other.states)
    }

    companion object {

        /** Reads the footprint of [app]. Call it on the engine thread. */
        fun of(app: SimpleApplication): SceneFootprint = SceneFootprint(
            rootChildren = app.rootNode.children.size,
            guiChildren = app.guiNode.children.size,
            mappingListeners = mappingListeners(app.inputManager),
            rawInputListeners = readField<Collection<*>>(app.inputManager, "rawListeners").size,
            viewPortProcessors = app.viewPort.processors.size,
            guiViewPortProcessors = app.guiViewPort.processors.size,
            states = attachedStates(app),
        )

        /**
         * Every app state attached to [app], in the order they were attached: those running, then those waiting to
         * initialise. Call it on the engine thread.
         */
        fun attachedStatesInOrder(app: SimpleApplication): List<AppState> =
            listOf("states", "initializing").flatMap { readField<Collection<AppState>>(app.stateManager, it) }

        private fun mappingListeners(inputManager: InputManager): Map<String, Int> =
            readField<Map<String, Any>>(inputManager, "mappings").mapValues { (_, mapping) ->
                readField<Collection<*>>(mapping, "listeners").size
            }

        private fun attachedStates(app: SimpleApplication): Map<String, Int> =
            listOf("states", "initializing", "terminating")
                .flatMap { readField<Collection<AppState>>(app.stateManager, it) }
                .groupingBy { it.javaClass.name }
                .eachCount()

        @Suppress("UNCHECKED_CAST")
        private fun <T> readField(owner: Any, name: String): T {
            val field = generateSequence<Class<*>>(owner.javaClass) { it.superclass }
                .firstNotNullOf { type -> type.declaredFields.firstOrNull { it.name == name } }
            field.isAccessible = true
            return field.get(owner) as T
        }
    }
}
