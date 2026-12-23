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

package org.wysko.midis2jam2.midi.sysex

import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.kmidi.midi.event.SysexEvent
import org.wysko.midis2jam2.instrument.algorithmic.Collector
import org.wysko.midis2jam2.manager.CollectorsManager.Companion.registerCollector
import org.wysko.midis2jam2.manager.PerformanceManager
import org.wysko.midis2jam2.world.lyric.LyricLine
import kotlin.time.Duration

data class SysExEvent<out M : SysExMessage>(val tick: Int, val time: Duration, val message: M)

fun TimeBasedSequence.sysExEvents(): List<SysExEvent<*>> =
    smf.tracks.flatMap { track ->
        track.events.mapNotNull { event ->
            if (event !is SysexEvent) return@mapNotNull null
            try {
                SysEx.decode(event.data)?.let { SysExEvent(event.tick, getTimeAtTick(event.tick), it) }
            } catch (_: SysExFormatException) {
                null
            }
        }
    }.sortedBy { it.tick }

class SysExMessagesReader(
    private val sequence: TimeBasedSequence,
){
    val events: List<SysExEvent<*>> by lazy { sequence.sysExEvents() }
    val stage: SysExCollector<StageMessage> by lazy { collector() }
    val camera: SysExCollector<CameraMessage> by lazy { collector() }
    val instrument: SysExCollector<InstrumentMessage> by lazy { collector() }

    internal inline fun <reified M : SysExMessage> collector(): SysExCollector<M> =
        SysExCollector(events.mapNotNull { e -> (e.message as? M)?.let { SysExEvent(e.tick, e.time, it) } })
}

class SysExCollector<M : SysExMessage>(
    private val events: List<SysExEvent<M>>,
) : Collector<SysExEvent<M>> {
    private var currentIndex = 0
    override fun peek(): SysExEvent<M>? = events.getOrNull(currentIndex)
    override fun prev(): SysExEvent<M>? = events.getOrNull(currentIndex - 1)
    override fun seek(time: Duration) {
        currentIndex = events.indexOfFirst { it.time >= time }
        if (currentIndex == -1) currentIndex = events.size
    }

    fun advanceAndCollect(time: Duration): List<SysExEvent<M>>? {
        val collectedEvents = mutableListOf<SysExEvent<M>>()
        while (currentIndex < events.size && events[currentIndex].time <= time) {
            collectedEvents.add(events[currentIndex])
            currentIndex++
        }

        // Return the collected events
        return collectedEvents.ifEmpty { null }
    }
}