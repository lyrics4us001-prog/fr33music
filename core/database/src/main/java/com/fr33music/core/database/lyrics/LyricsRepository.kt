package com.fr33music.core.database.lyrics

import android.content.Context
import android.util.Log
import com.fr33music.core.data.NetworkUtils
import com.fr33music.core.data.SubtitleTrackCache
import com.fr33music.core.database.dao.LyricsDao
import com.fr33music.core.database.dao.LyricsTranslationDao
import com.fr33music.core.database.datastore.SettingsDataStore
import com.fr33music.core.database.entity.LyricsEntity
import com.fr33music.core.database.entity.LyricsTranslationEntity
import com.fr33music.core.domain.model.LyricsResult
import com.fr33music.core.domain.model.Track
import com.fr33music.core.lyrics.LrcParser
import com.fr33music.core.lyrics.LyricLine
import com.fr33music.core.lyrics.RomajiQualityHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class LyricsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lyricsDao: LyricsDao,
    private val lyricsTranslationDao: LyricsTranslationDao,
    private val settingsDataStore: SettingsDataStore,
    private val subtitleTrackCache: SubtitleTrackCache,
    private val okHttpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        private const val TAG_ROMAJI = "Fr33Romaji"
    }

    suspend fun getLyrics(track: Track): LyricsResult = withContext(Dispatchers.IO) {
        // 1. Revisar caché local en Room
        val cached = lyricsDao.getLyricsSync(track.trackId)
        if (cached != null && (cached.plainText.isNotBlank() || !cached.syncedText.isNullOrBlank())) {
            val isManualSelection = cached.source == "lrclib_manual"
            if (!cached.syncedText.isNullOrBlank() || isManualSelection) {
                val effectivePlain = cached.plainText.ifBlank {
                    cached.syncedText?.let { cleanLrcTimestamps(it) }.orEmpty()
                }
                return@withContext LyricsResult(
                    plainText = effectivePlain,
                    syncedText = cached.syncedText
                )
            }
            // Si tiene plainText pero syncedText está vacío/nulo (y no fue selección manual) y hay internet, buscar mejor versión
            if (NetworkUtils.isNetworkAvailable(context)) {
                val lrclibLyrics = fetchFromLrclib(track.artistName, track.title, track.durationMs)
                if (lrclibLyrics != null && !lrclibLyrics.syncedText.isNullOrBlank()) {
                    val finalPlain = if (lrclibLyrics.plainText.isNotBlank()) lrclibLyrics.plainText else cached.plainText
                    lyricsDao.insertLyrics(
                        LyricsEntity(
                            trackId = track.trackId,
                            plainText = finalPlain,
                            syncedText = lrclibLyrics.syncedText,
                            source = "lrclib_auto"
                        )
                    )
                    return@withContext LyricsResult(
                        plainText = finalPlain,
                        syncedText = lrclibLyrics.syncedText
                    )
                }
            }
            return@withContext LyricsResult(
                plainText = cached.plainText,
                syncedText = null
            )
        }

        if (!NetworkUtils.isNetworkAvailable(context)) {
            return@withContext LyricsResult(
                plainText = "Letra no disponible",
                syncedText = null
            )
        }

        // 2. Intentar con LRCLIB (primero originales, luego limpios, priorizando syncedLyrics con ranking)
        val lrclibLyrics = fetchFromLrclib(track.artistName, track.title, track.durationMs)
        if (lrclibLyrics != null && (lrclibLyrics.plainText.isNotBlank() || !lrclibLyrics.syncedText.isNullOrBlank())) {
            val plain = if (lrclibLyrics.plainText.isNotBlank()) {
                lrclibLyrics.plainText
            } else {
                lrclibLyrics.syncedText?.let { cleanLrcTimestamps(it) }.orEmpty()
            }
            val finalPlain = plain.ifBlank { "Letra no disponible" }
            lyricsDao.insertLyrics(
                LyricsEntity(
                    trackId = track.trackId,
                    plainText = finalPlain,
                    syncedText = lrclibLyrics.syncedText,
                    source = "lrclib_auto"
                )
            )
            return@withContext LyricsResult(
                plainText = finalPlain,
                syncedText = lrclibLyrics.syncedText
            )
        }

        // 3. Fallback a lyrics.ovh (solo si no existe nada en LRCLIB; nunca sobrescribe syncedText existente)
        val cleanTitle = cleanTrackTitle(track.title, track.artistName)
        val cleanArtist = cleanArtistName(track.artistName)
        val ovhLyrics = fetchFromLyricsOvh(cleanArtist, cleanTitle)
        if (!ovhLyrics.isNullOrBlank()) {
            lyricsDao.insertLyrics(
                LyricsEntity(
                    trackId = track.trackId,
                    plainText = ovhLyrics,
                    syncedText = null,
                    source = "lyrics.ovh"
                )
            )
            return@withContext LyricsResult(
                plainText = ovhLyrics,
                syncedText = null
            )
        }

        LyricsResult(
            plainText = "Letra no disponible",
            syncedText = null
        )
    }

    suspend fun searchSyncedCandidates(track: Track): List<LyricsCandidateInfo> = withContext(Dispatchers.IO) {
        if (!NetworkUtils.isNetworkAvailable(context)) return@withContext emptyList()
        val cleanArtist = cleanArtistName(track.artistName)
        val cleanTitle = cleanTrackTitle(track.title, cleanArtist)
        val targetDurationSec = (track.durationMs / 1000L).coerceAtLeast(0L)

        val collected = mutableListOf<LyricsCandidateInfo>()
        val queries = buildList {
            if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) {
                val encArt = URLEncoder.encode(cleanArtist, StandardCharsets.UTF_8.toString())
                val encTit = URLEncoder.encode(cleanTitle, StandardCharsets.UTF_8.toString())
                add("track_name=$encTit&artist_name=$encArt")
            }
            val q = "$cleanArtist $cleanTitle".trim()
            if (q.isNotBlank()) {
                add("q=${URLEncoder.encode(q, StandardCharsets.UTF_8.toString())}")
            }
        }

        for (qs in queries) {
            collected.addAll(fetchLrclibSearchRaw(qs))
        }

        val distinctById = collected.distinctBy { "${it.id}_${it.trackName}_${it.artistName}_${it.durationSec}" }
        LyricsCandidateScorer.rankCandidates(
            candidates = distinctById,
            targetTitle = cleanTitle.ifBlank { track.title },
            targetArtist = cleanArtist.ifBlank { track.artistName },
            targetDurationSec = targetDurationSec
        )
    }

    suspend fun selectLyricsCandidate(trackId: String, candidate: LyricsCandidateInfo): LyricsResult = withContext(Dispatchers.IO) {
        val synced = candidate.syncedLyrics
        val plain = candidate.plainLyrics?.takeIf { it.isNotBlank() }
            ?: synced?.let { cleanLrcTimestamps(it) }
            ?: "Letra no disponible"

        lyricsDao.insertLyrics(
            LyricsEntity(
                trackId = trackId,
                plainText = plain,
                syncedText = synced,
                source = "lrclib_manual"
            )
        )
        // Limpiar traducción cacheada previa para este track porque cambió la versión de la letra
        lyricsTranslationDao.deleteTranslationsForTrack(trackId)
        LyricsResult(plainText = plain, syncedText = synced)
    }

    suspend fun getPlainText(track: Track): String = getLyrics(track).plainText

    suspend fun translateLines(
        trackId: String? = null,
        lines: List<String>,
        targetLang: String = "es"
    ): List<String>? = withContext(Dispatchers.IO) {
        if (lines.isEmpty()) return@withContext emptyList()

        // 1. Verificar caché offline de traducciones en Room
        if (!trackId.isNullOrBlank()) {
            val cached = lyricsTranslationDao.getTranslation(trackId, targetLang)
            if (cached != null && cached.translatedText.isNotBlank()) {
                val cachedLines = cached.translatedText.split("\n")
                if (cachedLines.size == lines.size) {
                    return@withContext cachedLines
                }
            }
        }

        if (!NetworkUtils.isNetworkAvailable(context)) {
            return@withContext null
        }

        val mode = settingsDataStore.translationMode.first()
        val apiKey = settingsDataStore.translationApiKey.first()

        // 2. Traducción contextual opcional con Gemini API si hay clave configurada y activa
        var usedEngine = "google_blocks"
        var finalResult: List<String>? = null

        if (mode == SettingsDataStore.TRANSLATION_MODE_AI && apiKey.isNotBlank()) {
            finalResult = translateWithGeminiAi(lines, targetLang, apiKey)
            if (finalResult != null && finalResult.size == lines.size) {
                usedEngine = "gemini"
            } else {
                finalResult = null
            }
        }

        // 3. Fallback / estándar: Google Translate por bloques de 6-12 líneas (preservando vacías)
        if (finalResult == null) {
            finalResult = LyricsCandidateScorer.translateWithBlockFallback(
                originalLines = lines,
                maxLinesPerBlock = 10,
                maxCharsPerBlock = 1800
            ) { block ->
                callGoogleTranslateSingle(block, targetLang)
            }
        }

        if (finalResult != null && finalResult.size == lines.size && !trackId.isNullOrBlank()) {
            lyricsTranslationDao.insertTranslation(
                LyricsTranslationEntity(
                    trackId = trackId,
                    targetLang = targetLang,
                    translatedText = finalResult.joinToString("\n"),
                    engine = usedEngine
                )
            )
        }

        finalResult
    }

    suspend fun getCachedRomaji(trackId: String): RomajiResolutionResult? = withContext(Dispatchers.IO) {
        val cached = lyricsTranslationDao.getTranslation(trackId, RomajiEngines.TARGET_LANG_ROMAJI)
            ?: return@withContext null
        if (cached.translatedText.isBlank()) return@withContext null
        val isSynced = LrcParser.parseWithMetadata(cached.translatedText).lines.isNotEmpty()
        RomajiResolutionResult(
            displayText = cached.translatedText,
            isSyncedLrc = isSynced,
            engine = cached.engine,
            isExactSync = isSynced
        )
    }

    suspend fun resolveBestRomaji(
        track: Track,
        originalSyncedText: String?,
        originalPlainText: String?,
        forceRefresh: Boolean = false
    ): RomajiResolutionResult? = withContext(Dispatchers.IO) {
        val cached = lyricsTranslationDao.getTranslation(track.trackId, RomajiEngines.TARGET_LANG_ROMAJI)
        if (cached != null && cached.translatedText.isNotBlank()) {
            if (cached.engine == RomajiEngines.ENGINE_MANUAL) {
                Log.d(TAG_ROMAJI, "Usando Romaji manual guardado en Room para ${track.trackId}")
                val isSynced = LrcParser.parseWithMetadata(cached.translatedText).lines.isNotEmpty()
                return@withContext RomajiResolutionResult(
                    displayText = cached.translatedText,
                    isSyncedLrc = isSynced,
                    engine = RomajiEngines.ENGINE_MANUAL,
                    isExactSync = isSynced
                )
            }
            if (!forceRefresh) {
                Log.d(TAG_ROMAJI, "Usando Romaji cacheado (${cached.engine}) para ${track.trackId}")
                val isSynced = LrcParser.parseWithMetadata(cached.translatedText).lines.isNotEmpty()
                return@withContext RomajiResolutionResult(
                    displayText = cached.translatedText,
                    isSyncedLrc = isSynced,
                    engine = cached.engine,
                    isExactSync = isSynced
                )
            }
        }

        if (!NetworkUtils.isNetworkAvailable(context)) {
            Log.d(TAG_ROMAJI, "Sin conexión y sin Romaji en caché para ${track.trackId}")
            return@withContext null
        }

        val originalSyncedLines = if (!originalSyncedText.isNullOrBlank()) {
            LrcParser.parseWithMetadata(originalSyncedText).lines
        } else {
            emptyList()
        }
        val originalPlainLines = originalPlainText
            ?.replace("\r\n", "\n")
            ?.replace("\r", "\n")
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val discovered = mutableListOf<RomajiCandidate>()

        // 1. LRCLIB romanized
        val lrclibCandidates = searchLrclibRomajiCandidates(track, originalSyncedLines, originalPlainLines)
        discovered.addAll(lrclibCandidates)
        val bestLrclib = lrclibCandidates.firstOrNull()
        if (bestLrclib != null) {
            Log.d(TAG_ROMAJI, "Escalón 1 (LRCLIB) exitoso para ${track.trackId}: ${bestLrclib.title} (synced=${bestLrclib.isSyncedLrc})")
            val finalResult = finalizeCandidateResult(bestLrclib, originalSyncedLines, discovered)
            persistRomajiResult(track.trackId, finalResult)
            return@withContext finalResult
        }
        Log.d(TAG_ROMAJI, "Escalón 1 (LRCLIB) sin candidato romanizado válido para ${track.trackId}")

        // 2. Genius Romanizations
        val geniusCandidates = searchGeniusRomajiCandidates(track, originalSyncedLines)
        discovered.addAll(geniusCandidates)
        val bestGenius = geniusCandidates.firstOrNull()
        if (bestGenius != null) {
            Log.d(TAG_ROMAJI, "Escalón 2 (Genius) exitoso para ${track.trackId}: ${bestGenius.title}")
            val finalResult = finalizeCandidateResult(bestGenius, originalSyncedLines, discovered)
            persistRomajiResult(track.trackId, finalResult)
            return@withContext finalResult
        }
        Log.d(TAG_ROMAJI, "Escalón 2 (Genius) sin resultado válido para ${track.trackId}")

        // 3. Subtítulos de YouTube vía NewPipeExtractor
        val ytCandidate = resolveFromYoutubeSubtitles(track)
        if (ytCandidate != null) {
            discovered.add(ytCandidate)
            Log.d(TAG_ROMAJI, "Escalón 3 (YouTube Subs) exitoso para ${track.trackId}: ${ytCandidate.title}")
            val finalResult = finalizeCandidateResult(ytCandidate, originalSyncedLines, discovered)
            persistRomajiResult(track.trackId, finalResult)
            return@withContext finalResult
        }
        Log.d(TAG_ROMAJI, "Escalón 3 (YouTube Subs) sin pista romanizada para ${track.trackId}")

        // 4a. Gemini Romaji (si hay API key configurada)
        val sourceLinesForAi = if (originalSyncedLines.isNotEmpty()) {
            originalSyncedLines.filter { !it.isInstrumental && it.text.isNotBlank() }.map { it.text }
        } else {
            originalPlainLines
        }
        if (sourceLinesForAi.isEmpty()) {
            return@withContext null
        }

        val geminiKey = settingsDataStore.translationApiKey.first()
        if (geminiKey.isNotBlank()) {
            val geminiLines = romanizeWithGemini(track, sourceLinesForAi, geminiKey)
            if (geminiLines != null && geminiLines.size == sourceLinesForAi.size) {
                Log.d(TAG_ROMAJI, "Escalón 4a (Gemini Romaji) exitoso para ${track.trackId}")
                val aligned = if (originalSyncedLines.isNotEmpty()) {
                    LrcParser.alignPlainRomajiWithSyncedLrc(geminiLines, originalSyncedLines)
                } else null
                val stored = aligned?.syncedLrc ?: geminiLines.joinToString("\n")
                val result = RomajiResolutionResult(
                    displayText = stored,
                    isSyncedLrc = aligned?.isExactSync == true,
                    engine = RomajiEngines.ENGINE_GEMINI_ROMAJI,
                    isExactSync = aligned?.isExactSync == true,
                    candidates = discovered
                )
                persistRomajiResult(track.trackId, result)
                return@withContext result
            }
        }

        // 4b. Último recurso: Google Translate dt=rm por bloques con sl a nivel de canción
        val autoLines = romanizeWithGoogleDtRm(sourceLinesForAi)
        if (autoLines != null && autoLines.size == sourceLinesForAi.size) {
            Log.d(TAG_ROMAJI, "Escalón 4b (Google dt=rm) usado como último recurso para ${track.trackId}")
            val aligned = if (originalSyncedLines.isNotEmpty()) {
                LrcParser.alignPlainRomajiWithSyncedLrc(autoLines, originalSyncedLines)
            } else null
            val stored = aligned?.syncedLrc ?: autoLines.joinToString("\n")
            val result = RomajiResolutionResult(
                displayText = stored,
                isSyncedLrc = aligned?.isExactSync == true,
                engine = RomajiEngines.ENGINE_AUTO_DT_RM,
                isExactSync = aligned?.isExactSync == true,
                candidates = discovered
            )
            persistRomajiResult(track.trackId, result)
            return@withContext result
        }

        null
    }

    suspend fun getRomajiCandidates(
        track: Track,
        originalSyncedText: String?,
        originalPlainText: String?
    ): List<RomajiCandidate> = withContext(Dispatchers.IO) {
        if (!NetworkUtils.isNetworkAvailable(context)) return@withContext emptyList()
        val originalSyncedLines = if (!originalSyncedText.isNullOrBlank()) {
            LrcParser.parseWithMetadata(originalSyncedText).lines
        } else {
            emptyList()
        }
        val originalPlainLines = originalPlainText
            ?.replace("\r\n", "\n")
            ?.replace("\r", "\n")
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val list = mutableListOf<RomajiCandidate>()
        list.addAll(searchLrclibRomajiCandidates(track, originalSyncedLines, originalPlainLines))
        list.addAll(searchGeniusRomajiCandidates(track, originalSyncedLines))
        resolveFromYoutubeSubtitles(track)?.let { list.add(it) }
        list.distinctBy { "${it.engine}_${it.id}_${it.title}" }
    }

    suspend fun selectRomajiCandidate(
        trackId: String,
        candidate: RomajiCandidate,
        originalSyncedText: String?
    ): RomajiResolutionResult = withContext(Dispatchers.IO) {
        val originalSyncedLines = if (!originalSyncedText.isNullOrBlank()) {
            LrcParser.parseWithMetadata(originalSyncedText).lines
        } else {
            emptyList()
        }
        val result = finalizeCandidateResult(candidate, originalSyncedLines, emptyList())
        persistRomajiResult(trackId, result)
        result
    }

    suspend fun saveManualRomaji(
        trackId: String,
        rawText: String,
        alignWithSyncedOriginal: Boolean,
        originalSyncedText: String?
    ): RomajiResolutionResult = withContext(Dispatchers.IO) {
        val trimmed = rawText.trim()
        val hasOwnLrc = LrcParser.parseWithMetadata(trimmed).lines.isNotEmpty()
        val result = if (hasOwnLrc) {
            RomajiResolutionResult(
                displayText = trimmed,
                isSyncedLrc = true,
                engine = RomajiEngines.ENGINE_MANUAL,
                isExactSync = true
            )
        } else if (alignWithSyncedOriginal && !originalSyncedText.isNullOrBlank()) {
            val origLines = LrcParser.parseWithMetadata(originalSyncedText).lines
            val aligned = LrcParser.alignPlainRomajiWithSyncedLrc(trimmed.lines(), origLines)
            val stored = aligned.syncedLrc ?: aligned.plainText
            RomajiResolutionResult(
                displayText = stored,
                isSyncedLrc = aligned.isExactSync,
                engine = RomajiEngines.ENGINE_MANUAL,
                isExactSync = aligned.isExactSync
            )
        } else {
            val cleaned = LrcParser.cleanPlainRomajiLines(trimmed.lines()).joinToString("\n")
            RomajiResolutionResult(
                displayText = cleaned.ifBlank { trimmed },
                isSyncedLrc = false,
                engine = RomajiEngines.ENGINE_MANUAL,
                isExactSync = false
            )
        }
        persistRomajiResult(trackId, result)
        result
    }

    suspend fun resetManualRomaji(
        track: Track,
        originalSyncedText: String?,
        originalPlainText: String?
    ): RomajiResolutionResult? = withContext(Dispatchers.IO) {
        lyricsTranslationDao.deleteTranslation(track.trackId, RomajiEngines.TARGET_LANG_ROMAJI)
        resolveBestRomaji(track, originalSyncedText, originalPlainText, forceRefresh = true)
    }

    private suspend fun persistRomajiResult(trackId: String, result: RomajiResolutionResult) {
        lyricsTranslationDao.insertTranslation(
            LyricsTranslationEntity(
                trackId = trackId,
                targetLang = RomajiEngines.TARGET_LANG_ROMAJI,
                translatedText = result.displayText,
                engine = result.engine
            )
        )
    }

    private fun finalizeCandidateResult(
        candidate: RomajiCandidate,
        originalSyncedLines: List<LyricLine>,
        discovered: List<RomajiCandidate>
    ): RomajiResolutionResult {
        if (candidate.isSyncedLrc) {
            return RomajiResolutionResult(
                displayText = candidate.rawText,
                isSyncedLrc = true,
                engine = candidate.engine,
                isExactSync = true,
                candidates = discovered
            )
        }
        if (originalSyncedLines.isNotEmpty()) {
            val aligned = LrcParser.alignPlainRomajiWithSyncedLrc(candidate.rawText.lines(), originalSyncedLines)
            return RomajiResolutionResult(
                displayText = aligned.syncedLrc ?: aligned.plainText,
                isSyncedLrc = aligned.isExactSync,
                engine = candidate.engine,
                isExactSync = aligned.isExactSync,
                candidates = discovered
            )
        }
        return RomajiResolutionResult(
            displayText = candidate.rawText,
            isSyncedLrc = false,
            engine = candidate.engine,
            isExactSync = false,
            candidates = discovered
        )
    }

    private fun searchLrclibRomajiCandidates(
        track: Track,
        originalSyncedLines: List<LyricLine>,
        originalPlainLines: List<String>
    ): List<RomajiCandidate> {
        val cleanArtist = cleanArtistName(track.artistName)
        val cleanTitle = cleanTrackTitle(track.title, cleanArtist).ifBlank { track.title }
        val targetDurationSec = (track.durationMs / 1000L).coerceAtLeast(0L)
        val origVocalCount = originalSyncedLines.count { !it.isInstrumental && it.text.isNotBlank() }
            .takeIf { it > 0 } ?: originalPlainLines.size

        val queries = buildList {
            if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) {
                val encArt = URLEncoder.encode(cleanArtist, StandardCharsets.UTF_8.toString())
                val encTit = URLEncoder.encode(cleanTitle, StandardCharsets.UTF_8.toString())
                add("track_name=$encTit&artist_name=$encArt")
            }
            val baseQ = "$cleanArtist $cleanTitle".trim()
            if (baseQ.isNotBlank()) {
                add("q=${URLEncoder.encode(baseQ, StandardCharsets.UTF_8.toString())}")
            }
            add("q=${URLEncoder.encode("$cleanTitle romaji", StandardCharsets.UTF_8.toString())}")
            add("q=${URLEncoder.encode("$cleanArtist $cleanTitle romanized", StandardCharsets.UTF_8.toString())}")
        }

        val rawCandidates = mutableListOf<LyricsCandidateInfo>()
        for (qs in queries) {
            rawCandidates.addAll(fetchLrclibSearchRaw(qs))
        }

        val distinct = rawCandidates.distinctBy { cand ->
            if (cand.id > 0L) "id_${cand.id}" else "${cand.trackName}_${cand.artistName}_${cand.durationSec}"
        }

        data class ScoredRomaji(val candidate: RomajiCandidate, val score: Double)
        val scored = mutableListOf<ScoredRomaji>()

        for (cand in distinct) {
            if (targetDurationSec > 0L && cand.durationSec != null && abs(cand.durationSec - targetDurationSec) > 6.0) {
                continue
            }
            val rawSynced = cand.syncedLyrics?.takeIf { it.isNotBlank() }
            val rawPlain = cand.plainLyrics?.takeIf { it.isNotBlank() }
            val chosenRaw = rawSynced ?: rawPlain ?: continue
            val bodyForCheck = if (rawSynced != null) cleanLrcTimestamps(rawSynced) else chosenRaw

            if (bodyForCheck.isBlank() || RomajiQualityHelper.containsNonLatinScript(bodyForCheck)) {
                continue
            }
            if (RomajiQualityHelper.isLikelyEnglishTranslation(bodyForCheck)) {
                Log.d(TAG_ROMAJI, "Descartado candidato LRCLIB por parecer traducción inglesa: ${cand.trackName}")
                continue
            }

            var score = 100.0
            if (rawSynced != null) score += 35.0
            val metaText = "${cand.trackName} ${cand.artistName} ${cand.albumName.orEmpty()}"
            if (RomajiQualityHelper.isRomanizationTag(metaText)) score += 30.0
            if (targetDurationSec > 0L && cand.durationSec != null) {
                score -= abs(cand.durationSec - targetDurationSec) * 4.0
            }
            if (origVocalCount > 0) {
                val candLineCount = LrcParser.cleanPlainRomajiLines(bodyForCheck.lines()).size
                val lineDiff = abs(candLineCount - origVocalCount)
                if (lineDiff == 0) score += 25.0 else if (lineDiff <= 2) score += 10.0 else score -= lineDiff
            }

            scored.add(
                ScoredRomaji(
                    candidate = RomajiCandidate(
                        id = cand.id.toString(),
                        title = cand.trackName,
                        artistOrSource = "${cand.artistName} • LRCLIB",
                        engine = RomajiEngines.ENGINE_LRCLIB_ROMANIZED,
                        rawText = chosenRaw,
                        isSyncedLrc = rawSynced != null,
                        durationSec = cand.durationSec
                    ),
                    score = score
                )
            )
        }

        return scored.sortedByDescending { it.score }.map { it.candidate }
    }

    private suspend fun searchGeniusRomajiCandidates(
        track: Track,
        originalSyncedLines: List<LyricLine>
    ): List<RomajiCandidate> {
        val cleanArtist = cleanArtistName(track.artistName)
        val cleanTitle = cleanTrackTitle(track.title, cleanArtist).ifBlank { track.title }
        val token = settingsDataStore.geniusApiToken.first()
        val queries = listOf(
            "$cleanArtist $cleanTitle romanized".trim(),
            "Genius Romanizations $cleanTitle".trim()
        ).distinct()

        data class GeniusHit(val id: String, val title: String, val artist: String, val url: String)
        val hits = mutableListOf<GeniusHit>()

        for (q in queries) {
            val encQ = URLEncoder.encode(q, StandardCharsets.UTF_8.toString())
            if (token.isNotBlank()) {
                val officialHits = fetchGeniusOfficialApi("https://api.genius.com/search?q=$encQ", token)
                for (obj in officialHits) {
                    val url = obj["url"]?.jsonPrimitive?.content ?: continue
                    val hitTitle = obj["title"]?.jsonPrimitive?.content ?: ""
                    val hitArtist = obj["primary_artist"]?.jsonObject?.get("name")?.jsonPrimitive?.content
                        ?: obj["artist_names"]?.jsonPrimitive?.content.orEmpty()
                    val id = obj["id"]?.jsonPrimitive?.content ?: url
                    hits.add(GeniusHit(id, hitTitle, hitArtist, url))
                }
            } else {
                val publicHits = fetchGeniusPublicSearch("https://genius.com/api/search/multi?per_page=5&q=$encQ")
                for (obj in publicHits) {
                    val url = obj["url"]?.jsonPrimitive?.content ?: continue
                    val hitTitle = obj["title"]?.jsonPrimitive?.content ?: ""
                    val hitArtist = obj["primary_artist"]?.jsonObject?.get("name")?.jsonPrimitive?.content
                        ?: obj["artist_names"]?.jsonPrimitive?.content.orEmpty()
                    val id = obj["id"]?.jsonPrimitive?.content ?: url
                    hits.add(GeniusHit(id, hitTitle, hitArtist, url))
                }
            }
        }

        val normTargetTitle = LyricsCandidateScorer.normalizeText(cleanTitle)
        val validHits = hits.distinctBy { it.url }.filter { hit ->
            val combinedMeta = "${hit.title} ${hit.artist}"
            val isRomTag = RomajiQualityHelper.isRomanizationTag(combinedMeta)
            val normHitTitle = LyricsCandidateScorer.normalizeText(hit.title)
            val titleMatches = normTargetTitle.isBlank() ||
                normHitTitle.contains(normTargetTitle) ||
                normTargetTitle.contains(normHitTitle)
            isRomTag && titleMatches
        }.take(2)

        val results = mutableListOf<RomajiCandidate>()
        for (hit in validHits) {
            val lyricsText = fetchGeniusPageLyrics(hit.url) ?: continue
            if (RomajiQualityHelper.containsNonLatinScript(lyricsText)) continue
            if (RomajiQualityHelper.isLikelyEnglishTranslation(lyricsText)) continue

            val aligned = if (originalSyncedLines.isNotEmpty()) {
                LrcParser.alignPlainRomajiWithSyncedLrc(lyricsText.lines(), originalSyncedLines)
            } else null

            results.add(
                RomajiCandidate(
                    id = hit.id,
                    title = hit.title,
                    artistOrSource = "${hit.artist} • Genius",
                    engine = RomajiEngines.ENGINE_GENIUS_ROMANIZED,
                    rawText = aligned?.syncedLrc ?: lyricsText,
                    isSyncedLrc = aligned?.isExactSync == true
                )
            )
        }
        return results
    }

    private fun fetchGeniusOfficialApi(url: String, token: String): List<JsonObject> {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("User-Agent", "Fr33Music/1.0 (Android)")
                .build()
            val body = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) return emptyList()
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body.trimStart().startsWith("<")) return emptyList()
            val root = json.parseToJsonElement(body).jsonObject
            val arr = root["response"]?.jsonObject?.get("hits")?.jsonArray ?: return emptyList()
            arr.mapNotNull { it.jsonObject["result"]?.jsonObject }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchGeniusPublicSearch(url: String): List<JsonObject> {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                .header("Accept", "application/json")
                .build()
            val body = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) return emptyList()
                resp.body?.string().orEmpty()
            }
            if (body.isBlank() || body.trimStart().startsWith("<")) return emptyList()
            val root = json.parseToJsonElement(body).jsonObject
            val sections = root["response"]?.jsonObject?.get("sections")?.jsonArray ?: return emptyList()
            val out = mutableListOf<JsonObject>()
            for (sec in sections) {
                val hits = sec.jsonObject["hits"]?.jsonArray ?: continue
                for (hit in hits) {
                    hit.jsonObject["result"]?.jsonObject?.let { out.add(it) }
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchGeniusPageLyrics(url: String): String? {
        return try {
            val fullUrl = if (url.startsWith("http")) url else "https://genius.com$url"
            val request = Request.Builder()
                .url(fullUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                .build()
            val html = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) return null
                resp.body?.string().orEmpty()
            }
            if (html.isBlank() || html.contains("cf-browser-verification") || html.contains("Just a moment...")) {
                return null
            }

            val containerRegex = Regex("""<div[^>]*data-lyrics-container="true"[^>]*>([\s\S]*?)</div>""")
            val matches = containerRegex.findAll(html).toList()
            if (matches.isEmpty()) return null

            val combined = matches.joinToString("\n") { m ->
                m.groupValues[1]
                    .replace(Regex("(?i)<br\\s*/?>"), "\n")
                    .replace(Regex("<[^>]+>"), "")
                    .replace("&amp;", "&")
                    .replace("&quot;", "\"")
                    .replace("&#x27;", "'")
                    .replace("&#39;", "'")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&nbsp;", " ")
            }

            val cleanedLines = LrcParser.cleanPlainRomajiLines(
                combined.lines().takeWhile { line ->
                    val lower = line.trim().lowercase()
                    !lower.startsWith("you might also like") && !lower.endsWith("embed")
                }
            )
            cleanedLines.takeIf { it.isNotEmpty() }?.joinToString("\n")
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveFromYoutubeSubtitles(track: Track): RomajiCandidate? {
        val subs = subtitleTrackCache.getSubtitles(track.trackId)
        if (subs.isEmpty()) return null
        val romajiSub = subs.firstOrNull { sub ->
            RomajiQualityHelper.isRomanizationTag("${sub.languageTag} ${sub.displayName}")
        } ?: return null

        return try {
            val request = Request.Builder()
                .url(romajiSub.url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                .build()
            val body = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) return null
                resp.body?.string().orEmpty()
            }
            val parsedLrc = LrcParser.parseWebVttOrSrtToLrc(body) ?: return null
            val plainCheck = cleanLrcTimestamps(parsedLrc)
            if (RomajiQualityHelper.containsNonLatinScript(plainCheck)) return null
            if (RomajiQualityHelper.isLikelyEnglishTranslation(plainCheck)) return null

            RomajiCandidate(
                id = "${track.trackId}_${romajiSub.languageTag}",
                title = romajiSub.displayName.ifBlank { romajiSub.languageTag },
                artistOrSource = "YouTube Subtítulos",
                engine = RomajiEngines.ENGINE_YOUTUBE_SUBS,
                rawText = parsedLrc,
                isSyncedLrc = true
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun romanizeWithGemini(track: Track, lines: List<String>, apiKey: String): List<String>? {
        return try {
            val numberedInput = lines.mapIndexed { idx, line -> "${idx + 1}. $line" }.joinToString("\n")
            val cleanArtist = cleanArtistName(track.artistName)
            val cleanTitle = cleanTrackTitle(track.title, cleanArtist).ifBlank { track.title }
            val prompt = """
                Provide the real sung romanization (romaji/romanized lyrics) of the song "$cleanTitle" by "$cleanArtist", aligned line-by-line with the original lyrics below.
                Rules:
                - Respect ateji or sung readings written in parentheses like 音(ね) -> ne.
                - Keep existing English phrases intact.
                - Do NOT translate the meaning into English or Spanish; output ONLY the romanized pronunciation.
                - Return ONLY a JSON array of strings with EXACTLY ${lines.size} elements, in the same order.
                Lines:
                $numberedInput
            """.trimIndent()

            val payload = buildJsonObject {
                put("contents", buildJsonArray {
                    add(buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", prompt) })
                        })
                    })
                })
                put("generationConfig", buildJsonObject {
                    put("responseMimeType", "application/json")
                })
            }.toString()

            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val request = Request.Builder()
                .url(url)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val bodyString = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.body == null) return null
                response.body?.string().orEmpty()
            }
            if (bodyString.isBlank()) return null

            val root = json.parseToJsonElement(bodyString).jsonObject
            val textResp = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("text")?.jsonPrimitive?.content ?: return null

            val cleanJson = textResp.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val arr = json.parseToJsonElement(cleanJson) as? JsonArray ?: return null
            if (arr.size != lines.size) return null
            arr.mapIndexed { idx, el -> (el as? JsonPrimitive)?.content?.trim()?.ifBlank { lines[idx] } ?: lines[idx] }
        } catch (_: Exception) {
            null
        }
    }

    private fun romanizeWithGoogleDtRm(lines: List<String>): List<String>? {
        val detectedSl = RomajiQualityHelper.detectPrimaryScriptLanguage(lines.joinToString("\n"))
        val preprocessed = lines.map { RomajiQualityHelper.preprocessFuriganaForRomaji(it) }
        return LyricsCandidateScorer.translateWithBlockFallback(
            originalLines = preprocessed,
            maxLinesPerBlock = 10,
            maxCharsPerBlock = 1800
        ) { block ->
            callGoogleDtRmSingle(block, detectedSl)
        }
    }

    private fun callGoogleDtRmSingle(lines: List<String>, sourceLang: String): List<String>? {
        if (lines.isEmpty()) return emptyList()
        return try {
            val requestBody = FormBody.Builder()
                .add("q", lines.joinToString("\n"))
                .build()

            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sourceLang&tl=en&dt=rm"
            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .header("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                .build()

            val bodyString = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.body == null) return null
                response.body?.string().orEmpty()
            }
            if (bodyString.isBlank()) return null

            val element = json.parseToJsonElement(bodyString)
            if (element !is JsonArray || element.isEmpty()) return null
            val segments = element[0] as? JsonArray ?: return null
            val fullRomaji = buildString {
                for (seg in segments) {
                    if (seg is JsonArray) {
                        // En dt=rm, la transliteración suele venir en el índice 3 (o 2); si falta, usar índice 0
                        val romajiPart = seg.getOrNull(3)?.let { (it as? JsonPrimitive)?.content }
                            ?: seg.getOrNull(2)?.let { (it as? JsonPrimitive)?.content }
                            ?: seg.getOrNull(0)?.let { (it as? JsonPrimitive)?.content }
                        if (!romajiPart.isNullOrEmpty()) {
                            append(romajiPart)
                        }
                    }
                }
            }
            val split = fullRomaji.replace("\r\n", "\n").replace("\r", "\n").split("\n").map { it.trim() }
            if (split.size == lines.size) split else null
        } catch (_: Exception) {
            null
        }
    }

    private fun callGoogleTranslateSingle(lines: List<String>, targetLang: String): List<String>? {
        if (lines.isEmpty()) return emptyList()
        return try {
            val textToTranslate = lines.joinToString("\n")
            val requestBody = FormBody.Builder()
                .add("q", textToTranslate)
                .build()

            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t"
            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .header("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                .build()

            val bodyString = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.body == null) return null
                response.body?.string().orEmpty()
            }
            if (bodyString.isBlank()) return null

            val element = json.parseToJsonElement(bodyString)
            if (element !is JsonArray || element.isEmpty()) return null

            val segments = element[0] as? JsonArray ?: return null
            val fullTranslated = buildString {
                for (seg in segments) {
                    if (seg is JsonArray && seg.isNotEmpty()) {
                        append(seg[0].jsonPrimitive.content)
                    }
                }
            }
            fullTranslated.replace("\r\n", "\n").replace("\r", "\n").split("\n").map { it.trim() }
        } catch (_: Exception) {
            null
        }
    }

    private fun translateWithGeminiAi(lines: List<String>, targetLang: String, apiKey: String): List<String>? {
        return try {
            val nonEmptyIndices = mutableListOf<Int>()
            val numberedInput = buildString {
                lines.forEachIndexed { idx, line ->
                    if (line.isNotBlank()) {
                        nonEmptyIndices.add(idx)
                        append("${nonEmptyIndices.size}. $line\n")
                    }
                }
            }
            if (nonEmptyIndices.isEmpty()) return lines

            val prompt = """
                Translate the following numbered song lyric lines into natural, idiomatic $targetLang.
                Respect slang, metaphors, and emotional tone instead of word-for-word literal translation.
                Return ONLY a JSON array of strings with EXACTLY ${nonEmptyIndices.size} elements, in the same order.
                Lines:
                $numberedInput
            """.trimIndent()

            val payload = buildJsonObject {
                put("contents", buildJsonArray {
                    add(buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", prompt) })
                        })
                    })
                })
                put("generationConfig", buildJsonObject {
                    put("responseMimeType", "application/json")
                })
            }.toString()

            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val request = Request.Builder()
                .url(url)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val bodyString = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.body == null) return null
                response.body?.string().orEmpty()
            }
            if (bodyString.isBlank()) return null

            val root = json.parseToJsonElement(bodyString).jsonObject
            val textResp = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("text")?.jsonPrimitive?.content ?: return null

            val cleanJson = textResp.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val arr = json.parseToJsonElement(cleanJson) as? JsonArray ?: return null
            if (arr.size != nonEmptyIndices.size) return null

            val output = lines.toMutableList()
            nonEmptyIndices.forEachIndexed { pos, origIdx ->
                output[origIdx] = (arr[pos] as? JsonPrimitive)?.content?.trim() ?: lines[origIdx]
            }
            output
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromLrclib(artist: String, title: String, trackDurationMs: Long = 0L): LyricsResult? {
        val rawArtist = artist.replace(Regex("(?i)\\s*-\\s*topic$"), "").trim()
        val cleanArtist = cleanArtistName(artist)
        val artistCandidates = listOf(rawArtist, cleanArtist).filter { it.isNotBlank() }.distinct()
        val titleCandidates = buildTitleCandidates(cleanArtist, title)
        val targetDurationSec = (trackDurationMs / 1000L).coerceAtLeast(0L)

        val allCandidates = mutableListOf<LyricsCandidateInfo>()
        var bestPlainFallback: LyricsResult? = null

        // 1. Recolectar candidatos de /api/get (sin detenerse en el primer hit sin comparar alternativas)
        for (art in artistCandidates) {
            for (cand in titleCandidates) {
                val getCandidate = fetchLrclibGetCandidate(art, cand, targetDurationSec)
                if (getCandidate != null) {
                    if (!getCandidate.syncedLyrics.isNullOrBlank()) {
                        allCandidates.add(getCandidate)
                    } else if (bestPlainFallback == null && !getCandidate.plainLyrics.isNullOrBlank()) {
                        bestPlainFallback = LyricsResult(plainText = getCandidate.plainLyrics, syncedText = null)
                    }
                }
            }
        }

        // 2. Recolectar candidatos de /api/search
        for (art in artistCandidates) {
            for (cand in titleCandidates) {
                val encodedArtist = URLEncoder.encode(art, StandardCharsets.UTF_8.toString())
                val encodedCandidate = URLEncoder.encode(cand, StandardCharsets.UTF_8.toString())
                allCandidates.addAll(fetchLrclibSearchRaw("track_name=$encodedCandidate&artist_name=$encodedArtist"))
            }
        }
        val q = "$cleanArtist ${titleCandidates.lastOrNull() ?: title}".trim()
        val encodedQ = URLEncoder.encode(q, StandardCharsets.UTF_8.toString())
        allCandidates.addAll(fetchLrclibSearchRaw("q=$encodedQ"))

        val distinctCandidates = allCandidates.distinctBy { cand ->
            if (cand.id > 0L) "id_${cand.id}" else "${cand.trackName}_${cand.artistName}_${cand.durationSec}"
        }

        val ranked = LyricsCandidateScorer.rankCandidates(
            candidates = distinctCandidates,
            targetTitle = titleCandidates.lastOrNull() ?: title,
            targetArtist = cleanArtist.ifBlank { rawArtist },
            targetDurationSec = targetDurationSec
        )

        val topSynced = ranked.firstOrNull()
        if (topSynced != null && !topSynced.syncedLyrics.isNullOrBlank()) {
            val effectivePlain = topSynced.plainLyrics?.takeIf { it.isNotBlank() }
                ?: cleanLrcTimestamps(topSynced.syncedLyrics)
            return LyricsResult(plainText = effectivePlain, syncedText = topSynced.syncedLyrics)
        }

        if (bestPlainFallback == null) {
            val plainCand = distinctCandidates.firstOrNull { !it.plainLyrics.isNullOrBlank() }
            if (plainCand != null) {
                bestPlainFallback = LyricsResult(plainText = plainCand.plainLyrics!!, syncedText = null)
            }
        }

        return bestPlainFallback
    }

    private fun buildTitleCandidates(artist: String, title: String): List<String> {
        val candidates = mutableListOf<String>()
        val raw = title.trim()
        if (raw.isNotBlank()) candidates.add(raw)

        val clean = cleanTrackTitle(title, artist)
        if (clean.isNotBlank() && !candidates.contains(clean)) {
            candidates.add(clean)
        }

        if (clean.contains(" - ")) {
            val afterDash = clean.substringAfter(" - ").trim()
            if (afterDash.isNotBlank() && !candidates.contains(afterDash)) {
                candidates.add(afterDash)
            }
        }

        return candidates
    }

    private fun fetchLrclibGetCandidate(artist: String, title: String, targetDurationSec: Long = 0L): LyricsCandidateInfo? {
        return try {
            val encodedArtist = URLEncoder.encode(artist, StandardCharsets.UTF_8.toString())
            val encodedTitle = URLEncoder.encode(title, StandardCharsets.UTF_8.toString())
            val durationParam = if (targetDurationSec > 0) "&duration=$targetDurationSec" else ""
            val url = "https://lrclib.net/api/get?artist_name=$encodedArtist&track_name=$encodedTitle$durationParam"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Fr33Music/1.0 (Android)")
                .build()

            val bodyString = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.body == null) return null
                response.body?.string().orEmpty()
            }
            if (bodyString.isBlank()) return null

            val jsonElement = json.parseToJsonElement(bodyString).jsonObject
            val apiDuration = jsonElement["duration"]?.jsonPrimitive?.content?.toDoubleOrNull()
            if (targetDurationSec > 0 && apiDuration != null && abs(apiDuration - targetDurationSec) > 15.0) {
                return null
            }

            val id = jsonElement["id"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            val trackName = jsonElement["trackName"]?.jsonPrimitive?.content ?: title
            val artistName = jsonElement["artistName"]?.jsonPrimitive?.content ?: artist
            val albumName = jsonElement["albumName"]?.jsonPrimitive?.content
            val plainLyrics = jsonElement["plainLyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            val syncedLyrics = jsonElement["syncedLyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

            if (plainLyrics == null && syncedLyrics == null) return null

            LyricsCandidateInfo(
                id = id,
                trackName = trackName,
                artistName = artistName,
                albumName = albumName,
                durationSec = apiDuration,
                plainLyrics = plainLyrics,
                syncedLyrics = syncedLyrics
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchLrclibSearchRaw(queryString: String): List<LyricsCandidateInfo> {
        return try {
            val url = "https://lrclib.net/api/search?$queryString"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Fr33Music/1.0 (Android)")
                .build()

            val bodyString = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.body == null) return emptyList()
                response.body?.string().orEmpty()
            }
            if (bodyString.isBlank()) return emptyList()

            val element = json.parseToJsonElement(bodyString)
            if (element !is JsonArray) return emptyList()

            element.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                val trackName = obj["trackName"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val artistName = obj["artistName"]?.jsonPrimitive?.content ?: ""
                val albumName = obj["albumName"]?.jsonPrimitive?.content
                val durationSec = obj["duration"]?.jsonPrimitive?.content?.toDoubleOrNull()
                val plainLyrics = obj["plainLyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val syncedLyrics = obj["syncedLyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                LyricsCandidateInfo(
                    id = id,
                    trackName = trackName,
                    artistName = artistName,
                    albumName = albumName,
                    durationSec = durationSec,
                    plainLyrics = plainLyrics,
                    syncedLyrics = syncedLyrics
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun cleanLrcTimestamps(lrcContent: String): String {
        return lrcContent
            .replace(Regex("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?\\]\\s*"), "")
            .replace(Regex("<\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?>"), "")
            .trim()
    }

    private fun fetchFromLyricsOvh(artist: String, title: String): String? {
        return try {
            val encodedArtist = URLEncoder.encode(artist, StandardCharsets.UTF_8.toString())
            val encodedTitle = URLEncoder.encode(title, StandardCharsets.UTF_8.toString())
            val url = "https://api.lyrics.ovh/v1/$encodedArtist/$encodedTitle"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Fr33Music/1.0 (Android)")
                .build()

            val bodyString = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.body == null) return null
                response.body?.string().orEmpty()
            }
            if (bodyString.isBlank()) return null

            val jsonElement = json.parseToJsonElement(bodyString).jsonObject
            jsonElement["lyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanTrackTitle(title: String, artist: String = ""): String {
        var result = title
            .replace(Regex("[\\p{So}\\p{Cs}\\p{Cc}\\p{Cf}\\u200D\\uFE0E\\uFE0F]"), "")
            .replace(Regex("(?i)[\\[\\(【\\{][^\\]\\)】\\}]*\\b(official|oficial|video|audio|visualizer|lyric|lyrics|letra|letras|videoclip|clip|hd|hq|4k|remaster|remastered|remasterizado|en\\s*vivo|live|explicit)\\b[^\\]\\)】\\}]*[\\]\\)】\\}]"), "")
            .replace(Regex("(?i)\\b(ft\\.|feat\\.|featuring).*"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        val cleanArtist = cleanArtistName(artist)
        if (cleanArtist.isNotBlank()) {
            val normArt = Normalizer.normalize(cleanArtist, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            val parts = result.split(Regex("\\s+[-–—|:]\\s+")).map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            if (parts.size >= 2) {
                val firstNorm = Normalizer.normalize(parts.first(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
                val lastNorm = Normalizer.normalize(parts.last(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
                if (firstNorm == normArt) parts.removeAt(0)
                if (parts.size >= 2 && lastNorm == normArt) parts.removeAt(parts.lastIndex)
                result = parts.joinToString(" - ")
            }
        }
        return result.trim(' ', '-', '–', '—', ':', '|')
    }

    private fun cleanArtistName(artist: String): String {
        return artist
            .replace(Regex("(?i)\\s*-\\s*topic$"), "")
            .replace(Regex("(?i)\\b(vevo)\\b"), "")
            .trim()
    }
}
