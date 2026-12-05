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

package org.wysko.midis2jam2.midi.fluidsynth

import org.junit.jupiter.api.io.TempDir
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.session.OutputOpenException
import org.wysko.midis2jam2.session.SoundbankLoadException
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import java.io.File
import javax.sound.sampled.LineUnavailableException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.nanoseconds

/**
 * FluidSynth as a performance's output: it opens with GeneralUser GS or the chosen soundbank, shows the band as far
 * behind as its sound is heard, and when it can't open says why in words the user can act on. Played to a
 * [StillDevice], so no sound card is needed.
 */
class FluidSynthOutputTest {
    @TempDir
    lateinit var temporary: File

    private fun output(soundbank: String? = null, library: () -> FluidSynthApi = ::fluidSynthOrSkip) =
        FluidSynthOutput(soundbank, FluidSynthSettings(), library, openSink = ::StillDevice)

    @Test
    @Spec("synth.fluidsynth.timing", "soundbanks.desktop.default-general-user")
    fun `with no soundbank chosen it plays GeneralUser GS, and shows the band as far behind as it is heard`() {
        val transport = output().open(portCount = 2).makeTransport(MidiFixtures.empty(), TransportOptions())
        try {
            val buffer = (LiveAudio.BUFFER_FRAMES * 1_000_000_000L / FLUIDSYNTH_SAMPLE_RATE).nanoseconds
            assertEquals(buffer + LiveAudio.DEVICE_LAG + LiveAudio.LIMITER_LOOK_AHEAD, transport.visualOffset)
        } finally {
            transport.close()
        }
    }

    @Test
    fun `a song with several MIDI ports gets a synthesizer for each`() {
        val open = assertIs<FluidSynthOutput.Open>(output().open(portCount = 3))
        try {
            assertEquals(3, open.ports.size, "A song with 3 ports should have 3 ports to play on")
            assertEquals(3, open.ports.distinctDevices.size, "Each port should be a synthesizer of its own")
        } finally {
            open.close()
        }
    }

    @Test
    @Spec("soundbanks.desktop.built-in-synths")
    fun `a chosen soundbank is played`() {
        val copy = BundledSoundfont.file().copyTo(File(temporary, "Mine.sf2"))

        output(soundbank = copy.absolutePath).open(portCount = 1).close()
    }

    @Test
    fun `a chosen soundbank that's gone is reported by name`() {
        fluidSynthOrSkip()
        val failure = assertFailsWith<SoundbankLoadException> {
            output(soundbank = File(temporary, "Missing.sf2").absolutePath).open(portCount = 1)
        }

        assertEquals("Missing.sf2", failure.soundbank)
    }

    @Test
    @Spec("midi.devices.desktop.fluidsynth-unavailable")
    fun `if FluidSynth can't be loaded, it says so and suggests another device`() {
        val failure = assertFailsWith<OutputOpenException> {
            output(library = { throw FluidSynthUnavailableException("there is no FluidSynth for Plan 9 on mips.") })
                .open(portCount = 1)
        }

        assertEquals(
            "FluidSynth couldn't be started on this computer: there is no FluidSynth for Plan 9 on mips. " +
                "Choose Gervill or another MIDI device on the home tab.",
            failure.message,
        )
    }

    @Test
    fun `without a sound device, opening fails with the device's reason`() {
        fluidSynthOrSkip()
        val failure = assertFailsWith<LineUnavailableException> {
            FluidSynthOutput(null, FluidSynthSettings(), ::fluidSynthOrSkip) {
                throw LineUnavailableException("No sound device")
            }.open(portCount = 1)
        }

        assertEquals("No sound device", failure.message)
    }
}
