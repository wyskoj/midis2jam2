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

package org.wysko.midis2jam2.manager

import com.jme3.app.Application
import com.jme3.app.SimpleApplication
import com.jme3.input.controls.ActionListener
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.manager.ActionsManager.Companion.ACTION_PLAY
import org.wysko.midis2jam2.manager.ActionsManager.Companion.ACTION_RESTART
import org.wysko.midis2jam2.manager.ActionsManager.Companion.ACTION_SEEK_BACKWARD
import org.wysko.midis2jam2.manager.ActionsManager.Companion.ACTION_SEEK_FORWARD
import org.wysko.midis2jam2.manager.CollectorsManager.Companion.collectorsManager
import org.wysko.midis2jam2.manager.PlaybackManager.SeekDirection.Backward
import org.wysko.midis2jam2.manager.PlaybackManager.SeekDirection.Forward
import org.wysko.midis2jam2.midi.transport.FrameSteppedTransport
import org.wysko.midis2jam2.midi.transport.Transport
import kotlin.time.Duration
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.seconds

/** How long the performance runs before the song starts. */
internal val INTRO = 2.0.seconds

/** How long the performance keeps running after the song ends. */
internal val OUTRO = 3.0.seconds

/**
 * Plays the performance of [sequence] on [transport], and gives the rest of the performance its time.
 *
 * The transport is the only clock. Once a frame, this reads where the band is on it ([Transport.bandPosition]), and
 * that is the [time] every instrument, camera and display uses for the frame. The read comes first in the frame: the
 * [PerformanceManager], updated before the instruments and the other managers, [starts the frame][startFrame] here. The transport is made paused at the
 * start of its intro, and this plays it on the first frame after the band has been drawn once, so however long the
 * band takes to load, the whole intro is shown. A [FrameSteppedTransport] is moved on here by each frame's time; any
 * other transport moves itself.
 *
 * When the transport reaches the end of the outro, [onPlaybackComplete] is called, or without one the application
 * stops. A looping transport goes back to the start of the intro by itself instead.
 *
 * The keys (play/pause, seek, restart) are only listened to if [isInteractive].
 */
class PlaybackManager(
    private val sequence: TimeBasedSequence,
    private val transport: Transport,
    private val onPlaybackComplete: (() -> Unit)? = null,
    private val isInteractive: Boolean = true,
) : BaseManager(), ActionListener {
    val duration: Duration = sequence.duration

    /** Where the band is in the performance on this frame: the transport's position, read once a frame. */
    var time: Duration = transport.bandPosition
        private set

    /** Whether the performance is playing, rather than paused. */
    val isPlaying: Boolean
        get() = if (isStarted) transport.isPlaying else isPlayingOnceStarted

    /** Whether the band has been drawn once, so the clock may start. */
    private var hasRendered = false

    /** Whether the transport has been started, which happens once the band has been drawn. */
    private var isStarted = false

    /** Whether to play the transport when it is started: the user may have paused before then. */
    private var isPlayingOnceStarted = true

    override fun initialize(app: Application) {
        super.initialize(app)
        if (isInteractive) {
            app.inputManager.addListener(
                this, ACTION_PLAY, ACTION_SEEK_FORWARD, ACTION_SEEK_BACKWARD, ACTION_RESTART
            )
        }
    }

    /**
     * Starts a frame of [tpf]: moves a [FrameSteppedTransport] on by it, starts the transport once the band has been
     * drawn, and reads the [time] for the frame. It must come before anything that reads the time this frame, so the
     * performance calls it first thing in its update ([startPlaybackFrame]).
     */
    fun startFrame(tpf: Float) {
        (transport as? FrameSteppedTransport)?.step(tpf.toDouble().seconds)
        if (!isStarted && hasRendered) {
            isStarted = true
            if (isPlayingOnceStarted) transport.play()
        }

        val previous = time
        time = transport.bandPosition
        // Only a loop moves the transport back by itself: seeks are made here, and set the time they land on at once.
        if (time < previous) app.collectorsManager.seek(time)
    }

    /** Ends the performance once the transport has reached the end of the outro, after the rest of the frame. */
    override fun update(tpf: Float) {
        if (transport.isFinished) onPlaybackComplete?.invoke() ?: app.stop()
    }

    override fun postRender() {
        hasRendered = true
    }

    /** Moves the band to [time] (which [PlaybackManager.time] reads at once), and the music with it. */
    fun seek(time: Duration) {
        transport.seek(time + transport.visualOffset)
        this.time = transport.bandPosition
        app.collectorsManager.seek(this.time)
    }

    override fun cleanup(app: Application?) {
        app?.inputManager?.removeListener(this)
        transport.pause()
    }

    override fun onAction(name: String, isPressed: Boolean, tpf: Float) {
        if (!isPressed) return

        when (name) {
            ACTION_PLAY -> togglePlayPause()
            ACTION_SEEK_FORWARD -> seek(Forward)
            ACTION_SEEK_BACKWARD -> seek(Backward)
            ACTION_RESTART -> seek(ZERO)
        }
    }

    fun togglePlayPause() {
        if (isStarted) transport.togglePlayPause() else isPlayingOnceStarted = !isPlayingOnceStarted
    }

    fun seek(direction: SeekDirection) {
        when (direction) {
            Forward -> seek(time + 10.seconds)
            Backward -> seek((time - 10.seconds).coerceAtLeast(ZERO))
        }
    }

    companion object {
        /**
         * [Starts the frame][startFrame] of [tpf] on this application's playback, if it has one that is running. The
         * performance calls this before anything else in the frame reads the time.
         */
        fun SimpleApplication.startPlaybackFrame(tpf: Float) {
            stateManager.getState(PlaybackManager::class.java)
                ?.takeIf { it.isInitialized && it.isEnabled }
                ?.startFrame(tpf)
        }

        val SimpleApplication.time: Duration
            get() = stateManager.getState(PlaybackManager::class.java).time
        val SimpleApplication.sequence: TimeBasedSequence
            get() = stateManager.getState(PlaybackManager::class.java).sequence
    }

    enum class SeekDirection {
        Forward, Backward
    }
}
