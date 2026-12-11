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

package org.wysko.midis2jam2.renderer

import kotlinx.serialization.json.Json
import org.koin.core.context.startKoin
import org.wysko.midis2jam2.di.applicationModule
import org.wysko.midis2jam2.di.midiSystemModule
import org.wysko.midis2jam2.di.systemModule
import org.wysko.midis2jam2.di.uiModule
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.record.OfflineRecordingOutput
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.record.RecordingException
import org.wysko.midis2jam2.record.RecordingListener
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.starter.ShellOptions
import org.wysko.midis2jam2.starter.ShellRecording
import org.wysko.midis2jam2.starter.arrangeRequest
import org.wysko.midis2jam2.starter.launchSession
import org.wysko.midis2jam2.starter.playRequest
import org.wysko.midis2jam2.starter.songSource
import java.io.BufferedWriter
import java.io.File
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The renderer child: plays (or records, or arranges the stage for) the files of the bundle in its arguments in a session of its own, and tells
 * the parent process how it goes, one JSON [RendererMessage] a line on its standard output ([RendererReports]). The
 * parent's stop command, on its standard input, ends the session.
 */
fun main(args: Array<String>) {
    val protocol = System.out.bufferedWriter()
    installFatalErrorReporter(protocol)

    startKoin { modules(applicationModule, midiSystemModule, systemModule, uiModule) }
    val arguments = Base64.getDecoder().decode(args.first()).toString(Charsets.UTF_8)
    val bundle = Json.decodeFromString<RendererBundle>(arguments)
    val midiFiles = bundle.midiFiles.map { File(it) }
    val reports = RendererReports(protocol::send)

    when {
        midiFiles.isEmpty() -> reportNoFiles(protocol)
        bundle.recordOptions != null -> record(midiFiles.first(), bundle, bundle.recordOptions, reports)
        bundle.isArranging -> {
            val request = arrangeRequest(midiFiles.first(), bundle.config, reports)
            runSession(PerformanceSession(request), reports)
        }
        else -> runSession(PerformanceSession(playRequest(midiFiles, bundle.config, reports)), reports)
    }
}

/** Records [midiFile] (a playlist of one, in record mode), and waits for the video's outcome before finishing. */
private fun record(
    midiFile: File,
    bundle: RendererBundle,
    options: RecordOptions,
    reports: RendererReports,
) {
    // The recording's outcome is only known once the engine has shut down, after the session says it's finished.
    val outcome = CountDownLatch(1)
    val listener = object : RecordingListener {
        override fun onProgress(framesCaptured: Long, expectedFrames: Long) =
            reports.send(RendererMessage.recordProgress(framesCaptured, expectedFrames))

        override fun onFinished(file: File) {
            reports.send(RendererMessage.recordFinished(file.absolutePath))
            outcome.countDown()
        }

        override fun onCancelled() {
            reports.send(RendererMessage.recordCancelled())
            outcome.countDown()
        }

        override fun onFailed(exception: RecordingException) {
            reports.send(
                RendererMessage.error(
                    exception.message ?: "The recording failed.",
                    (exception.cause ?: exception).stackTraceToString()
                )
            )
            outcome.countDown()
        }
    }
    val output = OfflineRecordingOutput(
        soundbank = options.soundbankPath?.let(::File),
        preparation = DevicePreparationSettings.from(bundle.config.settings),
    )
    val session = PerformanceSession(
        LaunchRequest(
            songs = listOf(songSource(midiFile)),
            config = bundle.config,
            mode = PerformanceMode.Record,
            output = output,
            listener = reports,
        )
    )
    runSession(session, reports, ShellOptions(recording = ShellRecording(options, listener) { output.synthesizer })) {
        // Without a song, nothing was recorded, so there is no outcome to wait for.
        if (reports.hasSongStarted) outcome.await(RECORDING_OUTCOME_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }
}

/** How long to wait, after the engine stops, for a recording to be written or discarded. */
private const val RECORDING_OUTCOME_TIMEOUT_SECONDS = 60L

/**
 * Loads [session] and opens its window, if there is something to play, then waits for it to end, and for [outcome],
 * before sending finish. The parent's stop command ends the session.
 */
private fun runSession(
    session: PerformanceSession,
    reports: RendererReports,
    options: ShellOptions = ShellOptions(),
    outcome: () -> Unit = {},
) {
    watchParentCommands { session.end() }
    launchSession(session, options)
    reports.finishOnceEnded(outcome)
}

/** Writes [message] as one line; one message at a time, whichever thread sends it. */
private fun BufferedWriter.send(message: RendererMessage) = synchronized(this) {
    runCatching {
        write(Json.encodeToString(message))
        newLine()
        flush()
    }
    Unit
}

/** Calls [onStop] once the parent asks the renderer to stop, or goes away. */
private fun watchParentCommands(onStop: () -> Unit) {
    Thread {
        val reader = System.`in`.bufferedReader()
        while (true) {
            val line = runCatching { reader.readLine() }.getOrNull() ?: break
            val command = runCatching { Json.decodeFromString<RendererCommand>(line) }.getOrNull()
            if (command?.type == RendererCommand.STOP) break
        }
        onStop()
    }.apply {
        name = "parent-command-watcher"
        isDaemon = true
    }.start()
}

private fun reportNoFiles(protocol: BufferedWriter) {
    val cause = IllegalArgumentException("No MIDI files passed to the renderer!")
    protocol.send(RendererMessage.error(cause.message!!, cause.stackTraceToString()))
}

private fun installFatalErrorReporter(protocol: BufferedWriter) {
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        throwable.printStackTrace()
        protocol.send(
            RendererMessage.error(
                PerformanceSession.ENGINE_STOPPED,
                "Uncaught exception on thread \"${thread.name}\":\n${throwable.stackTraceToString()}"
            )
        )
        exitProcess(1)
    }
}
