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
package org.wysko.midis2jam2.instrument

import com.jme3.math.Transform
import com.jme3.scene.Node
import com.jme3.scene.Spatial
import org.jetbrains.compose.resources.StringResource
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.instrument.algorithmic.Visibility
import org.wysko.midis2jam2.instrument.family.percussion.drumset.DrumSet
import org.wysko.midis2jam2.manager.DrumSetVisibilityManager.Companion.drumSetVisibilityManagerReal
import org.wysko.midis2jam2.util.loc
import org.wysko.midis2jam2.util.minusAssign
import org.wysko.midis2jam2.util.node
import org.wysko.midis2jam2.util.plusAssign
import org.wysko.midis2jam2.util.rot
import org.wysko.midis2jam2.util.times
import kotlin.reflect.KProperty
// import kotlin.reflect.jvm.isAccessible
import kotlin.time.Duration
import kotlin.time.DurationUnit.SECONDS

/**
 * Represents an instrument.
 *
 * All instruments should extend this class.
 * It is responsible for managing the visibility of the instrument,
 * general positioning, and the instrument's node hierarchy.
 *
 * @property context The context to the main class.
 */
abstract class Instrument(
    val context: PerformanceManager,
) {
    /**
     * This node is translated when multiple instances of the same instrument are on the stage.
     * It is at the top of the node hierarchy.
     */
    val root: Node = node()

    /**
     * User defined staging node, will default to [root] when the user has not defined any custom arrangement for the instrument
     */
    val arrangement: Node = node()

    /**
     * This node is translated for general positioning of the instrument.
     * It is at the second level of the node hierarchy.
     */
    val placement: Node = node()

    /**
     * This node contains the instrument's geometry.
     * It is at the third level of the node hierarchy—the lowest in the [Instrument] class.
     */
    val geometry: Node = node()

    /**
     * The index of the instrument.
     * This is used for positioning the instrument when multiple instances of the same
     * instrument are on the stage.
     * As instruments move on stage, they do not "snap" to their target position.
     * Instead, they gradually move to their target position, which is calculated by
     * [updateInstrumentIndex].
     *
     */
    var index: Double = 0.0

    /**
     * Whether the instrument is visible.
     * The calculation for visibility is handled by [Visibility].
     *
     * If the [context] has the `instrumentAlwaysVisible` setting enabled, this will always be true.
     *
     * The [arrangement] is attached and detached from the [context]'s root node when this is set.
     *
     * @see Visibility
     */
    open var isVisible: Boolean = true
        get() = (alwaysVisible()) || field
        set(value) {
            field = value
            with(context.root) {
                if (alwaysVisible() || field) {
                    this += arrangement
                } else {
                    this -= arrangement
                }
            }
        }

    /**
     * Whether [spatial] is part of this instrument: its [arrangement] or anything under it
     */
    operator fun contains(spatial: Spatial): Boolean = spatial === arrangement || spatial.hasAncestor(arrangement)

    private fun alwaysVisible(): Boolean {
        val alwaysShowInstruments =
            context.config.settings.instrumentSettings.isAlwaysShowInstruments

        return if (this is DrumSet) {
            alwaysShowInstruments && context.drumSetVisibilityManagerReal.currentlyVisibleDrumSet == this
        } else {
            alwaysShowInstruments
        }
    }

    init {
        placement += geometry
        root += placement
        arrangement += root
        context.root += arrangement
    }

    /**
     * What the instrument is called in menus and options, as the catalogue entry it was built from names it ("Jazz
     * Guitar", "Brush Kit", "Cowbell"); `null` for an instrument built outside the catalogue, as tests do.
     */
    var name: StringResource? = null
        internal set

    val namedIndex: Int?
        get() {
            val similar = findSimilar()
            return if (similar.size >= 2) similar.indexOf(this) else null
        }

    /**
     * Called every frame. All logic for the instrument should be handled here.
     *
     * @param time The current time since the beginning of the song, in seconds.
     * @param delta The amount of time that elapsed since the last frame, in seconds.
     */
    abstract fun tick(
        time: Duration,
        delta: Duration,
    )

    /**
     * Calculates the visibility of the instrument.
     *
     * @param time The current time since the beginning of the song, in seconds.
     */
    abstract fun calculateVisibility(time: Duration): Boolean

    /**
     * Called when the instrument's [visibility][isVisible] changes from `false` to `true`.
     */
    protected open fun onEntry(): Unit = Unit

    /**
     * Called when the instrument's [visibility][isVisible] changes from `true` to `false`.
     */
    protected open fun onExit(): Unit = Unit

    /**
     * Adjusts the [root] to account for multiple instances of the same instrument.
     *
     * @param delta The amount of time that elapsed since the last frame, in seconds.
     */
    protected open fun adjustForMultipleInstances(delta: Duration) {
        when (this) {
            is MultipleInstancesLinearAdjustment -> {
                root.loc = this.multipleInstancesDirection * updateInstrumentIndex(delta)
            }

            is MultipleInstancesRadialAdjustment -> {
                root.rot =
                    rotationAxis
                        .identity
                        .clone()
                        .mult(baseAngle + rotationAngle * updateInstrumentIndex(delta))
            }
        }
    }

    /**
     * Updates the [index] of the instrument.
     *
     * @param delta The amount of time that elapsed since the last frame, in seconds.
     * @return The new index.
     * @see index
     */
    protected fun updateInstrumentIndex(delta: Duration): Float {
        val targetIndex =
            if (isVisible) {
                findSimilarAndVisible().indexOf(this).coerceAtLeast(0)
            } else {
                findSimilarAndVisible().size - 1
            }
        index += delta.toDouble(SECONDS) * 2500 * (targetIndex - index) / 500.0
        index = index.coerceAtMost(findSimilar().size.toDouble())
        return index.toFloat()
    }

    /**
     * Runs [block] with the instrument posed where it comes to rest on stage while visible, rather than wherever it
     * is sliding to or from this frame, then puts it back.
     *
     * Only the node transforms move; world transforms and bounds are not updated, so [block] must compose them from
     * the nodes' local transforms.
     */
    fun <T> atRest(block: () -> T): T {
        val current = index
        index = findSimilar().filter { it === this || it.isVisible }.indexOf(this).coerceAtLeast(0).toDouble()
        adjustForMultipleInstances(Duration.ZERO)
        try {
            return block()
        } finally {
            index = current
            adjustForMultipleInstances(Duration.ZERO)
        }
    }

    /** e.g. "Keyboard#1" for the second keyboard. */
    val arrangementKey: String
        get() = fixedArrangementKey ?: "${this::class.simpleName}#${findSimilar().indexOf(this)}"

    private var fixedArrangementKey: String? = null
    /** Keeps [arrangementKey] as it is now, so dropping hidden instruments from the band doesn't renumber the rest. */
    internal fun fixArrangementKey() {
        fixedArrangementKey = arrangementKey
    }

    /**
     * Whether the user's arrangement hides this instrument. A hidden instrument is left out of the band for a
     * performance, and shown see-through while arranging.
     */
    var arrangementHidden: Boolean = false

    /** Transform without the arrangement, at rest. */
    private fun homeTransform(): Transform =
        atRest { placement.localTransform.clone().combineWithParent(root.localTransform) }

    /** Transform with the arrangement, at rest. */
    fun arrangedTransform(): Transform = homeTransform().combineWithParent(arrangement.localTransform)

    /** Sets [arrangement] so that [arrangedTransform] equals [transform]. */
    fun arrangeAt(transform: Transform) {
        val offset = transform.toTransformMatrix().mult(homeTransform().toTransformMatrix().invert())
        arrangement.localTransform = Transform().apply { fromTransformMatrix(offset) }
    }

    /**
     * Returns a list of instruments that are of the same type as this instrument.
     */
    protected open fun findSimilar(): List<Instrument> = context.instruments.filter { this::class.isInstance(it) }

    /**
     * Returns a list of instruments that are of the same type as this instrument and are visible.
     */
    protected open fun findSimilarAndVisible(): List<Instrument> = findSimilar().filter { it.isVisible }

    /**
     * Formats a property about this instrument for debugging purposes.
     *
     * @param name The name of the property.
     * @param value The value of the property.
     */
    protected fun formatProperty(
        name: String,
        value: Any?,
    ): String =
        when (value) {
            is Float -> "\t- $name: ${"%.3f".format(value)}\n"
            else -> "\t- $name: $value\n"
        }

    /**
     * Formats a list of properties about this instrument for debugging purposes.
     *
     * @param properties The properties to format.
     * @return The formatted properties.
     */
    protected fun formatProperties(vararg properties: KProperty<*>): String = buildString {
//        properties.forEach {
//            it.isAccessible = true
//            append(formatProperty(it.name, it.getter.call()))
//        }
        append("TODO") // TODO
    }

    override fun toString(): String = "* ${this@Instrument.javaClass.simpleName} / ${"%.3f".format(index)}\n"
}
