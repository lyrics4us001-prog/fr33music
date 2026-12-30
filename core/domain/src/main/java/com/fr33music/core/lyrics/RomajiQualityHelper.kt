package com.fr33music.core.lyrics

object RomajiQualityHelper {

    // Palabras funcionales/comunes exclusivas del inglés que no colisionan con sílabas romaji/pinyin (evitando "to", "no", "me", "so", "do", "go")
    private val ENGLISH_STOPWORDS = setOf(
        "the", "you", "and", "that", "with", "your", "from", "this", "what", "when",
        "where", "which", "don't", "i'm", "it's", "you're", "we're", "they're",
        "can't", "won't", "doesn't", "didn't", "will", "have", "has", "had",
        "know", "heart", "who", "did", "was", "were", "been", "are", "for",
        "not", "but", "there", "their", "would", "could", "should", "because",
        "before", "after", "never", "always", "every", "about", "they", "them",
        "then", "than", "into", "just", "only", "still", "even", "through",
        "though", "while"
    )

    private val WORD_TOKEN_REGEX = Regex("[a-zA-Z]+(?:'[a-zA-Z]+)?")
    private val FURIGANA_ATEJI_REGEX = Regex("([\\u4E00-\\u9FFF\\u3400-\\u4DBF]+)[\\(（]([\\u3040-\\u309F\\u30A0-\\u30FFー]+)[\\)）]")

    fun containsNonLatinScript(text: String): Boolean {
        for (ch in text) {
            val code = ch.code
            val isNonLatin =
                code in 0x3040..0x309F || // Hiragana
                code in 0x30A0..0x30FF || // Katakana
                code in 0x31F0..0x31FF || // Katakana Phonetic Extensions
                code in 0x4E00..0x9FFF || // CJK Unified Ideographs
                code in 0x3400..0x4DBF || // CJK Extension A
                code in 0xAC00..0xD7AF || // Hangul Syllables
                code in 0x1100..0x11FF || // Hangul Jamo
                code in 0x0400..0x04FF || // Cyrillic
                code in 0x0600..0x06FF || // Arabic
                code in 0x0900..0x097F || // Devanagari
                code in 0x0E00..0x0E7F    // Thai
            if (isNonLatin) return true
        }
        return false
    }

    fun detectPrimaryScriptLanguage(text: String): String {
        var jaCount = 0
        var koCount = 0
        var zhCount = 0
        for (ch in text) {
            val code = ch.code
            when {
                code in 0x3040..0x30FF -> jaCount++
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> koCount++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> zhCount++
            }
        }
        return when {
            jaCount > 0 -> "ja"
            koCount > 0 -> "ko"
            zhCount > 0 -> "zh-CN"
            else -> "auto"
        }
    }

    /**
     * Detecta si un texto en alfabeto latino es en realidad una traducción al inglés
     * en lugar de romaji/romanización (tolerando canciones bilingües con pocas frases en inglés).
     */
    fun isLikelyEnglishTranslation(text: String): Boolean {
        val tokens = WORD_TOKEN_REGEX.findAll(text.lowercase()).map { it.value }.toList()
        if (tokens.isEmpty()) return false

        val stopCount = tokens.count { it in ENGLISH_STOPWORDS }
        val ratio = stopCount.toDouble() / tokens.size.toDouble()

        return when {
            tokens.size < 4 -> stopCount >= 2 && ratio >= 0.50
            tokens.size < 16 -> stopCount >= 3 && ratio >= 0.18
            else -> (stopCount >= 3 && ratio >= 0.16) || (stopCount >= 8 && ratio >= 0.12)
        }
    }

    fun isRomanizationTag(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("romaji") ||
            lower.contains("romanized") ||
            lower.contains("romanization") ||
            lower.contains("pinyin") ||
            lower.contains("ja-latn") ||
            lower.contains("ko-latn") ||
            lower.contains("zh-latn")
    }

    /**
     * Reemplaza lecturas furigana/ateji como `音(ね)` por `ね` para que motores
     * de romanización automática usen la lectura cantada real.
     */
    fun preprocessFuriganaForRomaji(text: String): String {
        return text.replace(FURIGANA_ATEJI_REGEX) { match ->
            match.groupValues[2]
        }
    }
}
