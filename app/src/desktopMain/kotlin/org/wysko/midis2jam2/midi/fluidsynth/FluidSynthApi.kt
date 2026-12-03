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

@file:Suppress("FunctionName", "FunctionNaming", "LongParameterList")

package org.wysko.midis2jam2.midi.fluidsynth

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference

/**
 * The FluidSynth C functions the desktop app uses, bound through JNA ([FluidSynthLibrary] loads it).
 *
 * `native/fluidsynth/symbols.txt` lists the same functions, so the build can check every library exports them: add a
 * function to both. The names and signatures are FluidSynth's own (its headers, in `include/fluidsynth/`); a
 * `Pointer` is a `fluid_settings_t*` or `fluid_synth_t*`, and FluidSynth's return codes are `FLUID_OK` (0) and
 * `FLUID_FAILED` (-1).
 */
internal interface FluidSynthApi : Library {
    fun fluid_version(major: IntByReference, minor: IntByReference, micro: IntByReference)

    fun fluid_version_str(): String

    /** Sets the [function] that FluidSynth's messages of [level] go to, or null for none. */
    fun fluid_set_log_function(level: Int, function: LogFunction?, data: Pointer?): Pointer?

    fun new_fluid_settings(): Pointer?

    fun delete_fluid_settings(settings: Pointer)

    fun fluid_settings_setint(settings: Pointer, name: String, value: Int): Int

    fun fluid_settings_setnum(settings: Pointer, name: String, value: Double): Int

    fun new_fluid_synth(settings: Pointer): Pointer?

    fun delete_fluid_synth(synth: Pointer)

    /** Loads the soundbank at [filename] (a path: FluidSynth reads it itself). Returns its id, or `FLUID_FAILED`. */
    fun fluid_synth_sfload(synth: Pointer, filename: String, resetPresets: Int): Int

    fun fluid_synth_noteon(synth: Pointer, channel: Int, key: Int, velocity: Int): Int

    fun fluid_synth_noteoff(synth: Pointer, channel: Int, key: Int): Int

    fun fluid_synth_cc(synth: Pointer, channel: Int, controller: Int, value: Int): Int

    fun fluid_synth_program_change(synth: Pointer, channel: Int, program: Int): Int

    /** [value] is the 14-bit pitch wheel position: 8192 is the center. */
    fun fluid_synth_pitch_bend(synth: Pointer, channel: Int, value: Int): Int

    fun fluid_synth_channel_pressure(synth: Pointer, channel: Int, value: Int): Int

    fun fluid_synth_key_pressure(synth: Pointer, channel: Int, key: Int, value: Int): Int

    /**
     * Handles a system exclusive message, [data] being its [length] bytes without the leading F0 or the trailing F7.
     * [handled] is set to 1 if FluidSynth recognised the message.
     */
    fun fluid_synth_sysex(
        synth: Pointer,
        data: ByteArray,
        length: Int,
        response: Pointer?,
        responseLength: Pointer?,
        handled: IntByReference?,
        dryRun: Int,
    ): Int

    /** The soundbank id, bank and preset playing on [channel]. */
    fun fluid_synth_get_program(
        synth: Pointer,
        channel: Int,
        soundbank: IntByReference,
        bank: IntByReference,
        preset: IntByReference,
    ): Int

    /**
     * Renders the next [length] frames as floats: the left channel into [left] from [leftOffset] every
     * [leftIncrement] floats, the right likewise. One buffer with offsets 0 and 1 and increments 2 makes it
     * interleaved stereo.
     */
    fun fluid_synth_write_float(
        synth: Pointer,
        length: Int,
        left: Pointer,
        leftOffset: Int,
        leftIncrement: Int,
        right: Pointer,
        rightOffset: Int,
        rightIncrement: Int,
    ): Int

    /** FluidSynth's log callback: `void (*)(int level, const char *message, void *data)`. */
    fun interface LogFunction : Callback {
        fun invoke(level: Int, message: String?, data: Pointer?)
    }
}

/** FluidSynth's return code for success. */
internal const val FLUID_OK = 0
