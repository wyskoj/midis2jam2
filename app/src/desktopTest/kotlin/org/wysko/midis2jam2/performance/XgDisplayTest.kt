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

package org.wysko.midis2jam2.performance

import com.jme3.bounding.BoundingBox
import com.jme3.font.BitmapText
import com.jme3.scene.Spatial.CullHint
import org.wysko.kmidi.midi.TimeBasedSequence
import org.wysko.midis2jam2.domain.settings.AppSettings
import org.wysko.midis2jam2.manager.LyricManager
import org.wysko.midis2jam2.manager.XgDisplayManager
import org.wysko.midis2jam2.testing.HeadlessPerformance
import org.wysko.midis2jam2.testing.MidiFixtures
import org.wysko.midis2jam2.testing.SceneFootprint
import org.wysko.midis2jam2.testing.Spec
import org.wysko.midis2jam2.testing.withLyrics
import org.wysko.midis2jam2.world.font.evenlySpaced
import org.wysko.midis2jam2.world.lyric.renderString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The text a file sends to an XG synthesizer's display, in a running performance: that it is there when it should be,
 * follows the song wherever it is moved to, keeps clear of the lyrics, and leaves nothing behind.
 */
class XgDisplayTest {

    @Test
    fun `a file without display messages gets no XG display`() {
        HeadlessPerformance.start(MidiFixtures.withLyrics()).use { assertNull(it.display) }
    }

    @Test
    @Spec("xg-display.setting.toggle")
    fun `turning lyrics off removes the XG display`() {
        val lyricsOff = AppSettings().withLyrics { copy(isShowLyrics = false) }
        HeadlessPerformance.start(MidiFixtures.withXgDisplay(), settings = lyricsOff).use { assertNull(it.display) }
    }

    @Test
    @Spec("xg-display.displayed", "xg-display.seek", "xg-display.expires", "xg-display.replaces-screen")
    fun `the display shows what belongs at each point the song is moved to`() {
        withDisplay(MidiFixtures.withXgDisplay()) { performance, display ->
            // Forwards, backwards, then forwards again.
            listOf(
                0.5.seconds to NOTHING,
                1.5.seconds to rows("HELLO", ""),
                4.5.seconds to rows("", "WORLD"),
                5.5.seconds to NOTHING,
                7.5.seconds to rows("WELCOME", ""),
                2.5.seconds to rows("", "WORLD"),
                1.5.seconds to rows("HELLO", ""),
                0.5.seconds to NOTHING,
                8.5.seconds to NOTHING,
                7.5.seconds to rows("WELCOME", ""),
            ).forEach { (time, expected) ->
                performance.moveTo(time)
                val shown = performance.onEngineThread {
                    if (display.text.cullHint == CullHint.Always) NOTHING else display.text.text
                }
                assertEquals(expected, shown, "The wrong text is on screen $time into the song")
            }
        }
    }

    @Test
    @Spec("xg-display.setting.size")
    fun `the text follows the lyrics size but is never wider than the screen`() {
        val sizes = listOf(0.5, 3.0).map { size ->
            val settings = AppSettings().withLyrics { copy(lyricsSize = size) }
            withDisplay(MidiFixtures.withXgDisplay(), settings) { performance, display ->
                performance.moveTo(1.5.seconds)
                performance.onEngineThread {
                    val cell = display.text.font.charSet.getCharacter(' '.code).xAdvance * display.text.size / FONT_SIZE
                    val width = performance.app.camera.width
                    assertTrue(
                        cell * COLUMNS <= width + ROUNDING,
                        "At lyrics size $size the row is ${cell * COLUMNS} wide, and the screen $width",
                    )
                    assertEquals(
                        width / 2f,
                        display.text.localTranslation.x + cell * (1 + COLUMNS / 2),
                        ROUNDING,
                        "The sixteen cells should be centred",
                    )
                    display.text.size
                }
            }
        }
        assertEquals(FONT_SIZE / 2, sizes[0], "The text should be the lyrics size when it fits")
        assertTrue(sizes[1] > sizes[0], "A larger lyrics size should make the text larger")
    }

    @Test
    @Spec("xg-display.below-lyrics")
    fun `the display is at the top of the screen, or beneath the lyrics when there are some`() {
        val alone = withDisplay(MidiFixtures.withXgDisplay()) { performance, display ->
            performance.moveTo(1.5.seconds)
            performance.onEngineThread { display.text.localTranslation.y / performance.app.camera.height }
        }
        assertEquals(0.9f, alone, 0.001f, "Without lyrics the display belongs where the current lyric would be")

        // At the default size the fixture's lines wrap on the small headless screen; at half size they don't.
        listOf(0.5, 1.5).forEach { size ->
            val settings = AppSettings().withLyrics { copy(lyricsSize = size) }
            withDisplay(MidiFixtures.withXgDisplay(lyrics = true), settings) { performance, display ->
                performance.moveTo(1.5.seconds)
                performance.awaitFrames(SETTLE_FRAMES)
                performance.onEngineThread {
                    val controller = assertNotNull(
                        performance.app.stateManager.getState(LyricManager::class.java)?.controller
                    )
                    val lines = listOfNotNull(controller.currentLine, controller.upcomingLine).map { it.renderString() }
                    assertEquals(2, lines.size, "Both lines of lyrics should be showing")
                    val lyricsBottom = performance.app.guiNode.children.filterIsInstance<BitmapText>()
                        .filter { it.text in lines }
                        .minOf { it.worldBottom() }
                    assertTrue(
                        display.text.localTranslation.y <= lyricsBottom,
                        "At lyrics size $size the display starts at ${display.text.localTranslation.y}, over the " +
                            "lyrics, which reach down to $lyricsBottom",
                    )
                }
            }
        }
    }

    @Test
    fun `taking the display away leaves the engine as it was without it`() {
        withDisplay(MidiFixtures.withXgDisplay()) { performance, display ->
            performance.moveTo(1.5.seconds)
            val before = performance.onEngineThread { performance.app.guiNode.children.toList() }
            performance.onEngineThread { performance.app.stateManager.detach(display) }
            performance.awaitFrames(2)
            val after = performance.onEngineThread { performance.app.guiNode.children.toList() }
            assertEquals(before - display.text, after, "Only the display's own text should have gone")
        }
    }

    @Test
    @Spec("app.song-swap.leaves-nothing-behind")
    fun `songs with an XG display leave nothing behind when the next one starts`() {
        HeadlessPerformance.start(List(3) { MidiFixtures.withXgDisplay(lyrics = true) }).use { performance ->
            performance.playOutSong()
            val first = performance.onEngineThread { SceneFootprint.of(performance.app) }
            performance.playOutSong()
            val second = performance.onEngineThread { SceneFootprint.of(performance.app) }
            assertEquals(emptyList(), second.differencesFrom(first), "Something of the song before is still there")
        }
    }

    /**
     * The headless renderer draws nothing, so the spacing is checked in the font's numbers: rows only line up, and hold
     * still as letters come and go, if no character is wider than another or pulled about by kerning.
     */
    @Test
    fun `the evenly spaced font gives all characters the same cell and leaves the original alone`() {
        withDisplay(MidiFixtures.withXgDisplay()) { performance, _ ->
            val original = performance.app.assetManager.loadFont("Assets/Fonts/Inter.fnt")
            fun metrics() = (' '..'~').map { original.charSet.getCharacter(it.code).run { xOffset to xAdvance } }
            val before = metrics()

            val font = original.evenlySpaced()

            assertEquals(before, metrics(), "The shared font was changed")
            assertEquals(original.pageSize, font.pageSize)
            (0 until font.pageSize).forEach { assertSame(original.getPage(it), font.getPage(it)) }
            val cell = font.charSet.getCharacter('W'.code).xAdvance
            (' '..'~').forEach { char ->
                val glyph = assertNotNull(font.charSet.getCharacter(char.code), "The font has no '$char'")
                val source = original.charSet.getCharacter(char.code)
                assertEquals(cell, glyph.xAdvance, "'$char' is not as wide as the others")
                assertTrue(glyph.xOffset >= 0 && glyph.xOffset + glyph.width <= cell, "'$char' leaves its cell")
                assertEquals(source.page, glyph.page, "'$char' is read from the wrong page")
                assertTrue((' '..'~').all { glyph.getKerning(it.code) == 0 }, "'$char' is kerned")
            }
        }
    }

    private companion object {
        const val COLUMNS = 16

        /** What is on screen when the display is hidden. (The harness can't return null from the engine thread.) */
        const val NOTHING = ""
        const val FONT_SIZE = 64f
        const val ROUNDING = 0.01f

        /** Enough frames for the lyrics to ease into place. */
        const val SETTLE_FRAMES = 60

        val HeadlessPerformance.display: XgDisplayManager?
            get() = app.stateManager.getState(XgDisplayManager::class.java)

        fun <T> withDisplay(
            sequence: TimeBasedSequence,
            settings: AppSettings = AppSettings(),
            block: (HeadlessPerformance, XgDisplayManager) -> T,
        ): T = HeadlessPerformance.start(sequence, settings = settings).use { performance ->
            val display = assertNotNull(performance.display, "The file has display messages, but there is no XG display")
            block(performance, display).also { performance.throwIfEngineFailed() }
        }

        /** Holds the song at [time], and waits for the managers to have seen it. */
        fun HeadlessPerformance.moveTo(time: Duration) {
            onEngineThread {
                transport.pause()
                performance.playback.seek(time)
            }
            awaitFrames(2)
        }

        /** The text of a full screen, each row led by the blank cell that keeps it from shifting. */
        fun rows(upper: String, lower: String): String = " ${upper.padEnd(COLUMNS)}\n ${lower.padEnd(COLUMNS)}"

        fun BitmapText.worldBottom(): Float {
            updateGeometricState()
            val bound = worldBound as BoundingBox
            return bound.center.y - bound.yExtent
        }
    }
}
