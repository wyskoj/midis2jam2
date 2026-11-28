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

import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A playlist (a queue) plays its songs in turn through the session's real swap: when a song has played out, it is torn
 * down and the next one is built on a performance of its own, on the one transport the run keeps open, and the run
 * finishes after the last.
 *
 * The old queue built each song in its own copy of the assembly, and the old harness's queue transition kept the first
 * song's performance and swapped only its managers, so what a queue really does between songs was never tested.
 */
class PlaylistTest {

    @Test
    @Spec("queue.plays-songs-in-turn")
    fun `a playlist plays its songs in turn, each on a performance of its own, on one open transport`() {
        val songs = listOf(
            MidiFixtures.singleProgram(program = PIANO),
            MidiFixtures.singleProgram(program = ORGAN),
            MidiFixtures.singleProgram(program = VIOLIN),
        )
        val names = listOf("first.mid", "second.mid", "third.mid")
        HeadlessPerformance.start(songs, fileNames = names).use { performance ->
            val transport = performance.transport
            val performances = mutableListOf(performance.performance)

            repeat(songs.size - 1) {
                val previous = performance.performance
                val previousManagers = performance.managers

                performance.playOutSong()

                val next = performance.performance
                performances += next
                assertNotSame(previous, next, "Each song should be played on a performance of its own")
                performance.onEngineThread {
                    val stateManager = performance.app.stateManager
                    assertFalse(stateManager.hasState(previous), "The last song's performance should be detached")
                    assertNull(previous.root.parent, "The last song's band should be taken off the scene")
                    assertTrue(
                        previousManagers.none(stateManager::hasState),
                        "None of the last song's managers should still be attached",
                    )
                    assertTrue(stateManager.hasState(next), "The next song's performance should be attached")
                    assertSame(performance.app.rootNode, next.root.parent, "The next song's band should be on the scene")
                    assertTrue(performance.managers.all(stateManager::hasState), "The next song's managers should be attached")
                }
                assertSame(transport, performance.transport, "Every song should play on the run's one transport")
                assertTrue(performance.output.isOpen, "The MIDI device should stay open between songs")
                assertEquals(0, performance.output.closeCount, "The MIDI device should not be closed between songs")
                assertEquals(0, performance.finishedReports, "The run should not finish before its last song")
            }

            assertEquals(names, performances.map(PerformanceManager::fileName), "Each song should be played in turn")
            assertEquals(listOf(0, 1, 2), performance.startedSongs, "Each song's start should be reported with its index")

            performance.playOutSong()

            assertEquals(1, performance.finishedReports, "The run should finish once, after its last song")
            assertEquals(listOf(0, 1, 2), performance.startedSongs, "No song should start after the last")
            assertEquals(1, performance.output.closeCount, "The MIDI device should be closed once, at the end")
            performance.throwIfEngineFailed()
        }
    }

    @Test
    @Spec("queue.never-loops")
    fun `a playlist of several songs never loops, even with looping on`() {
        val songs = listOf(MidiFixtures.singleProgram(program = PIANO), MidiFixtures.singleProgram(program = ORGAN))
        HeadlessPerformance.start(songs, isLooping = true).use { performance ->
            performance.playOutSong()
            assertEquals(listOf(0, 1), performance.startedSongs, "The first song should move on to the next, not loop")

            performance.playOutSong()
            assertEquals(1, performance.finishedReports, "The last song should end the run, not loop")
            performance.throwIfEngineFailed()
        }
    }

    private companion object {
        const val PIANO = 0
        const val ORGAN = 19
        const val VIOLIN = 40
    }
}
