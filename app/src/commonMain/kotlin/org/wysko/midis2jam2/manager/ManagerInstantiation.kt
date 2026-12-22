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

package org.wysko.midis2jam2.manager

import org.wysko.midis2jam2.manager.LyricManager.Companion.lyricEvents
import org.wysko.midis2jam2.midi.sysex.SysExMessagesReader
import org.wysko.midis2jam2.midi.transport.Transport
import org.wysko.midis2jam2.session.FailureKind
import org.wysko.midis2jam2.session.SessionFailure
import org.wysko.midis2jam2.starter.getCameraManager

/**
 * Which set of managers a performance needs.
 */
enum class ManagerProfile {
    /** Everything, for a performance shown on screen. */
    Full,

    /**
     * Everything that works with no window attached.
     *
     * Used when the engine runs on a headless context. This leaves out the debug overlay,
     * whose text is built from Compose string resources; reading those asks the windowing
     * system for the screen resolution, which is not something a headless process can answer.
     */
    Headless,

    /**
     * Only what a band needs to exist and be shown: its drum-set visibility. Nothing plays the song or reads the keys,
     * so the band moves only when it is ticked by hand. For tests that only look at the band, which boot faster so.
     */
    BandOnly,
}

/**
 * The managers for [performance], each handed it, played on [transport]. The transport is made paused at the start of
 * its intro, looping or not as the performance should; the [PlaybackManager] starts it once the band is on screen. The
 * managers play the performance's song.
 *
 * Each manager the others need is registered with [performance] ([PerformanceManager.register]) once they are made, so
 * the others reach it through that. The managers are returned for the caller to attach, after [performance] itself.
 */
fun instantiateManagers(
    performance: PerformanceManager,
    transport: Transport,
    onPlaybackComplete: (() -> Unit)? = null,
    profile: ManagerProfile = ManagerProfile.Full,
    isRecording: Boolean = false,
    onSessionFailure: (error: SessionFailure) -> Unit,
): List<BaseManager> {
    if (profile == ManagerProfile.BandOnly) {
        return listOf(DrumSetVisibilityManager(performance)).onEach(performance::register)
    }
    val settings = performance.config.settings
    val sequence = performance.sequence
    val sysexReader = SysExMessagesReader(sequence)

    val managers = buildList {
        if (!settings.graphicsSettings.shadowsSettings.isUseShadows) {
            add(FakeShadowsManager(performance))
        }
        add(ActionsManager(performance))
        add(getCameraManager(
                performance,
                sysexReader.camera
            ))
        if (profile == ManagerProfile.Full) {
            add(DebugTextManager(performance).apply { isEnabled = false })
        }
        add(FrettingDebugManager(performance))
        add(DrumSetVisibilityManager(performance))
        add(FadeManager(performance))
        add(HudManager(performance).apply { isEnabled = settings.onScreenElementsSettings.isShowHeadsUpDisplay })
        add(StageManager(
            performance,
            performance.config,
            sysexReader.stage,
            { message, cause -> onSessionFailure(SessionFailure(FailureKind.NonFatal, message, cause)) }
        ))
        add(StandManager(performance))
        // Only worth attaching when the file has something to sing and the user wants to see
        // it; the controller builds a text object per line up front.
        if (settings.onScreenElementsSettings.lyricsSettings.isShowLyrics) {
            sequence.lyricEvents().takeIf { it.isNotEmpty() }?.let { add(LyricManager(performance, it)) }
        }
        add(
            PlaybackManager(
                context = performance,
                sequence = sequence,
                transport = transport,
                onPlaybackComplete = onPlaybackComplete,
                // Pausing or seeking would leave the video out of step with the audio, rendered separately.
                isInteractive = !isRecording,
            )
        )
    }

    managers.forEach(performance::register)
    return managers
}
