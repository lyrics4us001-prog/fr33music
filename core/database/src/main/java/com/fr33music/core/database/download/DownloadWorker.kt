package com.fr33music.core.database.download

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.fr33music.core.data.CoverManager
import com.fr33music.core.data.ThumbnailDownloader
import com.fr33music.core.database.dao.AlbumDao
import com.fr33music.core.database.dao.ArtistDao
import com.fr33music.core.database.dao.DownloadDao
import com.fr33music.core.database.dao.TrackDao
import com.fr33music.core.database.entity.AlbumEntity
import com.fr33music.core.database.entity.ArtistEntity
import com.fr33music.core.database.entity.DownloadStatus
import com.fr33music.core.database.entity.TrackEntity
import com.fr33music.core.database.lyrics.LyricsRepository
import com.fr33music.core.domain.model.AudioFormat
import com.fr33music.core.domain.model.AudioStream
import com.fr33music.core.domain.model.Track
import com.fr33music.core.extractor.NewPipeDownloader
import com.fr33music.core.extractor.StreamResolver
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DownloadWorkerEntryPoint {
    fun streamResolver(): StreamResolver
    fun trackDao(): TrackDao
    fun artistDao(): ArtistDao
    fun albumDao(): AlbumDao
    fun downloadDao(): DownloadDao
    fun okHttpClient(): OkHttpClient
    fun lyricsRepository(): LyricsRepository
    fun coverManager(): CoverManager
}

class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "DownloadWorker"
        const val KEY_TRACK_ID = "track_id"
        const val KEY_TITLE = "title"
        const val KEY_ARTIST = "artist"
        const val KEY_DURATION = "duration"
        const val KEY_THUMBNAIL = "thumbnail"
        const val KEY_ALBUM = "album"
        const val MIN_FILE_SIZE_BYTES = 100 * 1024L // 100 KB mínimo para evitar archivos corruptos/incompletos
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val trackId = inputData.getString(KEY_TRACK_ID) ?: run {
            Log.e(TAG, "No se proporcionó KEY_TRACK_ID en inputData")
            return@withContext Result.failure()
        }
        val title = inputData.getString(KEY_TITLE) ?: "Desconocido"
        val artist = inputData.getString(KEY_ARTIST) ?: "Desconocido"
        val duration = inputData.getLong(KEY_DURATION, 0L)
        val thumbnail = inputData.getString(KEY_THUMBNAIL)
        val album = inputData.getString(KEY_ALBUM)

        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            DownloadWorkerEntryPoint::class.java
        )
        val streamResolver = entryPoint.streamResolver()
        val trackDao = entryPoint.trackDao()
        val artistDao = entryPoint.artistDao()
        val albumDao = entryPoint.albumDao()
        val downloadDao = entryPoint.downloadDao()
        val okHttpClient = entryPoint.okHttpClient()
        val coverManager = entryPoint.coverManager()

        val downloadsDir = File(applicationContext.filesDir, "downloads")
        val opusFile = File(downloadsDir, "$trackId.opus")
        val m4aFile = File(downloadsDir, "$trackId.m4a")
        val validLocalFile = when {
            opusFile.exists() && opusFile.length() >= MIN_FILE_SIZE_BYTES -> opusFile
            m4aFile.exists() && m4aFile.length() >= MIN_FILE_SIZE_BYTES -> m4aFile
            else -> null
        }
        val existingDownload = downloadDao.getDownloadSync(trackId)
        if (existingDownload?.status == DownloadStatus.COMPLETED && validLocalFile != null) {
            Log.i(TAG, "DownloadWorker: La pista $trackId ya está descargada y completa (${validLocalFile.length()} bytes). Omitiendo audio y verificando portada HD.")
            try {
                coverManager.ensureBestThumbnailSaved(trackId = trackId, knownUrl = thumbnail)
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo verificar portada HD para $trackId: ${e.message}")
            }
            return@withContext Result.success(workDataOf("localPath" to validLocalFile.absolutePath))
        }

        Log.i(TAG, "Iniciando descarga (intento $runAttemptCount/3): $trackId - $title ($artist)")

        var tempFile: File? = null
        var outputFile: File? = null

        try {
            downloadDao.updateStatus(trackId, DownloadStatus.DOWNLOADING, progress = 10)

            val track = Track(
                trackId = trackId,
                title = title,
                artistName = artist,
                durationMs = duration,
                thumbnailUrl = thumbnail,
                albumName = album
            )

            // Descargar carátula localmente en almacenamiento privado en máxima resolución disponible
            var localThumbnail = thumbnail
            if (!downloadsDir.exists()) downloadsDir.mkdirs()
            val coverFile = coverManager.getLocalCoverFile(trackId)
            try {
                coverManager.ensureBestThumbnailSaved(trackId = trackId, knownUrl = thumbnail)
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo descargar carátula local para $trackId: ${e.message}")
            }

            if (coverFile.exists() && coverFile.length() > 0) {
                localThumbnail = Uri.fromFile(coverFile).toString()
            }

            val streamResult = streamResolver.resolveAudio(track)
            val stream = streamResult.getOrElse { throwable ->
                val errorMsg = throwable.message ?: "No se pudo obtener el stream de audio"
                Log.e(TAG, "Error al resolver stream para $trackId en intento $runAttemptCount: $errorMsg", throwable)
                if (runAttemptCount < 3) {
                    downloadDao.updateStatus(
                        trackId = trackId,
                        status = DownloadStatus.DOWNLOADING,
                        progress = 0,
                        error = "Reintentando resolver stream (${runAttemptCount + 1}/3)..."
                    )
                    return@withContext Result.retry()
                } else {
                    downloadDao.updateStatus(
                        trackId = trackId,
                        status = DownloadStatus.ERROR,
                        error = errorMsg
                    )
                    return@withContext Result.failure()
                }
            }

            var activeStream = stream
            var hasReResolved403 = false
            val isOpus = activeStream.format == AudioFormat.OPUS
            var extension = if (isOpus) "opus" else "m4a"

            if (!downloadsDir.exists()) {
                val created = downloadsDir.mkdirs()
                if (!created && !downloadsDir.exists()) {
                    val errorMsg = "No se pudo crear el directorio de descargas"
                    Log.e(TAG, errorMsg)
                    downloadDao.updateStatus(trackId, DownloadStatus.ERROR, error = errorMsg)
                    return@withContext Result.failure()
                }
            }

            // Usar archivo temporal (.tmp) durante la descarga para que nunca quede un archivo corrupto accesible
            tempFile = File(downloadsDir, "$trackId.tmp")
            outputFile = File(downloadsDir, "$trackId.$extension")

            var totalBytes = -1L
            var downloadedBytes = 0L
            var lastReportedProgress = 5
            val chunkSize = 1024 * 1024L // 1 MB por bloque

            fun buildAudioRequest(streamObj: AudioStream, rangeHeader: String? = null): Request {
                val reqBuilder = Request.Builder().url(streamObj.url)
                val ua = streamObj.headers["User-Agent"] ?: NewPipeDownloader.USER_AGENT
                reqBuilder.header("User-Agent", ua)
                streamObj.headers.forEach { (k, v) ->
                    if (!k.equals("Range", ignoreCase = true) && !k.equals("User-Agent", ignoreCase = true)) {
                        reqBuilder.header(k, v)
                    }
                }
                if (rangeHeader != null) {
                    reqBuilder.header("Range", rangeHeader)
                }
                return reqBuilder.build()
            }

            suspend fun downloadLinear(streamObj: AudioStream): Pair<Long, Long> {
                if (tempFile!!.exists()) tempFile!!.delete()
                var linDownloaded = 0L
                var linTotal = -1L
                var linLastProgress = 5
                okHttpClient.newCall(buildAudioRequest(streamObj)).execute().use { linearRes ->
                    if (!linearRes.isSuccessful || linearRes.body == null) {
                        throw IOException("Error en descarga lineal: HTTP ${linearRes.code} ${linearRes.message}")
                    }
                    val ct = linearRes.header("Content-Type")?.lowercase() ?: ""
                    if (ct.contains("text/html") || ct.contains("text/plain")) {
                        throw IOException("YouTube devolvió página HTML en lugar de audio ($ct)")
                    }
                    val body = linearRes.body!!
                    linTotal = body.contentLength()
                    FileOutputStream(tempFile!!).use { fileOut ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var bytesRead: Int
                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                fileOut.write(buffer, 0, bytesRead)
                                linDownloaded += bytesRead
                                if (linTotal > 0) {
                                    val currentProgress = (linDownloaded * 100 / linTotal).toInt().coerceIn(5, 95)
                                    if (currentProgress >= linLastProgress + 10) {
                                        linLastProgress = currentProgress
                                        downloadDao.updateStatus(trackId, DownloadStatus.DOWNLOADING, progress = currentProgress)
                                    }
                                }
                            }
                        }
                        fileOut.flush()
                        fileOut.fd.sync()
                    }
                }
                return linDownloaded to linTotal
            }

            Log.d(TAG, "Iniciando descarga acelerada por chunks para $trackId con formato ${activeStream.format}")

            // Petición inicial con 1 re-resolución automática ante HTTP 403
            var needLinearFallback = false
            var initialHandled = false

            while (!initialHandled) {
                val firstRange = "bytes=0-${chunkSize - 1}"
                val retryNeeded = okHttpClient.newCall(buildAudioRequest(activeStream, firstRange)).execute().use { firstResponse ->
                    if (firstResponse.code == 403 && !hasReResolved403) {
                        Log.w(TAG, "HTTP 403 en petición inicial de $trackId; re-resolviendo stream (1/1)...")
                        hasReResolved403 = true
                        return@use true
                    }

                    if (!firstResponse.isSuccessful || firstResponse.body == null) {
                        val errorMsg = "HTTP error ${firstResponse.code}: ${firstResponse.message}"
                        Log.e(TAG, "Error HTTP al descargar $trackId: $errorMsg")
                        tempFile!!.delete()

                        if (runAttemptCount < 3) {
                            downloadDao.updateStatus(
                                trackId = trackId,
                                status = DownloadStatus.DOWNLOADING,
                                progress = 0,
                                error = "Reintentando por fallo HTTP (${runAttemptCount + 1}/3)..."
                            )
                            return@withContext Result.retry()
                        } else {
                            downloadDao.updateStatus(
                                trackId = trackId,
                                status = DownloadStatus.ERROR,
                                error = errorMsg
                            )
                            return@withContext Result.failure()
                        }
                    }

                    // Verificar Content-Type: rechazar páginas de error HTML de YouTube
                    val contentType = firstResponse.header("Content-Type")?.lowercase() ?: ""
                    if (contentType.contains("text/html") || contentType.contains("text/plain")) {
                        tempFile!!.delete()
                        val errorMsg = "YouTube devolvió página HTML en lugar de audio ($contentType)"
                        Log.e(TAG, errorMsg)
                        throw IOException(errorMsg)
                    }

                    if (firstResponse.code == 206) {
                        val contentRange = firstResponse.header("Content-Range") ?: ""
                        totalBytes = contentRange.substringAfterLast("/", "-1").toLongOrNull() ?: -1L

                        FileOutputStream(tempFile!!).use { fileOut ->
                            firstResponse.body!!.byteStream().use { input ->
                                val buf = ByteArray(32 * 1024)
                                var bytesRead: Int
                                while (input.read(buf).also { bytesRead = it } != -1) {
                                    fileOut.write(buf, 0, bytesRead)
                                    downloadedBytes += bytesRead
                                }
                            }
                            fileOut.flush()

                            if (totalBytes > 0) {
                                val currentProgress = (downloadedBytes * 100 / totalBytes).toInt().coerceIn(5, 95)
                                downloadDao.updateStatus(trackId, DownloadStatus.DOWNLOADING, progress = currentProgress)
                            }

                            var currentStart = downloadedBytes
                            while (totalBytes > 0 && currentStart < totalBytes) {
                                val currentEnd = minOf(currentStart + chunkSize - 1, totalBytes - 1)
                                val rangeHeader = "bytes=$currentStart-$currentEnd"

                                var chunkRetry403 = false
                                okHttpClient.newCall(buildAudioRequest(activeStream, rangeHeader)).execute().use { chunkRes ->
                                    if (chunkRes.code == 403 && !hasReResolved403) {
                                        Log.w(TAG, "HTTP 403 en chunk $rangeHeader de $trackId; re-resolviendo stream (1/1)...")
                                        hasReResolved403 = true
                                        chunkRetry403 = true
                                    } else if (!chunkRes.isSuccessful || chunkRes.body == null) {
                                        if (hasReResolved403) {
                                            needLinearFallback = true
                                        } else {
                                            throw IOException("Error en chunk $currentStart-$currentEnd: HTTP ${chunkRes.code}")
                                        }
                                    } else {
                                        chunkRes.body!!.byteStream().use { input ->
                                            val buf = ByteArray(32 * 1024)
                                            var bytesRead: Int
                                            while (input.read(buf).also { bytesRead = it } != -1) {
                                                fileOut.write(buf, 0, bytesRead)
                                                downloadedBytes += bytesRead
                                            }
                                        }
                                    }
                                }

                                if (chunkRetry403) {
                                    val freshStream = streamResolver.resolveAudio(track).getOrNull()
                                    if (freshStream == null || freshStream.url.startsWith("file:")) {
                                        throw IOException("No se pudo re-resolver el stream tras HTTP 403")
                                    }
                                    activeStream = freshStream
                                    extension = if (activeStream.format == AudioFormat.OPUS) "opus" else "m4a"
                                    outputFile = File(downloadsDir, "$trackId.$extension")

                                    val continued = okHttpClient.newCall(buildAudioRequest(activeStream, rangeHeader)).execute().use { retryRes ->
                                        if (retryRes.isSuccessful && retryRes.body != null && retryRes.code == 206) {
                                            val retryRange = retryRes.header("Content-Range") ?: ""
                                            val retryTotal = retryRange.substringAfterLast("/", "-1").toLongOrNull() ?: -1L
                                            if (retryTotal <= 0L || retryTotal == totalBytes) {
                                                retryRes.body!!.byteStream().use { input ->
                                                    val buf = ByteArray(32 * 1024)
                                                    var bytesRead: Int
                                                    while (input.read(buf).also { bytesRead = it } != -1) {
                                                        fileOut.write(buf, 0, bytesRead)
                                                        downloadedBytes += bytesRead
                                                    }
                                                }
                                                true
                                            } else {
                                                Log.w(TAG, "Content-Length cambió tras re-resolver ($retryTotal != $totalBytes); cambiando a descarga lineal.")
                                                false
                                            }
                                        } else {
                                            Log.w(TAG, "Range falló tras re-resolver (HTTP ${retryRes.code}); cambiando a descarga lineal.")
                                            false
                                        }
                                    }

                                    if (!continued) {
                                        needLinearFallback = true
                                        break
                                    }
                                }

                                if (needLinearFallback) break

                                fileOut.flush()
                                val currentProgress = (downloadedBytes * 100 / totalBytes).toInt().coerceIn(5, 95)
                                if (currentProgress >= lastReportedProgress + 10) {
                                    lastReportedProgress = currentProgress
                                    downloadDao.updateStatus(trackId, DownloadStatus.DOWNLOADING, progress = currentProgress)
                                }
                                currentStart = downloadedBytes
                            }

                            if (!needLinearFallback) {
                                fileOut.flush()
                                fileOut.fd.sync()
                            }
                        }
                    } else {
                        // Si respondió 200 OK (sin Range), leer stream completo continuo con buffer amplio
                        val body = firstResponse.body!!
                        totalBytes = body.contentLength()

                        FileOutputStream(tempFile!!).use { fileOut ->
                            body.byteStream().use { input ->
                                val buffer = ByteArray(64 * 1024)
                                var bytesRead: Int
                                while (input.read(buffer).also { bytesRead = it } != -1) {
                                    fileOut.write(buffer, 0, bytesRead)
                                    downloadedBytes += bytesRead
                                    if (totalBytes > 0) {
                                        val currentProgress = (downloadedBytes * 100 / totalBytes).toInt().coerceIn(5, 95)
                                        if (currentProgress >= lastReportedProgress + 10) {
                                            lastReportedProgress = currentProgress
                                            downloadDao.updateStatus(trackId, DownloadStatus.DOWNLOADING, progress = currentProgress)
                                        }
                                    }
                                }
                            }
                            fileOut.flush()
                            fileOut.fd.sync()
                        }
                    }
                    false
                }

                if (retryNeeded) {
                    val freshStream = streamResolver.resolveAudio(track).getOrNull()
                        ?: throw IOException("No se pudo re-resolver el stream tras HTTP 403 inicial")
                    activeStream = freshStream
                    extension = if (activeStream.format == AudioFormat.OPUS) "opus" else "m4a"
                    outputFile = File(downloadsDir, "$trackId.$extension")
                    if (tempFile!!.exists()) tempFile!!.delete()
                    downloadedBytes = 0L
                    totalBytes = -1L
                } else {
                    initialHandled = true
                }
            }

            if (needLinearFallback) {
                Log.i(TAG, "Ejecutando fallback a descarga lineal para $trackId")
                val (linDownloaded, linTotal) = downloadLinear(activeStream)
                downloadedBytes = linDownloaded
                totalBytes = linTotal
            }

            // Verificar que no se haya cortado la conexión antes de tiempo
            if (totalBytes > 0L && downloadedBytes < totalBytes) {
                tempFile.delete()
                val errorMsg = "Descarga incompleta: recibidos $downloadedBytes de $totalBytes bytes"
                Log.e(TAG, errorMsg)
                throw IOException(errorMsg)
            }

            // Verificar tamaño mínimo (>= 100 KB) para asegurar que no sea un stub corrupto
            if (!tempFile.exists() || tempFile.length() < MIN_FILE_SIZE_BYTES) {
                val size = tempFile.length()
                tempFile.delete()
                val errorMsg = "Archivo descargado demasiado pequeño ($size bytes < $MIN_FILE_SIZE_BYTES)"
                Log.e(TAG, errorMsg)
                throw IOException(errorMsg)
            }

            val finalOutputFile = File(downloadsDir, "$trackId.$extension")
            outputFile = finalOutputFile

            // Mover el archivo temporal al destino final (.opus / .m4a) de forma atómica
            if (finalOutputFile.exists()) {
                finalOutputFile.delete()
            }
            val renamed = tempFile.renameTo(finalOutputFile)
            if (!renamed) {
                // Fallback si renameTo falla entre montajes
                tempFile.copyTo(finalOutputFile, overwrite = true)
                tempFile.delete()
            }

            Log.i(TAG, "Descarga completada y verificada: ${finalOutputFile.absolutePath} (${finalOutputFile.length()} bytes)")
            downloadDao.updateStatus(
                trackId = trackId,
                status = DownloadStatus.COMPLETED,
                localPath = finalOutputFile.absolutePath,
                progress = 100
            )

            val isRealAlbum = !album.isNullOrBlank() &&
                    !album.equals(artist, ignoreCase = true) &&
                    !album.equals("Sencillos", ignoreCase = true) &&
                    !album.equals("YouTube", ignoreCase = true)
            val effectiveAlbum: String = if (isRealAlbum) album!! else "Sencillos"
            val finalThumb = localThumbnail ?: thumbnail
            val existing = trackDao.getTrackSync(trackId)
            if (existing != null) {
                trackDao.setDownloaded(
                    id = trackId,
                    isDownloaded = true,
                    localPath = finalOutputFile.absolutePath,
                    format = activeStream.format.name
                )
                val updatedTitle = if (title.isNotBlank() && !title.startsWith("Pista ") && title != "Desconocido") title else existing.title
                val updatedArtist = if (artist.isNotBlank() && artist != "Desconocido" && artist != "Artista Desconocido") artist else existing.artistName
                val updatedDuration = if (duration > 0) duration else existing.durationMs
                val updatedThumb = if (!finalThumb.isNullOrBlank()) finalThumb else existing.thumbnailUrl
                val updatedAlbum = if (!existing.albumName.isNullOrBlank() && !existing.albumName.equals(artist, ignoreCase = true)) existing.albumName else effectiveAlbum
                trackDao.updateTrack(
                    existing.copy(
                        title = updatedTitle,
                        artistName = updatedArtist,
                        durationMs = updatedDuration,
                        thumbnailUrl = updatedThumb,
                        albumName = updatedAlbum,
                        isDownloaded = true,
                        localPath = finalOutputFile.absolutePath
                    )
                )
            } else {
                trackDao.insertTrack(
                    TrackEntity(
                        id = trackId,
                        title = title,
                        artistName = artist,
                        albumName = effectiveAlbum,
                        durationMs = duration,
                        thumbnailUrl = finalThumb,
                        format = activeStream.format.name,
                        isDownloaded = true,
                        isSaved = false,
                        localPath = finalOutputFile.absolutePath
                    )
                )
            }

            // Asegurar que ArtistEntity y AlbumEntity queden guardados con su thumbnail (priorizando file:// si existe)
            if (artist.isNotBlank() && !finalThumb.isNullOrBlank()) {
                val existingArtist = artistDao.getArtistSync(artist)
                if (existingArtist == null || existingArtist.thumbnailUrl.isNullOrBlank() || finalThumb.startsWith("file:")) {
                    artistDao.insertArtist(ArtistEntity(name = artist, thumbnailUrl = finalThumb))
                }
            }
            if (!finalThumb.isNullOrBlank()) {
                val albumId = "${artist}_$effectiveAlbum"
                val existingAlbum = albumDao.getAlbumSync(albumId)
                if (existingAlbum == null || existingAlbum.thumbnailUrl.isNullOrBlank() || finalThumb.startsWith("file:")) {
                    albumDao.insertAlbum(AlbumEntity(id = albumId, title = effectiveAlbum, artistName = artist, thumbnailUrl = finalThumb))
                }
            }

            // Descargar letras offline automáticamente y guardarlas en Room (LyricsEntity)
            try {
                val lyricsRepository = entryPoint.lyricsRepository()
                val trackForLyrics = Track(
                    trackId = trackId,
                    title = title,
                    artistName = artist,
                    albumName = effectiveAlbum,
                    durationMs = duration,
                    thumbnailUrl = finalThumb
                )
                lyricsRepository.getLyrics(trackForLyrics)
                Log.i(TAG, "DownloadWorker: Letras descargadas y cacheadas para $trackId")
            } catch (e: Exception) {
                Log.w(TAG, "DownloadWorker: No se pudieron obtener letras para $trackId: ${e.message}")
            }

            Result.success(workDataOf("localPath" to finalOutputFile.absolutePath))
        } catch (e: Exception) {
            Log.e(TAG, "Excepción durante la descarga de $trackId (intento $runAttemptCount): ${e.message}", e)
            try {
                tempFile?.takeIf { it.exists() }?.delete()
                outputFile?.takeIf { it.exists() && it.length() < MIN_FILE_SIZE_BYTES }?.delete()
            } catch (_: Exception) {}

            if (runAttemptCount < 3) {
                downloadDao.updateStatus(
                    trackId = trackId,
                    status = DownloadStatus.DOWNLOADING,
                    progress = 0,
                    error = "Reintentando descarga (${runAttemptCount + 1}/3): ${e.message}"
                )
                Result.retry()
            } else {
                downloadDao.updateStatus(
                    trackId = trackId,
                    status = DownloadStatus.ERROR,
                    error = e.message ?: "Fallo al descargar tras varios intentos"
                )
                Result.failure()
            }
        }
    }
}
