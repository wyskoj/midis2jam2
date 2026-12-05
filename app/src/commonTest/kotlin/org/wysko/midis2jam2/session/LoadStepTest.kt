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

package org.wysko.midis2jam2.session

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.testing.RecordingMidiDevice
import org.wysko.midis2jam2.testing.RecordingOutput
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.garbageSong
import org.wysko.midis2jam2.testing.song
import org.wysko.midis2jam2.testing.songFile
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The load step on its own, with no engine: which failures it reports, in what words, for which song, and what it
 * leaves open.
 *
 * Every failure of loading is explained in the app's own words, each kind with its own message, and a song that can't
 * be read is dropped rather than stopping the others, with the indexes of the songs that do load unshifted. These
 * tests protect the words and the rules; `BadSongsTest` checks the same through a run in the desktop shell. They need
 * no engine nor desktop, so they run on Android too.
 */
class LoadStepTest {

    private val failures = mutableListOf<SessionFailure>()

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a single file that can't be read is reported by name, without saying it is skipped`() {
        val run = load(garbageSong("broken.mid"))

        assertNull(run, "There is nothing to play, so no window should open")
        assertEquals(
            listOf(FailureKind.UnreadableSong to "The MIDI file \"broken.mid\" couldn't be read."),
            failures.map { it.kind to it.message },
            "A single file's own report is enough",
        )
        assertEquals(0, failures.single().songIndex, "The report should name the song's place in the request")
        assertNotNull(failures.single().cause, "The report should carry what went wrong")
    }

    @Test
    @Spec("queue.skips-unreadable-files", "app.failures.each-kind-has-own-message")
    fun `an unreadable song in a playlist is reported as skipped, and the others load with their own indexes`() {
        val run = load(readable("a.mid"), garbageSong("broken.mid"), readable("c.mid"))

        assertNotNull(run, "The readable songs should still load")
        assertEquals(listOf("a.mid", "c.mid"), run.songs.map { it.name })
        assertEquals(listOf(0, 2), run.songs.map { it.index }, "Indexes should keep referring to the request's positions")
        assertEquals(
            listOf(FailureKind.UnreadableSong to "The MIDI file \"broken.mid\" couldn't be read. It will be skipped."),
            failures.map { it.kind to it.message },
        )
        assertEquals(1, failures.single().songIndex, "The report should name the dropped song's place in the request")
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a playlist with nothing readable reports each song, then that none could be played`() {
        val run = load(garbageSong("one.mid"), garbageSong("two.mid"))

        assertNull(run, "There is nothing to play, so no window should open")
        assertEquals(
            listOf(
                FailureKind.UnreadableSong to "The MIDI file \"one.mid\" couldn't be read. It will be skipped.",
                FailureKind.UnreadableSong to "The MIDI file \"two.mid\" couldn't be read. It will be skipped.",
                FailureKind.NothingPlayable to "None of the songs could be played.",
            ),
            failures.map { it.kind to it.message },
        )
        assertEquals(listOf(0, 1, null), failures.map { it.songIndex })
    }

    @Test
    fun `a playlist ended during its load before any song was read doesn't say that none could be played`() {
        // The run is ended as soon as the first song has been reported, before the second is read.
        val run = load(garbageSong("broken.mid"), readable("b.mid"), goOn = { failures.isEmpty() })

        assertNull(run, "A load that was ended has nothing to open a window for")
        assertEquals(
            listOf(FailureKind.UnreadableSong to "The MIDI file \"broken.mid\" couldn't be read. It will be skipped."),
            failures.map { it.kind to it.message },
            "Nothing was played because the run was ended, not because none of the songs could be: only the song " +
                "that couldn't be read should be reported",
        )
    }

    @Test
    fun `the output is opened for the readable song that uses the most MIDI ports`() {
        val output = RecordingOutput()

        val run = load(
            garbageSong("broken.mid"),
            readable("one-port.mid"),
            songFile("two-ports.mid", twoPorts()),
            output = output,
        )

        assertNotNull(run)
        assertEquals(2, output.openedFor, "The output should be sized for the song with two ports")
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a device that can't be opened is reported by name`() {
        val device = RecordingMidiDevice().apply { failsToOpen = true }

        val run = load(readable("a.mid"), readable("b.mid"), output = RecordingOutput(device), midiDevice = "My Synth")

        assertNull(run, "There is nothing to play it on, so no window should open")
        assertEquals(
            listOf(FailureKind.Output to "The MIDI device \"My Synth\" couldn't be opened."),
            failures.map { it.kind to it.message },
        )
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `a soundbank that can't be loaded is reported as that, not as a device`() {
        val cause = IOException("not a soundbank")
        val output = PerformanceOutput { throw SoundbankLoadException("Big.sf2", cause) }

        val run = load(readable("a.mid"), output = output, midiDevice = "Test Synth")

        assertNull(run)
        assertEquals(
            listOf(FailureKind.Output to "The soundbank \"Big.sf2\" couldn't be loaded."),
            failures.map { it.kind to it.message },
        )
        assertTrue(failures.single().cause is SoundbankLoadException, "The cause should be what the output threw")
        assertSame(cause, failures.single().cause.cause)
    }

    @Test
    @Spec("app.failures.each-kind-has-own-message")
    fun `an output that says why it couldn't be opened is reported in its words, not as the device`() {
        val output = PerformanceOutput {
            throw OutputOpenException("The synthesizer couldn't be started for recording.", IOException("no stream"))
        }

        val run = load(readable("a.mid"), output = output, midiDevice = "My Synth")

        assertNull(run)
        assertEquals(
            listOf(FailureKind.Output to "The synthesizer couldn't be started for recording."),
            failures.map { it.kind to it.message },
            "A recording's synthesizer has nothing to do with the MIDI device the user plays on",
        )
    }

    private fun load(
        vararg songs: SongSource,
        output: PerformanceOutput = RecordingOutput(),
        midiDevice: String = "Test Synth",
        goOn: () -> Boolean = { true },
    ) = loadRun(
        LaunchRequest(
            songs = songs.toList(),
            config = PerformanceConfig(midiDevice = midiDevice),
            mode = PerformanceMode.Play,
            output = output,
            listener = object : SessionListener {},
        ),
        failures::add,
        goOn,
    )

    /** A song called [name] that can be read: a piano playing one note. */
    private fun readable(name: String) =
        songFile(name, song { track { channel(0) { note(60, duration = 1.quarter) } } })

    /** A piano note on each of two MIDI ports. */
    private fun twoPorts(): TimeBasedSequence = song {
        repeat(2) { port ->
            track {
                midiPort(port)
                channel(0) { note(60, duration = 1.quarter) }
            }
        }
    }
}
