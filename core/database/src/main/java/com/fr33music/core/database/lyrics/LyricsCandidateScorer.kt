package com.fr33music.core.database.lyrics

import java.text.Normalizer
import kotlin.math.abs

data class LyricsCandidateInfo(
    val id: Long = 0L,
    val trackName: String,
    val artistName: String,
    val albumName: String? = null,
    val durationSec: Double? = null,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
    val score: Double = 0.0
)

object LyricsCandidateScorer {

    private val UNWANTED_VARIANTS = listOf(
        "videos",
        "music video",
        "video",
        "lyrics",
        "live",
        "en vivo",
        "acoustic",
        "acustico",
        "slowed",
        "sped up",
        "remix",
        "cover",
        "instrumental"
    )

    private val TIME_TAG_REGEX = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")
    private val ENHANCED_WORD_TAG_REGEX = Regex("<\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?>")

    fun normalizeText(input: String): String {
        return Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun scoreCandidate(
        candidate: LyricsCandidateInfo,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Long
    ): Double {
        val synced = candidate.syncedLyrics
        if (synced.isNullOrBlank()) return -10_000.0

        var score = 100.0

        // 1. Diferencia de duración (0s-1s máximo puntaje; penalización fuerte >3s y >6s)
        if (targetDurationSec > 0L && candidate.durationSec != null && candidate.durationSec > 0.0) {
            val diff = abs(candidate.durationSec - targetDurationSec.toDouble())
            if (diff > 15.0) return -1_000.0
            score -= if (diff <= 1.0) diff * 2.0 else diff * 4.5
            if (diff > 3.0) score -= 25.0
            if (diff > 6.0) score -= 60.0
        } else {
            score -= 20.0
        }

        // 2. Coincidencia de título y artista normalizados
        val normTargetTitle = normalizeText(targetTitle)
        val normTargetArtist = normalizeText(targetArtist)
        val normCandTitle = normalizeText(candidate.trackName)
        val normCandArtist = normalizeText(candidate.artistName)

        if (normTargetTitle.isNotBlank() && normCandTitle.isNotBlank()) {
            when {
                normCandTitle == normTargetTitle -> score += 20.0
                normCandTitle.contains(normTargetTitle) || normTargetTitle.contains(normCandTitle) -> score += 8.0
            }
        }

        if (normTargetArtist.isNotBlank() && normCandArtist.isNotBlank()) {
            when {
                normCandArtist == normTargetArtist -> score += 15.0
                normCandArtist.contains(normTargetArtist) || normTargetArtist.contains(normCandArtist) -> score += 6.0
            }
        }

        // 3. Preferir lanzamientos/álbumes oficiales frente a entradas de video o compilaciones ruidosas
        val targetCombined = "$normTargetTitle $normTargetArtist"
        val normAlbum = normalizeText(candidate.albumName.orEmpty())
        val candCombined = "$normCandTitle $normCandArtist $normAlbum"
        for (variant in UNWANTED_VARIANTS) {
            val variantPattern = Regex("\\b${Regex.escape(variant)}\\b")
            if (variantPattern.containsMatchIn(candCombined) && !variantPattern.containsMatchIn(targetCombined)) {
                score -= 45.0
            }
        }
        if (normAlbum.isNotBlank() && !normAlbum.contains("videos") && !normAlbum.contains("video")) {
            score += 6.0
        }

        // 4. Cobertura y calidad de timestamps / Enhanced LRC
        val timeMatches = TIME_TAG_REGEX.findAll(synced).toList()
        val lineCount = timeMatches.size
        if (ENHANCED_WORD_TAG_REGEX.containsMatchIn(synced)) {
            score += 12.0
        }
        if (lineCount >= 10) {
            score += 6.0
        } else if (targetDurationSec > 60L && lineCount < 4) {
            score -= 30.0
        }
        if (targetDurationSec > 0L && timeMatches.isNotEmpty()) {
            val maxTimestampSec = timeMatches.maxOf { m ->
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                min * 60L + sec
            }
            if (maxTimestampSec > targetDurationSec + 15L) {
                score -= 25.0
            }
        }

        return score
    }

    fun rankCandidates(
        candidates: List<LyricsCandidateInfo>,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Long
    ): List<LyricsCandidateInfo> {
        return candidates
            .filter { !it.syncedLyrics.isNullOrBlank() }
            .map { cand ->
                cand.copy(score = scoreCandidate(cand, targetTitle, targetArtist, targetDurationSec))
            }
            .filter { it.score > -500.0 }
            .sortedByDescending { it.score }
    }

    /**
     * Traduce líneas preservando líneas vacías/instrumentales intactas y dividiendo en bloques
     * de 6-12 líneas (<= 1800 chars). Si algún bloque cambia el número de líneas, cae a sub-bloques
     * y finalmente línea a línea solo para ese bloque.
     */
    fun translateWithBlockFallback(
        originalLines: List<String>,
        maxLinesPerBlock: Int = 10,
        maxCharsPerBlock: Int = 1800,
        translateBlock: (List<String>) -> List<String>?
    ): List<String>? {
        if (originalLines.isEmpty()) return emptyList()

        val nonEmptyIndices = mutableListOf<Int>()
        val nonEmptyLines = mutableListOf<String>()
        originalLines.forEachIndexed { idx, line ->
            if (line.isNotBlank()) {
                nonEmptyIndices.add(idx)
                nonEmptyLines.add(line)
            }
        }
        if (nonEmptyLines.isEmpty()) return originalLines

        val blocks = mutableListOf<List<String>>()
        var currentBlock = mutableListOf<String>()
        var currentChars = 0
        for (line in nonEmptyLines) {
            val wouldExceedChars = currentBlock.isNotEmpty() && (currentChars + line.length + 1 > maxCharsPerBlock)
            val wouldExceedCount = currentBlock.size >= maxLinesPerBlock
            if (wouldExceedChars || wouldExceedCount) {
                blocks.add(currentBlock)
                currentBlock = mutableListOf()
                currentChars = 0
            }
            currentBlock.add(line)
            currentChars += line.length + 1
        }
        if (currentBlock.isNotEmpty()) {
            blocks.add(currentBlock)
        }

        fun resolveBlock(block: List<String>): List<String>? {
            val translated = translateBlock(block) ?: return null
            if (translated.size == block.size) {
                return translated
            }
            if (block.size == 1) {
                val joined = translated.joinToString(" ").trim()
                return listOf(joined.ifBlank { block.first() })
            }
            val mid = (block.size + 1) / 2
            val firstHalf = resolveBlock(block.subList(0, mid)) ?: return null
            val secondHalf = resolveBlock(block.subList(mid, block.size)) ?: return null
            return firstHalf + secondHalf
        }

        val translatedNonEmpty = mutableListOf<String>()
        for (block in blocks) {
            val resolved = resolveBlock(block) ?: return null
            translatedNonEmpty.addAll(resolved)
        }

        if (translatedNonEmpty.size != nonEmptyLines.size) return null

        val output = originalLines.toMutableList()
        nonEmptyIndices.forEachIndexed { pos, origIdx ->
            output[origIdx] = translatedNonEmpty[pos]
        }
        return output
    }
}
