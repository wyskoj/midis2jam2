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
package org.wysko.midis2jam2.instrument.family.percussion

import com.jme3.math.FastMath
import com.jme3.math.Vector3f
import com.jme3.scene.Node
import com.jme3.scene.Spatial
import org.wysko.kmidi.midi.event.NoteEvent
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.instrument.DecayedInstrument
import org.wysko.midis2jam2.instrument.algorithmic.assignment.kitLookId
import org.wysko.midis2jam2.util.loc
import org.wysko.midis2jam2.util.node
import org.wysko.midis2jam2.util.unaryPlus
import org.wysko.midis2jam2.util.v3
import org.wysko.midis2jam2.world.Axis
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.DurationUnit.SECONDS

private const val SQUARE_ROOT_OF_127: Float = 11.269427f

/** Anything on the percussion channel. */
abstract class PercussionInstrument protected constructor(
    context: PerformanceManager,
    hits: List<NoteEvent.NoteOn>,
) : DecayedInstrument(context, hits) {

    /** Node that recoils when the instrument is hit. */
    protected val recoilNode: Node = with(geometry) { +node() }

    /** How far the instrument has recoiled from where it rests (zero at rest, negative when struck). */
    internal val recoilOffset: Float get() = recoilNode.localTranslation.y

    init {
        lookId = kitLookId(this::class)
    }

    override fun adjustForMultipleInstances(delta: Duration) {
        root.loc = v3(0, 10 * updateInstrumentIndex(delta), 0)
    }

    companion object {
        /** The unitless rate at which an instrument recoils. */
        private const val DRUM_RECOIL_COMEBACK: Float = 22f

        /** How far the drum should travel when hit. */
        private const val RECOIL_DISTANCE: Float = -2f

        /**
         * midis2jam2 displays velocity ramping in recoiled instruments. Different functions may be used, but a sqrt
         * regression looks pretty good. May adjust this in the future.
         * [See a graph.](https://www.desmos.com/calculator/17rgvqhl84)
         *
         * @param x the velocity of the note
         * @return a percentage to multiply by the target recoil
         */
        fun velocityRecoilDampening(x: Byte): Double = (FastMath.sqrt(x.toFloat()) / SQUARE_ROOT_OF_127).toDouble()

        /**
         * Animates a drum recoiling. Call this method on every frame to ensure animation is handled.
         *
         * @param drum     the drum
         * @param velocity the velocity of the strike
         * @param delta    the amount of time since the last frame update
         */
        fun recoilDrum(
            drum: Spatial,
            velocity: Byte,
            delta: Duration,
            recoilDistance: Float = RECOIL_DISTANCE,
            recoilSpeed: Float = DRUM_RECOIL_COMEBACK,
            recoilAxis: Axis = Axis.Y,
        ) {
            if (velocity != 0.toByte()) {
                drum.localTranslation =
                    recoilAxis.identity.mult((recoilDistance * velocityRecoilDampening(velocity)).toFloat())
            } else {
                val distanceToGo = abs(drum.localTranslation[recoilAxis.componentIndex])
                drum.move(
                    recoilAxis
                        .identity
                        .mult(delta.toDouble(SECONDS).toFloat() * recoilSpeed)
                        .mult(distanceToGo) // Introduces some non-linearity to the recoil
                )
                if (drum.localTranslation[recoilAxis.componentIndex] > 0) drum.localTranslation = Vector3f.ZERO
            }
        }
    }
}
