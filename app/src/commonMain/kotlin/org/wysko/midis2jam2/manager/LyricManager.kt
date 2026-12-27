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

import com.jme3.app.Application
import org.wysko.kmidi.midi.event.MetaEvent
import org.wysko.midis2jam2.midi.xfLyrics
import org.wysko.midis2jam2.world.lyric.LyricController
import kotlin.time.Duration.Companion.seconds

/**
 * Displays the lyrics embedded in the MIDI file, when it has any.
 *
 * Only attached when the file actually contains lyric events and the setting is on, so a file
 * without lyrics costs nothing.
 */
class LyricManager(context: PerformanceManager, private val lyrics: List<MetaEvent.Lyric>) : BaseManager(context) {

    /** The controller driving the on-screen text, once this manager has initialised. */
    var controller: LyricController? = null
        private set

    override fun initialize(app: Application) {
        super.initialize(app)
        controller = LyricController(context, lyrics)
    }

    override fun update(tpf: Float) {
        super.update(tpf)
        controller?.tick(context.time, tpf.toDouble().seconds)
    }

    override fun cleanup(app: Application?) {
        controller?.detach()
        controller = null
        super.cleanup(app)
    }

    companion object {
        /**
         * Every lyric event in [this], in the order they are sung.
         *
         * A Yamaha XF file's are the ones in its karaoke track. If its other tracks have lyrics too, they are the same
         * words again, for players that can't read XF, so they are left out.
         */
        fun org.wysko.kmidi.midi.TimeBasedSequence.lyricEvents(): List<MetaEvent.Lyric> {
            val xfLyrics = smf.xfLyrics()
            if (xfLyrics.isNotEmpty()) return xfLyrics.also(::registerEvents)

            return smf.tracks
                .flatMap { it.events }
                .filterIsInstance<MetaEvent.Lyric>()
                .sortedBy { it.tick }
        }
    }
}
