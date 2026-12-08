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

package org.wysko.midis2jam2.starter

import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.DisplayChoice
import org.wysko.midis2jam2.domain.settings.AppSettings.GraphicsSettings.WindowMode
import org.wysko.midis2jam2.starter.configuration.Resolution
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Protects how the Display setting finds the monitor a performance opens on (#241).
 *
 * Fullscreen used to open only on the primary monitor, so someone whose fast monitor isn't the primary one couldn't
 * run fullscreen faster than the slow one. The setting remembers a monitor by its place and size on the desktop; these
 * tests check that it's found again, and that a performance still opens somewhere when it can't be.
 */
class MonitorsTest {
    private val primary = Monitor(0, 0, 2560, 1440, 60, isPrimary = true, number = 1)
    private val fast = Monitor(2560, 0, 2560, 1440, 165, isPrimary = false, number = 2)
    private val monitors = listOf(primary, fast)

    @Test
    @Spec("graphics.display.choice")
    fun `the chosen monitor is the one a performance opens on`() {
        assertEquals(fast, monitors.choose(fast.toChoice()), "Choosing display 2 should open on display 2.")
        assertEquals(primary, monitors.choose(null), "With no display chosen, the primary monitor should be used.")
    }

    @Test
    @Spec("graphics.display.choice")
    fun `the primary monitor is used by default even when it isn't listed first`() {
        assertEquals(primary, listOf(fast, primary).choose(null))
    }

    @Test
    @Spec("graphics.display.resolution-change")
    fun `a chosen monitor is still found after its resolution changes`() {
        val resized = fast.copy(width = 1920, height = 1080)
        assertEquals(
            resized,
            listOf(primary, resized).choose(fast.toChoice()),
            "Display 2 was chosen at 2560×1440 and is now 1920×1080 in the same place; it should still be used.",
        )
    }

    @Test
    @Spec("graphics.display.fallback")
    fun `a chosen monitor that isn't connected falls back to the primary one`() {
        val unplugged = DisplayChoice(-1920, 0, 1920, 1080)
        assertNull(monitors.find(unplugged), "A monitor that isn't connected shouldn't be found.")
        assertEquals(primary, monitors.choose(unplugged), "With the chosen monitor unplugged, use the primary one.")
    }

    @Test
    fun `no monitor is chosen when none can be seen`() {
        assertNull(emptyList<Monitor>().choose(fast.toChoice()))
    }

    @Test
    fun `a window is centred on its monitor, and one as big as the monitor sits at its corner`() {
        assertEquals(2560 + 320 to 180, centredOn(fast, Resolution(1920, 1080)))
        assertEquals(2560 to 0, centredOn(fast, fast.size))
    }

    @Test
    fun `only a window on a monitor other than the primary needs placing by hand`() {
        assertTrue(PerformanceWindow(WindowMode.Fullscreen, fast.size, fast).isOnOtherMonitor)
        assertFalse(PerformanceWindow(WindowMode.Fullscreen, primary.size, primary).isOnOtherMonitor)
        assertFalse(PerformanceWindow(WindowMode.Fullscreen, primary.size, null).isOnOtherMonitor)
    }
}
