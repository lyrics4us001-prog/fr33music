package com.fr33music.feature.library

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fr33music.core.data.MobileDataWarningManager
import com.fr33music.core.database.dao.ArtistDao
import com.fr33music.core.database.dao.PlaylistDao
import com.fr33music.core.database.dao.PlaylistWithSongCount
import com.fr33music.core.database.dao.TrackDao
import com.fr33music.core.database.datastore.SettingsDataStore
import com.fr33music.core.database.download.DownloadRepository
import com.fr33music.core.database.entity.ArtistEntity
import com.fr33music.core.database.entity.PlaylistEntity
import com.fr33music.core.database.entity.PlaylistSongCrossRef
import com.fr33music.core.database.entity.TrackEntity
import com.fr33music.core.database.repository.LibraryRepository
import com.fr33music.core.domain.model.ArtistBackupDto
import com.fr33music.core.domain.model.FullLibraryBackupDto
import com.fr33music.core.domain.model.PlaylistBackupDto
import com.fr33music.core.domain.model.PlaylistExportDto
import com.fr33music.core.domain.model.ScrollPosition
import com.fr33music.core.domain.model.Track
import com.fr33music.core.domain.model.TrackExportDto
import com.fr33music.core.extractor.StreamResolver
import com.fr33music.core.player.PlayerRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject

enum class LibraryTab(val title: String) {
    ARTISTS("Artistas"),
    PLAYLISTS("Playlists"),
    ALL_SONGS("Todas las canciones")
}

enum class LibrarySortOrder(val title: String) {
    RECENTLY_ADDED("Añadidos recientemente"),
    ALPHABETICAL("Orden alfabético")
}

data class ArtistItem(
    val name: String,
    val trackCount: Int,
    val thumbnailUrl: String?,
    val firstTrackId: String? = null,
    val latestTimestamp: Long = 0L
)

data class LibraryUiState(
    val selectedTab: LibraryTab = LibraryTab.ARTISTS,
    val artists: List<ArtistItem> = emptyList(),
    val playlists: List<PlaylistWithSongCount> = emptyList(),
    val allPlaylists: List<PlaylistWithSongCount> = emptyList(),
    val subPlaylists: List<PlaylistWithSongCount> = emptyList(),
    val allSongs: List<TrackEntity> = emptyList(),
    val selectedArtist: String? = null,
    val selectedPlaylistId: Long? = null,
    val selectedPlaylistName: String? = null,
    val selectedPlaylistParentId: Long? = null,
    val playlistSongs: List<TrackEntity> = emptyList(),
    val playlistRecursiveSongs: List<TrackEntity> = emptyList(),
    val filteredTracks: List<TrackEntity> = emptyList(),
    val sortOrder: LibrarySortOrder = LibrarySortOrder.RECENTLY_ADDED
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val trackDao: TrackDao,
    private val artistDao: ArtistDao,
    private val playlistDao: PlaylistDao,
    private val downloadRepository: DownloadRepository,
    private val playerRepository: PlayerRepository,
    private val libraryRepository: LibraryRepository,
    private val streamResolver: StreamResolver,
    private val settingsDataStore: SettingsDataStore,
    val mobileDataWarningManager: MobileDataWarningManager
) : ViewModel() {

    val artistQuickActionAddToPlaylist: StateFlow<Boolean> = settingsDataStore.artistQuickActionAddToPlaylist
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val confirmBeforeDelete: StateFlow<Boolean> = settingsDataStore.confirmBeforeDelete
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    private val _selectedTab = MutableStateFlow(LibraryTab.ARTISTS)
    private val _selectedArtist = MutableStateFlow<String?>(null)
    private val _playlistStack = MutableStateFlow<List<Pair<Long, String>>>(emptyList())
    private val _selectedPlaylistId = MutableStateFlow<Long?>(null)
    private val _selectedPlaylistName = MutableStateFlow<String?>(null)
    private val _sortOrder = MutableStateFlow(LibrarySortOrder.RECENTLY_ADDED)
    val sortOrder: StateFlow<LibrarySortOrder> = _sortOrder.asStateFlow()

    private val scrollPositions = mutableMapOf<String, ScrollPosition>()

    fun getScrollPosition(key: String): ScrollPosition = scrollPositions[key] ?: ScrollPosition()

    fun saveScrollPosition(key: String, position: ScrollPosition) {
        scrollPositions[key] = position
    }

    fun clearScrollPosition(key: String) {
        scrollPositions.remove(key)
    }

    private data class FilterSelection(
        val tab: LibraryTab = LibraryTab.ARTISTS,
        val artist: String? = null,
        val playlistId: Long? = null,
        val playlistName: String? = null,
        val sortOrder: LibrarySortOrder = LibrarySortOrder.RECENTLY_ADDED
    )

    private val filterSelection = combine(
        _selectedTab,
        _selectedArtist,
        _selectedPlaylistId,
        _selectedPlaylistName,
        _sortOrder
    ) { tab, artist, playlistId, playlistName, sortOrder ->
        FilterSelection(tab, artist, playlistId, playlistName, sortOrder)
    }

    private data class PlaylistDetailData(
        val directSongs: List<TrackEntity> = emptyList(),
        val recursiveSongs: List<TrackEntity> = emptyList(),
        val subPlaylists: List<PlaylistWithSongCount> = emptyList()
    )

    private val playlistDetailFlow = _selectedPlaylistId.flatMapLatest { playlistId ->
        if (playlistId != null) {
            combine(
                libraryRepository.getSongsForPlaylist(playlistId),
                libraryRepository.getSongsForPlaylistRecursive(playlistId),
                libraryRepository.getSubPlaylists(playlistId)
            ) { direct, recursive, subs ->
                PlaylistDetailData(direct, recursive, subs)
            }
        } else {
            flowOf(PlaylistDetailData())
        }
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        filterSelection,
        trackDao.getAllTracks(),
        artistDao.getAllArtists(),
        libraryRepository.getPlaylists(),
        playlistDetailFlow
    ) { filter, allTracks, artistEntities, playlistsList, playlistDetail ->
        val allLibraryTracks = allTracks

        // Lista de "Todas las canciones": ordenadas según sortOrder
        val allSongsSorted = when (filter.sortOrder) {
            LibrarySortOrder.RECENTLY_ADDED -> allLibraryTracks.sortedByDescending { it.timestamp }
            LibrarySortOrder.ALPHABETICAL -> allLibraryTracks.sortedWith(
                compareBy({ it.title.lowercase() }, { it.artistName.lowercase() })
            )
        }

        // Playlists raíz: solo las que no tienen parentPlaylistId, ordenadas según sortOrder
        val rootPlaylists = playlistsList.filter { it.parentPlaylistId == null }
        val playlistsSorted = when (filter.sortOrder) {
            LibrarySortOrder.RECENTLY_ADDED -> rootPlaylists.sortedByDescending { it.createdAt }
            LibrarySortOrder.ALPHABETICAL -> rootPlaylists.sortedBy { it.name.lowercase() }
        }
        val allPlaylistsSorted = when (filter.sortOrder) {
            LibrarySortOrder.RECENTLY_ADDED -> playlistsList.sortedByDescending { it.createdAt }
            LibrarySortOrder.ALPHABETICAL -> playlistsList.sortedBy { it.name.lowercase() }
        }

        // Sub-playlists de la playlist seleccionada, ordenadas según sortOrder
        val subPlaylistsSorted = when (filter.sortOrder) {
            LibrarySortOrder.RECENTLY_ADDED -> playlistDetail.subPlaylists.sortedByDescending { it.createdAt }
            LibrarySortOrder.ALPHABETICAL -> playlistDetail.subPlaylists.sortedBy { it.name.lowercase() }
        }

        // Canciones directas y recursivas de playlist: ordenadas según sortOrder
        val playlistSongsSorted = when (filter.sortOrder) {
            LibrarySortOrder.RECENTLY_ADDED -> playlistDetail.directSongs
            LibrarySortOrder.ALPHABETICAL -> playlistDetail.directSongs.sortedWith(
                compareBy({ it.title.lowercase() }, { it.artistName.lowercase() })
            )
        }
        val playlistRecursiveSorted = when (filter.sortOrder) {
            LibrarySortOrder.RECENTLY_ADDED -> playlistDetail.recursiveSongs
            LibrarySortOrder.ALPHABETICAL -> playlistDetail.recursiveSongs.sortedWith(
                compareBy({ it.title.lowercase() }, { it.artistName.lowercase() })
            )
        }

        val currentPlaylistEntity = playlistsList.firstOrNull { it.id == filter.playlistId }

        // Agrupación por artista con fallback de miniatura y ordenamiento según sortOrder (filtrado a canciones guardadas/descargadas)
        val artistSourceTracks = allLibraryTracks.filter { it.isSaved || it.isDownloaded }
        val rawArtistItems = artistSourceTracks
            .groupBy { it.artistName }
            .map { (artistName, trackList) ->
                val entity = artistEntities.firstOrNull { it.name.equals(artistName, ignoreCase = true) }
                val firstValidThumbTrack = trackList.firstOrNull { isValidImageUrl(it.thumbnailUrl) }
                val firstTrack = trackList.firstOrNull()
                val thumb = entity?.thumbnailUrl?.takeIf { isValidImageUrl(it) }
                    ?: firstValidThumbTrack?.thumbnailUrl?.takeIf { isValidImageUrl(it) }
                    ?: firstTrack?.let { "https://i.ytimg.com/vi/${it.id}/hqdefault.jpg" }
                val firstTrackId = firstValidThumbTrack?.id ?: firstTrack?.id
                val maxTimestamp = trackList.maxOfOrNull { it.timestamp } ?: 0L
                ArtistItem(
                    name = artistName,
                    trackCount = trackList.size,
                    thumbnailUrl = thumb,
                    firstTrackId = firstTrackId,
                    latestTimestamp = maxTimestamp
                )
            }

        val artistItems = when (filter.sortOrder) {
            LibrarySortOrder.RECENTLY_ADDED -> rawArtistItems.sortedByDescending { it.latestTimestamp }
            LibrarySortOrder.ALPHABETICAL -> rawArtistItems.sortedBy { it.name.lowercase() }
        }

        val filtered = when {
            filter.artist != null -> {
                val artistTracks = artistSourceTracks.filter { it.artistName.equals(filter.artist, ignoreCase = true) }
                when (filter.sortOrder) {
                    LibrarySortOrder.RECENTLY_ADDED -> artistTracks.sortedByDescending { it.timestamp }
                    LibrarySortOrder.ALPHABETICAL -> artistTracks.sortedWith(
                        compareBy({ it.title.lowercase() }, { it.artistName.lowercase() })
                    )
                }
            }
            else -> emptyList()
        }

        LibraryUiState(
            selectedTab = filter.tab,
            artists = artistItems,
            playlists = playlistsSorted,
            allPlaylists = allPlaylistsSorted,
            subPlaylists = subPlaylistsSorted,
            allSongs = allSongsSorted,
            selectedArtist = filter.artist,
            selectedPlaylistId = filter.playlistId,
            selectedPlaylistName = filter.playlistName,
            selectedPlaylistParentId = currentPlaylistEntity?.parentPlaylistId,
            playlistSongs = playlistSongsSorted,
            playlistRecursiveSongs = playlistRecursiveSorted,
            filteredTracks = filtered,
            sortOrder = filter.sortOrder
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

    private fun isValidImageUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (url.startsWith("file://")) {
            val path = Uri.parse(url).path ?: return false
            return java.io.File(path).exists()
        }
        if (url.startsWith("/")) {
            return java.io.File(url).exists()
        }
        return true
    }

    fun setSortOrder(order: LibrarySortOrder) {
        _sortOrder.value = order
        scrollPositions.remove("lib_artists")
        scrollPositions.remove("lib_playlists")
        scrollPositions.remove("lib_all_songs")
        _selectedArtist.value?.let { scrollPositions.remove("artist_$it") }
        _selectedPlaylistId.value?.let { scrollPositions.remove("playlist_$it") }
    }

    fun selectTab(tab: LibraryTab) {
        _selectedTab.value = tab
        _selectedArtist.value = null
        _playlistStack.value = emptyList()
        _selectedPlaylistId.value = null
        _selectedPlaylistName.value = null
    }

    fun selectArtist(artist: String?) {
        if (artist != null) {
            scrollPositions.remove("artist_$artist")
        }
        _selectedArtist.value = artist
    }

    fun selectPlaylist(playlistId: Long?, playlistName: String? = null) {
        if (playlistId == null) {
            _playlistStack.value = emptyList()
            _selectedPlaylistId.value = null
            _selectedPlaylistName.value = null
        } else {
            val currentStack = _playlistStack.value
            val label = playlistName ?: "Playlist"
            if (currentStack.lastOrNull()?.first != playlistId) {
                scrollPositions.remove("playlist_$playlistId")
                _playlistStack.value = currentStack + (playlistId to label)
            }
            _selectedPlaylistId.value = playlistId
            _selectedPlaylistName.value = label
        }
    }

    fun navigateBackPlaylist() {
        val currentStack = _playlistStack.value
        if (currentStack.size <= 1) {
            _playlistStack.value = emptyList()
            _selectedPlaylistId.value = null
            _selectedPlaylistName.value = null
        } else {
            val newStack = currentStack.dropLast(1)
            _playlistStack.value = newStack
            val top = newStack.last()
            _selectedPlaylistId.value = top.first
            _selectedPlaylistName.value = top.second
        }
    }

    fun createPlaylist(name: String, parentPlaylistId: Long? = null) {
        viewModelScope.launch {
            libraryRepository.createPlaylist(name, parentPlaylistId)
        }
    }

    fun mergePlaylists(sourcePlaylistId: Long, targetPlaylistId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.mergePlaylists(sourcePlaylistId, targetPlaylistId)
        }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch {
            if (_selectedPlaylistId.value == id) {
                navigateBackPlaylist()
            }
            libraryRepository.deletePlaylist(id)
        }
    }

    fun renamePlaylist(id: Long, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.renamePlaylist(id, trimmed)
            if (_selectedPlaylistId.value == id) {
                _selectedPlaylistName.value = trimmed
            }
        }
    }

    fun addSongToPlaylist(playlistId: Long, track: Track) {
        viewModelScope.launch {
            libraryRepository.addSongToPlaylist(playlistId, track)
        }
    }

    fun addSongsToPlaylist(playlistId: Long, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.addSongsToPlaylist(playlistId, tracks)
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, trackId: String) {
        viewModelScope.launch {
            libraryRepository.removeSongFromPlaylist(playlistId, trackId)
        }
    }

    fun removeSongsFromPlaylist(playlistId: Long, trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (trackId in trackIds) {
                libraryRepository.removeSongFromPlaylist(playlistId, trackId)
            }
        }
    }

    fun saveTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.saveTracks(tracks)
        }
    }

    fun removeTracksFromLibrary(trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (id in trackIds) {
                libraryRepository.remove(id)
            }
        }
    }

    fun refreshMetadata(tracks: List<TrackEntity>, onComplete: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            for (track in tracks) {
                try {
                    val res = streamResolver.resolveMetadata(track.id)
                    res.onSuccess { meta ->
                        val cleanTitle = meta.title.takeIf { it.isNotBlank() && !it.startsWith("Pista ") && it != "Desconocido" } ?: track.title
                        val cleanArtist = meta.artistName.takeIf { it.isNotBlank() && it != "Desconocido" && it != "Artista Desconocido" } ?: track.artistName
                        val cleanDuration = if (meta.durationMs > 0) meta.durationMs else track.durationMs
                        val cleanThumb = if (!meta.thumbnailUrl.isNullOrBlank()) meta.thumbnailUrl else track.thumbnailUrl

                        trackDao.updateTrack(
                            track.copy(
                                title = cleanTitle,
                                artistName = cleanArtist,
                                durationMs = cleanDuration,
                                thumbnailUrl = cleanThumb
                            )
                        )

                        if (cleanArtist.isNotBlank() && cleanArtist != "Desconocido" && cleanArtist != "Artista Desconocido") {
                            val existingArtist = artistDao.getArtistSync(cleanArtist)
                            if (existingArtist == null && !cleanThumb.isNullOrBlank()) {
                                artistDao.insertArtist(ArtistEntity(name = cleanArtist, thumbnailUrl = cleanThumb))
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w("LibraryViewModel", "Error al refrescar metadatos de ${track.id}: ${e.message}")
                }
            }
            withContext(Dispatchers.Main) {
                onComplete()
            }
        }
    }

    fun playFromList(track: Track, list: List<Track>) {
        if (list.isEmpty()) return
        val startIndex = list.indexOfFirst { it.trackId == track.trackId }.coerceAtLeast(0)
        viewModelScope.launch {
            playerRepository.setQueue(list, startIndex)
        }
    }

    fun playAll(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        val queue = if (shuffle) tracks.shuffled() else tracks
        val validIndex = if (shuffle) 0 else startIndex.coerceIn(0, queue.lastIndex)
        viewModelScope.launch {
            playerRepository.setQueue(queue, validIndex)
        }
    }

    fun toggleSave(track: Track, isCurrentlySaved: Boolean) {
        viewModelScope.launch {
            libraryRepository.toggleSave(track, isCurrentlySaved)
        }
    }

    fun deleteDownload(trackId: String) {
        viewModelScope.launch {
            libraryRepository.deleteDownload(trackId)
        }
    }

    fun deleteArtist(artistName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.deleteArtist(artistName)
        }
    }

    fun renameArtist(oldName: String, newName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.renameArtist(oldName, newName)
            if (_selectedArtist.value.equals(oldName, ignoreCase = true)) {
                _selectedArtist.value = newName.trim()
            }
        }
    }

    fun mergeArtists(sourceArtist: String, targetArtist: String) {
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.mergeArtists(sourceArtist, targetArtist)
            if (_selectedArtist.value.equals(sourceArtist, ignoreCase = true)) {
                _selectedArtist.value = targetArtist.trim()
            }
        }
    }

    fun updateArtistCover(context: Context, artistName: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val coversDir = java.io.File(context.filesDir, "artist_covers")
                if (!coversDir.exists()) coversDir.mkdirs()
                val safeName = artistName.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val destFile = java.io.File(coversDir, "$safeName.jpg")

                context.contentResolver.openInputStream(uri)?.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                val fileUri = Uri.fromFile(destFile).toString()
                libraryRepository.updateArtistThumbnail(artistName, fileUri)
            } catch (e: Exception) {
                Log.e("LibraryViewModel", "Error actualizando portada de artista: ${e.message}", e)
            }
        }
    }

    fun updatePlaylistCover(context: Context, playlistId: Long, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val coversDir = java.io.File(context.filesDir, "playlist_covers")
                if (!coversDir.exists()) coversDir.mkdirs()
                val destFile = java.io.File(coversDir, "$playlistId.jpg")

                context.contentResolver.openInputStream(uri)?.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                val fileUri = Uri.fromFile(destFile).toString()
                libraryRepository.updatePlaylistThumbnail(playlistId, fileUri)
            } catch (e: Exception) {
                Log.e("LibraryViewModel", "Error actualizando portada de playlist: ${e.message}", e)
            }
        }
    }

    fun batchSmartParse(tracks: List<TrackEntity>, onComplete: (updatedCount: Int) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            var updated = 0
            for (track in tracks) {
                val (cleanTitle, cleanArtist) = TrackMetadataParser.parse(track.title, track.artistName)
                if (cleanTitle != track.title || cleanArtist != track.artistName) {
                    libraryRepository.updateTrackMetadata(track.id, cleanTitle, cleanArtist)
                    withContext(Dispatchers.Main) {
                        playerRepository.updateTrackMetadata(track.id, cleanTitle, cleanArtist)
                    }
                    updated++
                }
            }
            withContext(Dispatchers.Main) {
                onComplete(updated)
            }
        }
    }

    fun updateTrackMetadata(trackId: String, title: String, artistName: String) {
        viewModelScope.launch {
            libraryRepository.updateTrackMetadata(trackId, title, artistName)
            playerRepository.updateTrackMetadata(trackId, title, artistName)
        }
    }

    private fun createBackupStorageAdapter(): BackupSyncHelper.StorageAdapter {
        return object : BackupSyncHelper.StorageAdapter {
            override suspend fun getAllPlaylists(): List<PlaylistWithSongCount> =
                playlistDao.getAllPlaylistsSync()

            override suspend fun insertPlaylist(name: String, thumbnailUrl: String?, parentPlaylistId: Long?): Long =
                playlistDao.insertPlaylist(
                    PlaylistEntity(
                        name = name,
                        thumbnailUrl = thumbnailUrl,
                        parentPlaylistId = parentPlaylistId
                    )
                )

            override suspend fun updatePlaylistThumbnail(playlistId: Long, thumbnailUrl: String) =
                playlistDao.updatePlaylistThumbnail(playlistId, thumbnailUrl)

            override suspend fun getTrack(id: String): TrackEntity? =
                trackDao.getTrackSync(id)

            override suspend fun insertTrack(track: TrackEntity) =
                trackDao.insertTrack(track)

            override suspend fun updateTrack(track: TrackEntity) =
                trackDao.updateTrack(track)

            override suspend fun insertSongToPlaylistIgnore(playlistId: Long, trackId: String, addedAt: Long) =
                playlistDao.insertSongToPlaylistIgnore(
                    PlaylistSongCrossRef(
                        playlistId = playlistId,
                        trackId = trackId,
                        addedAt = addedAt
                    )
                )

            override suspend fun getArtist(name: String): ArtistEntity? =
                artistDao.getArtistSync(name)

            override suspend fun insertArtist(artist: ArtistEntity) =
                artistDao.insertArtist(artist)

            override fun isValidExistingImage(url: String?): Boolean =
                isValidImageUrl(url)
        }
    }

    fun exportFullLibraryToUri(
        context: Context,
        uri: Uri,
        onComplete: (Boolean) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val savedTracks = trackDao.getSavedTracksSync()
                val allArtists = artistDao.getAllArtistsSync()
                val allPlaylists = playlistDao.getAllPlaylistsSync()
                val playlistById = allPlaylists.associateBy { it.id }

                val playlistSongsMap = allPlaylists.associate { p ->
                    p.id to playlistDao.getSongsForPlaylistSync(p.id)
                }

                // Incluir tanto canciones guardadas (isSaved=1) como canciones únicas en playlists
                val uniqueTracksById = LinkedHashMap<String, TrackEntity>()
                for (t in savedTracks) {
                    uniqueTracksById[t.id] = t
                }
                for (songs in playlistSongsMap.values) {
                    for (s in songs) {
                        if (!uniqueTracksById.containsKey(s.id)) {
                            uniqueTracksById[s.id] = s
                        }
                    }
                }

                val firstTrackByArtist = uniqueTracksById.values.groupBy { it.artistName.trim().lowercase() }

                val fullBackup = FullLibraryBackupDto(
                    version = 1,
                    timestamp = System.currentTimeMillis(),
                    tracks = uniqueTracksById.values.map {
                        TrackExportDto(
                            videoId = it.id,
                            title = it.title,
                            artist = it.artistName,
                            thumbnailUrl = BackupSyncHelper.normalizeExportImageUrl(it.thumbnailUrl, it.id),
                            durationMs = it.durationMs,
                            albumName = it.albumName,
                            isSaved = it.isSaved
                        )
                    },
                    artists = allArtists.map { artist ->
                        val fallbackTrackId = firstTrackByArtist[artist.name.trim().lowercase()]?.firstOrNull()?.id
                        val httpThumb = BackupSyncHelper.normalizeExportImageUrl(artist.thumbnailUrl, fallbackTrackId)
                        ArtistBackupDto(
                            name = artist.name,
                            thumbnailUrl = httpThumb,
                            artistThumbnailUrl = httpThumb
                        )
                    },
                    playlists = allPlaylists.map { p ->
                        val pSongs = playlistSongsMap[p.id].orEmpty()
                        val firstSongId = pSongs.firstOrNull()?.id
                        val playlistHttpThumb = BackupSyncHelper.normalizeExportImageUrl(p.thumbnailUrl, firstSongId)
                        val parentName = p.parentPlaylistId?.let { playlistById[it]?.name }
                        PlaylistExportDto(
                            id = p.id,
                            parentPlaylistId = p.parentPlaylistId,
                            parentName = parentName,
                            name = p.name,
                            thumbnailUrl = playlistHttpThumb,
                            playlistThumbnailUrl = playlistHttpThumb,
                            tracks = pSongs.map { s ->
                                TrackExportDto(
                                    videoId = s.id,
                                    title = s.title,
                                    artist = s.artistName,
                                    thumbnailUrl = BackupSyncHelper.normalizeExportImageUrl(s.thumbnailUrl, s.id),
                                    durationMs = s.durationMs,
                                    albumName = s.albumName,
                                    isSaved = s.isSaved
                                )
                            }
                        )
                    }
                )

                val jsonString = Json { prettyPrint = true; ignoreUnknownKeys = true }.encodeToString(
                    FullLibraryBackupDto.serializer(),
                    fullBackup
                )
                context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(jsonString.toByteArray(Charsets.UTF_8))
                }
                withContext(Dispatchers.Main) { onComplete(true) }
            } catch (e: Exception) {
                Log.e("LibraryViewModel", "Error al exportar biblioteca completa: ${e.message}", e)
                withContext(Dispatchers.Main) { onComplete(false) }
            }
        }
    }

    fun importFullLibraryFromUri(
        context: Context,
        uri: Uri,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val jsonString = context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado.")

                val cleanedJson = jsonString.trim().removePrefix("\uFEFF").trim()
                if (cleanedJson.isEmpty()) {
                    throw IllegalStateException("El archivo seleccionado está vacío.")
                }

                val json = Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                    coerceInputValues = true
                }

                val jsonElement = json.parseToJsonElement(cleanedJson)
                var importedTracksCount = 0

                // Caso 1: FullLibraryBackupDto (tiene "tracks" o "artists")
                if (jsonElement is JsonObject && ("tracks" in jsonElement || "artists" in jsonElement)) {
                    val fullBackup = json.decodeFromJsonElement(FullLibraryBackupDto.serializer(), jsonElement)
                    val storage = createBackupStorageAdapter()

                    for (trackDto in fullBackup.tracks) {
                        val inserted = BackupSyncHelper.upsertTrackPreservingLocal(
                            trackDto = trackDto,
                            defaultSavedWhenNull = true,
                            storage = storage
                        )
                        if (inserted) importedTracksCount++
                    }

                    for (artistDto in fullBackup.artists) {
                        val artistName = artistDto.name.trim()
                        if (artistName.isEmpty()) continue
                        val fallbackTrackThumb = fullBackup.tracks
                            .firstOrNull { it.artist.trim().equals(artistName, ignoreCase = true) }
                            ?.let { t ->
                                t.thumbnailUrl?.takeIf { isValidImageUrl(it) }
                                    ?: "https://i.ytimg.com/vi/${t.videoId.trim()}/hqdefault.jpg"
                            }
                        val thumb = artistDto.artistThumbnailUrl?.takeIf { isValidImageUrl(it) }
                            ?: artistDto.thumbnailUrl?.takeIf { isValidImageUrl(it) }
                            ?: fallbackTrackThumb
                        val existingArtist = artistDao.getArtistSync(artistName)
                        if (existingArtist == null) {
                            artistDao.insertArtist(
                                ArtistEntity(
                                    name = artistName,
                                    thumbnailUrl = thumb
                                )
                            )
                        } else if (!isValidImageUrl(existingArtist.thumbnailUrl) && !thumb.isNullOrBlank()) {
                            artistDao.insertArtist(
                                existingArtist.copy(thumbnailUrl = thumb)
                            )
                        }
                    }

                    val playlistResult = BackupSyncHelper.importPlaylistsIdempotent(
                        dtos = fullBackup.playlists,
                        storage = storage
                    )

                    val msg = "Biblioteca importada: $importedTracksCount canciones y ${playlistResult.newPlaylistsCount} playlists nuevas"
                    withContext(Dispatchers.Main) { onResult(true, msg) }
                    return@launch
                }

                // Caso 2: Importación de playlists únicamente (fallback compatible)
                importPlaylistsFromUri(context, uri, onResult)
            } catch (e: Exception) {
                Log.e("LibraryViewModel", "Fallo al importar biblioteca: ", e)
                val errorMsg = e.localizedMessage ?: e.message ?: "Error desconocido"
                withContext(Dispatchers.Main) { onResult(false, "Fallo al importar: $errorMsg") }
            }
        }
    }

    fun exportSinglePlaylistToUri(
        context: Context,
        uri: Uri,
        playlistName: String,
        tracks: List<TrackEntity>,
        onComplete: (Boolean) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val firstTrack = tracks.firstOrNull()
                val dto = PlaylistExportDto(
                    name = playlistName,
                    thumbnailUrl = BackupSyncHelper.normalizeExportImageUrl(firstTrack?.thumbnailUrl, firstTrack?.id),
                    tracks = tracks.map {
                        TrackExportDto(
                            videoId = it.id,
                            title = it.title,
                            artist = it.artistName,
                            thumbnailUrl = BackupSyncHelper.normalizeExportImageUrl(it.thumbnailUrl, it.id),
                            durationMs = it.durationMs,
                            albumName = it.albumName,
                            isSaved = it.isSaved
                        )
                    }
                )
                val jsonString = Json { prettyPrint = true; ignoreUnknownKeys = true }.encodeToString(PlaylistExportDto.serializer(), dto)
                context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(jsonString.toByteArray(Charsets.UTF_8))
                }
                withContext(Dispatchers.Main) { onComplete(true) }
            } catch (e: Exception) {
                Log.e("LibraryViewModel", "Error al exportar playlist: ${e.message}", e)
                withContext(Dispatchers.Main) { onComplete(false) }
            }
        }
    }

    fun exportAllPlaylistsToUri(
        context: Context,
        uri: Uri,
        onComplete: (Boolean) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allPlaylists = playlistDao.getAllPlaylistsSync()
                val playlistById = allPlaylists.associateBy { it.id }
                val backupDto = PlaylistBackupDto(
                    version = 1,
                    playlists = allPlaylists.map { p ->
                        val songs = playlistDao.getSongsForPlaylistSync(p.id)
                        val firstSongId = songs.firstOrNull()?.id
                        val httpThumb = BackupSyncHelper.normalizeExportImageUrl(p.thumbnailUrl, firstSongId)
                        PlaylistExportDto(
                            id = p.id,
                            parentPlaylistId = p.parentPlaylistId,
                            parentName = p.parentPlaylistId?.let { playlistById[it]?.name },
                            name = p.name,
                            thumbnailUrl = httpThumb,
                            playlistThumbnailUrl = httpThumb,
                            tracks = songs.map { s ->
                                TrackExportDto(
                                    videoId = s.id,
                                    title = s.title,
                                    artist = s.artistName,
                                    thumbnailUrl = BackupSyncHelper.normalizeExportImageUrl(s.thumbnailUrl, s.id),
                                    durationMs = s.durationMs,
                                    albumName = s.albumName,
                                    isSaved = s.isSaved
                                )
                            }
                        )
                    }
                )
                val jsonString = Json { prettyPrint = true; ignoreUnknownKeys = true }.encodeToString(PlaylistBackupDto.serializer(), backupDto)
                context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(jsonString.toByteArray(Charsets.UTF_8))
                }
                withContext(Dispatchers.Main) { onComplete(true) }
            } catch (e: Exception) {
                Log.e("LibraryViewModel", "Error al exportar todas las playlists: ${e.message}", e)
                withContext(Dispatchers.Main) { onComplete(false) }
            }
        }
    }

    fun importPlaylistsFromUri(
        context: Context,
        uri: Uri,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val jsonString = context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado.")

                val cleanedJson = jsonString.trim().removePrefix("\uFEFF").trim()
                if (cleanedJson.isEmpty()) {
                    throw IllegalStateException("El archivo seleccionado está vacío.")
                }

                val json = Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                    coerceInputValues = true
                }

                val jsonElement = json.parseToJsonElement(cleanedJson)
                val playlistsToImport: List<PlaylistExportDto> = when {
                    jsonElement is JsonObject && "playlists" in jsonElement -> {
                        json.decodeFromJsonElement(PlaylistBackupDto.serializer(), jsonElement).playlists
                    }
                    jsonElement is JsonObject -> {
                        listOf(json.decodeFromJsonElement(PlaylistExportDto.serializer(), jsonElement))
                    }
                    jsonElement is JsonArray -> {
                        json.decodeFromJsonElement(
                            kotlinx.serialization.builtins.ListSerializer(PlaylistExportDto.serializer()),
                            jsonElement
                        )
                    }
                    else -> emptyList()
                }

                if (playlistsToImport.isEmpty()) {
                    throw IllegalStateException("No se encontraron playlists válidas en el archivo.")
                }

                val storage = createBackupStorageAdapter()
                val result = BackupSyncHelper.importPlaylistsIdempotent(
                    dtos = playlistsToImport,
                    storage = storage
                )

                val msg = if (playlistsToImport.size == 1 && result.newPlaylistsCount <= 1) {
                    "Playlist '${playlistsToImport.first().name}' importada con éxito (${playlistsToImport.first().tracks.size} canciones)"
                } else {
                    "${result.newPlaylistsCount} playlists nuevas y ${result.reusedPlaylistsCount} existentes actualizadas"
                }
                withContext(Dispatchers.Main) { onResult(true, msg) }
            } catch (e: Exception) {
                Log.e("ImportError", "Fallo al importar: ", e)
                val errorMsg = e.localizedMessage ?: e.message ?: "Error desconocido"
                withContext(Dispatchers.Main) { onResult(false, "Fallo al importar: $errorMsg") }
            }
        }
    }

    fun downloadAll(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            if (mobileDataWarningManager.shouldWarnForTracks(tracks.map { it.trackId })) {
                val count = tracks.size
                mobileDataWarningManager.requestConfirmation(
                    trackId = tracks.first().trackId,
                    trackTitle = "$count ${if (count == 1) "canción" else "canciones"}",
                    isDownload = true,
                    onContinue = {
                        viewModelScope.launch {
                            tracks.forEach { track ->
                                downloadRepository.download(track)
                            }
                        }
                    }
                )
            } else {
                tracks.forEach { track ->
                    downloadRepository.download(track)
                }
            }
        }
    }

    fun mergeArtistsList(sourceArtists: List<String>, targetArtist: String) {
        val trimmedTarget = targetArtist.trim()
        if (trimmedTarget.isEmpty() || sourceArtists.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (source in sourceArtists) {
                if (!source.equals(trimmedTarget, ignoreCase = true)) {
                    libraryRepository.mergeArtists(source, trimmedTarget)
                }
            }
        }
    }

    fun deleteArtistsList(artists: List<String>) {
        if (artists.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (artist in artists) {
                libraryRepository.deleteArtist(artist)
            }
        }
    }

    fun mergePlaylistsList(sourcePlaylistIds: List<Long>, targetPlaylistId: Long) {
        if (sourcePlaylistIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (sourceId in sourcePlaylistIds) {
                if (sourceId != targetPlaylistId) {
                    libraryRepository.mergePlaylists(sourceId, targetPlaylistId)
                }
            }
        }
    }

    fun deletePlaylistsList(playlistIds: List<Long>) {
        if (playlistIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (id in playlistIds) {
                libraryRepository.deletePlaylist(id)
            }
        }
    }
}
