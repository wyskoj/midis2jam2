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
package org.wysko.midis2jam2.datastructure.spline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The spline the ride cymbal's stick follows between hits. Every point can fall at one time (a ride struck only once,
 * by a chord of ride notes), which used to fail to build and crashed loading the file (issue 486).
 */
class CardinalSplineTest {

    @Test
    fun `a single point is held everywhere`() {
        val spline = CardinalSpline(listOf(2.0), listOf(5.0))
        listOf(0.0, 2.0, 10.0).forEach { assertEquals(5.0, spline.evaluate(it), TOLERANCE) }
    }

    @Test
    fun `points that all share a time are held at the first one`() {
        val spline = CardinalSpline(listOf(2.0, 2.0, 2.0), listOf(5.0, 7.0, 9.0))
        listOf(0.0, 2.0, 10.0).forEach { assertEquals(5.0, spline.evaluate(it), TOLERANCE) }
    }

    @Test
    fun `it passes through its points and is held flat outside them`() {
        val spline = CardinalSpline(listOf(0.0, 1.0, 2.0, 3.0), listOf(0.0, 10.0, 20.0, 30.0))
        assertEquals(0.0, spline.evaluate(-1.0), TOLERANCE)
        assertEquals(10.0, spline.evaluate(1.0), TOLERANCE)
        assertEquals(30.0, spline.evaluate(4.0), TOLERANCE)
        // Between interior points of a straight line, the curve stays on the line.
        assertEquals(15.0, spline.evaluate(1.5), TOLERANCE)
    }

    @Test
    fun `it needs at least one point`() {
        assertFailsWith<IllegalArgumentException> { CardinalSpline(emptyList(), emptyList()) }
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
