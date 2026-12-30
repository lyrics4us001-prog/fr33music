package com.fr33music.core.domain.model

data class SubtitleTrack(
    val languageTag: String,
    val displayName: String,
    val url: String,
    val format: String = "vtt"
)

data class AudioStream(
    val url: String,
    val headers: Map<String, String>,
    val mime: String,
    val bitrateKbps: Int,
    val format: AudioFormat,
    val durationMs: Long = 0L,
    val bestThumbnailUrl: String? = null,
    val subtitleTracks: List<SubtitleTrack> = emptyList()
)
