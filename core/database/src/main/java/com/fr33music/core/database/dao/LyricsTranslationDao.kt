package com.fr33music.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.fr33music.core.database.entity.LyricsTranslationEntity

@Dao
interface LyricsTranslationDao {
    @Query("SELECT * FROM lyrics_translations WHERE trackId = :trackId AND targetLang = :targetLang LIMIT 1")
    suspend fun getTranslation(trackId: String, targetLang: String): LyricsTranslationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranslation(translation: LyricsTranslationEntity)

    @Query("DELETE FROM lyrics_translations WHERE trackId = :trackId")
    suspend fun deleteTranslationsForTrack(trackId: String)

    @Query("DELETE FROM lyrics_translations WHERE trackId = :trackId AND targetLang = :targetLang")
    suspend fun deleteTranslation(trackId: String, targetLang: String)
}
