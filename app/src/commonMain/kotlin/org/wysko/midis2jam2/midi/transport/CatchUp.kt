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

import org.wysko.kmidi.midi.event.ChannelPressureEvent
import org.wysko.kmidi.midi.event.ControlChangeEvent
import org.wysko.kmidi.midi.event.MidiEvent
import org.wysko.kmidi.midi.event.PitchWheelChangeEvent
import org.wysko.kmidi.midi.event.PolyphonicKeyPressureEvent
import org.wysko.kmidi.midi.event.ProgramEvent
import org.wysko.kmidi.midi.event.SysexEvent
import org.wysko.midis2jam2.midi.PortedEvent
import org.wysko.midis2jam2.midi.system.MidiDevice
import org.wysko.midis2jam2.midi.system.MidiPorts
import org.wysko.midis2jam2.midi.transport.Controller.BANK_SELECT_LSB
import org.wysko.midis2jam2.midi.transport.Controller.BANK_SELECT_MSB
import org.wysko.midis2jam2.midi.transport.Controller.DATA_DECREMENT
import org.wysko.midis2jam2.midi.transport.Controller.DATA_ENTRY_LSB
import org.wysko.midis2jam2.midi.transport.Controller.DATA_ENTRY_MSB
import org.wysko.midis2jam2.midi.transport.Controller.DATA_INCREMENT
import org.wysko.midis2jam2.midi.transport.Controller.NRPN_LSB
import org.wysko.midis2jam2.midi.transport.Controller.NRPN_MSB
import org.wysko.midis2jam2.midi.transport.Controller.PAN_LSB
import org.wysko.midis2jam2.midi.transport.Controller.PAN_MSB
import org.wysko.midis2jam2.midi.transport.Controller.RESET_ALL_CONTROLLERS
import org.wysko.midis2jam2.midi.transport.Controller.RPN_LSB
import org.wysko.midis2jam2.midi.transport.Controller.RPN_MSB
import org.wysko.midis2jam2.midi.transport.Controller.SUSTAIN_PEDAL
import org.wysko.midis2jam2.midi.transport.Controller.VOLUME_LSB
import org.wysko.midis2jam2.midi.transport.Controller.VOLUME_MSB
import kotlin.time.Duration

/** The value of both halves of a parameter number that selects no parameter. */
private const val NULL_PARAMETER_NUMBER = 127

/**
 * Controllers a catch-up doesn't replay as controllers: bank select, data entry and the parameter selects are restored
 * in their own steps; data increment and decrement would step a parameter again; and channel mode messages aren't
 * state to restore.
 */
private val NOT_REPLAYED = setOf(
    BANK_SELECT_MSB,
    BANK_SELECT_LSB,
    DATA_ENTRY_MSB,
    DATA_ENTRY_LSB,
    DATA_INCREMENT,
    DATA_DECREMENT,
    NRPN_LSB,
    NRPN_MSB,
    RPN_LSB,
    RPN_MSB,
) + Controller.CHANNEL_MODE

/**
 * Controllers Reset All Controllers leaves alone (RP-015): volume, pan (and their fine halves), the sound controllers
 * and the effects depths. It resets every other controller.
 */
private val KEPT_BY_RESET_ALL_CONTROLLERS =
    setOf(VOLUME_MSB, VOLUME_LSB, PAN_MSB, PAN_LSB) + Controller.SOUND_CONTROLLERS + Controller.EFFECTS_DEPTHS

/** Pitch bend at rest: no bend. */
private const val PITCH_BEND_CENTRE = 0x2000

/**
 * Whether [data] is a system reset a file may send itself: GM System On, GM2 System On, GS Reset or XG System On, for
 * any device ID, with or without the leading F0 and trailing F7.
 */
internal fun isSystemReset(data: ByteArray): Boolean {
    val bytes = data.map { it.toInt() and 0xFF }
        .let { if (it.firstOrNull() == 0xF0) it.drop(1) else it }
        .let { if (it.lastOrNull() == 0xF7) it.dropLast(1) else it }
    // Byte 1 is the device ID, which may take any value.
    return bytes.size >= 2 && when (bytes[0]) {
        0x7E -> bytes.drop(2) == listOf(0x09, 0x01) || bytes.drop(2) == listOf(0x09, 0x03)
        0x41 -> bytes.drop(2).take(6) == listOf(0x42, 0x12, 0x40, 0x00, 0x7F, 0x00)
        0x43 -> (bytes[1] and 0xF0) == 0x10 && bytes.drop(2) == listOf(0x4C, 0x00, 0x00, 0x7E, 0x00)
        else -> false
    }
}

/**
 * A channel of a device: where a synth keeps per-channel state.
 *
 * A file's channel key is a port and a channel, and each port's channels are caught up separately; but ports played on
 * the same device share its channels, so their state is kept here by device, and the last change on either port is the
 * one in effect.
 */
internal data class ChannelKey(val device: MidiDevice, val channel: Int) {
    companion object {
        /** The channel [event] (a channel message on [port]) is played on, in [ports]. */
        fun of(ports: MidiPorts, port: Int, event: MidiEvent): ChannelKey = ChannelKey(ports[port], event.channel.toInt())
    }
}

/**
 * A registered (RPN) or non-registered (NRPN) parameter of a channel, as selected by CC101/100 or CC99/98 for data
 * entry (CC6/38) to set.
 */
private data class Parameter(val isRegistered: Boolean, val msb: Int, val lsb: Int) {
    /** Whether this selects no parameter, so data entry does nothing. */
    val isNull: Boolean
        get() = msb == NULL_PARAMETER_NUMBER && lsb == NULL_PARAMETER_NUMBER

    /** Selects this parameter on [channel] of [device]. */
    fun select(device: MidiDevice, channel: Int) {
        device.sendControlChangeMessage(channel, if (isRegistered) RPN_MSB else NRPN_MSB, msb)
        device.sendControlChangeMessage(channel, if (isRegistered) RPN_LSB else NRPN_LSB, lsb)
    }

    companion object {
        /** No parameter selected, as a channel is after its defaults. */
        val NULL = Parameter(isRegistered = true, NULL_PARAMETER_NUMBER, NULL_PARAMETER_NUMBER)
    }
}

/** The value data entry gave a [Parameter]: either half may not have been set. */
private class ParameterValue(var msb: Int? = null, var lsb: Int? = null)

/**
 * What the file has set on one channel by some position, as far as a catch-up restores it.
 *
 * Built by [applying][apply] the channel's events in play order, then [restored][restore] as the fewest messages that
 * put a channel straight from its defaults into that state, in a fixed order.
 */
internal class ChannelState {
    /** The bank select the file last sent. It takes effect only at the next program change. */
    private var bankSelectMsb: Int? = null
    private var bankSelectLsb: Int? = null

    /** The last program change, with the bank select in effect when it came: the bank it chose from. */
    private var program: Int? = null
    private var programBankMsb: Int? = null
    private var programBankLsb: Int? = null

    private var rpnMsb = NULL_PARAMETER_NUMBER
    private var rpnLsb = NULL_PARAMETER_NUMBER
    private var nrpnMsb = NULL_PARAMETER_NUMBER
    private var nrpnLsb = NULL_PARAMETER_NUMBER

    /** Whether data entry sets an NRPN parameter (the last select was CC99/98) rather than an RPN one. */
    private var isNrpnSelected = false

    /** The parameter data entry sets. */
    private val selected: Parameter
        get() = if (isNrpnSelected) Parameter(false, nrpnMsb, nrpnLsb) else Parameter(true, rpnMsb, rpnLsb)

    /** Each parameter data entry has set, in the order first set. */
    private val parameters = LinkedHashMap<Parameter, ParameterValue>()

    /** The value of each other controller the file has set, in the order first set. */
    private val controllers = LinkedHashMap<Int, Int>()

    private var pitchBend: Int? = null
    private var channelPressure: Int? = null

    /** The pressure on each key that has had any, in the order first pressed. */
    private val polyphonicPressure = LinkedHashMap<Int, Int>()

    /** The sustain pedal's value, or null if the file hasn't set it (or a reset has let it up since). */
    val sustainPedal: Int?
        get() = controllers[SUSTAIN_PEDAL]

    /** Takes in [event], the next of this channel's events in play order. */
    fun apply(event: MidiEvent) {
        when (event) {
            is ControlChangeEvent -> applyControlChange(event.controller.toInt(), event.value.toInt())

            is ProgramEvent -> {
                program = event.program.toInt()
                programBankMsb = bankSelectMsb
                programBankLsb = bankSelectLsb
            }

            is PitchWheelChangeEvent -> pitchBend = event.value.toInt()
            is ChannelPressureEvent -> channelPressure = event.pressure.toInt()
            is PolyphonicKeyPressureEvent -> polyphonicPressure[event.note.toInt()] = event.pressure.toInt()
            else -> Unit
        }
    }

    private fun applyControlChange(controller: Int, value: Int) {
        when (controller) {
            BANK_SELECT_MSB -> bankSelectMsb = value
            BANK_SELECT_LSB -> bankSelectLsb = value
            RPN_MSB -> rpnMsb = value.also { isNrpnSelected = false }
            RPN_LSB -> rpnLsb = value.also { isNrpnSelected = false }
            NRPN_MSB -> nrpnMsb = value.also { isNrpnSelected = true }
            NRPN_LSB -> nrpnLsb = value.also { isNrpnSelected = true }
            DATA_ENTRY_MSB -> selectedValue()?.msb = value
            DATA_ENTRY_LSB -> selectedValue()?.lsb = value
            RESET_ALL_CONTROLLERS -> resetAllControllers()
            !in NOT_REPLAYED -> controllers[controller] = value
        }
    }

    /**
     * What Reset All Controllers does to a channel, at its place in the song: what it resets is back at its default
     * (which the catch-up's defaults have already set), so it needn't be sent: the controllers it resets, pitch bend and
     * both pressures. And no parameter is selected.
     */
    private fun resetAllControllers() {
        controllers.keys.retainAll(KEPT_BY_RESET_ALL_CONTROLLERS)
        pitchBend = null
        channelPressure = null
        polyphonicPressure.clear()
        rpnMsb = NULL_PARAMETER_NUMBER
        rpnLsb = NULL_PARAMETER_NUMBER
        nrpnMsb = NULL_PARAMETER_NUMBER
        nrpnLsb = NULL_PARAMETER_NUMBER
    }

    /** The value of the selected parameter, for data entry to set; null if no parameter is selected. */
    private fun selectedValue(): ParameterValue? =
        selected.takeUnless { it.isNull }?.let { parameters.getOrPut(it) { ParameterValue() } }

    /**
     * Sends what was set to [key], in order: bank select, then program, then each RPN/NRPN parameter, then the other
     * controllers, then pitch bend, channel pressure, and the pressure of each key that had any. Nothing the file
     * didn't set is sent.
     */
    fun restore(key: ChannelKey) {
        val (device, channel) = key
        restoreProgram(device, channel)
        restoreParameters(device, channel)
        controllers.forEach { (controller, value) -> device.sendControlChangeMessage(channel, controller, value) }
        pitchBend?.let { device.sendPitchBendMessage(channel, it) }
        channelPressure?.let { device.sendChannelPressureMessage(channel, it) }
        polyphonicPressure.forEach { (note, pressure) -> device.sendPolyphonicPressureMessage(channel, note, pressure) }
    }

    /**
     * Sends the program from the bank it was chosen from; then the bank select the file sent after it, if any, so a
     * program change after the target chooses from that bank.
     */
    private fun restoreProgram(device: MidiDevice, channel: Int) {
        var sentMsb: Int? = null
        var sentLsb: Int? = null
        program?.let {
            programBankMsb?.let { msb -> device.sendControlChangeMessage(channel, BANK_SELECT_MSB, msb) }
            programBankLsb?.let { lsb -> device.sendControlChangeMessage(channel, BANK_SELECT_LSB, lsb) }
            device.sendProgramChangeMessage(channel, it)
            sentMsb = programBankMsb
            sentLsb = programBankLsb
        }
        bankSelectMsb?.takeIf { it != sentMsb }?.let { device.sendControlChangeMessage(channel, BANK_SELECT_MSB, it) }
        bankSelectLsb?.takeIf { it != sentLsb }?.let { device.sendControlChangeMessage(channel, BANK_SELECT_LSB, it) }
    }

    /**
     * Sends each parameter as its select, then its data entry, then selects what the file had selected at the target,
     * unless that is already selected.
     */
    private fun restoreParameters(device: MidiDevice, channel: Int) {
        var selection = Parameter.NULL
        parameters.forEach { (parameter, value) ->
            parameter.select(device, channel)
            value.msb?.let { device.sendControlChangeMessage(channel, DATA_ENTRY_MSB, it) }
            value.lsb?.let { device.sendControlChangeMessage(channel, DATA_ENTRY_LSB, it) }
            selection = parameter
        }
        val target = selected.takeUnless { it.isNull } ?: Parameter.NULL
        if (target != selection) target.select(device, channel)
    }
}

/**
 * The state the synth would have, per [ChannelKey], after playing [events] from the start of the song: the state a
 * seek restores. Channels are kept in the order the song first touches them.
 */
internal class SynthState(events: List<PortedEvent>, ports: MidiPorts) {
    /**
     * Each device's SysEx, in file order. SysEx isn't for a channel, so it is kept per device. A
     * [system reset][isSystemReset] wipes what came before it, so a device's list starts at its last one.
     */
    private val sysex = LinkedHashMap<MidiDevice, MutableList<ByteArray>>()

    private val channels = LinkedHashMap<ChannelKey, ChannelState>()

    init {
        for ((port, event) in events) {
            when (event) {
                is MidiEvent -> channels.getOrPut(ChannelKey.of(ports, port, event)) { ChannelState() }.apply(event)
                is SysexEvent -> applySysex(ports[port], event.data)
                else -> Unit
            }
        }
    }

    /** Takes in SysEx [data] sent to [device]: a system reset puts everything set on the device before it back. */
    private fun applySysex(device: MidiDevice, data: ByteArray) {
        if (isSystemReset(data)) {
            sysex.remove(device)
            channels.keys.removeAll { it.device == device }
        }
        sysex.getOrPut(device) { mutableListOf() } += data
    }

    /** The sustain pedal's value on each channel where the file has set it and nothing has reset it since. */
    val sustainPedals: Map<ChannelKey, Int>
        get() = channels.mapNotNull { (key, state) -> state.sustainPedal?.let { key to it } }.toMap()

    /**
     * Sends the file's own system reset to each device whose state starts with one. After the wait a reset needs,
     * [restore] sends the rest.
     *
     * @return Whether any was sent, so the wait is due.
     */
    fun restoreResets(): Boolean {
        val resets = sysex.mapNotNull { (device, messages) -> messages.first().takeIf(::isSystemReset)?.to(device) }
        resets.forEach { (reset, device) -> device.sendData(reset) }
        return resets.isNotEmpty()
    }

    /**
     * Sends the state, after [restoreResets]: each device's SysEx first (it sets up the parts the channels play on),
     * then each channel's.
     */
    fun restore() {
        sysex.forEach { (device, messages) -> messages.dropWhile(::isSystemReset).forEach(device::sendData) }
        channels.forEach { (key, state) -> state.restore(key) }
    }
}

/**
 * The catch-up: brings every device in [ports] to the state it would have had playing the song from its start to a
 * seek's target, in a fixed order. Notes still sounding must be silenced before it [starts][start].
 *
 * 1. **Defaults,** for channels before their first setting. With the specification reset on, the reset (and its wait)
 *    does this, through [preparation]. With it off, each channel the file uses gets Reset All Controllers, bank select
 *    and program 0, and pitch bend centred.
 * 2. **The effects,** as in device preparation.
 * 3. **The [state][SynthState]** at the target, only what the file set: each device's SysEx in file order, then per
 *    channel the bank and program, each RPN/NRPN parameter, the controllers (the file's own reverb and chorus levels
 *    among them, so they follow the effects as in normal playback), pitch bend, channel pressure and poly pressure.
 *    If the file sent a system reset (GM, GM2, GS or XG) before the target, what it set before that is gone, and the
 *    reset goes out first, then a wait of [RESET_WAIT] as after any reset, then the rest.
 *
 * Like [DevicePreparation], it has no clock: [start] sends what it can, and [advance] lets the reset's wait pass and
 * sends the rest. While [isRunning], the caller must send nothing else.
 */
internal class CatchUp(
    private val settings: DevicePreparationSettings,
    private val ports: MidiPorts,
    private val preparation: DevicePreparation,
) {
    /** The state still to send once the preparation is done, or null when no catch-up is in progress. */
    private var pending: SynthState? = null

    /** How much of the wait after the file's own resets is left, or null when not waiting for them. */
    private var fileResetWaitLeft: Duration? = null

    /** Whether a catch-up has started and not all of it has been sent. */
    val isRunning: Boolean
        get() = pending != null

    /** How much of a wait after a reset is left before more of the catch-up can be sent, or null if none is. */
    val waitLeft: Duration?
        get() = if (isRunning) preparation.waitLeft ?: fileResetWaitLeft else null

    /**
     * Starts a catch-up to the state after [before] (the song's events before the target), on a song whose events are
     * [song]. Sends the defaults and, unless there's a reset to wait for, the rest too.
     */
    fun start(before: List<PortedEvent>, song: List<PortedEvent>) {
        if (settings.reset == null) sendDefaults(song)
        pending = SynthState(before, ports)
        fileResetWaitLeft = null
        preparation.start()
        if (!preparation.isRunning) sendState()
    }

    /**
     * Lets [elapsed] of clock time pass. If that ends a wait, the rest of the catch-up (or the next part of it) is
     * sent.
     *
     * @return How much of [elapsed] is left once the catch-up is out: all of it if none was in progress, none if it is
     * still waiting.
     */
    fun advance(elapsed: Duration): Duration {
        val state = pending ?: return elapsed
        var left = elapsed
        if (fileResetWaitLeft == null) {
            left = preparation.advance(elapsed)
            if (preparation.isRunning) return Duration.ZERO
            sendState()
        }
        val wait = fileResetWaitLeft ?: return if (isRunning) Duration.ZERO else left
        if (left < wait) {
            fileResetWaitLeft = wait - left
            return Duration.ZERO
        }
        finish(state)
        return left - wait
    }

    /** Abandons a catch-up in progress, sending nothing more. */
    fun cancel() {
        pending = null
        fileResetWaitLeft = null
    }

    /**
     * Once the preparation is done: sends the file's own resets from before the target, if any, and starts the wait
     * after them; otherwise the whole state.
     */
    private fun sendState() {
        val state = pending ?: return
        if (state.restoreResets()) fileResetWaitLeft = RESET_WAIT else finish(state)
    }

    private fun finish(state: SynthState) {
        pending = null // done before sending, so a send that throws can't leave the catch-up running for good
        fileResetWaitLeft = null
        state.restore()
    }

    /** Puts each channel [song] uses back to its defaults. */
    private fun sendDefaults(song: List<PortedEvent>) {
        song.mapNotNullTo(LinkedHashSet()) { (port, event) ->
            (event as? MidiEvent)?.let { ChannelKey.of(ports, port, it) }
        }.forEach { (device, channel) ->
            device.sendControlChangeMessage(channel, RESET_ALL_CONTROLLERS, 0)
            device.sendControlChangeMessage(channel, BANK_SELECT_MSB, 0)
            device.sendControlChangeMessage(channel, BANK_SELECT_LSB, 0)
            device.sendProgramChangeMessage(channel, 0)
            device.sendPitchBendMessage(channel, PITCH_BEND_CENTRE)
        }
    }
}
