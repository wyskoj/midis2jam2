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

package org.wysko.midis2jam2.record

import org.junit.jupiter.api.io.TempDir
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthRecordingSynthesizer
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthSettings
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthUnavailableException
import org.wysko.midis2jam2.midi.fluidsynth.fluidSynthOrSkip
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.session.OutputOpenException
import org.wysko.midis2jam2.session.SoundbankLoadException
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.Spec
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A recording's output, which the session opens and makes its transport on: the FluidSynth that renders the audio,
 * sized for the song's MIDI ports, and a transport that only keeps the time, a frame at a time, as the video's frames
 * go by. A transport that made sound, or kept the wall clock's time, would put the audio out of step.
 */
class OfflineRecordingOutputTest {
    @TempDir
    lateinit var temporary: File

    /**
     * FluidSynth without a soundbank: real, silent, and quick to make. The test is skipped here, before the output
     * opens, where there is no FluidSynth: inside, the skip would be reported as the output failing to open.
     */
    private fun output(preparation: DevicePreparationSettings = DevicePreparationSettings()): OfflineRecordingOutput {
        val api = fluidSynthOrSkip()
        return OfflineRecordingOutput(soundbank = null, preparation = preparation) { _, ports, settings ->
            FluidSynthRecordingSynthesizer(api, null, ports, settings)
        }
    }

    @Test
    fun `opening it makes the synthesizer for every MIDI port, and a frame-stepped transport that starts paused`() {
        val output = output()
        val open = output.open(portCount = 2)
        try {
            assertEquals(2, output.synthesizer.ports.size, "The synthesizer should play each of the song's MIDI ports")

            val transport = open.makeTransport(MidiFixtures.singleProgram(0), TransportOptions(startsPaused = true))
            assertIs<FrameSteppedTransport>(transport, "A recording's transport should move a frame at a time")
            assertFalse(transport.isPlaying, "The transport should start paused, as the session asks")
            transport.close()
        } finally {
            output.synthesizer.close()
        }
    }

    @Test
    fun `closing the run's transport closes the synthesizer`() {
        val output = output()
        val transport = output.open(portCount = 1)
            .makeTransport(MidiFixtures.singleProgram(0), TransportOptions(startsPaused = true))
        try {
            transport.close()

            assertFalse(
                output.synthesizer.isOpen,
                "The session only closes the run's transport, and closing it should close the synthesizer too",
            )
        } finally {
            output.synthesizer.close()
        }
    }

    @Test
    fun `closing the output before its transport is made closes the synthesizer`() {
        val output = output()

        output.open(portCount = 1).close()

        assertFalse(output.synthesizer.isOpen, "A run ended before its transport was made should close the synthesizer")
    }

    @Test
    @Spec("record.audio.fluidsynth", "soundbanks.desktop.default-general-user")
    fun `with no soundbank chosen, a recording is rendered by FluidSynth playing GeneralUser GS`() {
        fluidSynthOrSkip()
        val output = OfflineRecordingOutput(soundbank = null, preparation = DevicePreparationSettings())
        output.open(portCount = 1)
        try {
            assertIs<FluidSynthRecordingSynthesizer>(output.synthesizer, "Recordings should be rendered by FluidSynth")
            output.synthesizer.queue(MidiFixtures.singleProgram(0, noteCount = 1))
            val audio = ShortArray(48_000 * 2)
            output.synthesizer.read(audio, audio.size)

            assertTrue(audio.any { abs(it.toInt()) > 500 }, "GeneralUser GS's piano should be heard")
        } finally {
            output.synthesizer.close()
        }
    }

    @Test
    fun `the synthesizer's effects are on or off as the user's settings have them`() {
        var settings: FluidSynthSettings? = null
        val output = OfflineRecordingOutput(null, DevicePreparationSettings(isReverbOn = false, isChorusOn = true)) {
            _, ports, chosen ->
            settings = chosen
            quietRecordingSynthesizer(ports)
        }

        output.open(portCount = 1).close()

        assertEquals(FluidSynthSettings(reverb = false, chorus = true), settings)
    }

    @Test
    fun `a soundbank that can't be read is blamed, by name`() {
        fluidSynthOrSkip()
        val broken = File(temporary, "Broken.sf2").apply { writeText("not a soundbank") }

        val failure = assertFailsWith<SoundbankLoadException> {
            OfflineRecordingOutput(broken, DevicePreparationSettings()).open(portCount = 1)
        }

        assertEquals("Broken.sf2", failure.soundbank)
    }

    @Test
    @Spec("midi.devices.desktop.fluidsynth-unavailable")
    fun `if FluidSynth can't be started, the recording says so`() {
        val output = OfflineRecordingOutput(null, DevicePreparationSettings()) { _, _, _ ->
            throw FluidSynthUnavailableException("there is no FluidSynth for Plan 9 on mips.")
        }

        val failure = assertFailsWith<OutputOpenException> { output.open(portCount = 1) }

        assertEquals(
            "Recording needs FluidSynth, which couldn't be started on this computer: " +
                "there is no FluidSynth for Plan 9 on mips.",
            failure.message,
        )
    }
}
