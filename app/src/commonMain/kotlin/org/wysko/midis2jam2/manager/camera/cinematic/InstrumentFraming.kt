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

package org.wysko.midis2jam2.manager.camera.cinematic

import com.jme3.math.Vector3f
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.manager.camera.cinematic.analysis.SubjectKind
import org.wysko.midis2jam2.manager.camera.cinematic.framing.Box3
import org.wysko.midis2jam2.manager.camera.cinematic.framing.CameraPose
import org.wysko.midis2jam2.manager.camera.cinematic.framing.Composition
import org.wysko.midis2jam2.manager.camera.cinematic.framing.FramingSolver
import org.wysko.midis2jam2.manager.camera.cinematic.framing.Occlusion
import org.wysko.midis2jam2.manager.camera.cinematic.framing.PreferredViews
import org.wysko.midis2jam2.manager.camera.cinematic.framing.ShotClarity
import org.wysko.midis2jam2.manager.camera.cinematic.framing.StageEnvelope
import org.wysko.midis2jam2.manager.camera.cinematic.planning.ShotSize
import kotlin.math.abs

/**
 * How much of the planned angle's variety is kept around an instrument's preferred view: enough to vary the shots
 * of it, not so much that it is seen from a poor side.
 */
internal const val PREFERRED_YAW_VARIETY = 0.4f
internal const val PREFERRED_PITCH_VARIETY = 0.3f

/** The pitch the planner's pitches vary around, in degrees. */
internal const val TYPICAL_PITCH = 10f

/** An instrument is flat, and seen best from above, if it is this much shallower than it is wide or deep. */
internal const val FLAT = 0.35f

/** The smallest a subject is framed as, in half-size, so a tiny instrument isn't filmed from right up against it. */
internal const val MIN_SUBJECT_EXTENT = 4f

/** How far outside another instrument's bounds the camera keeps. */
internal const val BLOCKER_CLEARANCE = 0.5f

/** How much better another angle must read before the camera abandons the planned one. */
internal const val CLEARER_VIEW = 0.15f

/** How far either side of the planned angle the camera looks for a better one, in degrees of yaw and pitch. */
internal val YAW_ALTERNATIVES = listOf(0f, -12f, 12f, -24f, 24f, -36f, 36f)
internal val PITCH_ALTERNATIVES = listOf(0f, 10f, -6f)

/**
 * How the smart auto-cam frames one instrument, for it and for any other camera that wants the same shot.
 *
 * [shot] is a still shot of an instrument on its own, as the smart auto-cam would film it; the rest are the pieces the
 * smart auto-cam also uses for its planned, moving shots.
 */
object InstrumentFraming {

    /** The direction a shot is filmed from, in degrees, and whether it's based on the instrument's preferred view. */
    data class Angle(val yaw: Float, val pitch: Float, val usesPreferredView: Boolean)

    /**
     * The angle to film [instrument], framed by [box], from: around the direction that shows it best, varied by a
     * planned [yaw] and [pitch]. The defaults give its best angle itself. Not yet limited by [pitchLimitsFor].
     */
    fun angleFor(instrument: Instrument, box: Box3, yaw: Float = 0f, pitch: Float = TYPICAL_PITCH): Angle {
        val variedPitch = (pitch - TYPICAL_PITCH) * PREFERRED_PITCH_VARIETY
        PreferredViews.viewOf(instrument, box.center)?.let { (preferredYaw, preferredPitch) ->
            return Angle(preferredYaw + yaw * PREFERRED_YAW_VARIETY, preferredPitch + variedPitch, true)
        }
        val basePitch = when {
            box.isFlat -> 40f
            instrument.subjectKind() == SubjectKind.Percussion -> 25f
            else -> pitch
        }
        return Angle(yaw, basePitch + variedPitch, false)
    }

    /**
     * How far the camera may look down on [instrument], in degrees. A flat instrument, like a keyboard or a
     * turntable, is seen from above; a wind instrument and a guitar from nearer eye level, where their keys and
     * fretboard face the camera.
     */
    fun pitchLimitsFor(instrument: Instrument, box: Box3): ClosedFloatingPointRange<Float> = when {
        box.isFlat -> 30f..55f
        else -> when (instrument.subjectKind()) {
            SubjectKind.Keys -> 22f..55f
            SubjectKind.Lead -> 2f..28f
            SubjectKind.Guitar, SubjectKind.Bass -> 2f..22f
            SubjectKind.Drums -> 5f..30f
            SubjectKind.Percussion -> 15f..50f
            else -> 2f..45f
        }
    }

    /**
     * The [yaw] and [pitch] to film from: as given, unless an angle near them [score]s clearly better. [pitch] stays
     * within [pitchLimits].
     */
    fun clearestNearby(
        yaw: Float,
        pitch: Float,
        pitchLimits: ClosedFloatingPointRange<Float>,
        score: (yaw: Float, pitch: Float) -> Float,
    ): Pair<Float, Float> {
        val planned = score(yaw, pitch)
        val (bestScore, best) = YAW_ALTERNATIVES.flatMap { dy -> PITCH_ALTERNATIVES.map { dp -> dy to dp } }
            .filter { (dy, dp) -> dy != 0f || dp != 0f }
            .map { (dy, dp) -> dy to (pitch + dp).coerceIn(pitchLimits) - pitch }
            .map { (dy, dp) -> score(yaw + dy, pitch + dp) - abs(dy) * 0.002f to (dy to dp) }
            .maxBy { it.first }
        return if (bestScore >= planned + CLEARER_VIEW) yaw + best.first to pitch + best.second else yaw to pitch
    }

    /**
     * [pose], filming [box], moved to the audience side of [stage], out of the [blockers], and no further than [reach]
     * from [box], turning to keep [box] where [composition] puts it.
     */
    fun keepClear(
        pose: CameraPose,
        box: Box3,
        stage: StageEnvelope,
        blockers: List<Box3>,
        composition: Composition,
        aspect: Float,
        reach: Float = Float.POSITIVE_INFINITY,
    ): CameraPose {
        var location = stage.constrain(pose.location)
        blockers.forEach { location = it.pushOutside(location, BLOCKER_CLEARANCE) }
        location = stage.constrain(location)
        if (location.distance(box.center) > reach) {
            location = box.center.add(location.subtract(box.center).normalizeLocal().multLocal(reach))
        }
        if (location == pose.location) return pose
        return pose.copy(
            location = location,
            rotation = FramingSolver.aim(location, box.center, pose.fovY, aspect, composition.anchorX, composition.anchorY),
        )
    }

    /**
     * A still shot of [instrument], as the smart auto-cam films it on its own: from its best angle, or a nearby one if
     * the rest of the [band] hides it, on the audience side of the stage. `null` if it has nothing to frame.
     */
    fun shot(
        instrument: Instrument,
        band: List<Instrument>,
        fov: Float,
        aspect: Float,
        size: ShotSize = ShotSize.Medium,
    ): CameraPose? {
        val box = instrument.restingBox()?.atLeast(MIN_SUBJECT_EXTENT) ?: return null
        val blockers = band.filter { it !== instrument && it.isVisible }.mapNotNull { it.restingBox() }
        val stage = StageEnvelope(Box3.unionOf(band.mapNotNull { it.restingBox() }) ?: box)
        val composition = Composition(0f, 0f, size.fill)
        val pitchLimits = pitchLimitsFor(instrument, box)
        val angle = angleFor(instrument, box)

        fun pose(yaw: Float, pitch: Float) = FramingSolver.place(box, yaw, pitch, fov, aspect, composition, 1f)
        fun clarity(yaw: Float, pitch: Float): Float {
            val pose = pose(yaw, pitch)
            val clear = blockers.none { it.contains(pose.location, 1f) } &&
                stage.allows(pose.location) && pose.location.y >= box.min.y
            return 0.5f * Occlusion.clearFraction(pose.location, box, blockers) +
                0.5f * ShotClarity.prominence(pose, box, blockers, aspect) - if (clear) 0f else 1f
        }

        val (yaw, pitch) = clearestNearby(angle.yaw, angle.pitch.coerceIn(pitchLimits), pitchLimits, ::clarity)
        return keepClear(pose(yaw, pitch), box, stage, blockers, composition, aspect)
    }
}

/** Whether this box is much shallower than it is wide or deep. */
internal val Box3.isFlat: Boolean
    get() = (if (isUpright) extent else aligned.extent).let { it.y < FLAT * maxOf(it.x, it.z) }

/** This box, grown where needed to be at least [extent] in half-size along each axis. */
internal fun Box3.atLeast(extent: Float): Box3 = copy(
    extent = Vector3f(maxOf(this.extent.x, extent), maxOf(this.extent.y, extent), maxOf(this.extent.z, extent)),
)
