package com.fr33music.core.designsystem.component

import android.graphics.Bitmap
import coil.size.Size
import coil.transform.Transformation

/**
 * Transformación segura de Coil que detecta y recorta únicamente franjas negras/sólidas uniformes
 * incrustadas en la imagen (arriba/abajo en miniaturas 4:3 o izquierda/derecha en portadas 1:1 dentro de 16:9).
 */
class TrimBlackBordersTransformation : Transformation {
    override val cacheKey: String = "fr33_trim_black_borders_v1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        return trimBlackBorders(input)
    }

    companion object {
        private const val LUMA_THRESHOLD = 18
        private const val DARK_PIXEL_RATIO_THRESHOLD = 0.94f
        private const val MAX_HORIZONTAL_TRIM_RATIO = 0.22f
        private const val MAX_VERTICAL_TRIM_RATIO = 0.18f

        fun trimBlackBorders(source: Bitmap): Bitmap {
            val width = source.width
            val height = source.height
            if (width < 64 || height < 64) return source

            val working = if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
            } else {
                source
            }

            val pixels = IntArray(width * height)
            working.getPixels(pixels, 0, width, 0, 0, width, height)

            fun isDarkPixel(pixel: Int): Boolean {
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                // Luminancia aproximada BT.601
                val luma = (299 * r + 587 * g + 114 * b) / 1000
                return luma < LUMA_THRESHOLD
            }

            fun isDarkRow(y: Int): Boolean {
                val rowOffset = y * width
                var darkCount = 0
                val step = maxOf(1, width / 120)
                var sampled = 0
                var x = 0
                while (x < width) {
                    if (isDarkPixel(pixels[rowOffset + x])) darkCount++
                    sampled++
                    x += step
                }
                return sampled > 0 && (darkCount.toFloat() / sampled) >= DARK_PIXEL_RATIO_THRESHOLD
            }

            fun isDarkColumn(x: Int): Boolean {
                var darkCount = 0
                val step = maxOf(1, height / 120)
                var sampled = 0
                var y = 0
                while (y < height) {
                    if (isDarkPixel(pixels[y * width + x])) darkCount++
                    sampled++
                    y += step
                }
                return sampled > 0 && (darkCount.toFloat() / sampled) >= DARK_PIXEL_RATIO_THRESHOLD
            }

            val maxTop = (height * MAX_VERTICAL_TRIM_RATIO).toInt()
            val maxBottom = (height * MAX_VERTICAL_TRIM_RATIO).toInt()
            val maxLeft = (width * MAX_HORIZONTAL_TRIM_RATIO).toInt()
            val maxRight = (width * MAX_HORIZONTAL_TRIM_RATIO).toInt()

            var top = 0
            while (top < maxTop && isDarkRow(top)) top++

            var bottomTrim = 0
            while (bottomTrim < maxBottom && isDarkRow(height - 1 - bottomTrim)) bottomTrim++

            var left = 0
            while (left < maxLeft && isDarkColumn(left)) left++

            var rightTrim = 0
            while (rightTrim < maxRight && isDarkColumn(width - 1 - rightTrim)) rightTrim++

            // Requiere un mínimo de 4px para evitar recortes triviales
            if (top < 4) top = 0
            if (bottomTrim < 4) bottomTrim = 0
            if (left < 4) left = 0
            if (rightTrim < 4) rightTrim = 0

            val newWidth = width - left - rightTrim
            val newHeight = height - top - bottomTrim

            // Validar que quede una proporción razonable (>= 50% de cada dimensión)
            if ((top == 0 && bottomTrim == 0 && left == 0 && rightTrim == 0) ||
                newWidth < (width * 0.5f).toInt() ||
                newHeight < (height * 0.5f).toInt()
            ) {
                return source
            }

            return try {
                Bitmap.createBitmap(working, left, top, newWidth, newHeight)
            } catch (_: Exception) {
                source
            }
        }
    }
}
