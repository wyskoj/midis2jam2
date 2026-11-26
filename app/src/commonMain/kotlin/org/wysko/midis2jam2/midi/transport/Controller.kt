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

/** The MIDI control change numbers the transport sends, or reads from a song, by name. */
internal object Controller {
    /** Bank select, coarse (MSB). */
    const val BANK_SELECT_MSB = 0

    /** Data entry, coarse (MSB): sets the selected RPN/NRPN parameter. */
    const val DATA_ENTRY_MSB = 6

    /** Channel volume, coarse (MSB). */
    const val VOLUME_MSB = 7

    /** Pan, coarse (MSB). */
    const val PAN_MSB = 10

    /** Bank select, fine (LSB). */
    const val BANK_SELECT_LSB = 32

    /** Data entry, fine (LSB). */
    const val DATA_ENTRY_LSB = 38

    /** Channel volume, fine (LSB). */
    const val VOLUME_LSB = 39

    /** Pan, fine (LSB). */
    const val PAN_LSB = 42

    /** The sustain (damper) pedal: down at [PEDAL_DOWN_THRESHOLD] and above. */
    const val SUSTAIN_PEDAL = 64

    /** The sound controllers (sound variation, timbre, release time, ...). */
    val SOUND_CONTROLLERS = 70..79

    /** The reverb send level. */
    const val REVERB_LEVEL = 91

    /** The chorus send level. */
    const val CHORUS_LEVEL = 93

    /** The effects depths (reverb, tremolo, chorus, celeste, phaser). */
    val EFFECTS_DEPTHS = 91..95

    /** Data increment: steps the selected RPN/NRPN parameter up. */
    const val DATA_INCREMENT = 96

    /** Data decrement: steps the selected RPN/NRPN parameter down. */
    const val DATA_DECREMENT = 97

    /** NRPN select, fine (LSB). */
    const val NRPN_LSB = 98

    /** NRPN select, coarse (MSB). */
    const val NRPN_MSB = 99

    /** RPN select, fine (LSB). */
    const val RPN_LSB = 100

    /** RPN select, coarse (MSB). */
    const val RPN_MSB = 101

    /** All Sound Off: cuts every note at once, release and reverb tails too. */
    const val ALL_SOUND_OFF = 120

    /** Reset All Controllers. */
    const val RESET_ALL_CONTROLLERS = 121

    /** The channel mode messages (All Sound Off, Reset All Controllers, Local Control, All Notes Off, ...). */
    val CHANNEL_MODE = 120..127

    /**
     * The value from which a switch controller, such as [SUSTAIN_PEDAL], is on (the pedal is down): MIDI reads 0–63 as
     * off and 64–127 as on.
     */
    const val PEDAL_DOWN_THRESHOLD = 64
}
