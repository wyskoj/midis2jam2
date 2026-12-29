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

package org.wysko.midis2jam2.ui

import com.russhwolf.settings.PropertiesSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import org.wysko.midis2jam2.domain.settings.PreferenceBackedSettingsRepository
import org.wysko.midis2jam2.domain.settings.SettingsRepository
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.record.RecordTabPersistor
import org.wysko.midis2jam2.record.RecordTabState
import org.wysko.midis2jam2.record.Recorder
import org.wysko.midis2jam2.record.RecordingState
import org.wysko.midis2jam2.record.VideoEncoderType
import org.wysko.midis2jam2.record.VideoQuality
import org.wysko.midis2jam2.record.VideoResolution
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.ui.record.RecordTabModel
import org.wysko.midis2jam2.ui.settings.SettingsModel
import java.io.File
import java.util.Properties
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * The record tab: choosing a song and how to record it.
 *
 * Most of what it promises is about defaults - where the video goes, what it remembers - which are easy to break
 * without noticing, because the tab still works, just less helpfully.
 */
class RecordTabModelTest {
    private val store = PropertiesSettings(Properties())
    private val recorder = FakeRecorder()
    private val arrangementsDirectory = createTempDirectory("arrangements").toFile()
    private val arrangements = ArrangementLibrary(arrangementsDirectory)

    @BeforeTest
    fun startGraph() {
        startKoin {
            modules(
                module {
                    single<SettingsRepository> {
                        PreferenceBackedSettingsRepository(PropertiesSettings(Properties()))
                    }
                    single { SettingsModel(get()) }
                }
            )
        }
    }

    @AfterTest
    fun stopGraph() {
        stopKoin()
        arrangementsDirectory.deleteRecursively()
    }

    @Test
    fun `recording uses the chosen arrangement, or none`() {
        arrangements.create("Live")
        val model = newModel()
        model.setMidiFile(File("/music/song.mid"))

        model.startRecording()
        model.setSelectedArrangement("Live")
        model.startRecording()
        model.setSelectedArrangement(null)
        model.startRecording()

        assertEquals(listOf(null, "Live", null), recorder.started.map { it.third })
    }

    @Test
    fun `the chosen arrangement is remembered for next time`() = runTest {
        arrangements.create("Live")
        newModel().setSelectedArrangement("Live")

        assertEquals("Live", newModel().selectedArrangement.first())
    }

    @Test
    fun `an arrangement that has since been deleted counts as none`() = runTest {
        arrangements.create("Live")
        newModel().setSelectedArrangement("Live")
        File(arrangementsDirectory, "Live${ArrangementLibrary.SUFFIX}").delete()

        val model = newModel()
        model.setMidiFile(File("/music/song.mid"))
        model.startRecording()

        assertNull(model.selectedArrangement.first())
        assertNull(recorder.started.single().third)
    }

    @Test
    fun `an arrangement made elsewhere can be chosen without reopening the tab`() {
        val model = newModel()
        assertEquals(emptyList(), model.arrangements.value)

        arrangements.create("Live")

        assertEquals(listOf("Live"), model.arrangements.value)
    }

    @Test
    @Spec("record.tab.output-default")
    fun `the video goes beside the MIDI file with the same name`() {
        val model = newModel()

        model.setMidiFile(File("/music/song.mid"))

        assertEquals(File("/music/song.mp4").absoluteFile, model.outputFile.value?.absoluteFile)
    }

    @Test
    @Spec("record.tab.output-default")
    fun `a chosen location sticks when the MIDI file changes`() {
        val model = newModel()
        model.setMidiFile(File("/music/song.mid"))

        model.setOutputFile(File("/videos/mine"))
        model.setMidiFile(File("/music/other.mid"))

        assertEquals(File("/videos/mine.mp4"), model.outputFile.value, "An extension should be added, too")
    }

    @Test
    @Spec("record.tab.record-requires-song")
    fun `record needs a MIDI file and nothing else running`() = runTest {
        val model = newModel()
        assertFalse(model.isRecordEnabled.first(), "Nothing to record yet")

        model.setMidiFile(midiFile())
        model.songInfo.first { it != null }
        assertTrue(model.isRecordEnabled.first())

        recorder.isBusy.value = true
        assertFalse(model.isRecordEnabled.first(), "Something else is already running")
    }

    @Test
    @Spec("record.tab.song-length")
    fun `the chosen song's length is shown`() = runTest {
        val model = newModel()

        model.setMidiFile(midiFile())
        val info = model.songInfo.first { it != null }!!

        assertTrue(info.isReadable)
        assertEquals(500.milliseconds, info.duration, "One quarter note at 120 BPM")
    }

    @Test
    @Spec("record.tab.unreadable-file")
    fun `a file that isn't MIDI can't be recorded, and says so`() = runTest {
        val model = newModel()
        val garbage = File.createTempFile("garbage", ".mid").apply {
            deleteOnExit()
            writeText("this is not a MIDI file")
        }

        model.setMidiFile(garbage)
        val info = model.songInfo.first { it != null }!!

        assertFalse(info.isReadable)
        assertFalse(model.isRecordEnabled.first(), "Record should stay disabled for an unreadable file")
    }

    @Test
    fun `recording asks for exactly what was chosen`() {
        val model = newModel()
        model.setMidiFile(File("/music/song.mid"))
        model.selectPreset(VideoResolution.HD)
        model.setFps(30)
        model.setQuality(VideoQuality.Low)
        model.setSoundbank(File("/banks/nice.sf2"))

        model.startRecording()

        val (midi, options, _) = recorder.started.single()
        assertEquals(File("/music/song.mid"), midi)
        assertEquals(1280 to 720, options.width to options.height)
        assertEquals(30, options.fps)
        assertEquals(VideoQuality.Low, options.quality)
        assertEquals(File("/banks/nice.sf2").absolutePath, options.soundbankPath)
    }

    @Test
    @Spec("record.tab.remembers-choices")
    fun `choices are remembered for next time`() {
        val bank = File.createTempFile("bank", ".sf2").apply { deleteOnExit() }
        newModel().apply {
            setWidth("1080")
            setHeight("1920")
            setFps(30)
            setQuality(VideoQuality.Low)
            setEncoder(VideoEncoderType.Software)
            setSoundbank(bank)
        }

        val reopened = newModel()

        assertEquals("1080" to "1920", reopened.width.value to reopened.height.value, "A size of one's own, too")
        assertEquals(30, reopened.fps.value)
        assertEquals(VideoQuality.Low, reopened.quality.value)
        assertEquals(VideoEncoderType.Software, reopened.encoder.value)
        assertEquals(bank, reopened.soundbank.value)
    }

    @Test
    fun `a quality only the command line offers falls back to the tab's default`() {
        RecordTabPersistor(store).save(RecordTabState(fps = 240, quality = VideoQuality.Maximum))

        val model = newModel()

        assertEquals(240, model.fps.value, "Every frame rate is offered on the tab")
        assertEquals(VideoQuality.High, model.quality.value)
    }

    @Test
    @Spec("record.tab.soundbank-choice")
    fun `a soundbank is only offered with some to choose from`() = runTest {
        assertFalse(newModel().isSoundbankChoiceShown.first(), "With none added in settings, there's only the default")

        val bank = File.createTempFile("bank", ".sf2").apply { deleteOnExit() }
        newModel().setSoundbank(bank)
        assertTrue(newModel().isSoundbankChoiceShown.first(), "One chosen before can still be changed back")

        newModel().setSoundbank(null)
        GlobalContext.get().get<SettingsRepository>().update { settings ->
            settings.copy(
                playbackSettings = settings.playbackSettings.copy(
                    soundbanksSettings = settings.playbackSettings.soundbanksSettings.copy(soundbanks = listOf(bank.path))
                )
            )
        }
        assertTrue(newModel().isSoundbankChoiceShown.first(), "With some added in settings, there's a choice")
    }

    @Test
    fun `a remembered soundbank that has since been deleted is forgotten`() {
        newModel().setSoundbank(File("/does/not/exist.sf2"))

        assertNull(newModel().soundbank.value)
    }

    @Test
    @Spec("record.tab.any-size")
    fun `any size can be typed in, and the presets fill it in`() = runTest {
        val model = newModel()
        model.setMidiFile(File("/music/song.mid"))

        model.selectPreset(VideoResolution.Uhd)
        assertEquals("3840" to "2160", model.width.value to model.height.value, "A preset fills in both dimensions")
        assertEquals(VideoResolution.Uhd, model.selectedPreset.first(), "The preset the size matches is shown as chosen")

        model.setWidth("1080")
        model.setHeight("1920")
        assertNull(model.selectedPreset.first(), "A size of one's own matches no preset")
        model.startRecording()
        val (_, options, _) = recorder.started.single()
        assertEquals(1080 to 1920, options.width to options.height, "The typed size is what's recorded")

        model.setWidth("1280")
        model.setHeight("720")
        assertEquals(VideoResolution.HD, model.selectedPreset.first(), "Typing a preset's size chooses it")
    }

    @Test
    @Spec("record.tab.size-limits")
    fun `a size that can't be recorded is flagged, can't be recorded and isn't remembered`() = runTest {
        val model = newModel()
        model.setMidiFile(midiFile())
        model.songInfo.first { it != null }
        model.setWidth("1080")
        model.setHeight("1920")
        assertTrue(model.isRecordEnabled.first())

        for ((width, height) in listOf("1081" to "1920", "64" to "1920", "1080" to "8000", "" to "1920")) {
            model.setWidth(width)
            model.setHeight(height)
            assertFalse(
                model.isWidthValid.first() && model.isHeightValid.first(),
                "Sizes must be even numbers from 128 to 7680, but ${width}x$height was accepted",
            )
            assertFalse(model.isRecordEnabled.first(), "Record should be disabled for ${width}x$height")
            assertNull(model.recordOptions(), "Nothing should be recorded at ${width}x$height")
        }
        assertEquals(
            "1080" to "1920",
            newModel().let { it.width.value to it.height.value },
            "The last size that could be recorded should be remembered, not a wrong one",
        )
    }

    @Test
    fun `only digits are kept, four at most`() {
        val model = newModel()

        model.setWidth("1 9a2-0")
        model.setHeight("108000")

        assertEquals("1920" to "1080", model.width.value to model.height.value)
    }

    @Test
    fun `a size remembered as a preset, before any size could be recorded, is kept`() {
        store.putString("record_tab_state", """{"resolution":"HD","fps":30}""")

        val model = newModel()

        assertEquals("1280" to "720", model.width.value to model.height.value)
        assertEquals(30, model.fps.value)
    }

    /** A real, minimal MIDI file: one quarter note at 120 BPM, so it plays for half a second. */
    private fun midiFile(): File {
        val track = byteArrayOf(
            0x00, 0xFF, 0x51, 0x03, 0x07, 0xA1, 0x20, // tempo: 500,000 us per quarter
            0x00, 0x90, 0x3C, 0x64, // note on
            0x83, 0x60, 0x80, 0x3C, 0x00, // 480 ticks later, note off
            0x00, 0xFF, 0x2F, 0x00, // end of track
        )
        val header = byteArrayOf(0x4D, 0x54, 0x68, 0x64, 0, 0, 0, 6, 0, 0, 0, 1, 0x01, 0xE0) // MThd, format 0, 480 tpq
        val trackHeader = byteArrayOf(0x4D, 0x54, 0x72, 0x6B, 0, 0, 0, track.size.toByte())
        return File.createTempFile("song", ".mid").apply {
            deleteOnExit()
            writeBytes(header + trackHeader + track)
        }
    }

    private fun byteArrayOf(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun newModel() = RecordTabModel(recorder, RecordTabPersistor(store), arrangements)

    private class FakeRecorder : Recorder {
        override val isBusy = MutableStateFlow(false)
        override val recordingState: StateFlow<RecordingState> = MutableStateFlow(RecordingState.Idle)
        val started = mutableListOf<Triple<File, RecordOptions, String?>>()

        override fun startRecording(midiFile: File, options: RecordOptions, arrangementName: String?) {
            started += Triple(midiFile, options, arrangementName)
        }

        override fun cancelRecording() = Unit
    }
}
