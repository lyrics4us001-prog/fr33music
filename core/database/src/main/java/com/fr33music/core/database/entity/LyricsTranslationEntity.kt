package com.fr33music.core.database.entity

import androidx.room.Entity

@Entity(
    tableName = "lyrics_translations",
    primaryKeys = ["trackId", "targetLang"]
)
data class LyricsTranslationEntity(
    val trackId: String,
    val targetLang: String,
    val translatedText: String,
    val engine: String,
    val timestamp: Long = System.currentTimeMillis()
)
