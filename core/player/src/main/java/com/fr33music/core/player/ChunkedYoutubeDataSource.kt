package com.fr33music.core.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.fr33music.core.domain.model.Track
import com.fr33music.core.extractor.NewPipeDownloader
import com.fr33music.core.extractor.StreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/**
 * DataSource por bloques HTTP 206 (Range de 1 MB) para evitar el throttling de googlevideo.com
 * en peticiones GET lineales sin límite superior, con 1 re-resolución automática ante HTTP 403.
 */
@OptIn(UnstableApi::class)
class ChunkedYoutubeDataSource(
    private val okHttpClient: OkHttpClient,
    private val streamResolver: StreamResolver
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val okHttpClient: OkHttpClient,
        private val streamResolver: StreamResolver
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedYoutubeDataSource(okHttpClient, streamResolver)
    }

    companion object {
        private const val TAG = "Fr33Playback"
        private const val CHUNK_SIZE_BYTES = 1024L * 1024L // 1 MB
        const val HEADER_TRACK_ID = "X-Fr33-Track-Id"
    }

    private var dataSpec: DataSpec? = null
    private var activeUrl: String = ""
    private var activeHeaders: Map<String, String> = emptyMap()
    private var trackId: String? = null
    private var hasReResolved403 = false

    private var currentPosition = 0L
    private var totalContentLength = C.LENGTH_UNSET.toLong()
    private var bytesRemainingInSpec = C.LENGTH_UNSET.toLong()

    private var currentResponse: Response? = null
    private var currentInputStream: InputStream? = null
    private var chunkBytesRemaining = 0L
    private var isOpened = false

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        this.activeUrl = dataSpec.uri.toString()
        this.trackId = dataSpec.httpRequestHeaders[HEADER_TRACK_ID]
        this.activeHeaders = dataSpec.httpRequestHeaders.filterKeys {
            !it.equals(HEADER_TRACK_ID, ignoreCase = true) && !it.equals("Range", ignoreCase = true)
        }
        this.hasReResolved403 = false
        this.currentPosition = dataSpec.position
        this.totalContentLength = C.LENGTH_UNSET.toLong()

        transferInitializing(dataSpec)
        openNextChunk(dataSpec)
        isOpened = true
        transferStarted(dataSpec)

        bytesRemainingInSpec = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else if (totalContentLength != C.LENGTH_UNSET.toLong()) {
            (totalContentLength - currentPosition).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
        return bytesRemainingInSpec
    }

    private fun openNextChunk(spec: DataSpec) {
        closeCurrentChunkStream()

        val start = currentPosition
        val end = if (totalContentLength != C.LENGTH_UNSET.toLong()) {
            minOf(start + CHUNK_SIZE_BYTES - 1L, totalContentLength - 1L)
        } else {
            start + CHUNK_SIZE_BYTES - 1L
        }

        if (totalContentLength != C.LENGTH_UNSET.toLong() && start >= totalContentLength) {
            chunkBytesRemaining = 0L
            return
        }

        val rangeHeader = "bytes=$start-$end"
        var response = executeChunkRequest(activeUrl, activeHeaders, rangeHeader)

        if (response.code == 403 && !hasReResolved403 && !trackId.isNullOrBlank()) {
            response.close()
            hasReResolved403 = true
            Log.d(TAG, "HTTP 403 en Range=$rangeHeader para $trackId -> re-resolviendo stream (1 intento)")
            val reResolved = runBlocking(Dispatchers.IO) {
                streamResolver.resolveAudio(Track(trackId = trackId!!, title = "", artistName = "", durationMs = 0L))
            }.getOrNull()

            if (reResolved != null && !reResolved.url.startsWith("file:")) {
                activeUrl = reResolved.url
                activeHeaders = reResolved.headers.filterKeys { !it.equals("Range", ignoreCase = true) }
                response = executeChunkRequest(activeUrl, activeHeaders, rangeHeader)
            } else {
                throw IOException("HTTP 403 y fallo al re-resolver stream para $trackId")
            }
        }

        Log.d(TAG, "HTTP ${response.code} Range=$rangeHeader trackId=${trackId ?: "unknown"}")

        if (!response.isSuccessful || response.body == null) {
            val code = response.code
            val msg = response.message
            response.close()
            if (code == 416) {
                chunkBytesRemaining = 0L
                return
            }
            throw IOException("Error HTTP $code ($msg) en Range=$rangeHeader")
        }

        val contentRange = response.header("Content-Range")
        if (response.code == 206 && !contentRange.isNullOrBlank()) {
            val parsedTotal = contentRange.substringAfterLast("/", "-1").toLongOrNull() ?: -1L
            if (parsedTotal > 0L) {
                totalContentLength = parsedTotal
            }
        } else if (response.code == 200) {
            val len = response.body!!.contentLength()
            if (len > 0L) {
                totalContentLength = len
            }
        }

        val bodyLen = response.body!!.contentLength()
        chunkBytesRemaining = if (bodyLen > 0L) {
            bodyLen
        } else if (totalContentLength != C.LENGTH_UNSET.toLong()) {
            (end - start + 1L).coerceAtMost(totalContentLength - start)
        } else {
            C.LENGTH_UNSET.toLong()
        }

        currentResponse = response
        currentInputStream = response.body!!.byteStream()
    }

    private fun executeChunkRequest(
        url: String,
        headers: Map<String, String>,
        rangeHeader: String
    ): Response {
        val reqBuilder = Request.Builder().url(url)
        val ua = headers["User-Agent"] ?: NewPipeDownloader.USER_AGENT
        reqBuilder.header("User-Agent", ua)
        headers.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) && !k.equals("User-Agent", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        reqBuilder.header("Range", rangeHeader)
        return okHttpClient.newCall(reqBuilder.build()).execute()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemainingInSpec == 0L) return C.RESULT_END_OF_INPUT

        val spec = dataSpec ?: return C.RESULT_END_OF_INPUT

        while (true) {
            if (totalContentLength != C.LENGTH_UNSET.toLong() && currentPosition >= totalContentLength) {
                return C.RESULT_END_OF_INPUT
            }

            if (currentInputStream == null || chunkBytesRemaining == 0L) {
                openNextChunk(spec)
                if (currentInputStream == null || chunkBytesRemaining == 0L) {
                    return C.RESULT_END_OF_INPUT
                }
            }

            val maxToRead = if (bytesRemainingInSpec != C.LENGTH_UNSET.toLong()) {
                minOf(length.toLong(), bytesRemainingInSpec).toInt()
            } else {
                length
            }

            val bytesRead = currentInputStream!!.read(buffer, offset, maxToRead)
            if (bytesRead == -1) {
                closeCurrentChunkStream()
                if (totalContentLength != C.LENGTH_UNSET.toLong() && currentPosition < totalContentLength) {
                    continue
                }
                return C.RESULT_END_OF_INPUT
            }

            currentPosition += bytesRead
            if (chunkBytesRemaining > 0L) {
                chunkBytesRemaining = (chunkBytesRemaining - bytesRead).coerceAtLeast(0L)
            }
            if (bytesRemainingInSpec != C.LENGTH_UNSET.toLong()) {
                bytesRemainingInSpec = (bytesRemainingInSpec - bytesRead).coerceAtLeast(0L)
            }
            bytesTransferred(bytesRead)
            return bytesRead
        }
    }

    override fun getUri(): Uri? = dataSpec?.uri ?: if (activeUrl.isNotBlank()) Uri.parse(activeUrl) else null

    override fun close() {
        closeCurrentChunkStream()
        dataSpec = null
        if (isOpened) {
            isOpened = false
            transferEnded()
        }
    }

    private fun closeCurrentChunkStream() {
        try {
            currentInputStream?.close()
        } catch (_: Exception) {
        } finally {
            currentInputStream = null
        }
        try {
            currentResponse?.close()
        } catch (_: Exception) {
        } finally {
            currentResponse = null
        }
    }
}
