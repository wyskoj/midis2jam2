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

package org.wysko.midis2jam2.midi.transport

import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.domain.settings.AppSettings.PlaybackSettings.MidiSpecificationResetSettings.MidiSpecification
import org.wysko.midis2jam2.midi.CHANNELS_PER_PORT
import org.wysko.midis2jam2.midi.midiSpecificationResetMessage
import org.wysko.midis2jam2.midi.system.MidiPorts
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** How long nothing is sent after a specification reset: some hardware synths drop what arrives sooner. */
val RESET_WAIT: Duration = 50.milliseconds

/** Silences an effect entirely. */
private const val EFFECT_LEVEL_OFF = 0

/**
 * What [device preparation][DevicePreparation] does: which specification reset to send, if any, and which effects the
 * user has left on. The default does nothing at all.
 *
 * @property reset The specification whose reset message is sent, or null to send none.
 * @property isReverbOn Whether reverb is left alone; if not, it is turned off on every channel.
 * @property isChorusOn Whether chorus is left alone; if not, it is turned off on every channel.
 */
data class DevicePreparationSettings(
    val reset: MidiSpecification? = null,
    val isReverbOn: Boolean = true,
    val isChorusOn: Boolean = true,
) {
    companion object {
        /** The preparation the user's [settings] ask for. */
        fun from(settings: AppSettings): DevicePreparationSettings = with(settings.playbackSettings) {
            DevicePreparationSettings(
                reset = midiSpecificationResetSettings.midiSpecification.takeIf {
                    midiSpecificationResetSettings.isSendSpecificationResetMessage
                },
                isReverbOn = synthesizerSettings.isUseReverb,
                isChorusOn = synthesizerSettings.isUseChorus,
            )
        }
    }
}

/**
 * Runs [device preparation][DevicePreparation] on these ports all at once, with no wait after the reset: for devices
 * that time each message themselves, such as a recording's offline synthesizer, which then plays the song in its own
 * time after it (a transport would send the song too, so it plays a recording silently).
 */
fun MidiPorts.prepareAtOnce(settings: DevicePreparationSettings) {
    DevicePreparation(settings, this).run {
        start()
        advance(RESET_WAIT)
    }
}

/**
 * Device preparation: puts every device in [ports] in a known state before a song plays, in a fixed order.
 *
 * 1. The specification reset, if [settings] has one.
 * 2. After a reset, a wait of [RESET_WAIT] of clock time, during which nothing at all may be sent.
 * 3. Reverb and/or chorus set to 0 on every channel, for whichever [settings] turns off. An effect left on is not
 *    touched, so the soundbank and the file decide how much of it to use. These come after the reset because a reset
 *    restores the synth's default effect levels.
 *
 * Each device gets it once, however many ports it plays. It has no clock of its own: [start] begins a run and
 * [advance] lets the wait pass. While [isRunning], the caller must send nothing else.
 */
internal class DevicePreparation(private val settings: DevicePreparationSettings, private val ports: MidiPorts) {

    /** How much of the wait after the reset is left, or null when no run is in progress. */
    var waitLeft: Duration? = null
        private set

    /** Whether a run has started and not finished: the wait after the reset is still passing. */
    val isRunning: Boolean
        get() = waitLeft != null

    /**
     * Starts a run, from the top: sends the reset and starts the wait, or, with no reset, sends the effects and is
     * done at once.
     */
    fun start() {
        val reset = settings.reset
        if (reset == null) {
            waitLeft = null
            sendEffects()
        } else {
            ports.sendData(midiSpecificationResetMessage.getValue(reset))
            waitLeft = RESET_WAIT
        }
    }

    /**
     * Lets [elapsed] of clock time pass. If that ends the wait, the effects are sent and the run is done.
     *
     * @return How much of [elapsed] is left once the run is done: all of it if no run was in progress, none if the
     * wait is still passing.
     */
    fun advance(elapsed: Duration): Duration {
        val left = waitLeft ?: return elapsed
        if (elapsed < left) {
            waitLeft = left - elapsed
            return Duration.ZERO
        }
        waitLeft = null
        sendEffects()
        return elapsed - left
    }

    private fun sendEffects() {
        if (!settings.isReverbOn) turnOffOnEveryChannel(Controller.REVERB_LEVEL)
        if (!settings.isChorusOn) turnOffOnEveryChannel(Controller.CHORUS_LEVEL)
    }

    private fun turnOffOnEveryChannel(controller: Int) = ports.distinctDevices.forEach { device ->
        repeat(CHANNELS_PER_PORT) { channel -> device.sendControlChangeMessage(channel, controller, EFFECT_LEVEL_OFF) }
    }
}
