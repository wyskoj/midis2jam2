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

package org.wysko.midis2jam2.manager.camera

import com.jme3.input.AbstractJoystick
import com.jme3.input.DefaultJoystickAxis
import com.jme3.input.InputManager
import com.jme3.input.JoyInput
import com.jme3.input.Joystick
import com.jme3.input.JoystickAxis
import com.jme3.input.RawInputListener
import com.jme3.input.dummy.DummyKeyInput
import com.jme3.input.dummy.DummyMouseInput
import com.jme3.input.event.JoyAxisEvent
import com.jme3.renderer.Camera
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The free camera copes with whatever axes a connected controller reports.
 *
 * Up to 2.1.x the free camera bound the first joystick's axes 0 to 5 by index, so any controller,
 * adapter or virtual joystick with fewer than six axes crashed every performance as it started
 * (#415, #417, #419). These tests connect a fake controller of each size, the same way jME's GLFW
 * backend presents one: one axis per value the driver reports, numbered from zero.
 */
class GamepadAxisLayoutTest {

    @Test
    fun `a controller with any number of axes does not crash the free camera (#415)`() {
        (0..MAX_AXES).forEach { axisCount ->
            val camera = ExtendedJoystickFlyByCamera(Camera(WIDTH, HEIGHT), isGamepadEnabled = true)
            val result = runCatching { camera.registerWithInput(inputManagerWith(axisCount)) }
            assertEquals(
                null,
                result.exceptionOrNull(),
                "Connecting a controller with $axisCount axes should not stop the performance from starting"
            )
        }
    }

    @Test
    fun `a four-axis controller's right stick turns the camera`() {
        var inputs = 0
        val inputManager = inputManagerWith(FOUR_AXES)
        val camera = ExtendedJoystickFlyByCamera(Camera(WIDTH, HEIGHT), onInput = { inputs++ }, isGamepadEnabled = true)
        camera.registerWithInput(inputManager)
        val axes = inputManager.joysticks.single().axes

        // Every axis at rest while the camera learns where each one rests.
        repeat(CALIBRATION_FRAMES) {
            axes.forEach { camera.onJoyAxisEvent(JoyAxisEvent(it, 0f)) }
            camera.endInput()
        }
        assertEquals(0, inputs, "A controller at rest should not move the camera")

        // Axis 2 is the first axis past the left stick: on a four-axis pad, the right stick's X.
        camera.onJoyAxisEvent(JoyAxisEvent(axes[2], 1f))
        assertEquals(
            1,
            inputs,
            "Pushing the right stick of a four-axis controller should turn the camera, but it was ignored"
        )
    }

    /** A joystick shaped like the ones jME's GLFW backend makes, with [axisCount] analog axes. */
    private class FakeJoystick(inputManager: InputManager, joyInput: JoyInput, axisCount: Int) :
        AbstractJoystick(inputManager, joyInput, 0, "Fake $axisCount-axis controller") {
        init {
            (0 until axisCount).forEach {
                val name = GLFW_AXIS_NAMES.getOrElse(it) { _ -> it.toString() }
                addAxis(DefaultJoystickAxis(inputManager, this, it, name, name, true, false, 0f))
            }
        }

        override fun getXAxis(): JoystickAxis? = axes.getOrNull(0)
        override fun getYAxis(): JoystickAxis? = axes.getOrNull(1)
        override fun getPovXAxis(): JoystickAxis? = axes.getOrNull(0)
        override fun getPovYAxis(): JoystickAxis? = axes.getOrNull(1)
    }

    /** Reports a single [FakeJoystick] and raises no events of its own; the tests send them. */
    private class FakeJoyInput(private val axisCount: Int) : JoyInput {
        override fun loadJoysticks(inputManager: InputManager): Array<Joystick> =
            arrayOf(FakeJoystick(inputManager, this, axisCount))

        override fun setJoyRumble(joyId: Int, amount: Float) = Unit
        override fun initialize() = Unit
        override fun update() = Unit
        override fun destroy() = Unit
        override fun isInitialized() = true
        override fun setInputListener(listener: RawInputListener?) = Unit
        override fun getInputTimeNanos() = 0L
    }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 480
        const val FOUR_AXES = 4
        const val MAX_AXES = 6

        /** Matches `CALIBRATION_FRAMES` in [ExtendedJoystickFlyByCamera]. */
        const val CALIBRATION_FRAMES = 15

        /** The names jME's GLFW backend gives the first four axes. */
        val GLFW_AXIS_NAMES = listOf("pov_x", "pov_y", "z", "rz")

        fun inputManagerWith(axisCount: Int) = InputManager(
            DummyMouseInput().apply { initialize() },
            DummyKeyInput().apply { initialize() },
            FakeJoyInput(axisCount),
            null,
        )
    }
}
