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

import com.jme3.math.Quaternion
import com.jme3.math.Transform
import com.jme3.math.Vector3f
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.util.logger
import java.io.File
import kotlin.math.abs

@Serializable
data class SavedInstrumentStaging(
    val placement: SavedPlacement? = null,
    val hidden: Boolean? = null
) {
    companion object {
        fun placed(transform: Transform): SavedInstrumentStaging {
            return SavedInstrumentStaging(SavedPlacement.of(transform))
        }
        fun placed(placement: SavedPlacement): SavedInstrumentStaging {
            return SavedInstrumentStaging(placement)
        }

        /** What to save for [instrument]; `null` if it's shown at its default position, so nothing need be saved. */
        fun of(instrument: Instrument): SavedInstrumentStaging? {
            val placement = instrument.takeUnless { it.arrangement.localTransform.isNearlyIdentity() }
                ?.let { SavedPlacement.of(it.arrangedTransform()) }
            val hidden = true.takeIf { instrument.arrangementHidden }
            return if (placement == null && hidden == null) null else SavedInstrumentStaging(placement, hidden)
        }

        private const val EPSILON = 1e-8f

        private fun Transform.isNearlyIdentity(): Boolean =
            translation.lengthSquared() < EPSILON &&
                1f - abs(rotation.w) < EPSILON &&
                scale.distanceSquared(Vector3f.UNIT_XYZ) < EPSILON
    }
}

/** An instrument's absolute transform, so changes to its default position don't affect it. */
@Serializable
data class SavedPlacement(
    val x: Float,
    val y: Float,
    val z: Float,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f,
    val rotationW: Float = 1f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val scaleZ: Float = 1f,
) {
    fun toTransform(): Transform = Transform(
        Vector3f(x, y, z),
        Quaternion(rotationX, rotationY, rotationZ, rotationW),
        Vector3f(scaleX, scaleY, scaleZ),
    )

    companion object {
        fun of(transform: Transform): SavedPlacement {
            val translation = transform.translation
            val rotation = transform.rotation
            val scale = transform.scale
            return SavedPlacement(
                translation.x, translation.y, translation.z,
                rotation.x, rotation.y, rotation.z, rotation.w,
                scale.x, scale.y, scale.z,
            )
        }
    }
}

/** Placements keyed by [org.wysko.midis2jam2.instrument.Instrument.arrangementKey]. */
@Serializable
data class StageArrangement(val instruments: Map<String, SavedInstrumentStaging> = emptyMap()) {
    /** A `null` placement removes the key. */
    fun with(changes: Map<String, SavedInstrumentStaging?>) = StageArrangement(
        instruments.toMutableMap().apply {
            changes.forEach { (key, placement) -> if (placement == null) remove(key) else put(key, placement) }
        }
    )
}

class ArrangementPersistor(private val file: File) {
    /** Empty if missing or unreadable. */
    fun load(): StageArrangement = runCatching {
        if (file.exists()) json.decodeFromString<StageArrangement>(file.readText()) else StageArrangement()
    }.onFailure {
        logger().warn("The saved arrangement in ${file.absolutePath} could not be read: ${it.message}")
    }.getOrDefault(StageArrangement())

    fun update(changes: Map<String, SavedInstrumentStaging?>) = save(load().with(changes))

    fun save(arrangement: StageArrangement) {
        file.parentFile?.mkdirs()
        // Write then rename, so a crash can't leave half a file.
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeText(json.encodeToString(arrangement))
        if (!temporary.renameTo(file)) {
            temporary.copyTo(file, overwrite = true)
            temporary.delete()
        }
    }

    companion object {
        private val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
        }
    }
}

enum class ArrangementNameProblem { Blank, InvalidCharacters, AlreadyExists }

/** Named arrangements, stored as `<name>.arrangement.json` files in [directory]. */
class ArrangementLibrary(private val directory: File) {
    private val _names = MutableStateFlow(readNames())

    val names: StateFlow<List<String>>
        get() = _names

    fun refresh() {
        _names.value = readNames()
    }

    fun persistor(name: String): ArrangementPersistor = ArrangementPersistor(fileFor(name))

    fun load(name: String?): StageArrangement = name?.let { persistor(it).load() } ?: StageArrangement()

    /** `null` if [name] can be used for a new arrangement. */
    fun problemWith(name: String): ArrangementNameProblem? = when {
        name.isBlank() -> ArrangementNameProblem.Blank
        name.trim().startsWith('.') || name.any { it in INVALID_CHARACTERS || it.isISOControl() } ->
            ArrangementNameProblem.InvalidCharacters
        fileFor(name.trim()).exists() -> ArrangementNameProblem.AlreadyExists
        else -> null
    }

    /** Returns the trimmed name. */
    fun create(name: String): String {
        problemWith(name)?.let { throw IllegalArgumentException("\"$name\" can't name an arrangement: $it") }
        val trimmed = name.trim()
        persistor(trimmed).save(StageArrangement())
        refresh()
        return trimmed
    }

    private fun fileFor(name: String) = File(directory, name + SUFFIX)

    private fun readNames(): List<String> =
        directory.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            .orEmpty()
            .map { it.name.removeSuffix(SUFFIX) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

    companion object {
        const val SUFFIX = ".arrangement.json"

        private const val INVALID_CHARACTERS = "/\\:*?\"<>|"

        fun forUser(): ArrangementLibrary = ArrangementLibrary(arrangementsDirectory())
    }
}

expect fun arrangementsDirectory(): File
