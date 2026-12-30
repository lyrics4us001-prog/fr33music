package com.fr33music.core.data

import com.fr33music.core.domain.model.SubtitleTrack
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Caché en memoria de pistas de subtítulos descubiertas por NewPipeExtractor durante
 * la resolución del stream, evitando llamadas redundantes a StreamInfo.getInfo.
 */
@Singleton
class SubtitleTrackCache @Inject constructor() {
    private val cache = ConcurrentHashMap<String, List<SubtitleTrack>>()

    fun registerSubtitles(trackId: String, subtitles: List<SubtitleTrack>) {
        if (trackId.isNotBlank() && subtitles.isNotEmpty()) {
            cache[trackId] = subtitles
        }
    }

    fun getSubtitles(trackId: String): List<SubtitleTrack> = cache[trackId].orEmpty()
}
