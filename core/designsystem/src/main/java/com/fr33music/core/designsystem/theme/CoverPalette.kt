package com.fr33music.core.designsystem.theme

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.fr33music.core.domain.model.ThumbnailResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class CoverColors(
    val primary: Color = Color(0xFF281016),
    val secondary: Color = Color(0xFF141118),
    val tint: Color = Color(0xFF1C1419)
)

@Composable
fun rememberCoverColors(
    trackId: String?,
    thumbnailUrl: String?
): CoverColors {
    val context = LocalContext.current
    val defaultPrimary = remember { Color(0xFF261016) }
    val defaultSecondary = remember { Color(0xFF141219) }
    val defaultTint = remember { Color(0xFF1C141A) }

    var targetPrimary by remember { mutableStateOf(defaultPrimary) }
    var targetSecondary by remember { mutableStateOf(defaultSecondary) }
    var targetTint by remember { mutableStateOf(defaultTint) }

    LaunchedEffect(trackId, thumbnailUrl) {
        if (trackId.isNullOrBlank() && thumbnailUrl.isNullOrBlank()) {
            targetPrimary = defaultPrimary
            targetSecondary = defaultSecondary
            targetTint = defaultTint
            return@LaunchedEffect
        }

        val extracted = withContext(Dispatchers.IO) {
            val localFile = trackId?.let { File(context.filesDir, "downloads/$it.jpg") }
                ?.takeIf { it.exists() && it.length() > 0L }

            val model: Any = localFile
                ?: ThumbnailResolver.fallbackUrl(trackId)
                ?: ThumbnailResolver.resolveOfficialOrCleanUrl(trackId, thumbnailUrl)
                ?: return@withContext null

            val request = ImageRequest.Builder(context)
                .data(model)
                .size(128)
                .allowHardware(false)
                .build()

            val result = context.imageLoader.execute(request)
            val bitmap: Bitmap? = (result as? SuccessResult)
                ?.drawable
                ?.let { it as? BitmapDrawable }
                ?.bitmap

            if (bitmap == null) return@withContext null

            val palette = Palette.from(bitmap).maximumColorCount(12).generate()
            val rawDominant = palette.darkVibrantSwatch?.rgb
                ?: palette.vibrantSwatch?.rgb
                ?: palette.dominantSwatch?.rgb
                ?: palette.mutedSwatch?.rgb
            val rawSecondary = palette.darkMutedSwatch?.rgb
                ?: palette.mutedSwatch?.rgb
                ?: rawDominant

            val domColor = rawDominant?.let { Color(it) } ?: defaultPrimary
            val secColor = rawSecondary?.let { Color(it) } ?: defaultSecondary

            // Oscurecer y mezclar suavemente con #09090C para legibilidad de texto blanco
            val blendedPrimary = lerp(domColor, ColorBackground, 0.56f)
            val blendedSecondary = lerp(secColor, ColorBackground, 0.72f)
            val blendedTint = lerp(domColor, ColorSurface, 0.78f)
            Triple(blendedPrimary, blendedSecondary, blendedTint)
        }

        if (extracted != null) {
            targetPrimary = extracted.first
            targetSecondary = extracted.second
            targetTint = extracted.third
        } else {
            targetPrimary = defaultPrimary
            targetSecondary = defaultSecondary
            targetTint = defaultTint
        }
    }

    val animPrimary by animateColorAsState(
        targetValue = targetPrimary,
        animationSpec = tween(durationMillis = 600),
        label = "cover_primary"
    )
    val animSecondary by animateColorAsState(
        targetValue = targetSecondary,
        animationSpec = tween(durationMillis = 600),
        label = "cover_secondary"
    )
    val animTint by animateColorAsState(
        targetValue = targetTint,
        animationSpec = tween(durationMillis = 600),
        label = "cover_tint"
    )

    return CoverColors(
        primary = animPrimary,
        secondary = animSecondary,
        tint = animTint
    )
}
