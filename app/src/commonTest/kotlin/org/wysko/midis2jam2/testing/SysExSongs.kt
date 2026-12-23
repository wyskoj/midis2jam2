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

package org.wysko.midis2jam2.testing

import org.wysko.kmidi.midi.StandardMidiFile
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.TimeBasedSequence.Companion.toTimeBasedSequence
import org.wysko.kmidi.midi.builder.TrackBuilder
import org.wysko.kmidi.midi.builder.smf
import org.wysko.midis2jam2.midi.sysex.AnglePreset
import org.wysko.midis2jam2.midi.sysex.Axis
import org.wysko.midis2jam2.midi.sysex.CameraMessage
import org.wysko.midis2jam2.midi.sysex.CameraMode
import org.wysko.midis2jam2.midi.sysex.CameraView
import org.wysko.midis2jam2.midi.sysex.InstrumentMessage
import org.wysko.midis2jam2.midi.sysex.InstrumentTarget
import org.wysko.midis2jam2.midi.sysex.Lens
import org.wysko.midis2jam2.midi.sysex.StageMessage
import org.wysko.midis2jam2.midi.sysex.SysEx
import org.wysko.midis2jam2.midi.sysex.SysExMessage
import org.wysko.midis2jam2.midi.sysex.Transform
import org.wysko.midis2jam2.midi.sysex.Visibility

/** [message], sent [beat] quarter notes into a song. */
data class Cue(val beat: Int, val message: SysExMessage)

/**
 * Songs carrying midis2jam2 SysEx control messages (`docs/SYSEX.md`), built in code like `MidiFixtures`. Each plays
 * a band throughout so there's something on stage for the messages to act on.
 */
object SysExSongs {
    const val TICKS_PER_QUARTER = 96

    private const val PIANO = 0
    private const val CELESTA = 8
    private const val ELECTRIC_GRAND = 2
    private const val FINGERED_BASS = 33
    private const val ALTO_SAX = 65
    private const val DRUMS = 9

    // One message type each

    val stageDisplay = listOf(
        Cue(2, StageMessage.Display(Visibility.Hidden)),
        Cue(6, StageMessage.Display(Visibility.Normal)),
    )

    val backgroundColor = listOf(
        Cue(0, StageMessage.BackgroundColor(0x000000)),
        Cue(2, StageMessage.BackgroundColor(0xA146FF)),
        Cue(4, StageMessage.BackgroundColor(0xFFFFFF)),
        Cue(6, StageMessage.BackgroundColor(0x0080FF)),
    )

    val cameraModes = CameraMode.entries.mapIndexed { i, mode -> Cue(i * 2, CameraMessage.View(CameraView.Mode(mode))) }

    val cameraPresets = AnglePreset.entries.mapIndexed { i, preset -> Cue(i * 2, CameraMessage.View(CameraView.Preset(preset))) }

    val cameraSubject = listOf(
        Cue(0, CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(PIANO)))),
        Cue(4, CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(FINGERED_BASS)))),
        Cue(8, CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(ALTO_SAX)))),
    )

    val cameraMove = listOf(
        Cue(0, CameraMessage.View(CameraView.Mode(CameraMode.DeviceCam))),
    ) + Axis.entries.mapIndexed { i, axis -> Cue(1 + i, CameraMessage.Move(Transform(axis, if (i % 2 == 0) 10f else -15f))) }

    val cameraPanSpeed = listOf(
        Cue(0, CameraMessage.PanSpeed(0f)),
        Cue(1, CameraMessage.View(CameraView.Preset(AnglePreset.Keyboard))),
        Cue(3, CameraMessage.PanSpeed(1f)),
        Cue(4, CameraMessage.View(CameraView.Preset(AnglePreset.DrumKit))),
        Cue(6, CameraMessage.PanSpeed(64 / 127f)),
        Cue(7, CameraMessage.View(CameraView.Preset(AnglePreset.Stage))),
    )

    val cameraZoom = listOf(
        Cue(0, CameraMessage.Zoom(Lens.Wide, 1f)),
        Cue(2, CameraMessage.Zoom(Lens.Wide, 0f)),
        Cue(4, CameraMessage.Zoom(Lens.Long, 1f)),
        Cue(6, CameraMessage.Zoom(Lens.Long, 0f)),
    )

    /** Two pianos on channels 1 and 2 are instances 0 and 1. */
    val instrumentDisplay = listOf(
        Cue(0, InstrumentMessage.Display(0, PIANO, null, Visibility.Hidden)),
        Cue(2, InstrumentMessage.Display(0, PIANO, null, Visibility.Normal)),
        Cue(4, InstrumentMessage.Display(1, PIANO, 1, Visibility.Hidden)),
        Cue(6, InstrumentMessage.Display(1, PIANO, 1, Visibility.Normal)),
    )

    val instrumentVisualisation = listOf(
        Cue(0, InstrumentMessage.Visualisation(3, CELESTA, ELECTRIC_GRAND)),
        Cue(4, InstrumentMessage.Visualisation(3, CELESTA, CELESTA)),
    )

    val instrumentPosition = Axis.entries.mapIndexed { i, axis ->
        Cue(i, InstrumentMessage.Position(InstrumentTarget(PIANO), Transform(axis, 5f)))
    } + Cue(6, InstrumentMessage.Position(InstrumentTarget(PIANO, 1), Transform(Axis.X, -20f)))

    val instrumentScale = listOf(
        Cue(0, InstrumentMessage.Scale(InstrumentTarget(PIANO), 2f)),
        Cue(2, InstrumentMessage.Scale(InstrumentTarget(PIANO, 1), 0.5f)),
        Cue(4, InstrumentMessage.Scale(InstrumentTarget(PIANO), 1f)),
        Cue(6, InstrumentMessage.Scale(InstrumentTarget(PIANO, 1), 1f)),
    )

    /** A show opening: the stage and band appear, then the camera follows the soloist. */
    val showOpening = listOf(
        Cue(0, StageMessage.Display(Visibility.Hidden)),
        Cue(0, StageMessage.BackgroundColor(0x000000)),
        Cue(0, InstrumentMessage.Display(0, PIANO, null, Visibility.Hidden)),
        Cue(0, InstrumentMessage.Display(2, FINGERED_BASS, null, Visibility.Hidden)),
        Cue(0, CameraMessage.View(CameraView.Mode(CameraMode.DeviceCam))),
        Cue(2, StageMessage.Display(Visibility.Normal)),
        Cue(2, StageMessage.BackgroundColor(0x202040)),
        Cue(3, InstrumentMessage.Display(0, PIANO, null, Visibility.Normal)),
        Cue(3, CameraMessage.View(CameraView.Preset(AnglePreset.Keyboard))),
        Cue(4, InstrumentMessage.Display(2, FINGERED_BASS, null, Visibility.Normal)),
        Cue(4, CameraMessage.View(CameraView.Preset(AnglePreset.Bass))),
        Cue(6, CameraMessage.PanSpeed(32 / 127f)),
        Cue(6, CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(ALTO_SAX)))),
        Cue(8, CameraMessage.View(CameraView.Mode(CameraMode.AutoCamSmartNormal))),
    )

    /** Instruments rearranged and resized while the camera zooms and moves. */
    val rearrangedBand = listOf(
        Cue(0, CameraMessage.View(CameraView.Mode(CameraMode.DeviceCam))),
        Cue(0, InstrumentMessage.Position(InstrumentTarget(PIANO, 0), Transform(Axis.X, -10f))),
        Cue(0, InstrumentMessage.Position(InstrumentTarget(PIANO, 1), Transform(Axis.X, 10f))),
        Cue(1, InstrumentMessage.Position(InstrumentTarget(FINGERED_BASS), Transform(Axis.Yaw, 45f))),
        Cue(2, InstrumentMessage.Scale(InstrumentTarget(ALTO_SAX), 1.5f)),
        Cue(2, CameraMessage.Zoom(Lens.Long, 64 / 127f)),
        Cue(3, InstrumentMessage.Visualisation(3, CELESTA, ELECTRIC_GRAND)),
        Cue(4, CameraMessage.Move(Transform(Axis.Z, -30f))),
        Cue(5, StageMessage.BackgroundColor(0x112233)),
        Cue(6, CameraMessage.Zoom(Lens.Long, 0f)),
        Cue(6, InstrumentMessage.Scale(InstrumentTarget(ALTO_SAX), 1f)),
        Cue(7, InstrumentMessage.Display(9, 0, null, Visibility.Hidden)),
    )

    /** At least one of every message type, spread over the song. */
    val everyMessageType = listOf(
        Cue(0, StageMessage.Display(Visibility.Normal)),
        Cue(0, StageMessage.BackgroundColor(0x336699)),
        Cue(1, CameraMessage.View(CameraView.Mode(CameraMode.RotatingCam))),
        Cue(2, CameraMessage.View(CameraView.Preset(AnglePreset.Overhead))),
        Cue(3, CameraMessage.View(CameraView.MelodicSubject(InstrumentTarget(FINGERED_BASS)))),
        Cue(4, CameraMessage.Move(Transform(Axis.Pitch, -10f))),
        Cue(4, CameraMessage.PanSpeed(64 / 127f)),
        Cue(5, CameraMessage.Zoom(Lens.Wide, 95 / 127f)),
        Cue(6, InstrumentMessage.Display(1, PIANO, 1, Visibility.Hidden)),
        Cue(6, InstrumentMessage.Visualisation(3, CELESTA, PIANO)),
        Cue(7, InstrumentMessage.Position(InstrumentTarget(ALTO_SAX), Transform(Axis.Y, 3f))),
        Cue(7, InstrumentMessage.Scale(InstrumentTarget(FINGERED_BASS, 0), 1.25f)),
    )

    /** [cues] on the same track as the band. */
    fun song(cues: List<Cue>, bpm: Int = 120): TimeBasedSequence = smf {
        format = StandardMidiFile.Header.Format.Format0
        division = tpq(TICKS_PER_QUARTER)
        track {
            tempo(bpm)
            cues.forEach { sysEx(it) }
            band()
        }
    }.toFixture()

    /**
     * A format 1 file: [conductorCues] on a track of their own, and [bandCues] in among the notes on the band's
     * track, so the two interleave in time only once the tracks are merged.
     */
    fun songOnTwoTracks(conductorCues: List<Cue>, bandCues: List<Cue>, bpm: Int = 120): TimeBasedSequence = smf {
        format = StandardMidiFile.Header.Format.Format1
        division = tpq(TICKS_PER_QUARTER)
        track {
            tempo(bpm)
            conductorCues.forEach { sysEx(it) }
        }
        track {
            bandCues.forEach { sysEx(it) }
            band()
        }
    }.toFixture()

    /**
     * [cues], with SysEx that isn't ours or isn't valid around them: a GM reset, a GS reset, another non-commercial
     * device, and midis2jam2 messages that are malformed or from another version.
     */
    fun songAmongOtherSysEx(cues: List<Cue>, bpm: Int = 120): TimeBasedSequence = smf {
        format = StandardMidiFile.Header.Format.Format0
        division = tpq(TICKS_PER_QUARTER)
        track {
            tempo(bpm)
            sysex(fileData(0x7E, 0x7F, 0x09, 0x01, 0xF7), absoluteTime = 0)
            sysex(fileData(0x41, 0x10, 0x42, 0x12, 0x40, 0x00, 0x7F, 0x00, 0x41, 0xF7), absoluteTime = 0)
            cues.forEach { sysEx(it) }
            sysex(fileData(0x7D, 0x01, 0x02, 0x03, 0xF7), absoluteTime = 1 * TICKS_PER_QUARTER)
            sysex(fileData(0x7D, 0x4D, 0x32, 0x4A, 0x01, 0x00, 0x00, 0x05, 0xF7), absoluteTime = 2 * TICKS_PER_QUARTER)
            sysex(fileData(0x7D, 0x4D, 0x32, 0x4A, 0x02, 0x00, 0x00, 0x01, 0xF7), absoluteTime = 3 * TICKS_PER_QUARTER)
            sysex(fileData(0x7D, 0x4D, 0x32, 0x4A, 0x01, 0x00, 0x01, 0x05, 0xF7), absoluteTime = 4 * TICKS_PER_QUARTER)
            band()
        }
    }.toFixture()

    /** [cue]'s message as a file holds it: without its `F0`, which the file's event status stands for, but with its `F7`. */
    private fun TrackBuilder.sysEx(cue: Cue) {
        val data = SysEx.encode(cue.message)
        sysex(data.copyOfRange(1, data.size), absoluteTime = cue.beat * TICKS_PER_QUARTER)
    }

    private fun fileData(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    /**
     * Two pianos (channels 1 and 2), a bass (3), a celesta (4), an alto sax (5) and drums (10), playing for ten beats,
     * so every program the cues name is on stage.
     */
    private fun TrackBuilder.band() {
        fun part(channel: Int, program: Int, note: Int) = channel(channel) {
            program(program, absoluteTime = 0)
            repeat(10) { note(note, duration = TICKS_PER_QUARTER / 2, absoluteTime = it * TICKS_PER_QUARTER) }
        }
        part(0, PIANO, 60)
        part(1, PIANO, 67)
        part(2, FINGERED_BASS, 36)
        part(3, CELESTA, 72)
        part(4, ALTO_SAX, 65)
        channel(DRUMS) {
            repeat(10) { note(if (it % 2 == 0) 36 else 38, duration = TICKS_PER_QUARTER / 2, absoluteTime = it * TICKS_PER_QUARTER) }
        }
    }

    private fun StandardMidiFile.toFixture(): TimeBasedSequence = inPlayOrder().toTimeBasedSequence()
}
