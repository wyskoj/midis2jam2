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

/**
 * How a [Transport] plays its song, whichever driver runs it. The default plays at once, once, preparing the devices
 * not at all and logging any send that fails.
 *
 * @property preparation How the devices are [prepared][DevicePreparation] before the song plays: when the transport
 * is made, on every loop and every swap of song, and before each seek's catch-up.
 * @property isLooping Whether the song starts again from the start of its intro once the outro ends, rather than
 * finishing.
 * @property onError Where a send that fails is reported (by default, logged); playback carries on regardless.
 * @property startsPaused Whether the transport holds at the start of its intro until played, rather than playing at
 * once.
 */
data class TransportOptions(
    val preparation: DevicePreparationSettings = DevicePreparationSettings(),
    val isLooping: Boolean = false,
    val onError: (String, Throwable) -> Unit = ::logTransportFailure,
    val startsPaused: Boolean = false,
)
