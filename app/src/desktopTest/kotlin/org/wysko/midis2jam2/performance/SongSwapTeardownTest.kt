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

import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.CameraSettings.AutoCamMode
import org.wysko.midis2jam2.manager.ActionsManager
import org.wysko.midis2jam2.manager.ManagerProfile
import org.wysko.midis2jam2.manager.instantiateManagers
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.SceneFootprint
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.withCamera
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Checks that a song leaves nothing behind when the next one starts.
 *
 * Every manager, and every sub-state it attaches, must leave the root and GUI nodes, the input mappings and their
 * listeners, the viewport processors and the attached app states as it found them (see `BaseManager`). A manager that
 * forgets keeps something of every song it has played: the lyric display once left its texts on the GUI node, and the
 * classic auto-cam never removed its input listener, which kept every earlier song's camera, and the band it looked
 * at, alive.
 *
 * The test plays a queue of a file with lyrics through several swaps, once for each auto-cam mode (each one is a
 * different set of camera sub-states), and compares what the engine carries after every swap with what it carried
 * after the first. Each swap is the session's real one: the song plays out ([HeadlessPerformance.playOutSong]), and is
 * torn down (its managers, its performance and its band) before the next is built. The counting ([SceneFootprint])
 * doesn't depend on how the songs are swapped. A second test does the same for each manager on its own, which also catches
 * what the swap can't (see its comment).
 */
class SongSwapTeardownTest {

    @Test
    @Spec("app.song-swap.leaves-nothing-behind")
    fun `a song leaves nothing behind when the next one starts, with the smart auto-cam`() =
        assertSwapsLeaveNothingBehind(AutoCamMode.Smart)

    @Test
    @Spec("app.song-swap.leaves-nothing-behind")
    fun `a song leaves nothing behind when the next one starts, with the classic auto-cam`() =
        assertSwapsLeaveNothingBehind(AutoCamMode.Classic)

    @Test
    @Spec("app.song-swap.leaves-nothing-behind")
    fun `a song leaves nothing behind when the next one starts, with the legacy auto-cam`() =
        assertSwapsLeaveNothingBehind(AutoCamMode.Legacy)

    /**
     * The swap above can't see everything: the actions manager deletes every key mapping when it goes, taking with it
     * any listener a manager forgot to remove, so a leak of that kind is hidden when the whole set is swapped. Taking
     * each manager away and putting a fresh one back on its own, with the rest left alone, shows it.
     */
    @Test
    @Spec("app.song-swap.leaves-nothing-behind")
    fun `each manager leaves things as it found them when it is taken away and replaced on its own`() {
        AutoCamMode.entries.forEach { mode ->
            val settings = AppSettings().withCamera { copy(autoCamMode = mode) }
            val sequence = MidiFixtures.withLyrics()
            HeadlessPerformance.start(sequence, settings = settings).use { performance ->
                val stateManager = performance.app.stateManager
                val song = performance.performance
                // The actions manager is left out because the others depend on it while they run: it owns the key
                // mappings every other manager listens on, so replacing it alone breaks its dependants. It is covered
                // by the swap above.
                val running = performance.managers.toMutableList()
                performance.managers.filterNot { it is ActionsManager }.forEach { old ->
                    val before = performance.onEngineThread { SceneFootprint.of(performance.app) }

                    performance.onEngineThread { stateManager.detach(old) }
                    performance.awaitFrames(SETTLE_FRAMES)
                    performance.onEngineThread {
                        // Making a set registers each of its managers as the song's, so put the running ones back,
                        // then take the replacement in the place of the one it replaces, as it is attached (the others
                        // must not find it before then).
                        val fresh = instantiateManagers(
                            performance = song,
                            transport = performance.transport,
                            profile = ManagerProfile.Headless,
                            onSessionFailure = { error -> throw error.cause },
                        )
                        running.forEach(song::register)
                        val replacement = fresh.first { it::class == old::class }
                        running[running.indexOf(old)] = replacement
                        song.register(replacement)
                        stateManager.attach(replacement)
                    }
                    performance.awaitFrames(SETTLE_FRAMES)

                    val after = performance.onEngineThread { SceneFootprint.of(performance.app) }
                    val leftBehind = after.differencesFrom(before)
                    assertTrue(
                        leftBehind.isEmpty(),
                        "With the ${mode.name} auto-cam, taking ${old::class.simpleName} away and putting a fresh " +
                            "one back should leave the engine as it was, but it is different (before -> after): " +
                            "$leftBehind"
                    )
                }
                performance.throwIfEngineFailed()
            }
        }
    }

    private fun assertSwapsLeaveNothingBehind(mode: AutoCamMode) {
        val settings = AppSettings().withCamera { copy(autoCamMode = mode) }
        val queue = List(SWAPS + 1) { MidiFixtures.withLyrics() }
        HeadlessPerformance.start(queue, settings = settings).use { performance ->
            performance.playOutSong()
            val afterFirstSwap = performance.onEngineThread { SceneFootprint.of(performance.app) }

            repeat(SWAPS - 1) { swap ->
                performance.playOutSong()
                val now = performance.onEngineThread { SceneFootprint.of(performance.app) }

                val leftBehind = now.differencesFrom(afterFirstSwap)
                assertTrue(
                    leftBehind.isEmpty(),
                    "With the ${mode.name} auto-cam, swap ${swap + 2} should leave the engine as swap 1 did, but " +
                        "something of an earlier song is still there (earlier -> now): $leftBehind"
                )
            }

            performance.throwIfEngineFailed()
        }
    }

    private companion object {
        /** How many times the song is swapped in all. */
        const val SWAPS = 4

        /** Enough frames for a manager and its sub-states (which go a frame later) to be cleaned up or initialised. */
        const val SETTLE_FRAMES = 4
    }
}
