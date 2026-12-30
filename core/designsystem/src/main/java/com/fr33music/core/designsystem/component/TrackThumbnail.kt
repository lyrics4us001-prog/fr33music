package com.fr33music.core.designsystem.component

import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.fr33music.core.designsystem.theme.ColorPrimary
import com.fr33music.core.designsystem.theme.ColorSurfaceVariant
import com.fr33music.core.designsystem.theme.Fr33Radius
import com.fr33music.core.domain.model.ThumbnailResolver
import com.fr33music.core.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun TrackThumbnail(
    thumbnailUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    trackId: String? = null,
    size: Dp = 56.dp,
    shapeRadius: Dp = Fr33Radius.small,
    isCircular: Boolean = false,
    isLargePlayer: Boolean = false,
    fallbackIcon: ImageVector = Icons.Default.MusicNote
) {
    val context = LocalContext.current
    val shape = if (isCircular) CircleShape else RoundedCornerShape(shapeRadius)
    val cleanVideoId = remember(trackId) { ThumbnailResolver.extractVideoId(trackId) }
    val stableKey = cleanVideoId ?: trackId ?: thumbnailUrl

    // 1. Prioridad: carátula descargada localmente en filesDir/downloads/{videoId}.jpg
    val localFile: File? = remember(stableKey) {
        val idForFile = cleanVideoId ?: trackId?.takeIf { it.isNotBlank() }
        if (idForFile != null) {
            val file = File(context.filesDir, "downloads/$idForFile.jpg")
            if (file.exists() && file.length() > 8_000L) file else null
        } else null
    }

    val localCoverWidth: Int = remember(localFile, localFile?.lastModified()) {
        if (localFile != null) readImageWidth(localFile) else 0
    }

    // 2. Construir lista ordenada de candidatos remotos anclados al videoId oficial
    val remoteCandidates: List<String> = remember(stableKey) {
        if (cleanVideoId != null) {
            ThumbnailResolver.candidateUrls(cleanVideoId)
        } else {
            val upgraded = if (!thumbnailUrl.isNullOrBlank() && !thumbnailUrl.startsWith("file:") && !thumbnailUrl.startsWith("/")) {
                Track.upgradeThumbnail(thumbnailUrl)
            } else null
            listOfNotNull(upgraded)
        }
    }

    var candidateIndex by remember(stableKey) { mutableIntStateOf(0) }

    val customLocalFile: File? = remember(stableKey) {
        if (localFile != null) {
            localFile
        } else if (thumbnailUrl?.startsWith("file:") == true || thumbnailUrl?.startsWith("/") == true) {
            val path = try {
                Uri.parse(thumbnailUrl).path ?: thumbnailUrl.removePrefix("file://")
            } catch (_: Exception) {
                thumbnailUrl.removePrefix("file://")
            }
            val f = File(path)
            if (f.exists() && f.length() > 0L) f else null
        } else {
            null
        }
    }

    val activeUrl: String? = remoteCandidates.getOrNull(candidateIndex)
    val imageModel: Any? = remember(stableKey, candidateIndex, localFile?.lastModified()) {
        if (customLocalFile != null && (localCoverWidth >= 300 || activeUrl == null)) {
            customLocalFile
        } else if (activeUrl != null) {
            activeUrl
        } else {
            customLocalFile
        }
    }

    if (imageModel == null || (imageModel is String && imageModel.isBlank())) {
        Box(modifier = modifier.size(size)) {
            ElegantPlaceholder(size = size, isCircular = isCircular, fallbackIcon = fallbackIcon)
        }
        return
    }

    val fileStamp = localFile?.lastModified() ?: 0L
    val request = remember(stableKey, candidateIndex, isLargePlayer, fileStamp) {
        val baseId = cleanVideoId ?: stableKey
        val hdPlaceholderKey = "hd_$baseId"
        val cacheKey = if (isLargePlayer) {
            "${hdPlaceholderKey}_$fileStamp"
        } else {
            "thumb_$baseId"
        }
        ImageRequest.Builder(context)
            .data(imageModel)
            .apply {
                memoryCacheKey(cacheKey)
                if (isLargePlayer) {
                    size(Size.ORIGINAL)
                    placeholderMemoryCacheKey(hdPlaceholderKey)
                    transformations(TrimBlackBordersTransformation())
                }
            }
            .crossfade(true)
            .build()
    }

    SubcomposeAsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(ColorSurfaceVariant),
        loading = {
            ElegantPlaceholder(size = size, isCircular = isCircular, fallbackIcon = fallbackIcon)
        },
        error = {
            if (candidateIndex + 1 < remoteCandidates.size) {
                LaunchedEffect(candidateIndex, stableKey) {
                    candidateIndex++
                }
                ElegantPlaceholder(size = size, isCircular = isCircular, fallbackIcon = fallbackIcon)
            } else if (customLocalFile != null && imageModel != customLocalFile) {
                SubcomposeAsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(customLocalFile)
                        .apply {
                            if (isLargePlayer) {
                                size(Size.ORIGINAL)
                                transformations(TrimBlackBordersTransformation())
                            }
                        }
                        .crossfade(true)
                        .build(),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    loading = {
                        ElegantPlaceholder(size = size, isCircular = isCircular, fallbackIcon = fallbackIcon)
                    },
                    error = {
                        ElegantPlaceholder(size = size, isCircular = isCircular, fallbackIcon = fallbackIcon)
                    }
                )
            } else {
                ElegantPlaceholder(size = size, isCircular = isCircular, fallbackIcon = fallbackIcon)
            }
        }
    )
}

private fun readImageWidth(file: File): Int {
    return try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        opts.outWidth
    } catch (_: Exception) {
        0
    }
}

private fun hasInternetConnection(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        false
    }
}

private fun tryUpgradeLocalCoverToHd(videoId: String, targetFile: File): Boolean {
    val hdCandidates = ThumbnailResolver.candidateUrls(videoId).take(2) // maxresdefault, hq720
    val tmpFile = File(targetFile.parentFile, "${targetFile.name}.hd_tmp")
    for (url in hdCandidates) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                requestMethod = "GET"
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.size > 10_000) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    if (opts.outWidth >= 600 && opts.outHeight >= 200) {
                        FileOutputStream(tmpFile).use { out ->
                            out.write(bytes)
                            out.flush()
                        }
                        if (targetFile.exists()) targetFile.delete()
                        if (!tmpFile.renameTo(targetFile)) {
                            tmpFile.copyTo(targetFile, overwrite = true)
                            tmpFile.delete()
                        }
                        return true
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
            if (tmpFile.exists()) tmpFile.delete()
        }
    }
    return false
}

@Composable
private fun ElegantPlaceholder(
    size: Dp,
    isCircular: Boolean = false,
    fallbackIcon: ImageVector = Icons.Default.MusicNote
) {
    val shape = if (isCircular) CircleShape else RoundedCornerShape(Fr33Radius.small)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF242426), Color(0xFF161618))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size * 0.7f)
                .clip(CircleShape)
                .background(Color(0xFF1F1F21)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = ColorPrimary.copy(alpha = 0.8f),
                modifier = Modifier.size(size * 0.35f)
            )
        }
    }
}
