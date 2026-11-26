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
import org.wysko.kmidi.midi.reader.StandardMidiFileReader
import org.wysko.kmidi.midi.reader.readFile
import org.wysko.midis2jam2.di.applicationModule
import org.wysko.midis2jam2.di.midiSystemModule
import org.wysko.midis2jam2.di.systemModule
import org.wysko.midis2jam2.di.uiModule
import org.wysko.midis2jam2.midi.portCount
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.TransportOptions
import org.wysko.midis2jam2.midi.transport.prepareAtOnce
import org.wysko.midis2jam2.midi.toPerformanceSequence
import org.wysko.midis2jam2.record.OfflineSynthesizer
import org.wysko.midis2jam2.record.RecordOptions
import org.wysko.midis2jam2.record.RecordingException
import org.wysko.midis2jam2.record.RecordingListener
import org.wysko.midis2jam2.starter.MidiPackage
import org.wysko.midis2jam2.starter.Midis2jam2Application
import org.wysko.midis2jam2.starter.Midis2jam2QueueApplication
import org.wysko.midis2jam2.starter.applyConfigurations
import java.io.BufferedWriter
import java.io.File
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val protocol = System.out.bufferedWriter()
    installFatalErrorReporter(protocol)

    startKoin { modules(applicationModule, midiSystemModule, systemModule, uiModule) }
    val arguments = Base64.getDecoder().decode(args.first()).toString(Charsets.UTF_8)
    val bundle = Json.decodeFromString<RendererBundle>(arguments)
    val midiFiles = bundle.midiFiles.map { File(it) }

    when {
        midiFiles.isEmpty() -> reportNoFiles(protocol)
        bundle.recordOptions != null -> launchRecording(midiFiles.first(), bundle, bundle.recordOptions, protocol)
        midiFiles.size == 1 -> launchApplication(midiFiles, bundle, protocol)
        else -> launchQueueApplication(midiFiles, bundle, protocol)
    }
}

private fun launchRecording(
    midiFile: File,
    bundle: RendererBundle,
    options: RecordOptions,
    protocol: BufferedWriter,
) {
    val sequence = runCatching {
        StandardMidiFileReader().readFile(midiFile).toPerformanceSequence(bundle.config.settings)
    }.getOrElse { t ->
        protocol.send(RendererMessage.error("The MIDI file couldn't be read.", t.stackTraceToString()))
        return
    }
    val synthesizer = runCatching {
        OfflineSynthesizer(options.soundbankPath?.let(::File), sequence.smf.portCount)
    }.getOrElse { t ->
        protocol.send(RendererMessage.error("The synthesizer couldn't be started for recording.", t.stackTraceToString()))
        return
    }
    // The offline synthesizer plays the song itself, so the recording's transport only keeps its time, silently, a
    // frame at a time; the synthesizer is prepared as the transport would prepare a device, ahead of the song.
    synthesizer.ports.prepareAtOnce(DevicePreparationSettings.from(bundle.config.settings))
    val transport =
        FrameSteppedTransport(sequence, MidiPorts.of(SilentMidiDevice), TransportOptions(startsPaused = true))
    // The recording's outcome is only known once the engine has shut down, after the application says it's finished.
    val outcome = CountDownLatch(1)
    val listener = object : RecordingListener {
        override fun onProgress(framesCaptured: Long, expectedFrames: Long) =
            protocol.send(RendererMessage.recordProgress(framesCaptured, expectedFrames))

        override fun onFinished(file: File) {
            protocol.send(RendererMessage.recordFinished(file.absolutePath))
            outcome.countDown()
        }

        override fun onCancelled() {
            protocol.send(RendererMessage.recordCancelled())
            outcome.countDown()
        }

        override fun onFailed(exception: RecordingException) {
            protocol.send(
                RendererMessage.error(
                    exception.message ?: "The recording failed.",
                    (exception.cause ?: exception).stackTraceToString()
                )
            )
            outcome.countDown()
        }
    }

    val latch = CountDownLatch(1)
    val application = Midis2jam2Application(
        sequence,
        midiFile.name,
        bundle.config,
        { latch.countDown() },
        transport,
        synthesizer = null,
        recording = Midis2jam2Application.Recording(options, synthesizer, listener),
    )
    watchParentCommands { application.stop() }
    application.execute()
    latch.await()
    outcome.await(RECORDING_OUTCOME_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    protocol.send(RendererMessage.finish())
}

/** How long to wait, after the engine stops, for a recording to be written or discarded. */
private const val RECORDING_OUTCOME_TIMEOUT_SECONDS = 60L

private fun launchApplication(
    midiFiles: List<File>,
    bundle: RendererBundle,
    protocol: BufferedWriter,
) {
    val midiFile = midiFiles.first()
    val midiPackage = runCatching { MidiPackage.build(midiFile, bundle.config) }.onFailure { t ->
        onFailGetMidiPackage(t, protocol)
        return
    }
    val latch = CountDownLatch(1)
    with(midiPackage.getOrNull() ?: return) {
        val application = Midis2jam2Application(
            sequence!!,
            midiFile.name,
            bundle.config,
            {
                latch.countDown()
                protocol.send(RendererMessage.finish())
            },
            transport!!,
            synthesizer,
        )
        watchParentCommands { application.stop() }
        application.execute()
    }
    latch.await()
}

private fun launchQueueApplication(
    midiFiles: List<File>,
    bundle: RendererBundle,
    protocol: BufferedWriter,
) {
    val reader = StandardMidiFileReader()
    val sequences = midiFiles.map { reader.readFile(it).toPerformanceSequence(bundle.config.settings) }

    val portCount = sequences.maxOfOrNull { it.smf.portCount } ?: 1
    val midiPackage = runCatching { MidiPackage.build(null, bundle.config, portCount) }.onFailure { t ->
        onFailGetMidiPackage(t, protocol)
        return
    }

    with(midiPackage.getOrNull() ?: return) {
        val application = Midis2jam2QueueApplication(
            sequences = sequences,
            fileNames = midiFiles.map { it.name },
            bundle.config,
            onTrackStart = { trackIndex -> protocol.send(RendererMessage.queueTrackStart(trackIndex)) },
            { protocol.send(RendererMessage.finish()) },
            synthesizer,
            midiPorts
        )
        watchParentCommands { application.stop() }
        application.run {
            applyConfigurations(bundle.config)
            start()
        }
    }
}

/** Plays nothing: for a recording's transport, which keeps the time while the offline synthesizer makes the sound. */
private object SilentMidiDevice : MidiDevice {
    override val name: String = "Silent"

    override fun open() = Unit
    override fun close() = Unit
    override fun sendNoteOnMessage(channel: Int, note: Int, velocity: Int) = Unit
    override fun sendNoteOffMessage(channel: Int, note: Int) = Unit
    override fun sendControlChangeMessage(channel: Int, controller: Int, value: Int) = Unit
    override fun sendProgramChangeMessage(channel: Int, program: Int) = Unit
    override fun sendPitchBendMessage(channel: Int, pitch: Int) = Unit
    override fun sendChannelPressureMessage(channel: Int, pressure: Int) = Unit
    override fun sendPolyphonicPressureMessage(channel: Int, note: Int, pressure: Int) = Unit
    override fun sendData(data: ByteArray) = Unit
}

private fun BufferedWriter.send(message: RendererMessage) {
    runCatching {
        write(Json.encodeToString(message))
        newLine()
        flush()
    }
}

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

private fun onFailGetMidiPackage(t: Throwable, protocol: BufferedWriter) {
    t.printStackTrace()
    protocol.send(
        RendererMessage.error("There was an error initializing the MIDI device.", t.stackTraceToString())
    )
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
                "The 3D engine stopped unexpectedly.",
                "Uncaught exception on thread \"${thread.name}\":\n${throwable.stackTraceToString()}"
            )
        )
        exitProcess(1)
    }
}
