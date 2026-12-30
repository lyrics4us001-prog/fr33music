package com.fr33music.core.domain.model

object ThumbnailResolver {
    private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    const val TIER_MAX = "max"
    const val TIER_HD = "hd"
    const val TIER_SD = "sd"
    const val TIER_HQ = "hq"

    fun extractVideoId(rawId: String?): String? {
        if (rawId.isNullOrBlank()) return null
        val cleaned = rawId.trim()
            .substringBefore("?")
            .substringBefore("&")
            .substringAfterLast("/")
            .trim()
        return if (YOUTUBE_ID_REGEX.matches(cleaned)) cleaned else null
    }

    fun isUsefulExternalThumbnailUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val lower = url.lowercase()
        if (lower.contains("/mqdefault.") || lower.contains("/default.")) return false
        return true
    }

    /**
     * Candidatas ordenadas de mayor a menor resolución real:
     * 1) maxresdefault.jpg (1280x720)
     * 2) maxresdefault.webp (1280x720)
     * 3) hq720.jpg (1280x720)
     * 4) URL de mayor resolución devuelta por NewPipeExtractor (si no es mqdefault/default)
     * 5) sddefault.jpg (640x480)
     * 6) hqdefault.jpg (480x360)
     */
    fun candidateUrls(videoId: String?, knownHighResUrl: String? = null): List<String> {
        val cleanId = extractVideoId(videoId) ?: return listOfNotNull(
            knownHighResUrl?.takeIf { isUsefulExternalThumbnailUrl(it) }
        )
        val list = mutableListOf(
            "https://i.ytimg.com/vi/$cleanId/maxresdefault.jpg",
            "https://i.ytimg.com/vi_webp/$cleanId/maxresdefault.webp",
            "https://i.ytimg.com/vi/$cleanId/hq720.jpg"
        )
        if (isUsefulExternalThumbnailUrl(knownHighResUrl) && !list.contains(knownHighResUrl)) {
            list.add(knownHighResUrl!!)
        }
        list.add("https://i.ytimg.com/vi/$cleanId/sddefault.jpg")
        list.add("https://i.ytimg.com/vi/$cleanId/hqdefault.jpg")
        return list
    }

    fun canonicalHighResUrl(videoId: String?): String? {
        val cleanId = extractVideoId(videoId) ?: return null
        return "https://i.ytimg.com/vi/$cleanId/maxresdefault.jpg"
    }

    fun fallbackUrl(videoId: String?): String? {
        val cleanId = extractVideoId(videoId) ?: return null
        return "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg"
    }

    fun classifyTier(width: Int, height: Int): String {
        return when {
            width >= 1200 -> TIER_MAX
            width >= 720 -> TIER_HD
            width >= 600 -> TIER_SD
            else -> TIER_HQ
        }
    }

    fun shouldReplaceExistingCover(existingWidth: Int, existingHeight: Int, newWidth: Int, newHeight: Int): Boolean {
        if (newWidth < 300 || newHeight < 180) return false
        val existingArea = existingWidth.toLong() * existingHeight.toLong()
        val newArea = newWidth.toLong() * newHeight.toLong()
        return newArea > existingArea
    }

    fun isLetterboxedFourByThreeUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.contains("/sddefault.jpg", ignoreCase = true) ||
            url.contains("/hqdefault.jpg", ignoreCase = true) ||
            url.contains("/mqdefault.jpg", ignoreCase = true) ||
            url.contains("/default.jpg", ignoreCase = true)
    }

    /**
     * Devuelve siempre una URL oficial anclada al videoId si es un ID válido de YouTube,
     * evitando parámetros sqp= que expiran. Si no hay videoId válido, limpia/mejora la URL dada.
     */
    fun resolveOfficialOrCleanUrl(videoId: String?, fallbackThumbnailUrl: String?): String? {
        val cleanId = extractVideoId(videoId)
        if (cleanId != null) {
            return canonicalHighResUrl(cleanId)
        }
        if (fallbackThumbnailUrl.isNullOrBlank()) return null
        return Track.upgradeThumbnail(fallbackThumbnailUrl)
    }
}
