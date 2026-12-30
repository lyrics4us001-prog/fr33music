package com.fr33music.core.database.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LyricsCandidateScorerTest {

    @Test
    fun rankCandidates_prefersClosestDurationAndPenalizesSlowedOrLive() {
        val candidates = listOf(
            LyricsCandidateInfo(
                id = 1L,
                trackName = "Song Title (Slowed + Reverb)",
                artistName = "Artist",
                durationSec = 200.0,
                syncedLyrics = "[00:05.00]slowed"
            ),
            LyricsCandidateInfo(
                id = 2L,
                trackName = "Song Title (Live)",
                artistName = "Artist",
                durationSec = 201.0,
                syncedLyrics = "[00:05.00]live"
            ),
            LyricsCandidateInfo(
                id = 3L,
                trackName = "Song Title",
                artistName = "Artist",
                durationSec = 208.0,
                syncedLyrics = "[00:05.00]far"
            ),
            LyricsCandidateInfo(
                id = 4L,
                trackName = "Song Title",
                artistName = "Artist",
                durationSec = 200.5,
                syncedLyrics = "[00:05.00]exact"
            )
        )

        val ranked = LyricsCandidateScorer.rankCandidates(
            candidates = candidates,
            targetTitle = "Song Title",
            targetArtist = "Artist",
            targetDurationSec = 200L
        )

        assertEquals(4, ranked.size)
        assertEquals(4L, ranked.first().id)
    }

    @Test
    fun translateWithBlockFallback_fallsBackWhenBlockChangesLineCountAndPreservesEmpty() {
        val input = listOf("Line 1", "", "Line 2", "Line 3", "Line 4")
        val result = LyricsCandidateScorer.translateWithBlockFallback(
            originalLines = input,
            maxLinesPerBlock = 4
        ) { block ->
            if (block.size > 1) {
                // Simular que el bloque se fusionó en una sola línea -> debe activar fallback por sub-bloques
                listOf(block.joinToString(" "))
            } else {
                listOf("ES:${block.first()}")
            }
        }

        assertNotNull(result)
        assertEquals(listOf("ES:Line 1", "", "ES:Line 2", "ES:Line 3", "ES:Line 4"), result)
    }

    @Test
    fun rankCandidates_exactDuration_prefersOfficialAlbumAndEnhancedLrcOverVideosAlbum() {
        val videoRelease = LyricsCandidateInfo(
            id = 10L,
            trackName = "Blinding Lights",
            artistName = "The Weeknd",
            albumName = "The Weeknd Videos",
            durationSec = 200.0,
            syncedLyrics = "[00:10.00]Yeah\n[00:15.00]I been tryna call"
        )
        val officialAlbum = LyricsCandidateInfo(
            id = 20L,
            trackName = "Blinding Lights",
            artistName = "The Weeknd",
            albumName = "After Hours",
            durationSec = 200.0,
            syncedLyrics = (1..12).joinToString("\n") { i ->
                val sec = 10 + i * 5
                "[00:${sec.toString().padStart(2, '0')}.00]<00:${sec.toString().padStart(2, '0')}.00>Line $i"
            }
        )

        val ranked = LyricsCandidateScorer.rankCandidates(
            candidates = listOf(videoRelease, officialAlbum),
            targetTitle = "Blinding Lights",
            targetArtist = "The Weeknd",
            targetDurationSec = 200L
        )

        assertEquals(2, ranked.size)
        assertEquals(20L, ranked.first().id)
    }
}
