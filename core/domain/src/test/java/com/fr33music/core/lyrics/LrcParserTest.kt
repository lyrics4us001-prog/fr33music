package com.fr33music.core.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LrcParserTest {

    @Test
    fun parseLrc_supportsMultipleFormatsCrlfOffsetAndMultipleTimestamps() {
        val lrc = "[ti:Test]\r\n[ar:Artist]\r\n[offset:500]\r\n[00:12.34]Primera línea\r\n[00:25.123][01:05:50]Estribillo <00:25.40>cantado\r\n[01:30]Final"
        val parsed = LrcParser.parseLrc(lrc)

        assertEquals(4, parsed.size)

        // 12_340 - 500 = 11_840
        assertEquals(11_840L, parsed[0].timeMs)
        assertEquals("Primera línea", parsed[0].text)

        // 25_123 - 500 = 24_623
        assertEquals(24_623L, parsed[1].timeMs)
        assertEquals("Estribillo cantado", parsed[1].text)

        // 65_500 - 500 = 65_000
        assertEquals(65_000L, parsed[2].timeMs)
        assertEquals("Estribillo cantado", parsed[2].text)

        // 90_000 - 500 = 89_500
        assertEquals(89_500L, parsed[3].timeMs)
        assertEquals("Final", parsed[3].text)
    }

    @Test
    fun parseWithMetadata_extractsTimedWordsOffsetAndInstrumentalLines() {
        val lrc = """
            [offset:250]
            [00:10.00]<00:10.00>Hola <00:10.50>mundo
            [00:20.00]
            [00:35.00]Segunda parte
        """.trimIndent()

        val parsed = LrcParser.parseWithMetadata(lrc)
        assertEquals(250L, parsed.offsetMs)
        assertEquals(3, parsed.lines.size)

        val first = parsed.lines[0]
        assertEquals(10_000L, first.timeMs)
        assertEquals("Hola mundo", first.text)
        assertEquals(false, first.isInstrumental)
        assertEquals(2, first.words.size)
        assertEquals("Hola ", first.words[0].text)
        assertEquals(10_000L, first.words[0].timeMs)
        assertEquals("mundo", first.words[1].text)
        assertEquals(10_500L, first.words[1].timeMs)

        val instrumental = parsed.lines[1]
        assertEquals(20_000L, instrumental.timeMs)
        assertEquals(true, instrumental.isInstrumental)
        assertEquals("", instrumental.text)

        val third = parsed.lines[2]
        assertEquals(35_000L, third.timeMs)
        assertEquals("Segunda parte", third.text)
    }

    @Test
    fun computeKaraokeFrameState_strictMonotonicRules() {
        // 1. Intro (firstLine.timeMs = 8000L)
        val introLines = listOf(
            LyricLine(timeMs = 8_000L, text = "First vocal line")
        )
        assertEquals(true, LrcParser.computeKaraokeFrameState(introLines, 0L).showInstrumentalDots)
        assertEquals(true, LrcParser.computeKaraokeFrameState(introLines, 7_999L).showInstrumentalDots)
        val atEightSec = LrcParser.computeKaraokeFrameState(introLines, 8_000L)
        assertEquals(false, atEightSec.showInstrumentalDots)
        assertEquals(0, atEightSec.activeIndex)

        // 2. Verso estirado en LRC estándar ("Above the hills of Akureyri", gap = 8500L) -> nunca punticos
        val stretchedLines = listOf(
            LyricLine(timeMs = 0L, text = "Above the hills of Akureyri"),
            LyricLine(timeMs = 8_500L, text = "Next verse")
        )
        for (pos in listOf(1_800L, 4_000L, 6_500L, 8_400L)) {
            val state = LrcParser.computeKaraokeFrameState(stretchedLines, pos)
            assertEquals("No debe mostrar punticos en $pos ms", false, state.showInstrumentalDots)
            assertEquals(0, state.activeIndex)
        }

        // 3. Solo largo implícito (gap = 20_000L, texto corto -> waitMs = 6000L) -> monotónico hasta nextLine
        val longSoloLines = listOf(
            LyricLine(timeMs = 0L, text = "Short"),
            LyricLine(timeMs = 20_000L, text = "Back after solo")
        )
        assertEquals(false, LrcParser.computeKaraokeFrameState(longSoloLines, 5_999L).showInstrumentalDots)
        assertEquals(true, LrcParser.computeKaraokeFrameState(longSoloLines, 6_000L).showInstrumentalDots)
        assertEquals(true, LrcParser.computeKaraokeFrameState(longSoloLines, 19_500L).showInstrumentalDots)
        assertEquals(false, LrcParser.computeKaraokeFrameState(longSoloLines, 20_000L).showInstrumentalDots)

        // 4. Línea vacía explícita (gap = 5000L) -> punticos en todo el hueco hasta nextTextLine.timeMs
        val explicitEmptyLines = listOf(
            LyricLine(timeMs = 1_000L, text = "Verse 1"),
            LyricLine(timeMs = 5_000L, text = "", isInstrumental = true),
            LyricLine(timeMs = 10_000L, text = "Verse 2")
        )
        assertEquals(true, LrcParser.computeKaraokeFrameState(explicitEmptyLines, 5_000L).showInstrumentalDots)
        assertEquals(true, LrcParser.computeKaraokeFrameState(explicitEmptyLines, 9_500L).showInstrumentalDots)
        assertEquals(false, LrcParser.computeKaraokeFrameState(explicitEmptyLines, 10_000L).showInstrumentalDots)
    }
}
