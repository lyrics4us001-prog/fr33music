package com.fr33music.core.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import com.fr33music.core.data.AudioCacheManager
import com.fr33music.core.data.CoverManager
import com.fr33music.core.data.MobileDataWarningManager
import com.fr33music.core.database.datastore.QueueDataStore
import com.fr33music.core.domain.model.Track
import com.fr33music.core.extractor.StreamResolver
import com.fr33music.core.player.service.Fr33MusicPlayerService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(UnstableApi::class)
@Singleton
class PlayerRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val exoPlayer: ExoPlayer,
    private val streamResolver: StreamResolver,
    private val queueDataStore: QueueDataStore,
    private val simpleCache: SimpleCache,
    private val audioCacheManager: AudioCacheManager,
    private val coverManager: CoverManager,
    private val mobileDataWarningManager: MobileDataWarningManager
) : PlayerRepository {

    override val player: ExoPlayer get() = exoPlayer

    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private var _mediaSession: MediaSession? = null
    override val mediaSession: MediaSession? get() = _mediaSession

    override fun attachMediaSession(session: MediaSession) {
        _mediaSession = session
        Log.i("PlayerRepo", "MediaSession vinculada con PlayerRepository")
    }

    override fun detachMediaSession() {
        _mediaSession = null
        Log.i("PlayerRepo", "MediaSession desvinculada de PlayerRepository")
    }

    private var progressJob: Job? = null
    private val playedTrackIds = mutableSetOf<String>()
    private val shuffleHistory = ArrayDeque<Track>()
    private var shuffleHistoryCursor: Int = -1
    private var originalQueue: List<Track> = emptyList()
    private var activeQueue: List<Track> = emptyList()

    private fun buildShuffledQueue(
        source: List<Track>,
        anchorTrack: Track?,
        avoidFirstTrackId: String? = null
    ): List<Track> {
        if (source.isEmpty()) return emptyList()
        val remaining = if (anchorTrack != null) {
            source.filter { it.trackId != anchorTrack.trackId }.toMutableList()
        } else {
            source.toMutableList()
        }
        // Fisher-Yates shuffle
        val rng = java.util.Random()
        for (i in remaining.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = remaining[i]
            remaining[i] = remaining[j]
            remaining[j] = tmp
        }
        if (anchorTrack != null) {
            return listOf(anchorTrack) + remaining
        }
        if (avoidFirstTrackId != null && remaining.size > 1 && remaining[0].trackId == avoidFirstTrackId) {
            val tmp = remaining[0]
            remaining[0] = remaining[1]
            remaining[1] = tmp
        }
        return remaining
    }

    init {
        // 1. Configurar repeatMode por defecto a REPEAT_MODE_ALL para que hasNextMediaItem() siempre sea true
        exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
        exoPlayer.shuffleModeEnabled = false

        // 2. Iniciar servicio para gestión de MediaSession y controles de notificación
        ensureServiceRunning()

        // 3. Escuchar cambios de ExoPlayer directamente para sincronización inmediata de UI
        setupPlayerListener(exoPlayer)

        // 4. Restaurar estado de cola guardado en DataStore (sobrevive al reiniciar la app)
        repositoryScope.launch {
            val savedState = queueDataStore.getQueueStateSync()
            if (savedState.queue.isNotEmpty()) {
                val validIndex = savedState.currentIndex.coerceIn(0, savedState.queue.lastIndex)
                originalQueue = savedState.queue
                activeQueue = savedState.queue
                if (savedState.isShuffle) {
                    shuffleHistory.clear()
                    shuffleHistory.addLast(savedState.queue[validIndex])
                    shuffleHistoryCursor = 0
                }
                _playbackState.update {
                    it.copy(
                        queue = savedState.queue,
                        currentIndex = validIndex,
                        positionMs = savedState.positionMs,
                        isShuffle = savedState.isShuffle,
                        isPlaying = false
                    )
                }
                exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                exoPlayer.shuffleModeEnabled = false
                val mediaItems = savedState.queue.map { trackToMediaItem(it) }
                exoPlayer.setMediaItems(mediaItems, validIndex, savedState.positionMs)
                exoPlayer.prepare()
            }
        }
    }

    private fun setupPlayerListener(playerTarget: Player) {
        playerTarget.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playbackState.update { it.copy(isPlaying = isPlaying) }
                if (isPlaying) {
                    startProgressTracker()
                } else {
                    stopProgressTracker()
                    val pos = try { playerTarget.currentPosition } catch (e: Exception) { 0L }
                    repositoryScope.launch(Dispatchers.IO) {
                        queueDataStore.savePlaybackPosition(pos)
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        Log.d("Fr33Playback", "Player.STATE_BUFFERING (mediaId=${playerTarget.currentMediaItem?.mediaId})")
                        _playbackState.update { it.copy(isLoading = true) }
                    }
                    Player.STATE_READY -> {
                        Log.d("Fr33Playback", "Player.STATE_READY (mediaId=${playerTarget.currentMediaItem?.mediaId}, playWhenReady=${playerTarget.playWhenReady})")
                        val readyTrack = _playbackState.value.currentTrack
                        if (readyTrack != null) {
                            audioCacheManager.currentPlayingTrackId = readyTrack.trackId
                            if (audioCacheManager.findExistingAudioFile(readyTrack.trackId) == null) {
                                audioCacheManager.cacheAudioAsync(readyTrack)
                            }
                            repositoryScope.launch(Dispatchers.IO) {
                                coverManager.ensureBestThumbnailSaved(
                                    trackId = readyTrack.trackId,
                                    knownUrl = readyTrack.thumbnailUrl
                                )
                            }
                        }
                        val dur = try {
                            val d = playerTarget.duration
                            if (d > 0L && d != C.TIME_UNSET) d else 0L
                        } catch (e: Exception) { 0L }

                        _playbackState.update { current ->
                            val currentDur = if (dur > 0L) dur else current.durationMs
                            val updatedQueue = if (currentDur > 0L && current.currentTrack != null && current.currentTrack!!.durationMs <= 0L) {
                                current.queue.mapIndexed { idx, t ->
                                    if (idx == current.currentIndex) t.copy(durationMs = currentDur) else t
                                }
                            } else current.queue

                            current.copy(
                                isLoading = false,
                                error = null,
                                durationMs = currentDur,
                                queue = updatedQueue
                            )
                        }
                    }
                    Player.STATE_ENDED -> {
                        _playbackState.update { it.copy(isLoading = false) }
                    }
                    Player.STATE_IDLE -> {
                        _playbackState.update { it.copy(isLoading = false) }
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem == null) return
                val mediaId = mediaItem.mediaId
                audioCacheManager.currentPlayingTrackId = mediaId
                Log.d("Fr33Playback", "onMediaItemTransition(mediaId=$mediaId, reason=$reason)")
                val currentQueue = _playbackState.value.queue
                val foundIndex = if (mediaId.isNotBlank()) {
                    currentQueue.indexOfFirst { it.trackId == mediaId }
                } else {
                    playerTarget.currentMediaItemIndex
                }
                val validIndex = if (foundIndex in currentQueue.indices) foundIndex else playerTarget.currentMediaItemIndex

                if (validIndex in currentQueue.indices) {
                    val transitionedTrack = currentQueue[validIndex]
                    if (_playbackState.value.isShuffle && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        if (validIndex == 0 && activeQueue.size > 1 && shuffleHistory.isNotEmpty() &&
                            shuffleHistory.lastOrNull()?.trackId != transitionedTrack.trackId
                        ) {
                            // Ciclo aleatorio completado de forma automática: rebarajar evitando repetir la última pista
                            val lastTrackId = shuffleHistory.lastOrNull()?.trackId
                            val base = originalQueue.ifEmpty { activeQueue }
                            val reshuffled = buildShuffledQueue(base, anchorTrack = null, avoidFirstTrackId = lastTrackId)
                            activeQueue = reshuffled
                            val firstTrack = activeQueue[0]
                            shuffleHistory.addLast(firstTrack)
                            shuffleHistoryCursor = shuffleHistory.lastIndex
                            _playbackState.update { current ->
                                current.copy(
                                    queue = activeQueue,
                                    currentIndex = 0,
                                    durationMs = firstTrack.durationMs.takeIf { it > 0L } ?: current.durationMs
                                )
                            }
                            playedTrackIds.add(firstTrack.trackId)
                            val mediaItems = activeQueue.map { trackToMediaItem(it) }
                            exoPlayer.setMediaItems(mediaItems, 0, 0L)
                            exoPlayer.prepare()
                            exoPlayer.play()
                            repositoryScope.launch(Dispatchers.IO) {
                                queueDataStore.saveQueue(activeQueue, 0, true)
                            }
                            return
                        }
                        if (shuffleHistory.getOrNull(shuffleHistoryCursor)?.trackId != transitionedTrack.trackId) {
                            shuffleHistory.addLast(transitionedTrack)
                            shuffleHistoryCursor = shuffleHistory.lastIndex
                        }
                    }

                    _playbackState.update { current ->
                        val track = current.queue.getOrNull(validIndex)
                        current.copy(
                            currentIndex = validIndex,
                            durationMs = track?.durationMs?.takeIf { it > 0L } ?: current.durationMs
                        )
                    }
                    playedTrackIds.add(transitionedTrack.trackId)
                    repositoryScope.launch(Dispatchers.IO) {
                        queueDataStore.saveCurrentIndex(validIndex)
                    }
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                val newPos = newPosition.positionMs.coerceAtLeast(0L)
                _playbackState.update { it.copy(positionMs = newPos) }
                repositoryScope.launch(Dispatchers.IO) {
                    queueDataStore.savePlaybackPosition(newPos)
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                // La cola aleatoria se gestiona internamente con activeQueue + shuffleHistory
                if (shuffleModeEnabled) {
                    exoPlayer.shuffleModeEnabled = false
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (repeatMode != Player.REPEAT_MODE_ALL) {
                    exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e("Fr33Playback", "onPlayerError: ${error.message} (código=${error.errorCode})", error)
                val errorMessage = if (error.message?.contains("age-restricted", ignoreCase = true) == true ||
                    error.message?.contains("sign in to confirm your age", ignoreCase = true) == true
                ) {
                    "Este video tiene restricción de edad y no se puede reproducir de forma anónima."
                } else {
                    error.message ?: "Error al reproducir pista"
                }
                _playbackState.update {
                    it.copy(
                        isLoading = false,
                        isPlaying = false,
                        error = errorMessage
                    )
                }
            }
        })
    }

    private fun trackToMediaItem(track: Track): MediaItem {
        val downloadsDir = File(context.filesDir, "downloads")
        val localCoverFile = File(downloadsDir, "${track.trackId}.jpg")
        val trackThumb = track.thumbnailUrl
        val safeThumbnailUri = when {
            localCoverFile.exists() && localCoverFile.length() > 0 -> Uri.fromFile(localCoverFile)
            !trackThumb.isNullOrBlank() && !trackThumb.startsWith("file:") -> Uri.parse(trackThumb)
            else -> Uri.parse("https://i.ytimg.com/vi/${track.trackId}/hqdefault.jpg")
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artistName)
            .apply {
                if (track.durationMs > 0L) {
                    setDurationMs(track.durationMs)
                }
                setArtworkUri(safeThumbnailUri)
            }
            .build()

        return MediaItem.Builder()
            .setMediaId(track.trackId)
            .setUri(Uri.parse("fr33music://track/${track.trackId}"))
            .setMediaMetadata(metadata)
            .build()
    }

    override suspend fun play(track: Track) {
        if (mobileDataWarningManager.pendingPrompt.value?.trackId == track.trackId) return
        if (mobileDataWarningManager.shouldWarnForTrack(track.trackId)) {
            mobileDataWarningManager.requestConfirmation(
                trackId = track.trackId,
                trackTitle = track.title,
                isDownload = false,
                onContinue = { repositoryScope.launch { playInternal(track) } },
                onCancel = { _playbackState.update { it.copy(isLoading = false, isPlaying = false) } }
            )
            return
        }
        playInternal(track)
    }

    private suspend fun playInternal(track: Track) {
        val baseQueue = originalQueue.ifEmpty { _playbackState.value.queue }
        val existingInOriginal = baseQueue.indexOfFirst { it.trackId == track.trackId }
        val updatedOriginal = if (existingInOriginal >= 0) baseQueue else baseQueue + track
        originalQueue = updatedOriginal

        val isShuffle = _playbackState.value.isShuffle
        val newActive: List<Track>
        val targetIndex: Int

        if (isShuffle) {
            newActive = buildShuffledQueue(updatedOriginal, anchorTrack = track)
            targetIndex = 0
            shuffleHistory.clear()
            shuffleHistory.addLast(track)
            shuffleHistoryCursor = 0
        } else {
            newActive = updatedOriginal
            targetIndex = newActive.indexOfFirst { it.trackId == track.trackId }.coerceAtLeast(0)
            shuffleHistory.clear()
            shuffleHistoryCursor = -1
        }

        val queueChanged = activeQueue != newActive
        activeQueue = newActive

        _playbackState.update {
            it.copy(
                queue = newActive,
                currentIndex = targetIndex,
                isPlaying = true,
                isLoading = true,
                error = null
            )
        }
        audioCacheManager.currentPlayingTrackId = track.trackId

        repositoryScope.launch(Dispatchers.IO) {
            queueDataStore.saveQueue(newActive, targetIndex, isShuffle)
        }

        ensureServiceRunning()

        withContext(Dispatchers.Main) {
            exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
            exoPlayer.shuffleModeEnabled = false
            val alreadyLoadedSameTrack = exoPlayer.currentMediaItem?.mediaId == track.trackId &&
                exoPlayer.playbackState != Player.STATE_IDLE &&
                exoPlayer.mediaItemCount > 0
            if (alreadyLoadedSameTrack) {
                Log.d("Fr33Playback", "playInternal: pista ${track.trackId} ya cargada en ExoPlayer; evitando recargar/prepare()")
                if (!exoPlayer.isPlaying) {
                    exoPlayer.play()
                }
            } else if (!queueChanged && exoPlayer.mediaItemCount == newActive.size) {
                exoPlayer.seekTo(targetIndex, 0L)
                exoPlayer.play()
            } else {
                val mediaItems = newActive.map { trackToMediaItem(it) }
                exoPlayer.setMediaItems(mediaItems, targetIndex, 0L)
                exoPlayer.prepare()
                exoPlayer.play()
            }
        }
    }

    override suspend fun setQueue(list: List<Track>, startIndex: Int) {
        if (list.isEmpty()) return
        val validOriginalIndex = startIndex.coerceIn(0, list.lastIndex)
        val chosenTrack = list[validOriginalIndex]
        if (mobileDataWarningManager.shouldWarnForTrack(chosenTrack.trackId)) {
            mobileDataWarningManager.requestConfirmation(
                trackId = chosenTrack.trackId,
                trackTitle = chosenTrack.title,
                isDownload = false,
                onContinue = { repositoryScope.launch { setQueueInternal(list, startIndex) } },
                onCancel = { _playbackState.update { it.copy(isLoading = false, isPlaying = false) } }
            )
            return
        }
        setQueueInternal(list, startIndex)
    }

    private suspend fun setQueueInternal(list: List<Track>, startIndex: Int) {
        if (list.isEmpty()) return
        val validOriginalIndex = startIndex.coerceIn(0, list.lastIndex)
        originalQueue = list
        val chosenTrack = list[validOriginalIndex]
        val isShuffle = _playbackState.value.isShuffle

        val targetQueue: List<Track>
        val targetIndex: Int
        if (isShuffle) {
            targetQueue = buildShuffledQueue(list, anchorTrack = chosenTrack)
            targetIndex = 0
            shuffleHistory.clear()
            shuffleHistory.addLast(chosenTrack)
            shuffleHistoryCursor = 0
        } else {
            targetQueue = list
            targetIndex = validOriginalIndex
            shuffleHistory.clear()
            shuffleHistoryCursor = -1
        }

        activeQueue = targetQueue

        _playbackState.update {
            it.copy(
                queue = targetQueue,
                currentIndex = targetIndex,
                isPlaying = true,
                isLoading = true,
                error = null
            )
        }

        repositoryScope.launch(Dispatchers.IO) {
            queueDataStore.saveQueue(targetQueue, targetIndex, isShuffle)
        }

        ensureServiceRunning()

        val mediaItems = targetQueue.map { trackToMediaItem(it) }

        withContext(Dispatchers.Main) {
            exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
            exoPlayer.shuffleModeEnabled = false
            exoPlayer.setMediaItems(mediaItems, targetIndex, 0L)
            exoPlayer.prepare()
            exoPlayer.play()
        }
    }

    override fun togglePlayPause() {
        ensureServiceRunning()
        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
            exoPlayer.pause()
        } else {
            val currentTrack = _playbackState.value.currentTrack
            if (currentTrack != null && (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.mediaItemCount == 0)) {
                repositoryScope.launch {
                    if (mobileDataWarningManager.shouldWarnForTrack(currentTrack.trackId)) {
                        mobileDataWarningManager.requestConfirmation(
                            trackId = currentTrack.trackId,
                            trackTitle = currentTrack.title,
                            isDownload = false,
                            onContinue = { repositoryScope.launch { resumeIdleQueue() } }
                        )
                    } else {
                        resumeIdleQueue()
                    }
                }
            } else {
                exoPlayer.play()
            }
        }
    }

    private suspend fun resumeIdleQueue() {
        withContext(Dispatchers.Main) {
            if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.mediaItemCount == 0) {
                val queue = _playbackState.value.queue
                if (queue.isNotEmpty()) {
                    val index = _playbackState.value.currentIndex.coerceIn(0, queue.lastIndex)
                    val mediaItems = queue.map { trackToMediaItem(it) }
                    exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                    exoPlayer.shuffleModeEnabled = false
                    exoPlayer.setMediaItems(mediaItems, index, _playbackState.value.positionMs)
                    exoPlayer.prepare()
                    exoPlayer.play()
                }
            } else {
                exoPlayer.play()
            }
        }
    }

    override fun toggleShuffle() {
        val state = _playbackState.value
        val newShuffle = !state.isShuffle
        val currentTrack = state.currentTrack
        val baseQueue = originalQueue.ifEmpty { state.queue }
        if (baseQueue.isEmpty()) {
            _playbackState.update { it.copy(isShuffle = newShuffle) }
            repositoryScope.launch(Dispatchers.IO) {
                queueDataStore.saveShuffle(newShuffle)
            }
            return
        }
        originalQueue = baseQueue

        val newQueue: List<Track>
        val newIndex: Int
        if (newShuffle) {
            newQueue = buildShuffledQueue(baseQueue, anchorTrack = currentTrack)
            newIndex = 0
            shuffleHistory.clear()
            if (currentTrack != null) {
                shuffleHistory.addLast(currentTrack)
                shuffleHistoryCursor = 0
            } else {
                shuffleHistoryCursor = -1
            }
        } else {
            newQueue = baseQueue
            newIndex = if (currentTrack != null) {
                newQueue.indexOfFirst { it.trackId == currentTrack.trackId }.coerceAtLeast(0)
            } else {
                0
            }
            shuffleHistory.clear()
            shuffleHistoryCursor = -1
        }

        activeQueue = newQueue

        val currentPos = try { exoPlayer.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { state.positionMs }
        val wasPlaying = try { exoPlayer.isPlaying || exoPlayer.playWhenReady } catch (_: Exception) { state.isPlaying }

        _playbackState.update {
            it.copy(
                isShuffle = newShuffle,
                queue = newQueue,
                currentIndex = newIndex
            )
        }

        exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
        exoPlayer.shuffleModeEnabled = false
        val mediaItems = newQueue.map { trackToMediaItem(it) }
        exoPlayer.setMediaItems(mediaItems, newIndex, currentPos)
        exoPlayer.prepare()
        if (wasPlaying) {
            exoPlayer.play()
        }

        repositoryScope.launch(Dispatchers.IO) {
            queueDataStore.saveQueue(newQueue, newIndex, newShuffle)
        }
    }

    override suspend fun next() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return

        val candidateNextTrack = if (state.isShuffle) {
            if (shuffleHistoryCursor in 0 until shuffleHistory.lastIndex) {
                shuffleHistory[shuffleHistoryCursor + 1]
            } else if (state.currentIndex + 1 in activeQueue.indices) {
                activeQueue[state.currentIndex + 1]
            } else {
                null
            }
        } else {
            val nextIdx = (state.currentIndex + 1) % state.queue.size
            state.queue.getOrNull(nextIdx)
        }
        if (candidateNextTrack != null && mobileDataWarningManager.shouldWarnForTrack(candidateNextTrack.trackId)) {
            withContext(Dispatchers.Main) { exoPlayer.pause() }
            mobileDataWarningManager.requestConfirmation(
                trackId = candidateNextTrack.trackId,
                trackTitle = candidateNextTrack.title,
                isDownload = false,
                onContinue = { repositoryScope.launch { nextInternal() } }
            )
            return
        }
        nextInternal()
    }

    private suspend fun nextInternal() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return

        withContext(Dispatchers.Main) {
            if (state.isShuffle) {
                // 1. Si el usuario había retrocedido en el historial, avanzar por el historial
                if (shuffleHistoryCursor in 0 until shuffleHistory.lastIndex) {
                    shuffleHistoryCursor++
                    val nextFromHistory = shuffleHistory[shuffleHistoryCursor]
                    val idxInActive = activeQueue.indexOfFirst { it.trackId == nextFromHistory.trackId }
                    if (idxInActive >= 0 && exoPlayer.mediaItemCount == activeQueue.size) {
                        exoPlayer.seekTo(idxInActive, 0L)
                        exoPlayer.play()
                    } else {
                        val base = originalQueue.ifEmpty { activeQueue }
                        activeQueue = buildShuffledQueue(base, anchorTrack = nextFromHistory)
                        val mediaItems = activeQueue.map { trackToMediaItem(it) }
                        _playbackState.update { it.copy(queue = activeQueue, currentIndex = 0) }
                        exoPlayer.setMediaItems(mediaItems, 0, 0L)
                        exoPlayer.prepare()
                        exoPlayer.play()
                    }
                    return@withContext
                }

                // 2. Continuar con la siguiente canción en la cola barajada sin repetir
                val currentIdx = state.currentIndex
                if (currentIdx + 1 in activeQueue.indices && exoPlayer.mediaItemCount == activeQueue.size) {
                    val nextIdx = currentIdx + 1
                    val nextTrack = activeQueue[nextIdx]
                    shuffleHistory.addLast(nextTrack)
                    shuffleHistoryCursor = shuffleHistory.lastIndex
                    exoPlayer.seekTo(nextIdx, 0L)
                    exoPlayer.play()
                } else {
                    // 3. Ciclo completado: rebarajar evitando repetir inmediatamente la última pista
                    val lastTrackId = state.currentTrack?.trackId
                    val base = originalQueue.ifEmpty { activeQueue }
                    val reshuffled = buildShuffledQueue(base, anchorTrack = null, avoidFirstTrackId = lastTrackId)
                    activeQueue = reshuffled
                    val firstNew = activeQueue[0]
                    shuffleHistory.addLast(firstNew)
                    shuffleHistoryCursor = shuffleHistory.lastIndex

                    _playbackState.update {
                        it.copy(
                            queue = activeQueue,
                            currentIndex = 0,
                            isLoading = true
                        )
                    }
                    repositoryScope.launch(Dispatchers.IO) {
                        queueDataStore.saveQueue(activeQueue, 0, true)
                    }
                    val mediaItems = activeQueue.map { trackToMediaItem(it) }
                    exoPlayer.setMediaItems(mediaItems, 0, 0L)
                    exoPlayer.prepare()
                    exoPlayer.play()
                }
                return@withContext
            }

            if (exoPlayer.mediaItemCount != state.queue.size) {
                val mediaItems = state.queue.map { trackToMediaItem(it) }
                val nextIdx = (state.currentIndex + 1) % state.queue.size
                exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                exoPlayer.shuffleModeEnabled = false
                exoPlayer.setMediaItems(mediaItems, nextIdx, 0L)
                exoPlayer.prepare()
                exoPlayer.play()
            } else {
                exoPlayer.seekToNextMediaItem()
                exoPlayer.play()
            }
        }
    }

    override suspend fun previous() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return

        val currentPos = withContext(Dispatchers.Main) {
            try { exoPlayer.currentPosition } catch (e: Exception) { 0L }
        }
        if (currentPos <= 3000L) {
            val candidatePrevTrack = if (state.isShuffle) {
                if (shuffleHistoryCursor > 0) shuffleHistory[shuffleHistoryCursor - 1] else null
            } else {
                val prevIdx = if (state.currentIndex > 0) state.currentIndex - 1 else state.queue.lastIndex
                state.queue.getOrNull(prevIdx)
            }
            if (candidatePrevTrack != null && mobileDataWarningManager.shouldWarnForTrack(candidatePrevTrack.trackId)) {
                withContext(Dispatchers.Main) { exoPlayer.pause() }
                mobileDataWarningManager.requestConfirmation(
                    trackId = candidatePrevTrack.trackId,
                    trackTitle = candidatePrevTrack.title,
                    isDownload = false,
                    onContinue = { repositoryScope.launch { previousInternal() } }
                )
                return
            }
        }
        previousInternal()
    }

    private suspend fun previousInternal() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return

        withContext(Dispatchers.Main) {
            val currentPos = try { exoPlayer.currentPosition } catch (e: Exception) { 0L }
            if (currentPos > 3000L) {
                exoPlayer.seekTo(0L)
                exoPlayer.play()
                return@withContext
            }

            if (state.isShuffle) {
                if (shuffleHistoryCursor > 0) {
                    shuffleHistoryCursor--
                    val prevTrack = shuffleHistory[shuffleHistoryCursor]
                    val idxInActive = activeQueue.indexOfFirst { it.trackId == prevTrack.trackId }
                    if (idxInActive >= 0 && exoPlayer.mediaItemCount == activeQueue.size) {
                        exoPlayer.seekTo(idxInActive, 0L)
                        exoPlayer.play()
                    } else {
                        val base = originalQueue.ifEmpty { activeQueue }
                        activeQueue = buildShuffledQueue(base, anchorTrack = prevTrack)
                        val mediaItems = activeQueue.map { trackToMediaItem(it) }
                        _playbackState.update { it.copy(queue = activeQueue, currentIndex = 0) }
                        exoPlayer.setMediaItems(mediaItems, 0, 0L)
                        exoPlayer.prepare()
                        exoPlayer.play()
                    }
                } else {
                    exoPlayer.seekTo(0L)
                    exoPlayer.play()
                }
                return@withContext
            }

            if (exoPlayer.mediaItemCount != state.queue.size) {
                val mediaItems = state.queue.map { trackToMediaItem(it) }
                val prevIdx = if (state.currentIndex > 0) state.currentIndex - 1 else state.queue.lastIndex
                exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                exoPlayer.shuffleModeEnabled = false
                exoPlayer.setMediaItems(mediaItems, prevIdx, 0L)
                exoPlayer.prepare()
                exoPlayer.play()
            } else {
                exoPlayer.seekToPreviousMediaItem()
                exoPlayer.play()
            }
        }
    }

    override fun seekTo(positionMs: Long) {
        try {
            val totalDuration = _playbackState.value.durationMs.takeIf { it > 0L }
                ?: _playbackState.value.currentTrack?.durationMs?.takeIf { it > 0L }
                ?: try {
                    val d = exoPlayer.duration
                    if (d > 0L && d != C.TIME_UNSET) d else null
                } catch (_: Exception) { null }

            val validPos = when {
                positionMs < 0L -> 0L
                totalDuration != null && totalDuration > 1000L && positionMs >= totalDuration -> (totalDuration - 1000L).coerceAtLeast(0L)
                totalDuration != null && positionMs > totalDuration -> (totalDuration - 1000L).coerceAtLeast(0L)
                else -> positionMs.coerceAtLeast(0L)
            }

            exoPlayer.seekTo(validPos)
            _playbackState.update { it.copy(positionMs = validPos) }
            repositoryScope.launch(Dispatchers.IO) {
                queueDataStore.savePlaybackPosition(validPos)
            }
        } catch (e: Exception) {
            Log.w("PlayerRepo", "Error en seekTo($positionMs): ${e.message}", e)
        }
    }

    override fun currentPositionMs(): Long {
        return try {
            exoPlayer.currentPosition.coerceAtLeast(0L)
        } catch (_: Exception) {
            _playbackState.value.positionMs
        }
    }

    override fun updateTrackMetadata(trackId: String, title: String, artistName: String) {
        if (trackId.isBlank()) return
        val cleanTitle = title.trim()
        val cleanArtist = artistName.trim()
        originalQueue = originalQueue.map {
            if (it.trackId == trackId) it.copy(title = cleanTitle, artistName = cleanArtist) else it
        }
        activeQueue = activeQueue.map {
            if (it.trackId == trackId) it.copy(title = cleanTitle, artistName = cleanArtist) else it
        }
        _playbackState.update { state ->
            val updatedQueue = state.queue.map {
                if (it.trackId == trackId) it.copy(title = cleanTitle, artistName = cleanArtist) else it
            }
            state.copy(queue = updatedQueue)
        }
    }

    private fun ensureServiceRunning() {
        if (Fr33MusicPlayerService.isRunning) return
        try {
            val serviceIntent = Intent(context, Fr33MusicPlayerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            Log.e("PlayerRepo", "No se pudo iniciar el servicio de reproducción: ${e.message}", e)
        }
    }

    private fun startProgressTracker() {
        progressJob?.cancel()
        progressJob = repositoryScope.launch(Dispatchers.Main) {
            var counter = 0
            while (isActive) {
                val playerTarget = exoPlayer
                val currentPos = try { playerTarget.currentPosition.coerceAtLeast(0L) } catch (e: Exception) { 0L }
                val currentDur = try {
                    val d = playerTarget.duration
                    if (d > 0L && d != C.TIME_UNSET) d else 0L
                } catch (e: Exception) { 0L }

                _playbackState.update { current ->
                    val updatedQueue = if (currentDur > 0L && current.currentTrack != null && current.currentTrack!!.durationMs <= 0L) {
                        current.queue.mapIndexed { idx, t ->
                            if (idx == current.currentIndex) t.copy(durationMs = currentDur) else t
                        }
                    } else current.queue

                    current.copy(
                        positionMs = currentPos,
                        durationMs = if (currentDur > 0L) currentDur else current.durationMs,
                        queue = updatedQueue
                    )
                }

                counter++
                if (counter % 4 == 0) {
                    launch(Dispatchers.IO) {
                        queueDataStore.savePlaybackPosition(currentPos)
                    }
                }
                delay(500L)
            }
        }
    }

    private fun stopProgressTracker() {
        progressJob?.cancel()
        progressJob = null
    }
}
