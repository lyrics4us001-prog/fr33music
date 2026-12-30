package com.fr33music.core.data

import android.content.Context
import com.fr33music.core.domain.model.ThumbnailResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gestor centralizado y deduplicado para garantizar que cada canción/video
 * conserve permanentemente la portada de mayor resolución real disponible
 * en `filesDir/downloads/{videoId}.jpg`.
 */
@Singleton
class CoverManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val coverQualityCache: CoverQualityCache
) {
    private val inFlightIds = ConcurrentHashMap.newKeySet<String>()
    private val knownUrls = ConcurrentHashMap<String, String>()

    fun registerKnownThumbnail(trackId: String, url: String?) {
        val cleanId = ThumbnailResolver.extractVideoId(trackId) ?: trackId
        if (ThumbnailResolver.isUsefulExternalThumbnailUrl(url)) {
            knownUrls[cleanId] = url!!
        }
    }

    fun getLocalCoverFile(trackId: String): File {
        val cleanId = ThumbnailResolver.extractVideoId(trackId) ?: trackId
        val downloadsDir = File(context.filesDir, "downloads")
        return File(downloadsDir, "$cleanId.jpg")
    }

    fun isMaxHdCached(trackId: String): Boolean {
        val cleanId = ThumbnailResolver.extractVideoId(trackId) ?: trackId
        val localFile = getLocalCoverFile(cleanId)
        val record = coverQualityCache.get(cleanId)
        if (record != null && record.isMaxHd && localFile.exists() && localFile.length() > 8_000L) {
            return true
        }
        val dims = ThumbnailDownloader.getImageDimensions(localFile)
        return dims != null && dims.first >= 1200
    }

    suspend fun ensureBestThumbnailSaved(
        trackId: String,
        knownUrl: String? = null,
        forceRecheck: Boolean = false
    ): CoverDownloadOutcome? = withContext(Dispatchers.IO) {
        val cleanId = ThumbnailResolver.extractVideoId(trackId) ?: trackId
        if (ThumbnailResolver.isUsefulExternalThumbnailUrl(knownUrl)) {
            knownUrls[cleanId] = knownUrl!!
        }
        val targetFile = getLocalCoverFile(cleanId)

        // Si ya tenemos calidad máxima (>= 1200px) en disco, o estamos dentro del cooldown de 24h, omitir red.
        if (coverQualityCache.shouldSkipNetworkCheck(cleanId, targetFile, forceRecheck)) {
            val cached = coverQualityCache.get(cleanId)
            return@withContext cached?.let {
                CoverDownloadOutcome(
                    saved = false,
                    width = it.width,
                    height = it.height,
                    tier = it.tier
                )
            }
        }

        // Si el archivo en disco ya es >= 1200px pero aún no estaba en CoverQualityCache, registrarlo y salir.
        if (!forceRecheck && targetFile.exists() && targetFile.length() > 8_000L) {
            val dims = ThumbnailDownloader.getImageDimensions(targetFile)
            if (dims != null && dims.first >= 1200) {
                val tier = ThumbnailResolver.classifyTier(dims.first, dims.second)
                coverQualityCache.put(cleanId, tier, dims.first, dims.second)
                return@withContext CoverDownloadOutcome(
                    saved = false,
                    width = dims.first,
                    height = dims.second,
                    tier = tier
                )
            }
        }

        if (!inFlightIds.add(cleanId)) {
            return@withContext null
        }

        try {
            val effectiveKnown = knownUrls[cleanId] ?: knownUrl
            val outcome = ThumbnailDownloader.downloadBestCoverWithResult(
                okHttpClient = okHttpClient,
                videoId = cleanId,
                targetFile = targetFile,
                fallbackUrl = effectiveKnown
            )
            if (outcome.width > 0 && outcome.height > 0) {
                coverQualityCache.put(cleanId, outcome.tier, outcome.width, outcome.height)
            }
            outcome
        } finally {
            inFlightIds.remove(cleanId)
        }
    }
}
