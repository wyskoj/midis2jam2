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

package org.wysko.midis2jam2.tools.thumbnails

import com.jme3.system.JmeContext
import org.wysko.kmidi.midi.StandardMidiFile
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.TimeBasedSequence.Companion.toTimeBasedSequence
import org.wysko.kmidi.midi.builder.smf
import org.wysko.midis2jam2.session.LaunchRequest
import org.wysko.midis2jam2.session.PerformanceMode
import org.wysko.midis2jam2.session.PerformanceSession
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.session.SessionListener
import org.wysko.midis2jam2.starter.DesktopShell
import org.wysko.midis2jam2.starter.ShellOptions
import org.wysko.midis2jam2.starter.configuration.PerformanceConfig
import org.wysko.midis2jam2.testing.RecordingOutput
import org.wysko.midis2jam2.testing.songFile
import java.io.File
import kotlin.system.exitProcess
import com.jme3.system.AppSettings as JmeAppSettings

/**
 * Renders the pictures of the looks that the instrument picker shows, one `<look id>.png` each, into the folder given
 * as the argument.
 *
 * The build runs it (the `renderThumbnails` task), so the pictures are always of the models being shipped. It isn't
 * part of the app; it lives with the desktop tests. It needs a working OpenGL driver, but opens no window that shows.
 */
fun main(args: Array<String>) {
    val folder = File(args.single())
    folder.deleteRecursively()
    folder.mkdirs()

    lateinit var session: PerformanceSession
    val listener = object : SessionListener {
        // On the render thread, with the song's managers attached.
        override fun songStarted(index: Int) {
            val performance = checkNotNull(session.song).performance
            performance.app.stateManager.attach(ThumbnailRenderer(performance, folder, ::exitProcess))
        }

        override fun failed(failure: SessionFailure) {
            System.err.println("The thumbnails couldn't be rendered: ${failure.message}")
            failure.cause.printStackTrace()
            exitProcess(1)
        }
    }
    session = PerformanceSession(
        LaunchRequest(
            songs = listOf(songFile("thumbnails.mid", poses())),
            config = PerformanceConfig(),
            mode = PerformanceMode.Play,
            output = RecordingOutput(),
            listener = listener,
        )
    )
    check(session.load()) { "The song the thumbnails are posed with couldn't be read" }

    DesktopShell(session, ShellOptions(isWindowed = false, ticksInstruments = false)).apply {
        setSettings(
            JmeAppSettings(true).apply {
                audioRenderer = null
                // As in the app. With it on, the pictures come out darker than the instruments are on stage.
                isGammaCorrection = false
            }
        )
        isShowSettings = false
        isPauseOnLostFocus = false
        start(JmeContext.Type.OffscreenSurface)
    }
}

/** The channel of [poses] that most looks are pictured playing: a note, which one hand or player can hold. */
internal const val NOTE_CHANNEL = 0

/** The channel of [poses] for the looks that are a group of players, who each need a note to stand up for: a chord. */
internal const val CHORD_CHANNEL = 1

/** What the looks are pictured playing. */
private fun poses(): TimeBasedSequence = smf {
    format = StandardMidiFile.Header.Format.Format0
    division = tpq(96)
    track {
        tempo(120)
        channel(NOTE_CHANNEL) {
            program(0)
            note(60, duration = 1.quarter, absoluteTime = 0.quarter)
            note(64, duration = 1.quarter, absoluteTime = 2.quarter)
            note(60, duration = 4.quarter, absoluteTime = 4.quarter)
        }
        channel(CHORD_CHANNEL) {
            listOf(60, 64, 67).forEach { note(it, duration = 4.quarter, absoluteTime = 4.quarter) }
        }
    }
}.toTimeBasedSequence()
