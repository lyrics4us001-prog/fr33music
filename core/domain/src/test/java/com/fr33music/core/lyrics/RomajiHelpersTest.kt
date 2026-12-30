package com.fr33music.core.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RomajiHelpersTest {

    @Test
    fun `anti-English filter accepts bilingual Japanese romaji and rejects full English translation`() {
        val bilingualRomaji = """
            0-ji no kado wo magatta tokoro de
            Kowareta tokei ga naite iru
            Save-my WORD, todoite kure
            Dare wo mamoru tame no ibara darou
        """.trimIndent()
        assertFalse(RomajiQualityHelper.isLikelyEnglishTranslation(bilingualRomaji))

        val englishTranslation = """
            At midnight the corner shattered
            Who did this thorn protect
            What you have known from the start
            That your heart will never forget this
        """.trimIndent()
        assertTrue(RomajiQualityHelper.isLikelyEnglishTranslation(englishTranslation))
    }

    @Test
    fun `preprocessFuriganaForRomaji replaces ateji kanji with parenthetical reading`() {
        assertEquals("ねが鳴る", RomajiQualityHelper.preprocessFuriganaForRomaji("音(ね)が鳴る"))
        assertTrue(RomajiQualityHelper.containsNonLatinScript("音(ね)が鳴る"))
        assertFalse(RomajiQualityHelper.containsNonLatinScript("ne ga naru"))
    }

    @Test
    fun `alignPlainRomajiWithSyncedLrc maps exact lines ignoring section headers and empty lines`() {
        val originalSynced = LrcParser.parseWithMetadata(
            """
            [00:05.00]
            [00:10.00] ゼロ時の角を曲がったところで
            [00:15.50] Save-my WORD
            [00:20.00]
            [00:25.00] 誰を守るための茨だろう
            """.trimIndent()
        ).lines

        val plainRomaji = listOf(
            "[Verse 1]",
            "",
            "0-ji no kado wo magatta tokoro de",
            "Save-my WORD",
            "",
            "[Chorus]",
            "Dare wo mamoru tame no ibara darou"
        )

        val aligned = LrcParser.alignPlainRomajiWithSyncedLrc(plainRomaji, originalSynced)
        assertTrue(aligned.isExactSync)
        assertEquals(3, aligned.romajiLineCount)
        assertEquals(3, aligned.originalVocalLineCount)
        assertNotNull(aligned.syncedLrc)

        val reparsed = LrcParser.parseWithMetadata(aligned.syncedLrc).lines
        assertEquals(5, reparsed.size)
        assertTrue(reparsed[0].isInstrumental)
        assertEquals("0-ji no kado wo magatta tokoro de", reparsed[1].text)
        assertEquals(10_000L, reparsed[1].timeMs)
        assertEquals("Save-my WORD", reparsed[2].text)
        assertEquals(15_500L, reparsed[2].timeMs)
        assertTrue(reparsed[3].isInstrumental)
        assertEquals("Dare wo mamoru tame no ibara darou", reparsed[4].text)
        assertEquals(25_000L, reparsed[4].timeMs)
    }

    @Test
    fun `alignPlainRomajiWithSyncedLrc does not corrupt timestamps when line counts differ`() {
        val originalSynced = LrcParser.parseWithMetadata(
            """
            [00:10.00] Línea 1
            [00:15.00] Línea 2
            [00:20.00] Línea 3
            """.trimIndent()
        ).lines

        val mismatchedRomaji = listOf(
            "Line 1",
            "Line 2"
        )

        val aligned = LrcParser.alignPlainRomajiWithSyncedLrc(mismatchedRomaji, originalSynced)
        assertFalse(aligned.isExactSync)
        assertNull(aligned.syncedLrc)
        assertEquals(2, aligned.romajiLineCount)
        assertEquals(3, aligned.originalVocalLineCount)
    }
}
