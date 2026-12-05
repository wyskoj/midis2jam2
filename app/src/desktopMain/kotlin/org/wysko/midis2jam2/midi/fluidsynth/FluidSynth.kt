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

@file:Suppress("TooGenericExceptionCaught")

package org.wysko.midis2jam2.midi.fluidsynth

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import org.wysko.midis2jam2.midi.transport.DevicePreparationSettings
import org.wysko.midis2jam2.session.SoundbankLoadException
import java.io.File

/** The rate the desktop's FluidSynth renders at, live and for recordings. */
const val FLUIDSYNTH_SAMPLE_RATE: Int = 48_000

/**
 * How a [FluidSynth] is set up.
 *
 * [reverb] and [chorus] turn the effects themselves on or off. Sending a control change of 0 isn't enough to silence
 * them: a soundbank's presets can send to the effects on their own (GeneralUser GS's do).
 */
data class FluidSynthSettings(
    val reverb: Boolean = true,
    val chorus: Boolean = true,
    /**
     * The level going into the limiter: GeneralUser GS through the limiter at 0.9 is about as loud as Gervill. (Without
     * the limiter, FluidSynth's own default of 0.2 is needed to keep a busy song from clipping, and is far quieter.)
     */
    val gain: Double = 0.9,
) {
    companion object {
        /** The settings for the effects the user has on or off, as a transport would [prepare][preparation] them. */
        fun from(preparation: DevicePreparationSettings): FluidSynthSettings =
            FluidSynthSettings(reverb = preparation.isReverbOn, chorus = preparation.isChorusOn)
    }
}

/**
 * One FluidSynth synthesizer, with its settings, playing the 16 channels of one MIDI port from [soundbank] (any
 * soundbank FluidSynth can read: SF2 or DLS), or from no soundbank at all, which plays silence.
 *
 * It isn't safe to use from more than one thread at once, nor after [close]: [FluidSynthEngine] owns it and sees to
 * that. Throws [SoundbankLoadException] if the soundbank can't be loaded.
 */
internal class FluidSynth(private val api: FluidSynthApi, soundbank: File?, settings: FluidSynthSettings) :
    AutoCloseable {
    private val handles: Handles = create(settings)
    private val synth: Pointer get() = handles.synth

    init {
        if (soundbank != null && api.fluid_synth_sfload(synth, soundbank.absolutePath, 1) < 0) {
            close()
            throw SoundbankLoadException(soundbank.name)
        }
    }

    private var buffer = Memory(INITIAL_FRAMES * FLOATS_PER_FRAME * Float.SIZE_BYTES.toLong())
    private var scratch = FloatArray(INITIAL_FRAMES * FLOATS_PER_FRAME)

    private class Handles(val settings: Pointer, val synth: Pointer)

    private fun create(settings: FluidSynthSettings): Handles {
        val handle = api.new_fluid_settings() ?: error("FluidSynth couldn't make its settings")
        fun setting(name: String, value: Int) = check(api.fluid_settings_setint(handle, name, value) == FLUID_OK) {
            "FluidSynth refused $name = $value"
        }
        fun setting(name: String, value: Double) = check(api.fluid_settings_setnum(handle, name, value) == FLUID_OK) {
            "FluidSynth refused $name = $value"
        }
        try {
            setting("synth.sample-rate", FLUIDSYNTH_SAMPLE_RATE.toDouble())
            setting("synth.midi-channels", CHANNELS)
            setting("synth.polyphony", POLYPHONY)
            setting("synth.gain", settings.gain)
            setting("synth.reverb.active", if (settings.reverb) 1 else 0)
            setting("synth.chorus.active", if (settings.chorus) 1 else 0)
            // A look-ahead limiter at the end of the chain (5 ms), so loud passages don't clip.
            setting("synth.limiter.active", 1)
            // One render thread: the app renders on its own thread, a chunk at a time.
            setting("synth.cpu-cores", 1)
        } catch (e: IllegalStateException) {
            api.delete_fluid_settings(handle)
            throw e
        }
        val synth = api.new_fluid_synth(handle) ?: run {
            api.delete_fluid_settings(handle)
            error("FluidSynth couldn't make a synthesizer")
        }
        return Handles(handle, synth)
    }

    fun noteOn(channel: Int, note: Int, velocity: Int) {
        api.fluid_synth_noteon(synth, channel, note, velocity)
    }

    fun noteOff(channel: Int, note: Int) {
        api.fluid_synth_noteoff(synth, channel, note)
    }

    fun controlChange(channel: Int, controller: Int, value: Int) {
        api.fluid_synth_cc(synth, channel, controller, value)
    }

    fun programChange(channel: Int, program: Int) {
        api.fluid_synth_program_change(synth, channel, program)
    }

    fun pitchBend(channel: Int, value: Int) {
        api.fluid_synth_pitch_bend(synth, channel, value)
    }

    fun channelPressure(channel: Int, pressure: Int) {
        api.fluid_synth_channel_pressure(synth, channel, pressure)
    }

    fun keyPressure(channel: Int, note: Int, pressure: Int) {
        api.fluid_synth_key_pressure(synth, channel, note, pressure)
    }

    /** Sends a system exclusive message, with or without its F0 and F7. Returns whether FluidSynth recognised it. */
    fun systemExclusive(data: ByteArray): Boolean {
        val payload = sysexPayload(data)
        if (payload.isEmpty()) return false
        val handled = IntByReference()
        return api.fluid_synth_sysex(synth, payload, payload.size, null, null, handled, 0) == FLUID_OK &&
            handled.value == 1
    }

    /** The bank and preset playing on [channel]: bank 128 is FluidSynth's drum bank. */
    fun program(channel: Int): Pair<Int, Int> {
        val bank = IntByReference()
        val preset = IntByReference()
        api.fluid_synth_get_program(synth, channel, IntByReference(), bank, preset)
        return bank.value to preset.value
    }

    /** Renders the next [frames] frames and adds them, as interleaved stereo, to [mix] from frame [at]. */
    fun renderAdding(frames: Int, mix: FloatArray, at: Int) {
        val floats = frames * FLOATS_PER_FRAME
        if (buffer.size() < floats.toLong() * Float.SIZE_BYTES) buffer = Memory(floats.toLong() * Float.SIZE_BYTES)
        if (scratch.size < floats) scratch = FloatArray(floats)
        // One buffer for both channels: JNA copies each array argument separately, so passing one Java array for
        // both would lose one of them.
        api.fluid_synth_write_float(synth, frames, buffer, 0, FLOATS_PER_FRAME, buffer, 1, FLOATS_PER_FRAME)
        buffer.read(0, scratch, 0, floats)
        val offset = at * FLOATS_PER_FRAME
        for (i in 0 until floats) mix[offset + i] += scratch[i]
    }

    override fun close() {
        api.delete_fluid_synth(handles.synth)
        api.delete_fluid_settings(handles.settings)
    }

    companion object {
        /** The channels of one MIDI port. */
        const val CHANNELS: Int = 16

        /** Interleaved stereo. */
        const val FLOATS_PER_FRAME: Int = 2

        private const val POLYPHONY = 256
        private const val INITIAL_FRAMES = 4096
    }
}

/** [data] without a leading F0 or a trailing F7, as FluidSynth takes a system exclusive message. */
internal fun sysexPayload(data: ByteArray): ByteArray {
    var start = 0
    var end = data.size
    if (end > start && data[start] == SYSEX_START) start++
    if (end > start && data[end - 1] == SYSEX_END) end--
    return data.copyOfRange(start, end)
}

private const val SYSEX_START = 0xF0.toByte()
private const val SYSEX_END = 0xF7.toByte()

/** GeneralUser GS, the soundbank that ships with the app, which FluidSynth plays when no other is chosen. */
internal object BundledSoundfont {
    /** The name the user knows it by. */
    const val NAME: String = "GeneralUser GS"

    /** The resource it ships as (from `sharedAssets/`). */
    const val RESOURCE: String = "general_user.sf2"

    /** The soundbank as a file (FluidSynth only reads files), copied out the first time. */
    fun file(): File = try {
        CachedResource(RESOURCE, File(appCacheDirectory(), "general-user-gs")).file()
    } catch (e: Exception) {
        throw SoundbankLoadException(NAME, e)
    }

    /**
     * The soundbank to play: [chosen], or this one if none is. A chosen file that is gone is reported by name
     * ([SoundbankLoadException]), before anything is made that would need closing.
     */
    fun unlessChosen(chosen: File?): File =
        chosen?.also { if (!it.isFile) throw SoundbankLoadException(it.name) } ?: file()
}
