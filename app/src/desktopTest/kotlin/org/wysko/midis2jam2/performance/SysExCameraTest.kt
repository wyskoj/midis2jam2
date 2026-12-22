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

package org.wysko.midis2jam2.performance

import com.jme3.app.state.AppState
import com.jme3.input.KeyInput
import com.jme3.math.Vector3f
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.CameraSettings.CinematicSettings.CinematicPacing
import org.wysko.midis2jam2.manager.camera.CameraAngleCategory
import org.wysko.midis2jam2.manager.camera.CameraManager
import org.wysko.midis2jam2.manager.camera.ClassicAutoCamPlugin
import org.wysko.midis2jam2.manager.camera.FreeCameraPlugin
import org.wysko.midis2jam2.manager.camera.RotatingCameraPlugin
import org.wysko.midis2jam2.manager.camera.category
import org.wysko.midis2jam2.manager.camera.cinematic.CinematicCamPlugin
import org.wysko.midis2jam2.midi.sysex.AnglePreset
import org.wysko.midis2jam2.midi.sysex.CameraMessage
import org.wysko.midis2jam2.midi.sysex.CameraMode
import org.wysko.midis2jam2.midi.sysex.CameraView
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.InputHarness
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.withCamera
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A song's SysEx Camera View messages, as the camera manager acts on them. */
class SysExCameraTest {

    @Test
    @Spec("sysex.camera.mode")
    fun `each camera mode hands the camera to its plugin`() {
        val expected = mapOf(
            CameraMode.DeviceCam to FreeCameraPlugin::class.java,
            CameraMode.AutoCamClassic to ClassicAutoCamPlugin::class.java,
            CameraMode.AutoCamSmartNormal to CinematicCamPlugin::class.java,
            CameraMode.AutoCamSmartRelaxed to CinematicCamPlugin::class.java,
            CameraMode.AutoCamSmartEnergetic to CinematicCamPlugin::class.java,
            CameraMode.RotatingCam to RotatingCameraPlugin::class.java,
        )
        withPerformance { performance, input ->
            CameraMode.entries.forEach { mode ->
                performance.show(CameraView.Mode(mode))
                input.frames(SETTLE_FRAMES)

                val enabled = performance.onEngineThread { performance.enabledCameras() }
                assertEquals(listOf<Class<*>>(expected.getValue(mode)), enabled, "Mode $mode")
            }
        }
    }

    @Test
    @Spec("sysex.camera.mode.smart-pacing")
    fun `each smart auto-cam mode sets its pacing`() {
        val expected = mapOf(
            CameraMode.AutoCamSmartNormal to CinematicPacing.Normal,
            CameraMode.AutoCamSmartRelaxed to CinematicPacing.Relaxed,
            CameraMode.AutoCamSmartEnergetic to CinematicPacing.Energetic,
        )
        withPerformance { performance, input ->
            expected.forEach { (mode, pacing) ->
                performance.show(CameraView.Mode(mode))
                input.frames(SETTLE_FRAMES)
                assertEquals(pacing, performance.onEngineThread { performance.state<CinematicCamPlugin>().pacing })
            }
        }
    }

    @Test
    @Spec("sysex.camera.mode.sets-autocam-key")
    fun `an auto-cam chosen by SysEx is the one the auto-cam key turns on`() {
        withPerformance { performance, input ->
            performance.show(CameraView.Mode(CameraMode.AutoCamClassic))
            performance.show(CameraView.Mode(CameraMode.RotatingCam))
            input.frames(SETTLE_FRAMES)

            input.tap(KeyInput.KEY_0)
            input.frames(SETTLE_FRAMES)

            val enabled = performance.onEngineThread { performance.enabledCameras() }
            assertEquals(listOf<Class<*>>(ClassicAutoCamPlugin::class.java), enabled)
        }
    }

    @Test
    @Spec("sysex.camera.preset")
    fun `a preset takes the camera from the auto-cam to that angle, and does not cycle when sent again`() {
        withPerformance { performance, input ->
            input.tap(KeyInput.KEY_0)
            input.frames(SETTLE_FRAMES)

            repeat(2) {
                performance.show(CameraView.Preset(AnglePreset.DrumKit))
                input.frames(SETTLE_FRAMES)
                input.assertAt(AnglePreset.DrumKit, variant = 0)
            }
            val enabled = performance.onEngineThread { performance.enabledCameras() }
            assertEquals(listOf<Class<*>>(FreeCameraPlugin::class.java), enabled)
        }
    }

    @Test
    @Spec("sysex.camera.preset.variant")
    fun `a preset's variant picks one of its angles`() {
        withPerformance { performance, input ->
            AnglePreset.entries.forEach { preset ->
                repeat(preset.variants) { variant ->
                    performance.show(CameraView.Preset(preset, variant))
                    input.frames(SETTLE_FRAMES)
                    input.assertAt(preset, variant)
                }
            }
        }
    }

    @Test
    @Spec("sysex.camera.preset.variants-match-angles")
    fun `each preset has as many variants as its angle key has angles`() {
        AnglePreset.entries.forEach { preset ->
            assertEquals(preset.variants, angles(preset).size, "Variants of $preset")
        }
    }

    @Test
    @Spec("sysex.camera.preset")
    fun `a preset in the song moves the camera when the song reaches it`() {
        val song = MidiFixtures.withSysEx(CameraMessage.View(CameraView.Preset(AnglePreset.Keyboard)))
        HeadlessPerformance.start(song, settings = settings).use { performance ->
            val input = InputHarness(performance)
            val expected = angles(AnglePreset.Keyboard).first().location

            // The message is at the song's start, after the intro; wait for the engine's clock to reach it.
            val arrived = (1..SONG_START_POLLS).any {
                Thread.sleep(POLL_MILLIS)
                input.frames(1)
                input.cameraPose().location.distance(expected) < POSITION_TOLERANCE
            }
            assertTrue(arrived, "The song's preset never moved the camera to $expected")
            performance.throwIfEngineFailed()
        }
    }

    private companion object {
        const val SETTLE_FRAMES = 12
        const val POSITION_TOLERANCE = 0.5f
        const val POLL_MILLIS = 200L
        const val SONG_START_POLLS = 30

        val settings = AppSettings().withCamera { copy(isSmoothFreecam = false) }

        fun withPerformance(block: (HeadlessPerformance, InputHarness) -> Unit) {
            HeadlessPerformance.start(MidiFixtures.singleProgram(program = 0), settings = settings).use { performance ->
                val input = InputHarness(performance)
                input.frames(SETTLE_FRAMES)
                block(performance, input)
                performance.throwIfEngineFailed()
            }
        }

        /** Acts on [view] as if the song had sent it. */
        fun HeadlessPerformance.show(view: CameraView) = onEngineThread {
            assertNotNull(app.stateManager.getState(CameraManager::class.java)).handleCameraView(view)
        }

        /** Call on the engine thread. */
        inline fun <reified T : AppState> HeadlessPerformance.state(): T =
            assertNotNull(app.stateManager.getState(T::class.java))

        /** The camera plugins in control. Call on the engine thread. */
        fun HeadlessPerformance.enabledCameras(): List<Class<*>> = listOf(
            FreeCameraPlugin::class.java,
            ClassicAutoCamPlugin::class.java,
            CinematicCamPlugin::class.java,
            RotatingCameraPlugin::class.java,
        ).filter { app.stateManager.getState(it)?.isEnabled == true }

        fun angles(preset: AnglePreset) =
            assertNotNull(CameraAngleCategory.categories.firstOrNull { it.category == preset.category }).angles

        fun InputHarness.assertAt(preset: AnglePreset, variant: Int) {
            val expected: Vector3f = angles(preset)[variant].location
            val actual = cameraPose().location
            assertTrue(
                actual.distance(expected) < POSITION_TOLERANCE,
                "$preset variant $variant should put the camera at $expected, but it is at $actual",
            )
        }
    }
}
