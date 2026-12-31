package com.fr33music.feature.library

import java.text.Normalizer

object TrackMetadataParser {

    private val TOPIC_SUFFIX_REGEX = Regex("(?i)\\s*-\\s*topic$")
    private val VEVO_SUFFIX_REGEX = Regex("(?i)\\bvevo\\b")
    private val EMOJI_AND_CONTROL_REGEX = Regex("[\\p{So}\\p{Cs}\\p{Cc}\\p{Cf}\\u200D\\uFE0E\\uFE0F]")
    private val DIACRITICS_REGEX = Regex("\\p{M}+")
    private val SEPARATOR_SPLIT_REGEX = Regex("\\s+[-–—|:]\\s+")
    private val FEAT_REGEX = Regex("(?i)\\b(feat\\.?|ft\\.?|featuring|con)\\b")
    private val CON_LETRAS_REGEX = Regex("(?i)\\b(video\\s+con\\s+letras?|con\\s+letras?|en\\s+espanol|subtitulad[oa]s?|sub\\.?\\s*esp(?:anol)?|spanish\\s+sub|traducid[oa])\\b")
    private val BRACKET_REGEX = Regex("([\\[\\(【\\{])([^\\]\\)】\\}]*)([\\]\\)】\\}])")
    private val EMPTY_BRACKETS_REGEX = Regex("(\\[\\s*\\]|\\(\\s*\\)|【\\s*】|\\{\\s*\\})")
    private val WHITESPACE_REGEX = Regex("\\s+")

    // Frases promocionales ordenadas de más larga a más corta (comparación sin tildes ni mayúsculas)
    private val PROMO_PHRASES = listOf(
        "subtitulado al espanol",
        "subtitulado en espanol",
        "traducida al espanol",
        "official music video",
        "official lyric video",
        "video clip oficial",
        "video clip original",
        "video con letras",
        "video con letra",
        "official visualizer",
        "letra en espanol",
        "lyrics en espanol",
        "spanish lyrics",
        "official video",
        "official audio",
        "video original",
        "original video",
        "audio original",
        "original audio",
        "video oficial",
        "oficial video",
        "audio oficial",
        "clip oficial",
        "clip original",
        "lyric video",
        "video lyric",
        "music video",
        "video musical",
        "video clip",
        "videoclip",
        "full audio",
        "audio completo",
        "hd audio",
        "hq audio",
        "audio hd",
        "audio hq",
        "letra oficial",
        "sub. espanol",
        "sub espanol",
        "subs espanol",
        "spanish sub",
        "subtitulados",
        "subtitulada",
        "subtitulado",
        "subtitulos",
        "subtitulo",
        "traduccion",
        "traducida",
        "en espanol",
        "con letras",
        "con letra",
        "sub esp",
        "esp sub",
        "version oficial",
        "version original",
        "remasterizado",
        "remastered",
        "remaster",
        "visualizer",
        "visualizador",
        "full hd",
        "1080p",
        "720p",
        "60fps",
        "lyrics",
        "lyric",
        "letras",
        "letra",
        "subs",
        "uhd",
        "4k",
        "hd",
        "hq",
        "explicit",
        "clean",
        "audio",
        "video",
        "topic",
        "vevo",
        "oficial",
        "official"
    )

    // Versiones legítimas ordenadas de más específica a más general
    private val VERSION_RULES: List<Pair<Regex, String>> = listOf(
        Regex("(?i)\\bultra\\s+slowed\\b") to "Ultra Slowed",
        Regex("(?i)\\bsuper\\s+slowed\\b") to "Super Slowed",
        Regex("(?i)\\bslowed\\s*(?:\\+|&|/|and)\\s*reverb(?:ed)?\\b") to "Slowed + Reverb",
        Regex("(?i)\\bspeed\\s+up\\b|\\bsped\\s+up\\b") to "Sped Up",
        Regex("(?i)\\b8d\\s+audio\\b") to "8D Audio",
        Regex("(?i)\\b8d\\b") to "8D",
        Regex("(?i)\\bradio\\s+edit\\b") to "Radio Edit",
        Regex("(?i)\\ben\\s+vivo\\b") to "En Vivo",
        Regex("(?i)\\bacustico\\b") to "Acústico",
        Regex("(?i)\\bacoustic\\b") to "Acoustic",
        Regex("(?i)\\breverb(?:ed)?\\b") to "Reverbed",
        Regex("(?i)\\bslow(?:ed)?\\b") to "Slowed",
        Regex("(?i)\\brevers(?:e|ed)\\b") to "Reverse",
        Regex("(?i)\\bnightcore\\b") to "Nightcore",
        Regex("(?i)\\binstrumental\\b") to "Instrumental",
        Regex("(?i)\\bkaraoke\\b") to "Karaoke",
        Regex("(?i)\\bremix\\b") to "Remix",
        Regex("(?i)\\blive\\b") to "Live",
        Regex("(?i)\\bcover\\b") to "Cover",
        Regex("(?i)\\bdemo\\b") to "Demo",
        Regex("(?i)\\bextended\\b") to "Extended",
        Regex("(?i)\\bedit\\b") to "Edit",
        Regex("(?i)\\bmashup\\b") to "Mashup",
        Regex("(?i)\\bunplugged\\b") to "Unplugged",
        Regex("(?i)\\borchestral\\b") to "Orchestral"
    )

    private val UNPARENTHESIZED_FEAT_REGEX = Regex(
        "(?i)(?:^|\\s)(ft\\.?|feat\\.?|featuring)\\s+([^()\\[\\]{}]+)$"
    )

    private val VERSION_LOOKAHEAD_REGEX = Regex(
        "(?i)\\b(ultra\\s+slowed|super\\s+slowed|slowed\\s*(?:\\+|&|/|and)\\s*reverb(?:ed)?|slowed|slow|reverbed|reverb|sped\\s+up|speed\\s+up|reversed|reverse|nightcore|8d\\s+audio|8d|acoustic|acústico|acustico|instrumental|karaoke|remix|live|en\\s+vivo|cover|demo|extended|radio\\s+edit|edit|mashup|unplugged|orchestral)\\b"
    )

    private fun stripEmojisAndControl(input: String): String {
        return input.replace(EMOJI_AND_CONTROL_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun stripDiacritics(input: String): String {
        return Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace(DIACRITICS_REGEX, "")
    }

    private fun normalizeForComparison(input: String): String {
        return stripDiacritics(input)
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun matchesArtist(segment: String, artist: String): Boolean {
        val normSeg = normalizeForComparison(segment)
        val normArt = normalizeForComparison(artist)
        if (normSeg.isBlank() || normArt.isBlank()) return false
        return normSeg == normArt ||
            (normSeg.length >= 3 && normArt.contains(normSeg)) ||
            (normArt.length >= 3 && normSeg.contains(normArt))
    }

    private fun removePromoPhrases(input: String): String {
        var current = input
        do {
            val prev = current
            for (phrase in PROMO_PHRASES) {
                while (true) {
                    val norm = stripDiacritics(current)
                    val pattern = Regex("(?i)\\b${Regex.escape(phrase)}\\b")
                    val match = pattern.find(norm) ?: break
                    current = if (norm.length == current.length) {
                        current.removeRange(match.range)
                    } else {
                        norm.removeRange(match.range)
                    }
                    current = current.replace(WHITESPACE_REGEX, " ").trim()
                }
            }
            current = current.trim(' ', '-', '–', '—', '|', ':')
        } while (current != prev && current.isNotBlank())
        return current
    }

    private fun extractVersionsFromText(
        input: String,
        targetVersions: MutableList<String>
    ): String {
        var current = input
        for ((regex, label) in VERSION_RULES) {
            val norm = stripDiacritics(current)
            val match = regex.find(norm)
            if (match != null) {
                if (!targetVersions.any { it.equals(label, ignoreCase = true) }) {
                    targetVersions.add(label)
                }
                current = if (norm.length == current.length) {
                    current.removeRange(match.range)
                } else {
                    norm.removeRange(match.range)
                }
                current = current.replace(WHITESPACE_REGEX, " ").trim()
            }
        }
        return current
    }

    private fun stripArtistWithoutSeparator(title: String, artist: String): String {
        val normArtistWords = normalizeForComparison(artist).split(" ").filter { it.isNotBlank() }
        if (normArtistWords.isEmpty()) return title

        val titleWords = title.trim().split(WHITESPACE_REGEX).filter { it.isNotBlank() }
        if (titleWords.size <= normArtistWords.size) return title

        val normTitleWords = titleWords.map { normalizeForComparison(it) }
        val count = normArtistWords.size

        if (normTitleWords.take(count) == normArtistWords) {
            return titleWords.drop(count).joinToString(" ")
        }
        if (normTitleWords.takeLast(count) == normArtistWords) {
            return titleWords.dropLast(count).joinToString(" ")
        }
        return title
    }

    fun formatSingleLine(title: String, artist: String): String {
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        return if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) {
            "$cleanArtist - $cleanTitle"
        } else {
            cleanTitle.ifBlank { cleanArtist }
        }
    }

    fun parse(rawTitle: String, rawArtist: String): Pair<String, String> {
        var title = stripEmojisAndControl(rawTitle)
        var artist = stripEmojisAndControl(rawArtist)

        // Paso A: Quitar "- Topic" / "VEVO" del artista
        artist = artist.replace(TOPIC_SUFFIX_REGEX, "")
            .replace(VEVO_SUFFIX_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim(' ', '-', '–', '—')

        val hasValidArtist = artist.isNotBlank() &&
            !artist.equals("Desconocido", ignoreCase = true) &&
            !artist.equals("Artista Desconocido", ignoreCase = true) &&
            !artist.equals("Unknown", ignoreCase = true)

        val extractedCollabs = mutableListOf<String>()
        val extractedVersions = mutableListOf<String>()

        // Paso B1: Extraer bloques entre (), [], {}, 【】 (colaboraciones, versiones o basura)
        title = BRACKET_REGEX.replace(title) { matchResult ->
            val inner = matchResult.groupValues[2].trim()
            val normInner = stripDiacritics(inner).lowercase()
            val isRealCollab = FEAT_REGEX.containsMatchIn(normInner) && !CON_LETRAS_REGEX.containsMatchIn(normInner)
            if (isRealCollab) {
                val cleanedInner = removePromoPhrases(inner)
                    .trim(' ', '-', '–', '—', ',', ';', '|')
                if (cleanedInner.isNotBlank()) {
                    extractedCollabs.add("($cleanedInner)")
                }
                ""
            } else {
                val beforeVersionCount = extractedVersions.size
                val afterVersions = extractVersionsFromText(inner, extractedVersions)
                val remainingClean = removePromoPhrases(afterVersions)
                    .trim(' ', '-', '–', '—', ',', ';', '|', '+', '&', '/')
                if (extractedVersions.size > beforeVersionCount || remainingClean.isBlank()) {
                    ""
                } else {
                    matchResult.value
                }
            }
        }

        title = title.replace(EMPTY_BRACKETS_REGEX, "").replace(WHITESPACE_REGEX, " ").trim()

        // Paso C: Eliminar etiquetas promocionales sueltas antes de extraer colaboraciones sin paréntesis
        title = removePromoPhrases(title)

        // Paso B2: Extraer versiones sueltas sin paréntesis
        title = extractVersionsFromText(title, extractedVersions)

        // Paso B3: Extraer colaboraciones sueltas sin paréntesis (ft. X, feat. X, featuring X, con X)
        val unparenMatch = UNPARENTHESIZED_FEAT_REGEX.find(title)
        if (unparenMatch != null) {
            var guestPart = unparenMatch.groupValues[2].trim()
            val versionInGuest = VERSION_LOOKAHEAD_REGEX.find(stripDiacritics(guestPart))
            if (versionInGuest != null) {
                val prefixGuest = guestPart.substring(0, versionInGuest.range.first).trim()
                val trailingVersion = guestPart.substring(versionInGuest.range.first).trim()
                extractVersionsFromText(trailingVersion, extractedVersions)
                guestPart = prefixGuest
            }
            guestPart = removePromoPhrases(guestPart).trim(' ', '-', '–', '—', ',', ';', '|')
            if (guestPart.isNotBlank()) {
                extractedCollabs.add("(ft. $guestPart)")
                title = title.removeRange(unparenMatch.range).trim()
            }
        }

        // Paso D1: Eliminar repetición del artista con separador (" - ", " – ", " — ", " | ", " : ")
        if (SEPARATOR_SPLIT_REGEX.containsMatchIn(title)) {
            val parts = title.split(SEPARATOR_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                if (!hasValidArtist || rawArtist.contains("VEVO", ignoreCase = true) || rawArtist.contains("Topic", ignoreCase = true)) {
                    artist = parts.first()
                    title = parts.drop(1).joinToString(" - ")
                } else {
                    val mutableParts = parts.toMutableList()
                    if (mutableParts.size >= 2 && matchesArtist(mutableParts.first(), artist)) {
                        mutableParts.removeAt(0)
                    }
                    if (mutableParts.size >= 2 && matchesArtist(mutableParts.last(), artist)) {
                        mutableParts.removeAt(mutableParts.lastIndex)
                    }
                    title = mutableParts.joinToString(" - ")
                }
            }
        }

        // Paso D2: Eliminar repetición del artista sin separador (prefijo o sufijo por palabras)
        if (hasValidArtist) {
            title = stripArtistWithoutSeparator(title, artist)
        }

        // Segunda pasada para limpiar cualquier etiqueta residual tras quitar separadores/artista
        title = removePromoPhrases(title)

        // Limpieza final de signos marginales y espacios
        title = title.replace(WHITESPACE_REGEX, " ")
            .trim(' ', '-', '–', '—', ':', '"', '“', '”', ',', ';', '|', '/', '+')

        // Paso E: Composición final (<título limpio> + (ft. ...) + (Versión))
        val composed = buildList {
            if (title.isNotBlank()) add(title)
            addAll(extractedCollabs.distinct())
            addAll(extractedVersions.distinct().map { "($it)" })
        }.joinToString(" ").replace(WHITESPACE_REGEX, " ").trim()

        val finalTitle = composed.ifBlank { stripEmojisAndControl(rawTitle).ifBlank { rawTitle.trim() } }
        val finalArtist = artist.ifBlank { stripEmojisAndControl(rawArtist).ifBlank { rawArtist.trim() } }

        return Pair(finalTitle, finalArtist)
    }
}
