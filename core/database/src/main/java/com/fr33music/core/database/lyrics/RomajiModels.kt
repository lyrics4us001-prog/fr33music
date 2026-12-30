package com.fr33music.core.database.lyrics

data class RomajiCandidate(
    val id: String,
    val title: String,
    val artistOrSource: String,
    val engine: String,
    val rawText: String,
    val isSyncedLrc: Boolean,
    val durationSec: Double? = null
)

data class RomajiResolutionResult(
    val displayText: String,
    val isSyncedLrc: Boolean,
    val engine: String,
    val isExactSync: Boolean,
    val candidates: List<RomajiCandidate> = emptyList()
)

object RomajiEngines {
    const val TARGET_LANG_ROMAJI = "romaji"
    const val ENGINE_MANUAL = "manual"
    const val ENGINE_LRCLIB_ROMANIZED = "lrclib_romanized"
    const val ENGINE_GENIUS_ROMANIZED = "genius_romanized"
    const val ENGINE_YOUTUBE_SUBS = "youtube_subs"
    const val ENGINE_GEMINI_ROMAJI = "gemini_romaji"
    const val ENGINE_AUTO_DT_RM = "auto_dt_rm"
}
