package com.fr33music.core.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailResolverTest {

    @Test
    fun `candidateUrls orders maxresdefault jpg then webp then hq720 then sddefault then hqdefault`() {
        val videoId = "dQw4w9WgXcQ"
        val candidates = ThumbnailResolver.candidateUrls(videoId)

        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg",
                "https://i.ytimg.com/vi_webp/$videoId/maxresdefault.webp",
                "https://i.ytimg.com/vi/$videoId/hq720.jpg",
                "https://i.ytimg.com/vi/$videoId/sddefault.jpg",
                "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            ),
            candidates
        )
    }

    @Test
    fun `candidateUrls includes useful NewPipe url before sddefault and excludes mqdefault`() {
        val videoId = "dQw4w9WgXcQ"
        val newPipeHighRes = "https://i.ytimg.com/vi/$videoId/hq720_custom.jpg?sqp=abc"
        val withNewPipe = ThumbnailResolver.candidateUrls(videoId, newPipeHighRes)
        assertEquals(newPipeHighRes, withNewPipe[3])
        assertEquals("https://i.ytimg.com/vi/$videoId/sddefault.jpg", withNewPipe[4])

        val mqUrl = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"
        assertFalse(ThumbnailResolver.isUsefulExternalThumbnailUrl(mqUrl))
        val withoutMq = ThumbnailResolver.candidateUrls(videoId, mqUrl)
        assertFalse(withoutMq.contains(mqUrl))
    }

    @Test
    fun `shouldReplaceExistingCover rejects 120x90 placeholder and smaller covers`() {
        // Placeholder gris de YouTube (120x90) nunca debe reemplazar una portada existente
        assertFalse(
            ThumbnailResolver.shouldReplaceExistingCover(
                existingWidth = 480,
                existingHeight = 360,
                newWidth = 120,
                newHeight = 90
            )
        )

        // Una portada 480x360 nunca debe sobrescribir una 1280x720 existente
        assertFalse(
            ThumbnailResolver.shouldReplaceExistingCover(
                existingWidth = 1280,
                existingHeight = 720,
                newWidth = 480,
                newHeight = 360
            )
        )

        // Una portada 1280x720 sí debe reemplazar una 480x360 existente
        assertTrue(
            ThumbnailResolver.shouldReplaceExistingCover(
                existingWidth = 480,
                existingHeight = 360,
                newWidth = 1280,
                newHeight = 720
            )
        )
    }

    @Test
    fun `classifyTier maps resolutions accurately`() {
        assertEquals(ThumbnailResolver.TIER_MAX, ThumbnailResolver.classifyTier(1280, 720))
        assertEquals(ThumbnailResolver.TIER_HD, ThumbnailResolver.classifyTier(720, 405))
        assertEquals(ThumbnailResolver.TIER_SD, ThumbnailResolver.classifyTier(640, 480))
        assertEquals(ThumbnailResolver.TIER_HQ, ThumbnailResolver.classifyTier(480, 360))
    }
}
