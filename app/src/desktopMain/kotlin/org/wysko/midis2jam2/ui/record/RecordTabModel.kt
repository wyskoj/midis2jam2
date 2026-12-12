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

package org.wysko.midis2jam2.ui.record

import androidx.compose.runtime.Composable
import cafe.adriel.voyager.core.model.ScreenModel
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.PickerResultLauncher
import io.github.vinceglb.filekit.dialogs.compose.SaverResultLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.wysko.kmidi.midi.reader.StandardMidiFileReader
import org.wysko.kmidi.midi.reader.readFile
import org.wysko.midis2jam2.arrange.ArrangementLibrary
import org.wysko.midis2jam2.domain.BackgroundWarning
import org.wysko.midis2jam2.domain.computeBackgroundWarning
import org.wysko.midis2jam2.midi.search.MIDI_FILE_EXTENSIONS
import org.wysko.midis2jam2.midi.toPerformanceSequence
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.record.RecordTabPersistor
import org.wysko.midis2jam2.record.RecordTabState
import org.wysko.midis2jam2.record.Recorder
import org.wysko.midis2jam2.record.RecordingState
import org.wysko.midis2jam2.record.VideoEncoderType
import org.wysko.midis2jam2.record.VideoQuality
import org.wysko.midis2jam2.record.VideoResolution
import org.wysko.midis2jam2.ui.settings.SettingsModel
import java.io.File
import kotlin.time.Duration

/**
 * The record tab: pick a MIDI file and how to record it, and record it to video.
 *
 * The video's size is whatever is typed for its [width] and [height]; the [presets] are shortcuts that fill both in.
 * Any size within [RecordOptions]' limits can be recorded on any screen.
 */
class RecordTabModel(
    private val recorder: Recorder,
    private val persistor: RecordTabPersistor,
    private val arrangementLibrary: ArrangementLibrary,
) : ScreenModel, KoinComponent {
    /** The shortcuts for common sizes. */
    val presets: List<VideoResolution> = VideoResolution.entries

    /** The frame rates offered here. */
    val frameRates: List<Int> = RecordOptions.FRAME_RATES

    /** The qualities offered here. `Maximum` is left to the command line; `High` already looks lossless. */
    val qualities: List<VideoQuality> = listOf(VideoQuality.Low, VideoQuality.Medium, VideoQuality.High)

    private val saved = persistor.load()

    // Its own scope rather than Voyager's screenModelScope: that one is shared by every screen model created outside
    // a screen, and binds to whatever main dispatcher exists when it's first made.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _midiFile = MutableStateFlow<File?>(null)
    val midiFile: StateFlow<File?>
        get() = _midiFile

    private val _songInfo = MutableStateFlow<SongInfo?>(null)

    /** What's known about the chosen MIDI file, or `null` while it's being read (or none is chosen). */
    val songInfo: StateFlow<SongInfo?>
        get() = _songInfo

    private val _outputFile = MutableStateFlow<File?>(null)

    /** Where the video will be saved: beside the MIDI file, unless somewhere else has been chosen. */
    val outputFile: StateFlow<File?>
        get() = _outputFile
    private var isOutputFileChosen = false

    private val _width = MutableStateFlow(saved.width.toString())

    /** The video's width as typed: only digits, but not necessarily a size that can be recorded ([isWidthValid]). */
    val width: StateFlow<String>
        get() = _width

    private val _height = MutableStateFlow(saved.height.toString())

    /** The video's height as typed, like [width]. */
    val height: StateFlow<String>
        get() = _height

    /** Whether [width] can be recorded: an even number within [RecordOptions]' limits. */
    val isWidthValid: Flow<Boolean> = _width.map(::isValidDimension)

    /** Whether [height] can be recorded, like [isWidthValid]. */
    val isHeightValid: Flow<Boolean> = _height.map(::isValidDimension)

    /** The preset the typed size matches, or `null` for any other size (or one that can't be recorded). */
    val selectedPreset: Flow<VideoResolution?> = combine(_width, _height) { width, height ->
        val w = width.toIntOrNull() ?: return@combine null
        val h = height.toIntOrNull() ?: return@combine null
        VideoResolution.of(w, h)
    }

    private val _fps = MutableStateFlow(saved.fps.takeIf { it in frameRates } ?: DEFAULT_FPS)
    val fps: StateFlow<Int>
        get() = _fps

    private val _quality = MutableStateFlow(saved.quality.takeIf { it in qualities } ?: VideoQuality.High)
    val quality: StateFlow<VideoQuality>
        get() = _quality

    /** The encoders offered here. */
    val encoders: List<VideoEncoderType> = VideoEncoderType.entries

    private val _encoder = MutableStateFlow(saved.encoder)
    val encoder: StateFlow<VideoEncoderType>
        get() = _encoder

    private val _encoderAvailability = MutableStateFlow<Map<VideoEncoderType, Boolean>>(emptyMap())

    /**
     * Which encoders work on this computer, as they're found out. An encoder missing from the map hasn't been tried
     * yet.
     */
    val encoderAvailability: StateFlow<Map<VideoEncoderType, Boolean>>
        get() = _encoderAvailability

    /** The encoder [VideoEncoderType.Automatic] will use, once known. */
    val automaticEncoder: Flow<VideoEncoderType?> = _encoderAvailability.map { availability ->
        val hardware = VideoEncoderType.HARDWARE
        if (hardware.any { it !in availability }) null else hardware.firstOrNull { availability[it] == true }
            ?: VideoEncoderType.Software
    }

    private val _soundbank = MutableStateFlow(saved.soundbank?.let(::File)?.takeIf { it.exists() })

    /** The soundbank the audio is rendered with, or `null` for GeneralUser GS. */
    val soundbank: StateFlow<File?>
        get() = _soundbank

    /** The soundbanks configured in settings. */
    val soundbanks: Flow<List<File>> = run {
        val settings: SettingsModel by inject()
        settings.appSettings.map { it.playbackSettings.soundbanksSettings.soundbanks.map(::File) }
    }

    /** The arrangements that can be recorded with. */
    val arrangements: StateFlow<List<String>>
        get() = arrangementLibrary.names

    private val _selectedArrangement = MutableStateFlow(saved.arrangement)

    /** The arrangement to record with, or `null` for none; one that no longer exists counts as none. */
    val selectedArrangement: Flow<String?> =
        combine(_selectedArrangement, arrangementLibrary.names) { name, names -> name?.takeIf { it in names } }

    /**
     * Whether to offer a choice of soundbank: only with some added in settings, since otherwise the default is the
     * only one, or with one chosen before, so it can be changed back.
     */
    val isSoundbankChoiceShown: Flow<Boolean> =
        combine(soundbanks, _soundbank) { banks, chosen -> banks.isNotEmpty() || chosen != null }

    /** A problem with the configured background worth warning about before recording, if there is one. */
    val backgroundWarning: Flow<BackgroundWarning?> = run {
        val settings: SettingsModel by inject()
        settings.appSettings.map { computeBackgroundWarning(it.backgroundSettings) }
    }

    val recordingState: StateFlow<RecordingState>
        get() = recorder.recordingState

    /** Whether there is everything needed to record, at a size that can be recorded, and nothing else is running. */
    val isRecordEnabled: Flow<Boolean>
        get() = combine(
            combine(_midiFile, _outputFile, _songInfo) { midi, output, song ->
                midi != null && output != null && song?.isReadable == true
            },
            combine(_width, _height) { width, height -> size(width, height) != null },
            recorder.isBusy,
        ) { hasSong, isSizeValid, isBusy -> hasSong && isSizeValid && !isBusy }

    init {
        arrangementLibrary.refresh()
        scope.launch {
            VideoEncoderType.entries.forEach { type ->
                val isAvailable = type.isAvailable()
                _encoderAvailability.value += type to isAvailable
            }
        }
    }

    fun setMidiFile(file: File) {
        _midiFile.value = file
        _songInfo.value = null
        scope.launch {
            val settings: SettingsModel by inject()
            val info = runCatching {
                val sequence = StandardMidiFileReader().readFile(file).toPerformanceSequence(settings.appSettings.value)
                SongInfo(sequence.duration, isReadable = true)
            }.getOrElse { SongInfo(duration = null, isReadable = false) }
            // Another file may have been chosen while this one was being read.
            if (_midiFile.value == file) _songInfo.value = info
        }
        if (!isOutputFileChosen) {
            _outputFile.value = File(file.absoluteFile.parentFile, "${file.nameWithoutExtension}.mp4")
        }
    }

    fun setOutputFile(file: File) {
        _outputFile.value = if (file.extension.equals("mp4", ignoreCase = true)) file else File("${file.path}.mp4")
        isOutputFileChosen = true
    }

    fun setSelectedArrangement(arrangement: String?) {
        _selectedArrangement.value = arrangement
        save()
    }

    /** Fills in the width and height with [preset]'s. */
    fun selectPreset(preset: VideoResolution) {
        _width.value = preset.width.toString()
        _height.value = preset.height.toString()
        save()
    }

    /** Takes the width as typed, keeping only its digits (at most four: no size that can be recorded has more). */
    fun setWidth(text: String) {
        _width.value = digitsOf(text)
        save()
    }

    /** Takes the height as typed, like [setWidth]. */
    fun setHeight(text: String) {
        _height.value = digitsOf(text)
        save()
    }

    fun setFps(fps: Int) {
        require(fps in RecordOptions.FRAME_RATES) { "Unsupported frame rate $fps" }
        _fps.value = fps
        save()
    }

    fun setQuality(quality: VideoQuality) {
        _quality.value = quality
        save()
    }

    fun setEncoder(encoder: VideoEncoderType) {
        _encoder.value = encoder
        save()
    }

    fun setSoundbank(soundbank: File?) {
        _soundbank.value = soundbank
        save()
    }

    /** The options a recording started now would use, or `null` without an output file or a size that can be recorded. */
    fun recordOptions(): RecordOptions? {
        val output = _outputFile.value ?: return null
        val (width, height) = size(_width.value, _height.value) ?: return null
        return RecordOptions(
            outputPath = output.absolutePath,
            width = width,
            height = height,
            fps = _fps.value,
            quality = _quality.value,
            encoder = _encoder.value,
            soundbankPath = _soundbank.value?.absolutePath,
        )
    }

    fun startRecording() {
        val midi = checkNotNull(_midiFile.value) { "No MIDI file selected." }
        val options = checkNotNull(recordOptions()) { "No output file selected, or the size can't be recorded." }
        val arrangement = _selectedArrangement.value?.takeIf { it in arrangementLibrary.names.value }
        recorder.startRecording(midi, options, arrangement)
    }

    fun cancelRecording() {
        recorder.cancelRecording()
    }

    override fun onDispose() {
        scope.cancel()
    }

    @Composable
    fun midiFilePicker(): PickerResultLauncher = rememberFilePickerLauncher(
        mode = FileKitMode.Single,
        type = FileKitType.File(MIDI_FILE_EXTENSIONS),
        dialogSettings = FileKitDialogSettings(title = "Select MIDI file"),
    ) { file -> file?.let { setMidiFile(it.file) } }

    @Composable
    fun outputFilePicker(): SaverResultLauncher = rememberFileSaverLauncher(
        FileKitDialogSettings(title = "Save video as")
    ) { file -> file?.let { setOutputFile(it.file) } }

    /** Remembers the choices; a size that can't be recorded isn't remembered, so the last one that could be stands. */
    private fun save() {
        val saved = persistor.load()
        val (width, height) = size(_width.value, _height.value) ?: (saved.width to saved.height)
        persistor.save(
            RecordTabState(
                width = width,
                height = height,
                fps = _fps.value,
                quality = _quality.value,
                encoder = _encoder.value,
                soundbank = _soundbank.value?.absolutePath,
                arrangement = _selectedArrangement.value,
            )
        )
    }

    private companion object {
        const val DEFAULT_FPS = 60

        /** The most digits a dimension can have: [RecordOptions.MAX_DIMENSION] has four. */
        const val MAX_DIGITS = 4

        fun digitsOf(text: String): String = text.filter(Char::isDigit).take(MAX_DIGITS)

        fun isValidDimension(text: String): Boolean = text.toIntOrNull()?.let(RecordOptions::isValidDimension) == true

        /** The size typed, if it can be recorded. */
        fun size(width: String, height: String): Pair<Int, Int>? =
            if (isValidDimension(width) && isValidDimension(height)) width.toInt() to height.toInt() else null
    }
}

/**
 * What's known about a MIDI file chosen for recording.
 *
 * @property duration How long the song plays, or `null` if the file couldn't be read.
 * @property isReadable Whether the file could be read as MIDI at all.
 */
data class SongInfo(val duration: Duration?, val isReadable: Boolean)
