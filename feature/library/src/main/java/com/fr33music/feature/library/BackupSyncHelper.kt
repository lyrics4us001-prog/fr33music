package com.fr33music.feature.library

import com.fr33music.core.database.dao.PlaylistWithSongCount
import com.fr33music.core.database.entity.ArtistEntity
import com.fr33music.core.database.entity.TrackEntity
import com.fr33music.core.domain.model.PlaylistExportDto
import com.fr33music.core.domain.model.ThumbnailResolver
import com.fr33music.core.domain.model.TrackExportDto

/**
 * Normaliza URLs de imágenes para exportación JSON Android <-> Windows.
 * Descarta rutas locales (file:// o rutas de sistema) y ancla canciones al videoId oficial de YouTube.
 */
object BackupSyncHelper {

    fun normalizeExportImageUrl(url: String?, fallbackTrackId: String? = null): String? {
        val officialVideoUrl = ThumbnailResolver.canonicalHighResUrl(fallbackTrackId)
        if (officialVideoUrl != null) {
            return officialVideoUrl
        }
        val trimmed = url?.trim()
        if (!trimmed.isNullOrBlank() &&
            (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true))
        ) {
            return trimmed
        }
        val cleanId = fallbackTrackId?.trim()
        return if (!cleanId.isNullOrBlank()) {
            "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg"
        } else {
            null
        }
    }

    data class FlattenedPlaylistNode(
        val key: String,
        val dto: PlaylistExportDto,
        val parentKey: String?,
        val explicitParentName: String?
    )

    /**
     * Aplana playlists en formato plano (id/parentPlaylistId/parentName) o anidado (subPlaylists/children)
     * y las ordena topológicamente para que los padres siempre se procesen antes que los hijos.
     */
    fun flattenAndOrderPlaylists(dtos: List<PlaylistExportDto>): List<FlattenedPlaylistNode> {
        val allNodes = mutableListOf<FlattenedPlaylistNode>()
        var autoCounter = 0

        fun collect(dto: PlaylistExportDto, nestedParentKey: String?, nestedParentName: String?) {
            val key = if (dto.id != null) "id_${dto.id}" else "auto_${autoCounter++}"
            val parentKey = nestedParentKey ?: dto.parentPlaylistId?.let { "id_$it" }
            val parentName = nestedParentName ?: dto.parentName?.trim()?.takeIf { it.isNotEmpty() }

            allNodes.add(
                FlattenedPlaylistNode(
                    key = key,
                    dto = dto,
                    parentKey = parentKey,
                    explicitParentName = parentName
                )
            )

            val children = dto.subPlaylists + dto.children
            for (child in children) {
                collect(child, key, dto.name.trim().ifEmpty { "Playlist Importada" })
            }
        }

        for (dto in dtos) {
            collect(dto, null, null)
        }

        // Ordenación topológica (Kahn/DFS simple para soportar hijos declarados antes que padres en JSON plano)
        val byKey = allNodes.associateBy { it.key }
        val byNameLower = allNodes.groupBy { it.dto.name.trim().lowercase() }
        val ordered = mutableListOf<FlattenedPlaylistNode>()
        val visited = mutableSetOf<String>()
        val visiting = mutableSetOf<String>()

        fun visit(node: FlattenedPlaylistNode) {
            if (visited.contains(node.key)) return
            if (!visiting.add(node.key)) return // Evitar ciclos

            val parentByKey = node.parentKey?.let { byKey[it] }
            if (parentByKey != null) {
                visit(parentByKey)
            } else if (!node.explicitParentName.isNullOrBlank()) {
                val parentByName = byNameLower[node.explicitParentName.lowercase()]
                    ?.firstOrNull { it.key != node.key }
                if (parentByName != null) {
                    visit(parentByName)
                }
            }

            visiting.remove(node.key)
            if (visited.add(node.key)) {
                ordered.add(node)
            }
        }

        for (node in allNodes) {
            visit(node)
        }
        return ordered
    }

    interface StorageAdapter {
        suspend fun getAllPlaylists(): List<PlaylistWithSongCount>
        suspend fun insertPlaylist(name: String, thumbnailUrl: String?, parentPlaylistId: Long?): Long
        suspend fun updatePlaylistThumbnail(playlistId: Long, thumbnailUrl: String)
        suspend fun getTrack(id: String): TrackEntity?
        suspend fun insertTrack(track: TrackEntity)
        suspend fun updateTrack(track: TrackEntity)
        suspend fun insertSongToPlaylistIgnore(playlistId: Long, trackId: String, addedAt: Long)
        suspend fun getArtist(name: String): ArtistEntity?
        suspend fun insertArtist(artist: ArtistEntity)
        fun isValidExistingImage(url: String?): Boolean
    }

    data class ImportPlaylistsResult(
        val newPlaylistsCount: Int,
        val reusedPlaylistsCount: Int,
        val tracksProcessedCount: Int
    )

    suspend fun upsertTrackPreservingLocal(
        trackDto: TrackExportDto,
        defaultSavedWhenNull: Boolean,
        storage: StorageAdapter
    ): Boolean {
        val videoId = trackDto.videoId.trim()
        if (videoId.isEmpty()) return false

        val incomingThumb = trackDto.thumbnailUrl?.takeIf { storage.isValidExistingImage(it) }
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        val existing = storage.getTrack(videoId)

        if (existing == null) {
            val isRealAlbum = !trackDto.albumName.isNullOrBlank() &&
                !trackDto.albumName.equals(trackDto.artist, ignoreCase = true) &&
                !trackDto.albumName.equals("Sencillos", ignoreCase = true) &&
                !trackDto.albumName.equals("YouTube", ignoreCase = true)
            val effectiveAlbum = if (isRealAlbum) trackDto.albumName else "Sencillos"
            val savedFlag = trackDto.isSaved ?: defaultSavedWhenNull

            storage.insertTrack(
                TrackEntity(
                    id = videoId,
                    title = trackDto.title.ifBlank { "Sin título" },
                    artistName = trackDto.artist.ifBlank { "Desconocido" },
                    albumName = effectiveAlbum,
                    durationMs = trackDto.durationMs,
                    thumbnailUrl = incomingThumb,
                    format = null,
                    isDownloaded = false,
                    isSaved = savedFlag,
                    localPath = null,
                    timestamp = System.currentTimeMillis()
                )
            )
            return true
        } else {
            val updatedTitle = if (trackDto.title.isNotBlank() &&
                !trackDto.title.startsWith("Pista ") &&
                trackDto.title != "Desconocido"
            ) trackDto.title else existing.title
            val updatedArtist = if (trackDto.artist.isNotBlank() &&
                trackDto.artist != "Desconocido" &&
                trackDto.artist != "Artista Desconocido"
            ) trackDto.artist else existing.artistName
            val updatedDuration = if (trackDto.durationMs > 0) trackDto.durationMs else existing.durationMs

            // Preservar portada local file:// válida en disco si ya existe; si no, actualizar si viene una válida
            val existingIsLocalFile = existing.thumbnailUrl?.startsWith("file:", ignoreCase = true) == true &&
                storage.isValidExistingImage(existing.thumbnailUrl)
            val updatedThumb = when {
                existingIsLocalFile -> existing.thumbnailUrl
                !storage.isValidExistingImage(existing.thumbnailUrl) -> incomingThumb
                else -> existing.thumbnailUrl
            }
            val updatedSaved = existing.isSaved || (trackDto.isSaved ?: defaultSavedWhenNull)

            storage.updateTrack(
                existing.copy(
                    title = updatedTitle,
                    artistName = updatedArtist,
                    durationMs = updatedDuration,
                    thumbnailUrl = updatedThumb,
                    isSaved = updatedSaved
                    // isDownloaded y localPath se preservan intactos
                )
            )
            return false
        }
    }

    suspend fun importPlaylistsIdempotent(
        dtos: List<PlaylistExportDto>,
        storage: StorageAdapter
    ): ImportPlaylistsResult {
        val orderedNodes = flattenAndOrderPlaylists(dtos)
        val knownPlaylists = storage.getAllPlaylists().toMutableList()
        val keyToRoomId = mutableMapOf<String, Long>()
        var newPlaylistsCount = 0
        var reusedPlaylistsCount = 0
        var tracksProcessed = 0

        for (node in orderedNodes) {
            val dto = node.dto
            val playlistName = dto.name.trim().ifEmpty { "Playlist Importada" }

            // Resolver parentPlaylistId ya creado/encontrado en Room
            val resolvedParentId: Long? = when {
                node.parentKey != null && keyToRoomId.containsKey(node.parentKey) -> {
                    keyToRoomId[node.parentKey]
                }
                !node.explicitParentName.isNullOrBlank() -> {
                    knownPlaylists.firstOrNull {
                        it.name.trim().equals(node.explicitParentName, ignoreCase = true)
                    }?.id
                }
                else -> null
            }

            val rawThumb = (dto.playlistThumbnailUrl ?: dto.thumbnailUrl)?.takeIf { storage.isValidExistingImage(it) }
                ?: dto.tracks.firstOrNull()?.let { first ->
                    first.thumbnailUrl?.takeIf { storage.isValidExistingImage(it) }
                        ?: first.videoId.trim().takeIf { it.isNotEmpty() }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                }

            val existing = knownPlaylists.firstOrNull {
                it.name.trim().equals(playlistName, ignoreCase = true) &&
                    it.parentPlaylistId == resolvedParentId
            }

            val roomId = if (existing != null) {
                reusedPlaylistsCount++
                if (!storage.isValidExistingImage(existing.thumbnailUrl) && !rawThumb.isNullOrBlank()) {
                    storage.updatePlaylistThumbnail(existing.id, rawThumb)
                }
                existing.id
            } else {
                newPlaylistsCount++
                val createdId = storage.insertPlaylist(playlistName, rawThumb, resolvedParentId)
                knownPlaylists.add(
                    PlaylistWithSongCount(
                        id = createdId,
                        name = playlistName,
                        createdAt = System.currentTimeMillis(),
                        thumbnailUrl = rawThumb,
                        songCount = dto.tracks.size,
                        parentPlaylistId = resolvedParentId
                    )
                )
                createdId
            }

            keyToRoomId[node.key] = roomId

            for (trackDto in dto.tracks) {
                val videoId = trackDto.videoId.trim()
                if (videoId.isEmpty()) continue
                upsertTrackPreservingLocal(
                    trackDto = trackDto,
                    defaultSavedWhenNull = false,
                    storage = storage
                )
                storage.insertSongToPlaylistIgnore(roomId, videoId, System.currentTimeMillis())
                tracksProcessed++
            }
        }

        return ImportPlaylistsResult(
            newPlaylistsCount = newPlaylistsCount,
            reusedPlaylistsCount = reusedPlaylistsCount,
            tracksProcessedCount = tracksProcessed
        )
    }
}
