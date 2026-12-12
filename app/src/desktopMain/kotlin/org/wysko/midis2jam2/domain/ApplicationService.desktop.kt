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

package org.wysko.midis2jam2.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.wysko.midis2jam2.midi.fluidsynth.FluidSynthLibrary
import org.wysko.midis2jam2.record.ProgressEstimator
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.record.Recorder
import org.wysko.midis2jam2.record.RecordingState
import org.wysko.midis2jam2.renderer.RendererBundle
import org.wysko.midis2jam2.renderer.RendererCommand
import org.wysko.midis2jam2.renderer.RendererMessage
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.starter.configuration.PerformanceConfigFactory
import org.wysko.midis2jam2.starter.arrangeRequest
import org.wysko.midis2jam2.starter.launchSession
import org.wysko.midis2jam2.starter.playRequest
import org.wysko.midis2jam2.util.isMacOs
import org.wysko.midis2jam2.util.logger
import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val PROCESS_EXIT_GRACE_SECONDS = 5L
private const val RENDERER_DEBUG_ENV = "MIDIS2JAM2_RENDERER_DEBUG"

/**
 * A developer switch: set (to anything but `0` or `false`), Windows and Linux play files and queues in the renderer
 * child, as macOS always does, so that path can be checked by hand without a Mac.
 */
private const val FORCE_RENDERER_ENV = "MIDIS2JAM2_FORCE_RENDERER"

actual class ApplicationService : KoinComponent, Recorder {
    private val errorLogService: ErrorLogService by inject()
    private val playbackHistoryStore: PlaybackHistoryStore by inject()
    private val reports by lazy { PerformanceReports(errorLogService, playbackHistoryStore) }
    private val run = PerformanceRun()
    actual val isApplicationRunning: StateFlow<Boolean>
        get() = run.isRunning

    override val isBusy: StateFlow<Boolean>
        get() = run.isRunning

    /** A performance has been asked for and hasn't started yet: see [PerformanceRun.isLoading]. */
    val isLoading: StateFlow<Boolean>
        get() = run.isLoading

    private val _recordingState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    override val recordingState: StateFlow<RecordingState>
        get() = _recordingState

    @Volatile
    private var recordingProcess: Process? = null
    private val progressEstimator = ProgressEstimator()

    /**
     * Recording always runs in a renderer process of its own, which is started with the flag offline audio needs and
     * can be stopped cleanly with [cancelRecording].
     */
    override fun startRecording(midiFile: File, options: RecordOptions, arrangementName: String?) {
        check(!run.isRunning.value) { "A performance is already running." }
        run.record()
        _recordingState.value = RecordingState.Rendering(progress = null)
        progressEstimator.reset()
        val bundle = encodeBundle(
            RendererBundle(
                midiFiles = listOf(midiFile.absolutePath),
                config = createConfig(isLooping = false, arrangementName = arrangementName),
                recordOptions = options,
            )
        )
        val process = launchRendererProcess(extraArgs = listOf(bundle))
        recordingProcess = process
        manageRendererProcess(process)
    }

    override fun cancelRecording() {
        val process = recordingProcess ?: return
        Thread({ stopRenderer(process) }, "renderer-stop").apply { isDaemon = true }.start()
    }

    actual fun startApplication(executionState: ExecutionState) =
        play(listOf(executionState.midiFile.file), createConfig(isLooping = executionState.isLooping))

    actual fun startQueueApplication(executionState: QueueExecutionState) =
        play(executionState.queue.map { it.file }, createConfig(isLooping = false))

    /**
     * Plays [files] in turn (one file, or a queue) with [config]. On macOS (or with the developer switch) a renderer
     * child plays them; otherwise a session in this process does, loading on a thread of its own, so the main window
     * stays responsive while a soundbank loads, and opening its window once loaded.
     *
     * Either way, the run is [isLoading] until its first song starts, each song that starts goes in History, failures
     * go to the error log, and the app is free to play again once the run has ended, window or not.
     */
    private fun play(files: List<File>, config: PerformanceConfig) {
        run.play()
        if (isMacOs() || isRendererForced()) {
            val bundle = encodeBundle(RendererBundle(midiFiles = files.map { it.absolutePath }, config))
            manageRendererProcess(launchRendererProcess(extraArgs = listOf(bundle)), files)
            return
        }
        val listener = reports.listenerFor(files, onSongStarted = run::songStarted, onFinished = run::ended)
        val session = PerformanceSession(playRequest(files, config, listener))
        Thread({ launchSession(session) }, "performance-load").start()
    }

    /**
     * Opens the stage for [midiFile] to be arranged: its whole band is shown at once, and nothing plays. It runs where a
     * performance would (see [play]), and is [isLoading][PerformanceRun.isLoading] until its band is shown, but it is
     * not a playback, so it never goes in History.
     */
    fun startArranging(arrangementName: String, midiFile: File) {
        check(!run.isRunning.value) { "A performance is already running." }
        run.play()
        val config = createConfig(isLooping = false, arrangementName = arrangementName)
        if (isMacOs() || isRendererForced()) {
            val bundle = encodeBundle(
                RendererBundle(midiFiles = listOf(midiFile.absolutePath), config = config, isArranging = true)
            )
            // No files are passed on, so the song starting doesn't put it in History.
            manageRendererProcess(launchRendererProcess(extraArgs = listOf(bundle)))
            return
        }
        val listener = reports.listenerFor(emptyList(), onSongStarted = run::songStarted, onFinished = run::ended)
        val session = PerformanceSession(arrangeRequest(midiFile, config, listener))
        Thread({ launchSession(session) }, "performance-load").start()
    }

    private fun isRendererForced(): Boolean =
        System.getenv(FORCE_RENDERER_ENV)?.trim()?.lowercase()?.let { it.isNotEmpty() && it != "0" && it != "false" }
            ?: false

    private fun manageRendererProcess(process: Process, files: List<File> = emptyList()) {
        val reportedResult = AtomicBoolean(false)

        val stdout = consumeLines("renderer-stdout", process.inputStream) { line ->
            when (val message = runCatching { Json.decodeFromString<RendererMessage>(line) }.getOrNull()) {
                null -> println(line)
                else -> handleRendererMessage(message, files, reportedResult)
            }
        }

        consumeLines("renderer-stderr", process.errorStream) { line -> System.err.println(line) }

        process.onExit().thenAccept { exited ->
            // The process can be seen to exit before its last messages have been read.
            stdout.join(PROCESS_EXIT_GRACE_SECONDS * 1000)
            if (!reportedResult.get()) {
                errorLogService.addError(
                    "The rendering process stopped unexpectedly",
                    "The renderer exited with code ${exited.exitValue()}"
                )
            }
            if (process === recordingProcess) {
                recordingProcess = null
                if (_recordingState.value is RecordingState.Rendering) {
                    _recordingState.value = RecordingState.Failed("The recording stopped unexpectedly.")
                }
            }
            run.ended()
        }

        Runtime.getRuntime().addShutdownHook(Thread { stopRenderer(process) })
    }

    /**
     * A song start and an error are [reports]'s to take in, and a song start and finish [run]'s too. An error doesn't
     * end the run (a queue skips a file it can't read and plays on): finish, or the process exiting, does.
     */
    private fun handleRendererMessage(
        message: RendererMessage,
        files: List<File>,
        reportedResult: AtomicBoolean,
    ) {
        reports.rendererMessage(message, files)
        run.rendererMessage(message)
        when (message.type) {
            RendererMessage.ERROR -> {
                reportedResult.set(true)
                if (_recordingState.value is RecordingState.Rendering) {
                    _recordingState.value = RecordingState.Failed(message.message ?: "The recording failed.")
                }
            }

            RendererMessage.FINISH -> reportedResult.set(true)

            RendererMessage.RECORD_PROGRESS -> {
                val frames = message.framesCaptured ?: return
                val expected = message.expectedFrames?.takeIf { it > 0 } ?: return
                val progress = (frames.toFloat() / expected).coerceIn(0f, 1f)
                _recordingState.value = RecordingState.Rendering(progress, progressEstimator.remaining(progress))
            }

            RendererMessage.RECORD_FINISHED -> {
                _recordingState.value = RecordingState.Finished(File(message.path ?: return))
            }

            RendererMessage.RECORD_CANCELLED -> {
                _recordingState.value = RecordingState.Cancelled
            }
        }
    }

    private fun stopRenderer(process: Process) {
        runCatching {
            process.outputStream.bufferedWriter().use { writer ->
                writer.write(Json.encodeToString(RendererCommand.stop()))
                writer.newLine()
                writer.flush()
            }
        }
        if (!process.waitFor(PROCESS_EXIT_GRACE_SECONDS, TimeUnit.SECONDS)) {
            process.destroy()
        }
    }

    private fun consumeLines(threadName: String, stream: InputStream, onLine: (String) -> Unit): Thread =
        Thread {
            runCatching { stream.bufferedReader().forEachLine(onLine) }
        }.apply {
            name = threadName
            isDaemon = true
            start()
        }

    private fun encodeBundle(rendererBundle: RendererBundle): String =
        Base64.getEncoder().encodeToString(Json.encodeToString(rendererBundle).encodeToByteArray())

    /** With the home tab's arrangement. */
    private fun createConfig(isLooping: Boolean): PerformanceConfig {
        val factory: PerformanceConfigFactory by inject()
        return factory.create(isLooping)
    }

    /** With [arrangementName], or no arrangement if it's `null`. */
    private fun createConfig(isLooping: Boolean, arrangementName: String?): PerformanceConfig {
        val factory: PerformanceConfigFactory by inject()
        return factory.create(isLooping, arrangementName)
    }

    private fun detectJavaExecutable(): String {
        val javaHome = System.getProperty("java.home") // works in both cases
        val bin = if (System.getProperty("os.name").contains("Windows", ignoreCase = true)) "java.exe" else "java"
        return "$javaHome/bin/$bin"
    }

    private fun detectRendererClasspath(): String {
        val cp = System.getProperty("java.class.path")
        return when {
            cp.contains("build") -> {
                // Likely running in IntelliJ or Gradle
                cp
            }
            else -> {
                // Likely running from install4j or packaged distribution
                val appHome = System.getProperty("install4j.appDir")
                    ?: File(".").absolutePath // fallback

                File(appHome).listFiles { f -> f.extension == "jar" }
                    ?.joinToString(File.pathSeparator) { it.absolutePath }
                    ?: error("Could not detect classpath")
            }
        }
    }

    private fun launchRendererProcess(
        mainClass: String = "org.wysko.midis2jam2.renderer.RendererMainKt",
        extraArgs: List<String> = emptyList(),
    ): Process {
        val javaExec = detectJavaExecutable()
        val classpath = detectRendererClasspath()

        val cmd = mutableListOf(javaExec)
        rendererDebugAgent()?.let { agent -> // must precede -cp when set
            cmd += agent
            logger().warn("Renderer debug agent enabled: $agent")
        }
        // The FluidSynth library chosen for this process, if chosen by property (the environment carries over anyway).
        System.getProperty(FluidSynthLibrary.OVERRIDE_PROPERTY)?.let { library ->
            cmd += "-D${FluidSynthLibrary.OVERRIDE_PROPERTY}=$library"
        }
        cmd += listOf("-cp", classpath, mainClass)
        cmd.addAll(extraArgs)

        return ProcessBuilder(cmd).start()
    }

    private fun rendererDebugAgent(): String? {
        val spec = System.getenv(RENDERER_DEBUG_ENV)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val suspend = if (spec.endsWith(":nosuspend")) "n" else "y"
        val port = spec.removeSuffix(":nosuspend")
        return "-agentlib:jdwp=transport=dt_socket,server=y,suspend=$suspend,address=127.0.0.1:$port"
    }
}
