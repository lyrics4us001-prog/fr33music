package com.fr33music.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Log
import com.fr33music.core.domain.model.ThumbnailResolver
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

data class CoverDownloadOutcome(
    val saved: Boolean,
    val width: Int,
    val height: Int,
    val tier: String,
    val sourceUrl: String? = null
)

object ThumbnailDownloader {
    private const val TAG = "ThumbnailDownloader"
    private const val MIN_COVER_BYTES = 8_000
    private const val MIN_COVER_WIDTH = 300
    private const val MIN_COVER_HEIGHT = 180

    fun getImageDimensions(file: File): Pair<Int, Int>? {
        if (!file.exists() || file.length() <= 0L) return null
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                opts.outWidth to opts.outHeight
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isHighResLocalCover(file: File, minWidth: Int = 600): Boolean {
        val dims = getImageDimensions(file) ?: return false
        return dims.first >= minWidth && dims.second >= MIN_COVER_HEIGHT
    }

    private data class CandidateResult(
        val url: String,
        val originalBytes: ByteArray,
        val trimmedBitmap: Bitmap?,
        val usefulWidth: Int,
        val usefulHeight: Int
    ) {
        val usefulArea: Long get() = usefulWidth.toLong() * usefulHeight.toLong()
    }

    /**
     * Descarga la mejor portada oficial disponible en YouTube para [videoId] siguiendo el orden:
     * maxresdefault.jpg -> maxresdefault.webp -> hq720.jpg -> knownHighResUrl -> sddefault.jpg -> hqdefault.jpg.
     * - Valida HTTP 200, Content-Type imagen, > 8 KB y dimensiones >= 300x180 (descarta 120x90).
     * - Se detiene inmediatamente si obtiene >= 1200px de ancho; si no, prueba el resto y elige
     *   la de mayor área de píxeles útil.
     * - Nunca sobrescribe una portada local existente de mayor o igual resolución.
     * - Guarda los bytes originales intactos si no necesita recorte de bordes negros, o JPEG calidad 95 si recorta.
     */
    fun downloadBestCoverWithResult(
        okHttpClient: OkHttpClient,
        videoId: String,
        targetFile: File,
        fallbackUrl: String? = null
    ): CoverDownloadOutcome {
        val existingDims = getImageDimensions(targetFile)
        val candidates = ThumbnailResolver.candidateUrls(videoId, fallbackUrl)
        if (candidates.isEmpty()) {
            return existingDims?.let {
                CoverDownloadOutcome(
                    saved = false,
                    width = it.first,
                    height = it.second,
                    tier = ThumbnailResolver.classifyTier(it.first, it.second)
                )
            } ?: CoverDownloadOutcome(saved = false, width = 0, height = 0, tier = ThumbnailResolver.TIER_HQ)
        }

        targetFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }

        var bestCandidate: CandidateResult? = null

        for (candidateUrl in candidates) {
            try {
                val request = Request.Builder().url(candidateUrl).build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val contentType = response.header("Content-Type")
                    if (!contentType.isNullOrBlank() && !contentType.startsWith("image/", ignoreCase = true)) {
                        return@use
                    }
                    val bytes = response.body?.bytes() ?: return@use
                    if (bytes.size <= MIN_COVER_BYTES) return@use

                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                    val rawW = boundsOpts.outWidth
                    val rawH = boundsOpts.outHeight
                    if (rawW < MIN_COVER_WIDTH || rawH < MIN_COVER_HEIGHT) {
                        Log.d(TAG, "Descartada portada $candidateUrl (${rawW}x${rawH}) para $videoId")
                        return@use
                    }

                    // Verificar si tiene bordes negros (letterbox) que deban recortarse
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    val trimmed = if (decoded != null) trimBlackBordersIfNeeded(decoded) else null
                    val finalW = trimmed?.width ?: rawW
                    val finalH = trimmed?.height ?: rawH
                    if (decoded != null && trimmed == null) {
                        decoded.recycle()
                    }

                    val candidate = CandidateResult(
                        url = candidateUrl,
                        originalBytes = bytes,
                        trimmedBitmap = trimmed,
                        usefulWidth = finalW,
                        usefulHeight = finalH
                    )

                    if (bestCandidate == null || candidate.usefulArea > bestCandidate!!.usefulArea) {
                        bestCandidate?.trimmedBitmap?.recycle()
                        bestCandidate = candidate
                    } else {
                        candidate.trimmedBitmap?.recycle()
                    }
                }

                if (bestCandidate != null && bestCandidate!!.usefulWidth >= 1200) {
                    // Calidad máxima real alcanzada (1280x720); detener búsqueda.
                    break
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error probando portada $candidateUrl para $videoId: ${e.message}")
            }
        }

        val chosen = bestCandidate ?: return existingDims?.let {
            CoverDownloadOutcome(
                saved = false,
                width = it.first,
                height = it.second,
                tier = ThumbnailResolver.classifyTier(it.first, it.second)
            )
        } ?: CoverDownloadOutcome(saved = false, width = 0, height = 0, tier = ThumbnailResolver.TIER_HQ)

        // Nunca sobrescribir si la portada existente tiene mayor o igual área útil
        if (existingDims != null && !ThumbnailResolver.shouldReplaceExistingCover(
                existingWidth = existingDims.first,
                existingHeight = existingDims.second,
                newWidth = chosen.usefulWidth,
                newHeight = chosen.usefulHeight
            )
        ) {
            chosen.trimmedBitmap?.recycle()
            Log.d(
                TAG,
                "Conservando portada existente ${existingDims.first}x${existingDims.second} sobre ${chosen.usefulWidth}x${chosen.usefulHeight} para $videoId"
            )
            return CoverDownloadOutcome(
                saved = false,
                width = existingDims.first,
                height = existingDims.second,
                tier = ThumbnailResolver.classifyTier(existingDims.first, existingDims.second)
            )
        }

        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        return try {
            FileOutputStream(tmpFile).use { out ->
                val trimmed = chosen.trimmedBitmap
                if (trimmed != null) {
                    trimmed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    trimmed.recycle()
                } else {
                    out.write(chosen.originalBytes)
                }
                out.flush()
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }

            val tier = ThumbnailResolver.classifyTier(chosen.usefulWidth, chosen.usefulHeight)
            Log.d(TAG, "Portada guardada ($tier ${chosen.usefulWidth}x${chosen.usefulHeight}) para $videoId desde ${chosen.url}")
            CoverDownloadOutcome(
                saved = true,
                width = chosen.usefulWidth,
                height = chosen.usefulHeight,
                tier = tier,
                sourceUrl = chosen.url
            )
        } catch (e: Exception) {
            chosen.trimmedBitmap?.recycle()
            if (tmpFile.exists()) tmpFile.delete()
            Log.w(TAG, "Error escribiendo portada para $videoId: ${e.message}")
            CoverDownloadOutcome(saved = false, width = 0, height = 0, tier = ThumbnailResolver.TIER_HQ)
        }
    }

    fun downloadBestCover(
        okHttpClient: OkHttpClient,
        videoId: String,
        targetFile: File,
        fallbackUrl: String? = null
    ): Boolean {
        return downloadBestCoverWithResult(okHttpClient, videoId, targetFile, fallbackUrl).saved
    }

    /**
     * Detecta y recorta franjas negras exteriores (letterbox/pillarbox).
     * Devuelve null si no hay bordes negros significativos, permitiendo guardar los bytes originales sin recompresión.
     */
    private fun trimBlackBordersIfNeeded(source: Bitmap): Bitmap? {
        val w = source.width
        val h = source.height
        if (w < 64 || h < 64) return null

        val maxTopBottom = (h * 0.18f).toInt()
        val maxLeftRight = (w * 0.22f).toInt()
        val stepX = (w / 32).coerceAtLeast(1)
        val stepY = (h / 32).coerceAtLeast(1)

        fun isRowBlack(y: Int): Boolean {
            var dark = 0
            var total = 0
            var x = 0
            while (x < w) {
                if (isNearBlack(source.getPixel(x, y))) dark++
                total++
                x += stepX
            }
            return total > 0 && dark.toFloat() / total >= 0.94f
        }

        fun isColBlack(x: Int, yStart: Int, yEnd: Int): Boolean {
            var dark = 0
            var total = 0
            var y = yStart
            while (y <= yEnd) {
                if (isNearBlack(source.getPixel(x, y))) dark++
                total++
                y += stepY
            }
            return total > 0 && dark.toFloat() / total >= 0.94f
        }

        var top = 0
        while (top < maxTopBottom && isRowBlack(top)) top++
        var bottom = h - 1
        while (bottom > h - 1 - maxTopBottom && bottom > top + 32 && isRowBlack(bottom)) bottom--
        var left = 0
        while (left < maxLeftRight && isColBlack(left, top, bottom)) left++
        var right = w - 1
        while (right > w - 1 - maxLeftRight && right > left + 32 && isColBlack(right, top, bottom)) right--

        val croppedW = right - left + 1
        val croppedH = bottom - top + 1
        val trimmedPixels = (w - croppedW) + (h - croppedH)
        if (trimmedPixels < 8 || croppedW < MIN_COVER_WIDTH || croppedH < MIN_COVER_HEIGHT) {
            return null
        }

        return try {
            val cropped = Bitmap.createBitmap(source, left, top, croppedW, croppedH)
            if (cropped !== source) {
                source.recycle()
            }
            cropped
        } catch (_: Exception) {
            null
        }
    }

    private fun isNearBlack(pixel: Int): Boolean {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        val luma = (0.299f * r + 0.587f * g + 0.114f * b)
        return luma < 18f
    }
}
