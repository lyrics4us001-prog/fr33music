package com.fr33music.core.data

import android.content.Context
import com.fr33music.core.domain.model.ThumbnailResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class CoverQualityRecord(
    val tier: String,
    val width: Int,
    val height: Int,
    val checkedAtMs: Long
) {
    val pixelArea: Long get() = width.toLong() * height.toLong()
    val isMaxHd: Boolean get() = tier == ThumbnailResolver.TIER_MAX && width >= 1200
}

/**
 * Caché ligero en SharedPreferences para recordar la calidad real alcanzada
 * por cada portada de video/canción y evitar re-consultas de red innecesarias.
 */
@Singleton
class CoverQualityCache @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun get(videoId: String): CoverQualityRecord? {
        val raw = prefs.getString(videoId, null) ?: return null
        val parts = raw.split("|")
        if (parts.size != 4) return null
        val tier = parts[0]
        val width = parts[1].toIntOrNull() ?: return null
        val height = parts[2].toIntOrNull() ?: return null
        val checkedAtMs = parts[3].toLongOrNull() ?: return null
        return CoverQualityRecord(tier = tier, width = width, height = height, checkedAtMs = checkedAtMs)
    }

    fun put(videoId: String, tier: String, width: Int, height: Int, checkedAtMs: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putString(videoId, "$tier|$width|$height|$checkedAtMs")
            .apply()
    }

    fun shouldSkipNetworkCheck(
        videoId: String,
        localFile: File,
        forceRecheck: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val fileExists = localFile.exists() && localFile.length() > 8_000L
        val record = get(videoId) ?: return false

        // Si ya tenemos calidad máxima (>= 1200px) y el archivo existe en disco, nunca re-consultar la red.
        if (record.isMaxHd && fileExists) {
            return true
        }

        // Si no se fuerza re-comprobación y la calidad es < 1200px, respetar cooldown de 24h.
        if (!forceRecheck && fileExists && (nowMs - record.checkedAtMs) < COOLDOWN_MS) {
            return true
        }

        return false
    }

    companion object {
        private const val PREFS_NAME = "fr33music_cover_quality"
        const val COOLDOWN_MS = 24L * 60L * 60L * 1000L
    }
}
