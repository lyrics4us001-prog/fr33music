package com.fr33music.core.lyrics

data class TimedWord(
    val text: String,
    val timeMs: Long
)

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val isInstrumental: Boolean = false,
    val words: List<TimedWord> = emptyList()
)

data class ParsedLrc(
    val lines: List<LyricLine>,
    val offsetMs: Long = 0L
)

data class KaraokeFrameState(
    val activeIndex: Int,
    val showInstrumentalDots: Boolean,
    val nextVocalIndex1: Int,
    val nextVocalIndex2: Int
)

data class AlignedRomajiResult(
    val syncedLrc: String?,
    val plainText: String,
    val isExactSync: Boolean,
    val romajiLineCount: Int,
    val originalVocalLineCount: Int
)

class LrcParser {
    companion object {
        private val TIME_TAG_REGEX = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")
        private val WORD_TAG_REGEX = Regex("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>")
        private val OFFSET_TAG_REGEX = Regex("(?i)^\\[offset:\\s*([+-]?\\d+)\\s*\\]$")
        private val INSTRUMENTAL_TEXT_REGEX = Regex("(?i)^([♪♫🎵🎶\\s\\-–—•·.*~…]+|\\[?instrumental\\]?|\\(?instrumental\\)?)$")
        private val SECTION_HEADER_REGEX = Regex("^\\[[^\\]]{1,40}\\]$")
        private val SUBTITLE_CUE_REGEX = Regex("(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[.,](\\d{3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[.,](\\d{3})")

        private fun parseTimeComponents(minStr: String, secStr: String, fracStr: String): Long {
            val min = minStr.toLongOrNull() ?: 0L
            val sec = secStr.toLongOrNull() ?: 0L
            val fracMs = when (fracStr.length) {
                1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                3 -> fracStr.toLongOrNull() ?: 0L
                else -> 0L
            }
            return min * 60_000L + sec * 1_000L + fracMs
        }

        private fun parseTimedWords(lineBody: String, lineTimeMs: Long): List<TimedWord> {
            val wordMatches = WORD_TAG_REGEX.findAll(lineBody).toList()
            if (wordMatches.isEmpty()) return emptyList()

            val words = mutableListOf<TimedWord>()
            val firstStart = wordMatches.first().range.first
            if (firstStart > 0) {
                val prefix = lineBody.substring(0, firstStart)
                if (prefix.isNotBlank()) {
                    words.add(TimedWord(text = prefix, timeMs = lineTimeMs))
                }
            }

            for (i in wordMatches.indices) {
                val match = wordMatches[i]
                val wordTimeMs = parseTimeComponents(
                    match.groupValues[1],
                    match.groupValues[2],
                    match.groupValues[3]
                )
                val textStart = match.range.last + 1
                val textEnd = if (i + 1 < wordMatches.size) wordMatches[i + 1].range.first else lineBody.length
                if (textStart < textEnd) {
                    val segment = lineBody.substring(textStart, textEnd)
                    if (segment.isNotEmpty()) {
                        words.add(TimedWord(text = segment, timeMs = wordTimeMs))
                    }
                }
            }
            return words
        }

        /**
         * Parsea un LRC conservando el offset en [ParsedLrc.offsetMs] sin modificar los tiempos crudos de cada línea,
         * preservando líneas vacías/instrumentales y timestamps palabra por palabra `<mm:ss.xx>`.
         */
        fun parseWithMetadata(text: String?): ParsedLrc {
            if (text.isNullOrBlank()) return ParsedLrc(emptyList(), 0L)

            val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
            val lines = normalized.split("\n")
            var offsetMs = 0L
            val result = mutableListOf<LyricLine>()

            for (rawLine in lines) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) continue

                val offsetMatch = OFFSET_TAG_REGEX.matchEntire(trimmed)
                if (offsetMatch != null) {
                    offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                    continue
                }

                val matches = TIME_TAG_REGEX.findAll(trimmed).toList()
                if (matches.isEmpty()) continue

                val bodyAfterTimeTags = trimmed.replace(TIME_TAG_REGEX, "").trim()
                val cleanText = bodyAfterTimeTags.replace(WORD_TAG_REGEX, "").trim()
                val isInstrumental = cleanText.isEmpty() || INSTRUMENTAL_TEXT_REGEX.matches(cleanText)

                val parsedWords = if (!isInstrumental && matches.size == 1) {
                    val firstLineTime = parseTimeComponents(
                        matches[0].groupValues[1],
                        matches[0].groupValues[2],
                        matches[0].groupValues[3]
                    )
                    parseTimedWords(bodyAfterTimeTags, firstLineTime)
                } else {
                    emptyList()
                }

                for (match in matches) {
                    val rawTimeMs = parseTimeComponents(
                        match.groupValues[1],
                        match.groupValues[2],
                        match.groupValues[3]
                    )
                    result.add(
                        LyricLine(
                            timeMs = rawTimeMs,
                            text = if (isInstrumental) "" else cleanText,
                            isInstrumental = isInstrumental,
                            words = parsedWords
                        )
                    )
                }
            }

            return ParsedLrc(
                lines = result.sortedBy { it.timeMs },
                offsetMs = offsetMs
            )
        }

        fun parseLrc(text: String?): List<LyricLine> {
            val parsed = parseWithMetadata(text)
            if (parsed.offsetMs == 0L) return parsed.lines
            return parsed.lines.map { line ->
                line.copy(
                    timeMs = (line.timeMs - parsed.offsetMs).coerceAtLeast(0L),
                    words = line.words.map { w ->
                        w.copy(timeMs = (w.timeMs - parsed.offsetMs).coerceAtLeast(0L))
                    }
                )
            }
        }

        fun parse(lrcContent: String?): List<LyricLine> = parseLrc(lrcContent)

        /**
         * Calcula de forma unificada (para vista previa y Karaoke completo) la línea activa
         * y si debe mostrarse el indicador de pausa/intro instrumental.
         */
        fun computeKaraokeFrameState(
            lines: List<LyricLine>,
            effectivePosMs: Long
        ): KaraokeFrameState {
            if (lines.isEmpty()) {
                return KaraokeFrameState(
                    activeIndex = -1,
                    showInstrumentalDots = false,
                    nextVocalIndex1 = -1,
                    nextVocalIndex2 = -1
                )
            }

            val firstVocalIdx = lines.indexOfFirst { !it.isInstrumental && it.text.isNotBlank() }
            if (firstVocalIdx >= 0) {
                val firstVocalLine = lines[firstVocalIdx]
                if (firstVocalLine.timeMs >= 2500L && effectivePosMs < firstVocalLine.timeMs) {
                    val secondVocalIdx = ((firstVocalIdx + 1)..lines.lastIndex).firstOrNull {
                        !lines[it].isInstrumental && lines[it].text.isNotBlank()
                    } ?: -1
                    return KaraokeFrameState(
                        activeIndex = -1,
                        showInstrumentalDots = true,
                        nextVocalIndex1 = firstVocalIdx,
                        nextVocalIndex2 = secondVocalIdx
                    )
                }
            }

            val rawActiveIdx = lines.indexOfLast { it.timeMs <= effectivePosMs }
            val activeLine = if (rawActiveIdx in lines.indices) lines[rawActiveIdx] else null

            val nextVocalIdx1 = if (rawActiveIdx < 0) {
                firstVocalIdx
            } else {
                ((rawActiveIdx + 1)..lines.lastIndex).firstOrNull {
                    !lines[it].isInstrumental && lines[it].text.isNotBlank()
                } ?: -1
            }
            val nextVocalIdx2 = if (nextVocalIdx1 < 0) {
                -1
            } else {
                ((nextVocalIdx1 + 1)..lines.lastIndex).firstOrNull {
                    !lines[it].isInstrumental && lines[it].text.isNotBlank()
                } ?: -1
            }
            val nextVocalLine = if (nextVocalIdx1 in lines.indices) lines[nextVocalIdx1] else null

            val showDots = if (activeLine != null && nextVocalLine != null) {
                when {
                    activeLine.isInstrumental -> {
                        (nextVocalLine.timeMs - activeLine.timeMs) >= 2500L
                    }
                    activeLine.words.isNotEmpty() -> {
                        val afterLastWordMs = activeLine.words.last().timeMs + 1500L
                        (nextVocalLine.timeMs - afterLastWordMs) >= 2500L && effectivePosMs >= afterLastWordMs
                    }
                    else -> {
                        val gapMs = nextVocalLine.timeMs - activeLine.timeMs
                        val waitMs = (activeLine.text.length * 140L).coerceIn(6_000L, 9_000L)
                        gapMs >= 15_000L &&
                            (gapMs - waitMs) >= 3_000L &&
                            (effectivePosMs - activeLine.timeMs) >= waitMs
                    }
                }
            } else {
                false
            }

            return KaraokeFrameState(
                activeIndex = rawActiveIdx,
                showInstrumentalDots = showDots,
                nextVocalIndex1 = nextVocalIdx1,
                nextVocalIndex2 = nextVocalIdx2
            )
        }

        fun formatTimestamp(timeMs: Long): String {
            val safe = timeMs.coerceAtLeast(0L)
            val totalSeconds = safe / 1000L
            val minutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            val centis = (safe % 1000L) / 10L
            return "[%02d:%02d.%02d]".format(minutes, seconds, centis)
        }

        /**
         * Limpia encabezados tipo [Chorus], [Verse 1] y líneas vacías/instrumentales de un romaji plano.
         */
        fun cleanPlainRomajiLines(lines: List<String>): List<String> {
            return lines.map { it.trim() }
                .filter { line ->
                    line.isNotEmpty() &&
                        !SECTION_HEADER_REGEX.matches(line) &&
                        !INSTRUMENTAL_TEXT_REGEX.matches(line)
                }
        }

        /**
         * Alinea líneas de romaji en texto plano con los timestamps del LRC original.
         * Solo genera LRC sincronizado si el conteo de líneas vocales coincide exactamente,
         * preservando líneas instrumentales/vacías del LRC original para mantener intros y pausas.
         */
        fun alignPlainRomajiWithSyncedLrc(
            plainRomajiLines: List<String>,
            syncedOriginalLines: List<LyricLine>
        ): AlignedRomajiResult {
            val cleanedRomaji = cleanPlainRomajiLines(plainRomajiLines)
            val vocalIndices = syncedOriginalLines.indices.filter { idx ->
                val l = syncedOriginalLines[idx]
                !l.isInstrumental && l.text.isNotBlank()
            }

            if (cleanedRomaji.isEmpty() || vocalIndices.isEmpty()) {
                return AlignedRomajiResult(
                    syncedLrc = null,
                    plainText = cleanedRomaji.joinToString("\n"),
                    isExactSync = false,
                    romajiLineCount = cleanedRomaji.size,
                    originalVocalLineCount = vocalIndices.size
                )
            }

            if (cleanedRomaji.size == vocalIndices.size) {
                val romajiByOrigIdx = HashMap<Int, String>(vocalIndices.size)
                vocalIndices.forEachIndexed { romajiPos, origIdx ->
                    romajiByOrigIdx[origIdx] = cleanedRomaji[romajiPos]
                }
                val lrcOutput = buildString {
                    syncedOriginalLines.forEachIndexed { idx, line ->
                        val ts = formatTimestamp(line.timeMs)
                        val mappedText = romajiByOrigIdx[idx]
                        if (mappedText != null) {
                            append(ts).append(' ').append(mappedText).append('\n')
                        } else if (line.isInstrumental) {
                            append(ts).append('\n')
                        }
                    }
                }.trimEnd()

                return AlignedRomajiResult(
                    syncedLrc = lrcOutput,
                    plainText = cleanedRomaji.joinToString("\n"),
                    isExactSync = true,
                    romajiLineCount = cleanedRomaji.size,
                    originalVocalLineCount = vocalIndices.size
                )
            }

            return AlignedRomajiResult(
                syncedLrc = null,
                plainText = cleanedRomaji.joinToString("\n"),
                isExactSync = false,
                romajiLineCount = cleanedRomaji.size,
                originalVocalLineCount = vocalIndices.size
            )
        }

        /**
         * Convierte subtítulos WebVTT o SRT en formato LRC `[mm:ss.xx] texto`.
         */
        fun parseWebVttOrSrtToLrc(rawSubtitles: String): String? {
            if (rawSubtitles.isBlank()) return null
            val lines = rawSubtitles.replace("\r\n", "\n").replace("\r", "\n").split("\n")
            val result = mutableListOf<String>()
            var i = 0
            while (i < lines.size) {
                val line = lines[i].trim()
                val match = SUBTITLE_CUE_REGEX.find(line)
                if (match != null) {
                    val hours = match.groupValues[1].toLongOrNull() ?: 0L
                    val mins = match.groupValues[2].toLongOrNull() ?: 0L
                    val secs = match.groupValues[3].toLongOrNull() ?: 0L
                    val millis = match.groupValues[4].toLongOrNull() ?: 0L
                    val startMs = ((hours * 60L + mins) * 60L + secs) * 1000L + millis

                    val textParts = mutableListOf<String>()
                    i++
                    while (i < lines.size && lines[i].isNotBlank()) {
                        val cleaned = lines[i]
                            .replace(Regex("<[^>]+>"), "")
                            .replace("&amp;", "&")
                            .replace("&lt;", "<")
                            .replace("&gt;", ">")
                            .replace("&nbsp;", " ")
                            .trim()
                        if (cleaned.isNotEmpty()) {
                            textParts.add(cleaned)
                        }
                        i++
                    }
                    val joined = textParts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
                    if (joined.isNotEmpty()) {
                        result.add("${formatTimestamp(startMs)} $joined")
                    }
                }
                i++
            }
            return result.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
    }

    fun parseLrc(text: String?): List<LyricLine> = Companion.parseLrc(text)
    fun parse(lrcContent: String?): List<LyricLine> = Companion.parseLrc(lrcContent)
}
