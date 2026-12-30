package com.fr33music.feature.library

import com.fr33music.core.database.dao.PlaylistWithSongCount
import com.fr33music.core.database.entity.ArtistEntity
import com.fr33music.core.database.entity.TrackEntity
import com.fr33music.core.domain.model.FullLibraryBackupDto
import com.fr33music.core.domain.model.PlaylistExportDto
import com.fr33music.core.domain.model.TrackExportDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSyncHelperTest {

    private class FakeStorageAdapter : BackupSyncHelper.StorageAdapter {
        private var nextPlaylistId = 1L
        val playlists = mutableListOf<PlaylistWithSongCount>()
        val tracks = mutableMapOf<String, TrackEntity>()
        val playlistSongs = mutableSetOf<Pair<Long, String>>()
        val artists = mutableMapOf<String, ArtistEntity>()
        val validUrls = mutableSetOf<String>()

        override suspend fun getAllPlaylists(): List<PlaylistWithSongCount> = playlists.toList()

        override suspend fun insertPlaylist(
            name: String,
            thumbnailUrl: String?,
            parentPlaylistId: Long?
        ): Long {
            val id = nextPlaylistId++
            playlists.add(
                PlaylistWithSongCount(
                    id = id,
                    name = name,
                    createdAt = 1000L + id,
                    thumbnailUrl = thumbnailUrl,
                    songCount = 0,
                    parentPlaylistId = parentPlaylistId
                )
            )
            return id
        }

        override suspend fun updatePlaylistThumbnail(playlistId: Long, thumbnailUrl: String) {
            val idx = playlists.indexOfFirst { it.id == playlistId }
            if (idx >= 0) {
                playlists[idx] = playlists[idx].copy(thumbnailUrl = thumbnailUrl)
            }
        }

        override suspend fun getTrack(id: String): TrackEntity? = tracks[id]

        override suspend fun insertTrack(track: TrackEntity) {
            tracks[track.id] = track
        }

        override suspend fun updateTrack(track: TrackEntity) {
            tracks[track.id] = track
        }

        override suspend fun insertSongToPlaylistIgnore(playlistId: Long, trackId: String, addedAt: Long) {
            playlistSongs.add(playlistId to trackId)
        }

        override suspend fun getArtist(name: String): ArtistEntity? = artists[name]

        override suspend fun insertArtist(artist: ArtistEntity) {
            artists[artist.name] = artist
        }

        override fun isValidExistingImage(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            if (url.startsWith("http://") || url.startsWith("https://")) return true
            return validUrls.contains(url)
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Test
    fun doubleImportFlatJsonWithChildrenBeforeParents_isIdempotent() = runBlocking {
        // Hijo declarado ANTES que el padre en el JSON, usando parentPlaylistId y parentName
        val rawJson = """
            {
              "version": 1,
              "timestamp": 1700000000,
              "tracks": [
                {
                  "videoId": "vid1",
                  "title": "Song One",
                  "artist": "Artist A",
                  "durationMs": 180000,
                  "isSaved": true
                }
              ],
              "playlists": [
                {
                  "id": 20,
                  "parentPlaylistId": 10,
                  "parentName": "Rock",
                  "name": "90s Rock",
                  "tracks": [
                    { "videoId": "vid2", "title": "Song Two", "artist": "Artist B", "durationMs": 200000 }
                  ]
                },
                {
                  "id": 10,
                  "parentPlaylistId": null,
                  "name": "Rock",
                  "tracks": [
                    { "videoId": "vid1", "title": "Song One", "artist": "Artist A", "durationMs": 180000 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val backup = json.decodeFromString(FullLibraryBackupDto.serializer(), rawJson)
        val storage = FakeStorageAdapter()

        // Primera importación
        for (t in backup.tracks) {
            BackupSyncHelper.upsertTrackPreservingLocal(t, defaultSavedWhenNull = true, storage = storage)
        }
        val res1 = BackupSyncHelper.importPlaylistsIdempotent(backup.playlists, storage)
        assertEquals(2, res1.newPlaylistsCount)
        assertEquals(0, res1.reusedPlaylistsCount)

        // Segunda importación del mismo JSON -> 0 playlists nuevas, 0 duplicados
        for (t in backup.tracks) {
            BackupSyncHelper.upsertTrackPreservingLocal(t, defaultSavedWhenNull = true, storage = storage)
        }
        val res2 = BackupSyncHelper.importPlaylistsIdempotent(backup.playlists, storage)
        assertEquals(0, res2.newPlaylistsCount)
        assertEquals(2, res2.reusedPlaylistsCount)
        assertEquals(2, storage.playlists.size)
        assertEquals(2, storage.tracks.size)
        assertEquals(2, storage.playlistSongs.size)

        val root = storage.playlists.first { it.name == "Rock" }
        val child = storage.playlists.first { it.name == "90s Rock" }
        assertEquals(null, root.parentPlaylistId)
        assertEquals(root.id, child.parentPlaylistId)
    }

    @Test
    fun nestedWindowsFormatWithSubPlaylistsAndChildren_importsCorrectlyAndIsIdempotent() = runBlocking {
        val rawJson = """
            [
              {
                "name": "Electronic",
                "tracks": [
                  { "videoId": "e1", "title": "Intro", "artist": "DJ X", "durationMs": 120000 }
                ],
                "subPlaylists": [
                  {
                    "name": "Synthwave",
                    "tracks": [
                      { "videoId": "e2", "title": "Night Drive", "artist": "DJ Y", "durationMs": 210000 }
                    ],
                    "children": [
                      {
                        "name": "Dark Synth",
                        "tracks": [
                          { "videoId": "e3", "title": "Neon", "artist": "DJ Z", "durationMs": 195000 }
                        ]
                      }
                    ]
                  }
                ]
              }
            ]
        """.trimIndent()

        val dtos = json.decodeFromString(
            kotlinx.serialization.builtins.ListSerializer(PlaylistExportDto.serializer()),
            rawJson
        )
        val storage = FakeStorageAdapter()

        val res1 = BackupSyncHelper.importPlaylistsIdempotent(dtos, storage)
        assertEquals(3, res1.newPlaylistsCount)
        assertEquals(3, storage.playlists.size)

        val root = storage.playlists.first { it.name == "Electronic" }
        val sub = storage.playlists.first { it.name == "Synthwave" }
        val grandChild = storage.playlists.first { it.name == "Dark Synth" }
        assertEquals(null, root.parentPlaylistId)
        assertEquals(root.id, sub.parentPlaylistId)
        assertEquals(sub.id, grandChild.parentPlaylistId)

        // Reimportar por segunda vez -> idempotente
        val res2 = BackupSyncHelper.importPlaylistsIdempotent(dtos, storage)
        assertEquals(0, res2.newPlaylistsCount)
        assertEquals(3, res2.reusedPlaylistsCount)
        assertEquals(3, storage.playlists.size)
        assertEquals(3, storage.playlistSongs.size)
    }

    @Test
    fun upsertTrack_preservesLocalDownloadAndCover_andNormalizesExportUrls() = runBlocking {
        val storage = FakeStorageAdapter()
        val localCover = "file:///data/user/0/com.fr33music/files/downloads/abc123.jpg"
        storage.validUrls.add(localCover)

        storage.insertTrack(
            TrackEntity(
                id = "abc123",
                title = "Downloaded Song",
                artistName = "Artist",
                albumName = "Sencillos",
                durationMs = 240000L,
                thumbnailUrl = localCover,
                format = "OPUS",
                isDownloaded = true,
                isSaved = true,
                localPath = "/data/user/0/com.fr33music/files/downloads/abc123.opus"
            )
        )

        BackupSyncHelper.upsertTrackPreservingLocal(
            trackDto = TrackExportDto(
                videoId = "abc123",
                title = "Downloaded Song",
                artist = "Artist",
                thumbnailUrl = "https://i.ytimg.com/vi/abc123/hqdefault.jpg",
                durationMs = 240000L
            ),
            defaultSavedWhenNull = false,
            storage = storage
        )

        val updated = storage.getTrack("abc123")
        assertNotNull(updated)
        assertTrue(updated!!.isDownloaded)
        assertEquals("/data/user/0/com.fr33music/files/downloads/abc123.opus", updated.localPath)
        assertEquals(localCover, updated.thumbnailUrl)

        // Verificar normalización al exportar (nunca exporta file://)
        val exportedUrl = BackupSyncHelper.normalizeExportImageUrl(localCover, "abc123")
        assertEquals("https://i.ytimg.com/vi/abc123/hqdefault.jpg", exportedUrl)
    }
}
