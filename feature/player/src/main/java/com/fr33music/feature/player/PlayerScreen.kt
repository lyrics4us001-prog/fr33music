package com.fr33music.feature.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import com.fr33music.core.database.lyrics.RomajiEngines
import com.fr33music.core.lyrics.LrcParser
import com.fr33music.core.lyrics.LyricLine
import com.fr33music.core.database.dao.PlaylistWithSongCount
import com.fr33music.core.database.download.DownloadState
import com.fr33music.core.database.entity.DownloadStatus
import com.fr33music.core.designsystem.component.TrackThumbnail
import com.fr33music.core.designsystem.theme.ColorBackground
import com.fr33music.core.designsystem.theme.ColorError
import com.fr33music.core.designsystem.theme.ColorGlassBorder
import com.fr33music.core.designsystem.theme.ColorGlassSurface
import com.fr33music.core.designsystem.theme.ColorPrimary
import com.fr33music.core.designsystem.theme.ColorSurface
import com.fr33music.core.designsystem.theme.ColorSurfaceVariant
import com.fr33music.core.designsystem.theme.ColorTextArtist
import com.fr33music.core.designsystem.theme.ColorTextPrimary
import com.fr33music.core.designsystem.theme.ColorTextSecondary
import com.fr33music.core.designsystem.theme.ColorTextTertiary
import com.fr33music.core.designsystem.theme.CoverColors
import com.fr33music.core.designsystem.theme.Fr33NumericStyle
import com.fr33music.core.designsystem.theme.Fr33Radius
import com.fr33music.core.designsystem.theme.Fr33Spacing
import com.fr33music.core.designsystem.theme.Fr33Typography
import com.fr33music.core.designsystem.theme.rememberCoverColors
import com.fr33music.core.domain.model.Track
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlayerViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val track = uiState.track

    val context = LocalContext.current
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }

    BackHandler(enabled = true) {
        if (uiState.showLyricsSheet) {
            Log.d("Fr33Playback", "Back en PlayerScreen -> cerrar hoja de letras")
            viewModel.closeLyrics()
        } else {
            Log.d("Fr33Playback", "Back en PlayerScreen -> colapsar overlay (sin pausar/recargar)")
            onCollapse()
        }
    }

    val stableTrackId = track?.trackId
    val stableThumbnailUrl = remember(stableTrackId) { track?.thumbnailUrl }
    val coverColors = rememberCoverColors(
        trackId = stableTrackId,
        thumbnailUrl = stableThumbnailUrl
    )
    val previewParsedLrc = remember(stableTrackId, uiState.syncedLyrics) {
        LrcParser.parseWithMetadata(uiState.syncedLyrics)
    }
    val previewParsedLines = previewParsedLrc.lines

    // Contenedor raíz con degradado atmosférico dinámico hacia #09090C
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to coverColors.primary,
                        0.58f to coverColors.secondary,
                        1.0f to ColorBackground
                    )
                )
            )
            .pointerInput(Unit) {
                detectTapGestures {
                    // Consumir el toque
                }
            }
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                PlayerCoverHeader(
                    trackId = stableTrackId,
                    thumbnailUrl = stableThumbnailUrl,
                    title = track?.title,
                    coverColors = coverColors,
                    coverHeight = maxHeight,
                    isLoadingProvider = { uiState.isLoading },
                    hasTrack = track != null,
                    onCollapse = {
                        Log.d("Fr33Playback", "Botón minimizar PlayerScreen")
                        onCollapse()
                    },
                    onShare = { showShareSheet = true },
                    onAddToPlaylist = { showAddToPlaylistDialog = true }
                )
            }

            // Bloque inferior de información, progreso, controles y preview de karaoke anclado al fondo con alturas fijas
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Fr33Spacing.large)
                    .padding(top = 8.dp, bottom = Fr33Spacing.medium),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)
            ) {
                val isDownloaded = downloadState is DownloadState.Completed || uiState.isDownloaded
                val isDownloading = downloadState is DownloadState.Downloading || downloadState is DownloadState.Queued
                val isDownloadError = downloadState is DownloadState.Error
                val completedPath = (downloadState as? DownloadState.Completed)?.localPath
                val qualityBadge = remember(track?.trackId, completedPath, isDownloaded) {
                    when {
                        completedPath?.endsWith(".m4a", true) == true -> "M4A · OFFLINE"
                        isDownloaded -> "OPUS · OFFLINE"
                        else -> "OPUS · 160 kbps"
                    }
                }

                // Título + badge de calidad + artista + botones glassmorphic derecha
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = track?.title ?: "Sin reproducción",
                                style = Fr33Typography.headlineMedium,
                                color = ColorTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (track != null) {
                                Spacer(modifier = Modifier.width(Fr33Spacing.small))
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = ColorGlassSurface,
                                    border = BorderStroke(1.dp, ColorGlassBorder)
                                ) {
                                    Text(
                                        text = qualityBadge,
                                        style = Fr33Typography.labelSmall.copy(fontSize = 10.sp),
                                        color = ColorTextArtist,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = track?.artistName ?: "Selecciona una canción",
                            style = Fr33Typography.bodyLarge,
                            color = ColorTextArtist,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(Fr33Spacing.small))

                    Row(horizontalArrangement = Arrangement.spacedBy(Fr33Spacing.small)) {
                        GlassCircleButton(
                            onClick = viewModel::toggleSave,
                            enabled = track != null
                        ) {
                            Icon(
                                imageVector = if (uiState.isSaved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = if (uiState.isSaved) "Guardado en biblioteca" else "Guardar en biblioteca",
                                tint = if (uiState.isSaved) ColorPrimary else ColorTextPrimary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        GlassCircleButton(
                            onClick = { showAddToPlaylistDialog = true },
                            enabled = track != null
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreHoriz,
                                contentDescription = "Más acciones",
                                tint = if (track != null) ColorTextPrimary else ColorTextTertiary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }

                if (uiState.error != null) {
                    Text(
                        text = uiState.error.orEmpty(),
                        style = Fr33Typography.bodySmall,
                        color = ColorError,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                PlayerProgressBar(
                    positionMsProvider = { uiState.positionMs },
                    durationMs = uiState.durationMs,
                    onSeekTo = viewModel::seekTo
                )

                // Controles de reproducción equilibrados
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = viewModel::toggleShuffle,
                        enabled = track != null
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = "Aleatorio",
                                tint = if (uiState.isShuffle) ColorPrimary else ColorTextSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                            if (uiState.isShuffle) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(ColorPrimary)
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = viewModel::previous,
                        enabled = track != null
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "Anterior",
                            tint = if (track != null) ColorTextPrimary else ColorTextTertiary,
                            modifier = Modifier.size(36.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .shadow(
                                elevation = 16.dp,
                                shape = CircleShape,
                                ambientColor = ColorPrimary.copy(alpha = 0.6f),
                                spotColor = ColorPrimary.copy(alpha = 0.7f)
                            )
                            .clip(CircleShape)
                            .background(ColorPrimary)
                            .clickable(enabled = track != null) { viewModel.togglePlayPause() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (uiState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (uiState.isPlaying) "Pausar" else "Reproducir",
                            tint = ColorTextPrimary,
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    IconButton(
                        onClick = viewModel::next,
                        enabled = track != null
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "Siguiente",
                            tint = if (track != null) ColorTextPrimary else ColorTextTertiary,
                            modifier = Modifier.size(36.dp)
                        )
                    }

                    val canDownload = track != null && !isDownloaded && !isDownloading
                    IconButton(
                        onClick = viewModel::downloadCurrentTrack,
                        enabled = canDownload
                    ) {
                        when {
                            isDownloaded -> {
                                Icon(
                                    imageVector = Icons.Default.DownloadDone,
                                    contentDescription = "Descargado offline",
                                    tint = ColorPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            isDownloading -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = ColorPrimary,
                                    strokeWidth = 2.dp
                                )
                            }
                            isDownloadError -> {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Error al descargar. Toca para reintentar.",
                                    tint = ColorPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Descargar audio OPUS",
                                    tint = if (track != null) ColorTextSecondary else ColorTextTertiary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                }

                KaraokePreviewCard(
                    trackId = stableTrackId,
                    hasTrack = track != null,
                    isPlaying = uiState.isPlaying,
                    parsedLines = previewParsedLines,
                    lrcOffsetMs = previewParsedLrc.offsetMs,
                    manualOffsetMs = uiState.lyricsOffsetMs,
                    fallbackPositionMs = uiState.positionMs,
                    currentPositionMsProvider = viewModel::currentPlayerPositionMs,
                    onOpenLyrics = viewModel::openLyrics
                )
            }


        }

        // ModalBottomSheet para mostrar la letra de la canción (Estilo YouTube Music con Mini Player y Traducción)
        if (uiState.showLyricsSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val translationState by viewModel.translationState.collectAsStateWithLifecycle()
            val lyricsDisplayMode by viewModel.lyricsDisplayMode.collectAsStateWithLifecycle()
            val romajiState by viewModel.romajiState.collectAsStateWithLifecycle()
            val romajiCandidates by viewModel.romajiCandidates.collectAsStateWithLifecycle()
            val isLoadingRomajiCandidates by viewModel.isLoadingRomajiCandidates.collectAsStateWithLifecycle()
            val candidates by viewModel.lyricsCandidates.collectAsStateWithLifecycle()
            val isLoadingCandidates by viewModel.isLoadingCandidates.collectAsStateWithLifecycle()
            var showVersionPickerDialog by remember { mutableStateOf(false) }
            var showRomajiEditorDialog by remember { mutableStateOf(false) }

            // Muestreo de alta frecuencia (~70ms) aislado en el sheet de Karaoke para no recomponer portada ni fondo
            var karaokePositionMs by remember(track?.trackId) {
                androidx.compose.runtime.mutableLongStateOf(viewModel.currentPlayerPositionMs())
            }
            LaunchedEffect(uiState.showLyricsSheet, uiState.isPlaying, track?.trackId) {
                karaokePositionMs = viewModel.currentPlayerPositionMs()
                while (isActive && uiState.isPlaying) {
                    delay(70L)
                    karaokePositionMs = viewModel.currentPlayerPositionMs()
                }
            }
            LaunchedEffect(uiState.positionMs) {
                if (!uiState.isPlaying) {
                    karaokePositionMs = uiState.positionMs
                }
            }

            ModalBottomSheet(
                onDismissRequest = viewModel::closeLyrics,
                sheetState = sheetState,
                containerColor = ColorSurface,
                dragHandle = null,
                shape = RoundedCornerShape(topStart = Fr33Radius.large, topEnd = Fr33Radius.large)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = Fr33Spacing.medium)
                ) {
                    // 1. Mini Reproductor Superior Fijo (permite jalar hacia abajo para cerrar Karaoke)
                    val sheetDensity = LocalDensity.current
                    val swipeDownClosePx = remember(sheetDensity) { with(sheetDensity) { 48.dp.toPx() } }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                var totalDrag = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { totalDrag = 0f },
                                    onDragEnd = {
                                        if (totalDrag > swipeDownClosePx) {
                                            viewModel.closeLyrics()
                                        }
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        totalDrag += dragAmount
                                    }
                                )
                            }
                            .padding(horizontal = Fr33Spacing.medium, vertical = Fr33Spacing.small),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackThumbnail(
                            thumbnailUrl = track?.thumbnailUrl,
                            trackId = track?.trackId,
                            contentDescription = track?.title,
                            size = 42.dp,
                            shapeRadius = Fr33Radius.small,
                            modifier = Modifier.size(42.dp)
                        )

                        Spacer(modifier = Modifier.width(Fr33Spacing.medium))

                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = track?.title ?: "Sin título",
                                style = Fr33Typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = ColorTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track?.artistName ?: "Artista desconocido",
                                style = Fr33Typography.bodySmall,
                                color = ColorTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val isTranslating = translationState is TranslationState.Loading
                        val isTranslated = translationState is TranslationState.Success
                        val isRomajiLoading = romajiState is RomajiState.Loading
                        val isRomajiActive = lyricsDisplayMode == LyricsDisplayMode.ROMAJI && romajiState is RomajiState.Success

                        // Botón Romaji
                        Surface(
                            onClick = { viewModel.toggleRomajiMode(context) },
                            enabled = !uiState.isLoadingLyrics && !isRomajiLoading,
                            shape = RoundedCornerShape(14.dp),
                            color = if (isRomajiActive) ColorPrimary.copy(alpha = 0.22f) else ColorSurfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                1.dp,
                                if (isRomajiActive) ColorPrimary else Color.White.copy(alpha = 0.12f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (isRomajiLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp,
                                        color = ColorPrimary
                                    )
                                }
                                Text(
                                    text = "Romaji",
                                    style = Fr33Typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isRomajiActive) ColorPrimary else ColorTextSecondary
                                )
                            }
                        }

                        // Botón de Traducción ("G" / Translate)
                        IconButton(
                            onClick = { viewModel.translateLyrics(context) },
                            enabled = !uiState.isLoadingLyrics && !isTranslating
                        ) {
                            if (isTranslating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = ColorPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Translate,
                                    contentDescription = "Traducir letras",
                                    tint = if (isTranslated) ColorPrimary else ColorTextSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        // Botón Cambiar versión de letra (LRCLIB)
                        IconButton(
                            onClick = {
                                showVersionPickerDialog = true
                                viewModel.loadLyricsCandidates()
                            },
                            enabled = !uiState.isLoadingLyrics && track != null
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = "Cambiar versión de letra",
                                tint = ColorTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        // Botón Play / Pausa
                        IconButton(
                            onClick = viewModel::togglePlayPause
                        ) {
                            Icon(
                                imageVector = if (uiState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (uiState.isPlaying) "Pausar" else "Reproducir",
                                tint = ColorTextPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        // Botón Cerrar (X)
                        IconButton(
                            onClick = viewModel::closeLyrics
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Cerrar letra",
                                tint = ColorTextSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    HorizontalDivider(
                        color = ColorSurfaceVariant.copy(alpha = 0.5f),
                        thickness = 1.dp
                    )

                    val activeRomajiResult = if (lyricsDisplayMode == LyricsDisplayMode.ROMAJI && romajiState is RomajiState.Success) {
                        (romajiState as RomajiState.Success).result
                    } else null

                    if (activeRomajiResult != null) {
                        val originLabel = when (activeRomajiResult.engine) {
                            RomajiEngines.ENGINE_LRCLIB_ROMANIZED -> "Romaji • LRCLIB"
                            RomajiEngines.ENGINE_GENIUS_ROMANIZED -> "Romaji • Genius"
                            RomajiEngines.ENGINE_YOUTUBE_SUBS -> "Romaji • YouTube"
                            RomajiEngines.ENGINE_MANUAL -> "Romaji • Manual"
                            RomajiEngines.ENGINE_GEMINI_ROMAJI -> "Romaji • IA"
                            RomajiEngines.ENGINE_AUTO_DT_RM -> "Romaji • Auto (puede diferir)"
                            else -> "Romaji"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Fr33Spacing.medium, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = originLabel,
                                    style = Fr33Typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = ColorTextSecondary
                                )
                                if (!activeRomajiResult.isSyncedLrc && !uiState.syncedLyrics.isNullOrBlank()) {
                                    Text(
                                        text = "Sin sincronía exacta — toca para editar/elegir",
                                        style = Fr33Typography.labelSmall,
                                        color = ColorPrimary.copy(alpha = 0.9f),
                                        modifier = Modifier.clickable {
                                            showRomajiEditorDialog = true
                                            viewModel.loadRomajiCandidates()
                                        }
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    showRomajiEditorDialog = true
                                    viewModel.loadRomajiCandidates()
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = ColorSurfaceVariant.copy(alpha = 0.55f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Buscar / Editar Romaji",
                                        tint = ColorTextSecondary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "Buscar / Editar Romaji",
                                        style = Fr33Typography.labelSmall,
                                        color = ColorTextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(Fr33Spacing.small))

                    if (uiState.isLoadingLyrics) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(300.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = ColorPrimary)
                        }
                    } else {
                        val effectiveSyncedText = if (activeRomajiResult != null) {
                            if (activeRomajiResult.isSyncedLrc) activeRomajiResult.displayText else null
                        } else {
                            uiState.syncedLyrics
                        }
                        val effectivePlainText = activeRomajiResult?.displayText ?: uiState.lyrics
                        val parsedLrc = remember(uiState.track?.trackId, effectiveSyncedText) {
                            LrcParser.parseWithMetadata(effectiveSyncedText)
                        }
                        val parsedLines = parsedLrc.lines

                        if (parsedLines.isNotEmpty()) {
                            val offsetSec = uiState.lyricsOffsetMs / 1000.0
                            val offsetText = when {
                                uiState.lyricsOffsetMs > 0 -> "+${String.format(java.util.Locale.US, "%.2f", offsetSec)}s"
                                uiState.lyricsOffsetMs < 0 -> "${String.format(java.util.Locale.US, "%.2f", offsetSec)}s"
                                else -> "0.0s"
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Fr33Spacing.small, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                            ) {
                                OffsetChipButton("-0.5s") { viewModel.adjustLyricsOffset(-500L) }
                                OffsetChipButton("-0.25s") { viewModel.adjustLyricsOffset(-250L) }

                                Text(
                                    text = "Sincro: $offsetText",
                                    style = Fr33Typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (uiState.lyricsOffsetMs != 0L) ColorPrimary else ColorTextSecondary,
                                    modifier = Modifier
                                        .clickable(enabled = uiState.lyricsOffsetMs != 0L) {
                                            viewModel.resetLyricsOffset()
                                        }
                                        .padding(horizontal = 4.dp)
                                )

                                OffsetChipButton("+0.25s") { viewModel.adjustLyricsOffset(250L) }
                                OffsetChipButton("+0.5s") { viewModel.adjustLyricsOffset(500L) }
                            }

                            val effectivePositionMs = karaokePositionMs + parsedLrc.offsetMs + uiState.lyricsOffsetMs
                            val frameState = remember(parsedLines, effectivePositionMs) {
                                LrcParser.computeKaraokeFrameState(parsedLines, effectivePositionMs)
                            }
                            val activeIndex = frameState.activeIndex
                            val isIntroCountdown = activeIndex < 0 && frameState.showInstrumentalDots
                            val isInstrumentalGap = activeIndex >= 0 && frameState.showInstrumentalDots

                            val initialIndex = remember(uiState.track?.trackId, parsedLines) {
                                parsedLines.indexOfLast { it.timeMs <= effectivePositionMs }.coerceAtLeast(0)
                            }
                            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (initialIndex - 2).coerceAtLeast(0))

                            LaunchedEffect(activeIndex) {
                                if (activeIndex in parsedLines.indices && !listState.isScrollInProgress) {
                                    val target = (activeIndex - 2).coerceAtLeast(0)
                                    listState.animateScrollToItem(target)
                                }
                            }

                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(vertical = 120.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(440.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (isIntroCountdown) {
                                    item(key = "intro_countdown") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            BouncingInstrumentalDots(
                                                isPlaying = uiState.isPlaying,
                                                dotSize = 9.dp
                                            )
                                        }
                                    }
                                }

                                itemsIndexed(parsedLines) { index, line ->
                                    if (line.isInstrumental) {
                                        if (index == activeIndex && isInstrumentalGap) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 12.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                BouncingInstrumentalDots(
                                                    isPlaying = uiState.isPlaying,
                                                    dotSize = 9.dp
                                                )
                                            }
                                        }
                                    } else {
                                        val isActive = index == activeIndex
                                        val animatedColor by animateColorAsState(
                                            targetValue = if (isActive) Color.White else Color.White.copy(alpha = 0.35f),
                                            label = "lyric_color"
                                        )
                                        val textStyle = if (isActive) {
                                            Fr33Typography.titleLarge.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 20.sp,
                                                lineHeight = 28.sp
                                            )
                                        } else {
                                            Fr33Typography.bodyLarge.copy(
                                                fontWeight = FontWeight.Normal,
                                                fontSize = 16.sp,
                                                lineHeight = 24.sp
                                            )
                                        }

                                        val translatedLine = if (translationState is TranslationState.Success) {
                                            (translationState as TranslationState.Success).translatedLines.getOrNull(index)
                                        } else null

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    val targetTime = (line.timeMs - parsedLrc.offsetMs - uiState.lyricsOffsetMs).coerceAtLeast(0L)
                                                    viewModel.seekTo(targetTime)
                                                }
                                                .padding(horizontal = Fr33Spacing.large, vertical = if (isActive) 8.dp else 5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                if (isActive && line.words.isNotEmpty()) {
                                                    val wordAnnotated = buildAnnotatedString {
                                                        for (w in line.words) {
                                                            val wordColor = if (w.timeMs <= effectivePositionMs) {
                                                                Color.White
                                                            } else {
                                                                Color.White.copy(alpha = 0.42f)
                                                            }
                                                            withStyle(SpanStyle(color = wordColor, fontWeight = FontWeight.Bold)) {
                                                                append(w.text)
                                                            }
                                                        }
                                                    }
                                                    Text(
                                                        text = wordAnnotated,
                                                        style = textStyle,
                                                        textAlign = TextAlign.Center,
                                                        modifier = Modifier.fillMaxWidth()
                                                    )
                                                } else {
                                                    Text(
                                                        text = line.text,
                                                        style = textStyle,
                                                        color = animatedColor,
                                                        textAlign = TextAlign.Center,
                                                        modifier = Modifier.fillMaxWidth()
                                                    )
                                                }
                                                if (!translatedLine.isNullOrBlank()) {
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = "($translatedLine)",
                                                        style = Fr33Typography.bodySmall.copy(
                                                            fontSize = if (isActive) 14.sp else 12.sp,
                                                            fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal
                                                        ),
                                                        color = if (isActive) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.25f),
                                                        textAlign = TextAlign.Center,
                                                        modifier = Modifier.fillMaxWidth()
                                                    )
                                                }
                                            }
                                        }

                                        if (isActive && isInstrumentalGap) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 12.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                BouncingInstrumentalDots(
                                                    isPlaying = uiState.isPlaying,
                                                    dotSize = 9.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            val scrollState = rememberScrollState()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(440.dp)
                                    .verticalScroll(scrollState)
                                    .padding(horizontal = Fr33Spacing.large, vertical = Fr33Spacing.medium),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = effectivePlainText ?: "Letra no disponible",
                                    style = Fr33Typography.bodyLarge,
                                    color = ColorTextPrimary,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                if (translationState is TranslationState.Success && (translationState as TranslationState.Success).fullTranslatedText != null) {
                                    Spacer(modifier = Modifier.height(Fr33Spacing.large))
                                    HorizontalDivider(
                                        color = ColorSurfaceVariant.copy(alpha = 0.6f),
                                        modifier = Modifier.padding(horizontal = 24.dp)
                                    )
                                    Spacer(modifier = Modifier.height(Fr33Spacing.medium))
                                    Text(
                                        text = "Traducción (Español):",
                                        style = Fr33Typography.labelLarge,
                                        color = ColorPrimary
                                    )
                                    Spacer(modifier = Modifier.height(Fr33Spacing.small))
                                    Text(
                                        text = (translationState as TranslationState.Success).fullTranslatedText!!,
                                        style = Fr33Typography.bodyMedium,
                                        color = ColorTextSecondary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }


            if (showVersionPickerDialog && track != null) {
                val trackDurSec = (uiState.durationMs / 1000L).coerceAtLeast(0L)
                AlertDialog(
                    onDismissRequest = { showVersionPickerDialog = false },
                    containerColor = ColorSurface,
                    title = {
                        Text(
                            text = "Cambiar versión de letra",
                            color = ColorTextPrimary,
                            style = Fr33Typography.titleMedium
                        )
                    },
                    text = {
                        if (isLoadingCandidates) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = ColorPrimary)
                            }
                        } else if (candidates.isEmpty()) {
                            Text(
                                text = "No se encontraron otras versiones sincronizadas en LRCLIB.",
                                color = ColorTextSecondary,
                                style = Fr33Typography.bodyMedium
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(280.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(candidates) { cand ->
                                    val candDur = cand.durationSec
                                    val isActiveVersion = !uiState.syncedLyrics.isNullOrBlank() &&
                                        cand.syncedLyrics?.trim() == uiState.syncedLyrics?.trim()
                                    val diffText = if (trackDurSec > 0L && candDur != null) {
                                        val diff = (candDur - trackDurSec).roundToInt()
                                        when {
                                            diff == 0 -> "Exacta"
                                            diff > 0 -> "+${diff}s"
                                            else -> "${diff}s"
                                        }
                                    } else {
                                        "Sincronizada"
                                    }
                                    Surface(
                                        onClick = {
                                            viewModel.selectLyricsCandidate(cand)
                                            showVersionPickerDialog = false
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isActiveVersion) ColorPrimary.copy(alpha = 0.14f) else ColorSurfaceVariant.copy(alpha = 0.6f),
                                        border = if (isActiveVersion) BorderStroke(1.2.dp, ColorPrimary) else null,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = cand.trackName,
                                                    style = Fr33Typography.titleSmall,
                                                    color = ColorTextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                if (isActiveVersion) {
                                                    Text(
                                                        text = "Activa · $diffText",
                                                        style = Fr33Typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                        color = ColorPrimary
                                                    )
                                                } else {
                                                    Text(
                                                        text = diffText,
                                                        style = Fr33Typography.labelSmall,
                                                        color = if (diffText == "Exacta") ColorPrimary else ColorTextSecondary
                                                    )
                                                }
                                            }
                                            Text(
                                                text = listOfNotNull(cand.artistName.takeIf { it.isNotBlank() }, cand.albumName?.takeIf { it.isNotBlank() }).joinToString(" • "),
                                                style = Fr33Typography.bodySmall,
                                                color = ColorTextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { showVersionPickerDialog = false }) {
                            Text("Cerrar", color = ColorTextSecondary)
                        }
                    }
                )
            }

            if (showRomajiEditorDialog) {
                val initialRomajiText = (romajiState as? RomajiState.Success)?.result?.displayText.orEmpty()
                var editedRomajiText by remember(initialRomajiText) { mutableStateOf(initialRomajiText) }
                val hasSyncedOriginal = !uiState.syncedLyrics.isNullOrBlank()
                var alignWithKaraoke by remember { mutableStateOf(hasSyncedOriginal) }
                val origVocalCount = remember(uiState.syncedLyrics) {
                    if (hasSyncedOriginal) {
                        LrcParser.parseWithMetadata(uiState.syncedLyrics).lines.count { !it.isInstrumental && it.text.isNotBlank() }
                    } else 0
                }
                val currentLineCount = remember(editedRomajiText) {
                    LrcParser.cleanPlainRomajiLines(editedRomajiText.lines()).size
                }

                AlertDialog(
                    onDismissRequest = { showRomajiEditorDialog = false },
                    containerColor = ColorSurface,
                    title = {
                        Text(
                            text = "Buscar / Editar Romaji",
                            color = ColorTextPrimary,
                            style = Fr33Typography.titleMedium
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isLoadingRomajiCandidates) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ColorPrimary)
                                    Text("Buscando versiones romanizadas...", style = Fr33Typography.bodySmall, color = ColorTextSecondary)
                                }
                            } else if (romajiCandidates.isNotEmpty()) {
                                Text("Candidatos encontrados:", style = Fr33Typography.labelMedium, color = ColorTextSecondary)
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    romajiCandidates.take(4).forEach { cand ->
                                        Surface(
                                            onClick = {
                                                viewModel.selectRomajiCandidate(cand)
                                                showRomajiEditorDialog = false
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = ColorSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                Text(
                                                    text = cand.title,
                                                    style = Fr33Typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = ColorTextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${cand.artistOrSource} • ${if (cand.isSyncedLrc) "Sincronizado" else "Texto plano"}",
                                                    style = Fr33Typography.labelSmall,
                                                    color = ColorTextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Text("Pegar o editar Romaji oficial:", style = Fr33Typography.labelMedium, color = ColorTextSecondary)
                            OutlinedTextField(
                                value = editedRomajiText,
                                onValueChange = { editedRomajiText = it },
                                placeholder = { Text("Pega aquí la letra en romaji...", color = ColorTextSecondary) },
                                minLines = 5,
                                maxLines = 8,
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (hasSyncedOriginal) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { alignWithKaraoke = !alignWithKaraoke },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = alignWithKaraoke,
                                        onCheckedChange = { alignWithKaraoke = it }
                                    )
                                    Column {
                                        Text(
                                            text = "Alinear con los tiempos del Karaoke",
                                            style = Fr33Typography.bodySmall,
                                            color = ColorTextPrimary
                                        )
                                        Text(
                                            text = "$currentLineCount / $origVocalCount líneas" +
                                                if (currentLineCount == origVocalCount && origVocalCount > 0) " (Coincidencia exacta)" else "",
                                            style = Fr33Typography.labelSmall,
                                            color = if (currentLineCount == origVocalCount && origVocalCount > 0) ColorPrimary else ColorTextSecondary
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    viewModel.resetManualRomaji(context)
                                    showRomajiEditorDialog = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Volver a buscar automático", color = ColorTextPrimary)
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                viewModel.saveManualRomaji(editedRomajiText, alignWithKaraoke)
                                showRomajiEditorDialog = false
                            },
                            enabled = editedRomajiText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = ColorPrimary)
                        ) {
                            Text("Guardar", color = Color.White)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showRomajiEditorDialog = false }) {
                            Text("Cerrar", color = ColorTextSecondary)
                        }
                    }
                )
            }
        }

        // ModalBottomSheet para Compartir Canción
        if (showShareSheet && track != null) {
            val shareSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showShareSheet = false },
                sheetState = shareSheetState,
                containerColor = ColorSurface,
                shape = RoundedCornerShape(topStart = Fr33Radius.large, topEnd = Fr33Radius.large)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Fr33Spacing.large, vertical = Fr33Spacing.medium)
                ) {
                    Text(
                        text = "Compartir",
                        style = Fr33Typography.titleLarge,
                        color = ColorTextPrimary,
                        modifier = Modifier.padding(bottom = Fr33Spacing.medium)
                    )

                    // Opción 1: Copiar Link de YouTube
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Fr33Radius.medium))
                            .clickable {
                                val youtubeUrl = "https://youtube.com/watch?v=${track.trackId}"
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = ClipData.newPlainText("Enlace de YouTube", youtubeUrl)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(context, "Enlace copiado al portapapeles", Toast.LENGTH_SHORT).show()
                                showShareSheet = false
                            }
                            .padding(vertical = Fr33Spacing.medium, horizontal = Fr33Spacing.small),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Link,
                            contentDescription = "Copiar Link de YouTube",
                            tint = ColorPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(Fr33Spacing.medium))
                        Column {
                            Text(
                                text = "Copiar Link de YouTube",
                                style = Fr33Typography.titleMedium,
                                color = ColorTextPrimary
                            )
                            Text(
                                text = "https://youtube.com/watch?v=${track.trackId}",
                                style = Fr33Typography.bodySmall,
                                color = ColorTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(Fr33Spacing.small))

                    // Opción 2: Compartir Canción (Archivo)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Fr33Radius.medium))
                            .clickable {
                                val downloadsDir = File(context.filesDir, "downloads")
                                val cacheDir = File(context.cacheDir, "audio_cache")
                                val audioFile = sequenceOf(
                                    File(downloadsDir, "${track.trackId}.opus"),
                                    File(downloadsDir, "${track.trackId}.m4a"),
                                    File(cacheDir, "${track.trackId}.opus"),
                                    File(cacheDir, "${track.trackId}.m4a")
                                ).firstOrNull { it.exists() && it.length() > 0 }

                                if (audioFile != null) {
                                    try {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            audioFile
                                        )
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "audio/*"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            putExtra(Intent.EXTRA_SUBJECT, "${track.title} - ${track.artistName}")
                                            putExtra(Intent.EXTRA_TEXT, "${track.title} - ${track.artistName}")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        val chooser = Intent.createChooser(shareIntent, "Compartir audio").apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(chooser)
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Error al compartir archivo: ${e.message}", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(context, "El archivo de audio aún no se ha descargado ni cacheado", Toast.LENGTH_SHORT).show()
                                }
                                showShareSheet = false
                            }
                            .padding(vertical = Fr33Spacing.medium, horizontal = Fr33Spacing.small),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Audiotrack,
                            contentDescription = "Compartir Canción (Archivo)",
                            tint = ColorPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(Fr33Spacing.medium))
                        Column {
                            Text(
                                text = "Compartir Canción (Archivo)",
                                style = Fr33Typography.titleMedium,
                                color = ColorTextPrimary
                            )
                            Text(
                                text = "Enviar archivo de audio local (.opus / .m4a)",
                                style = Fr33Typography.bodySmall,
                                color = ColorTextSecondary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(Fr33Spacing.large))
                }
            }


        }

        // Diálogo para añadir a playlist desde el reproductor
        if (showAddToPlaylistDialog && track != null) {
            AddToPlaylistDialog(
                track = track,
                playlists = playlists,
                onDismiss = { showAddToPlaylistDialog = false },
                onSelectPlaylist = { playlistId ->
                    viewModel.addSongToPlaylist(playlistId, track)
                    showAddToPlaylistDialog = false
                },
                onDeletePlaylist = { playlistId ->
                    viewModel.deletePlaylist(playlistId)
                },
                onCreateNewPlaylist = {
                    showCreatePlaylistDialog = true
                }
            )
        }

        // Diálogo para crear nueva playlist
        if (showCreatePlaylistDialog) {
            CreatePlaylistDialog(
                onDismiss = { showCreatePlaylistDialog = false },
                onCreate = { name ->
                    viewModel.createPlaylist(name)
                    showCreatePlaylistDialog = false
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AddToPlaylistDialog(
    track: Track,
    playlists: List<PlaylistWithSongCount>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (Long) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onCreateNewPlaylist: () -> Unit
) {
    var playlistToDelete by remember { mutableStateOf<PlaylistWithSongCount?>(null) }

    if (playlistToDelete != null) {
        val target = playlistToDelete!!
        AlertDialog(
            onDismissRequest = { playlistToDelete = null },
            title = { Text(text = "Eliminar playlist", color = ColorTextPrimary) },
            text = {
                Text(
                    text = "¿Eliminar la playlist \"${target.name}\"?",
                    color = ColorTextSecondary,
                    style = Fr33Typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeletePlaylist(target.id)
                        playlistToDelete = null
                    }
                ) {
                    Text("Eliminar", color = ColorError)
                }
            },
            dismissButton = {
                TextButton(onClick = { playlistToDelete = null }) {
                    Text("Cancelar", color = ColorTextSecondary)
                }
            },
            containerColor = ColorSurface
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Añadir a Playlist", color = ColorTextPrimary) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${track.title} - ${track.artistName}",
                    style = Fr33Typography.bodySmall,
                    color = ColorTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(Fr33Spacing.medium))

                if (playlists.isEmpty()) {
                    Text(
                        text = "No tienes playlists creadas todavía.",
                        style = Fr33Typography.bodyMedium,
                        color = ColorTextTertiary
                    )
                } else {
                    Text(
                        text = "Mantén presionado para eliminar una playlist",
                        style = Fr33Typography.labelSmall,
                        color = ColorTextTertiary,
                        modifier = Modifier.padding(bottom = Fr33Spacing.small)
                    )
                    val rootPlaylists = remember(playlists) { playlists.filter { it.parentPlaylistId == null } }
                    val subPlaylistsByParent = remember(playlists) {
                        playlists.filter { it.parentPlaylistId != null }.groupBy { it.parentPlaylistId }
                    }
                    var expandedPlaylistIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(rootPlaylists, key = { it.id }) { playlist ->
                            val children = subPlaylistsByParent[playlist.id].orEmpty()
                            val isExpanded = expandedPlaylistIds.contains(playlist.id)

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(Fr33Radius.small))
                                        .combinedClickable(
                                            onClick = { onSelectPlaylist(playlist.id) },
                                            onLongClick = { playlistToDelete = playlist }
                                        )
                                        .padding(vertical = Fr33Spacing.small, horizontal = Fr33Spacing.extraSmall),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QueueMusic,
                                        contentDescription = null,
                                        tint = ColorPrimary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(Fr33Spacing.medium))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = playlist.name,
                                            style = Fr33Typography.titleMedium,
                                            color = ColorTextPrimary
                                        )
                                        val subText = if (children.isNotEmpty()) {
                                            "${playlist.songCount} canciones • ${children.size} ${if (children.size == 1) "sub-playlist" else "sub-playlists"}"
                                        } else {
                                            "${playlist.songCount} canciones"
                                        }
                                        Text(
                                            text = subText,
                                            style = Fr33Typography.bodySmall,
                                            color = ColorTextSecondary
                                        )
                                    }
                                    if (children.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                expandedPlaylistIds = if (isExpanded) {
                                                    expandedPlaylistIds - playlist.id
                                                } else {
                                                    expandedPlaylistIds + playlist.id
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                                contentDescription = if (isExpanded) "Contraer" else "Expandir",
                                                tint = ColorPrimary
                                            )
                                        }
                                    }
                                }

                                if (isExpanded && children.isNotEmpty()) {
                                    children.forEach { sub ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 28.dp)
                                                .clip(RoundedCornerShape(Fr33Radius.small))
                                                .combinedClickable(
                                                    onClick = { onSelectPlaylist(sub.id) },
                                                    onLongClick = { playlistToDelete = sub }
                                                )
                                                .padding(vertical = Fr33Spacing.small, horizontal = Fr33Spacing.extraSmall),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Folder,
                                                contentDescription = null,
                                                tint = ColorPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(Fr33Spacing.medium))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = sub.name,
                                                    style = Fr33Typography.bodyLarge,
                                                    color = ColorTextPrimary
                                                )
                                                Text(
                                                    text = "${sub.songCount} canciones",
                                                    style = Fr33Typography.bodySmall,
                                                    color = ColorTextSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }


        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onCreateNewPlaylist()
                }
            ) {
                Text("+ Nueva Playlist", color = ColorPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar", color = ColorTextSecondary)
            }
        },
        containerColor = ColorSurface
    )
}

@Composable
private fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Nueva Playlist", color = ColorTextPrimary) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nombre de la playlist") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onCreate(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text("Crear", color = ColorPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = ColorTextSecondary)
            }
        },
        containerColor = ColorSurface
    )
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

@Composable
private fun PlayerCoverHeader(
    trackId: String?,
    thumbnailUrl: String?,
    title: String?,
    coverColors: CoverColors,
    coverHeight: Dp,
    isLoadingProvider: () -> Boolean,
    hasTrack: Boolean,
    onCollapse: () -> Unit,
    onShare: () -> Unit,
    onAddToPlaylist: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(coverHeight)
    ) {
        TrackThumbnail(
            thumbnailUrl = thumbnailUrl,
            trackId = trackId,
            contentDescription = title,
            size = coverHeight,
            shapeRadius = 0.dp,
            isLargePlayer = true,
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            ColorBackground.copy(alpha = 0.55f),
                            Color.Transparent
                        )
                    )
                )
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.55f to coverColors.primary.copy(alpha = 0.65f),
                            1.0f to coverColors.primary
                        )
                    )
                )
        )

        if (isLoadingProvider()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ColorBackground.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = ColorPrimary,
                    modifier = Modifier.size(44.dp),
                    strokeWidth = 3.dp
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = Fr33Spacing.large, vertical = Fr33Spacing.small),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.45f))
            )
            Spacer(modifier = Modifier.height(Fr33Spacing.small))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassCircleButton(onClick = onCollapse) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Minimizar",
                        tint = ColorTextPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(Fr33Spacing.small)) {
                    GlassCircleButton(onClick = onShare, enabled = hasTrack) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Compartir canción",
                            tint = if (hasTrack) ColorTextPrimary else ColorTextTertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    GlassCircleButton(onClick = onAddToPlaylist, enabled = hasTrack) {
                        Icon(
                            imageVector = Icons.Default.PlaylistAdd,
                            contentDescription = "Añadir a playlist",
                            tint = if (hasTrack) ColorTextPrimary else ColorTextTertiary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }


        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerProgressBar(
    positionMsProvider: () -> Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit
) {
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableFloatStateOf(0f) }

    val hasValidDuration = durationMs > 0L
    val totalDuration = if (hasValidDuration) durationMs.toFloat() else 1f
    val currentPosition = if (isDraggingSlider) {
        dragPositionMs
    } else if (hasValidDuration) {
        positionMsProvider().toFloat().coerceIn(0f, totalDuration)
    } else {
        0f
    }
    val progressFraction = if (hasValidDuration && totalDuration > 0f) {
        (currentPosition / totalDuration).coerceIn(0f, 1f)
    } else 0f
    val trackHeight by animateDpAsState(
        targetValue = if (isDraggingSlider) 6.dp else 4.dp,
        label = "progress_track_height"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = if (hasValidDuration) currentPosition.coerceIn(0f, totalDuration) else 0f,
            onValueChange = { newValue ->
                if (hasValidDuration) {
                    isDraggingSlider = true
                    dragPositionMs = newValue
                }
            },
            onValueChangeFinished = {
                if (hasValidDuration) {
                    onSeekTo(dragPositionMs.toLong())
                    isDraggingSlider = false
                }
            },
            enabled = hasValidDuration,
            valueRange = 0f..totalDuration,
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            thumb = {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .shadow(4.dp, CircleShape)
                        .clip(CircleShape)
                        .background(ColorTextPrimary)
                )
            },
            track = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(trackHeight)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressFraction)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(ColorPrimary)
                    )
                }
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatDuration(currentPosition.toLong()),
                style = Fr33NumericStyle,
                color = ColorTextSecondary
            )
            Text(
                text = formatDuration(durationMs),
                style = Fr33NumericStyle,
                color = ColorTextSecondary
            )
        }
    }
}

@Composable
private fun OffsetChipButton(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = ColorSurfaceVariant.copy(alpha = 0.7f),
        contentColor = ColorTextPrimary
    ) {
        Text(
            text = label,
            style = Fr33Typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun KaraokePreviewCard(
    trackId: String?,
    hasTrack: Boolean,
    isPlaying: Boolean,
    parsedLines: List<LyricLine>,
    lrcOffsetMs: Long,
    manualOffsetMs: Long,
    fallbackPositionMs: Long,
    currentPositionMsProvider: () -> Long,
    onOpenLyrics: () -> Unit
) {
    val density = LocalDensity.current
    val swipeUpThresholdPx = remember(density) { with(density) { 48.dp.toPx() } }
    var previewDragOffsetY by remember { mutableFloatStateOf(0f) }

    // Muestreo rápido (~70ms) aislado en la tarjeta de vista previa para no recomponer portada ni fondo
    var sampledPosMs by remember(trackId) {
        androidx.compose.runtime.mutableLongStateOf(currentPositionMsProvider())
    }
    LaunchedEffect(isPlaying, trackId) {
        sampledPosMs = currentPositionMsProvider()
        while (isActive && isPlaying) {
            delay(70L)
            sampledPosMs = currentPositionMsProvider()
        }
    }
    LaunchedEffect(fallbackPositionMs) {
        if (!isPlaying) {
            sampledPosMs = fallbackPositionMs
        }
    }

    Surface(
        onClick = { if (hasTrack) onOpenLyrics() },
        enabled = hasTrack,
        shape = RoundedCornerShape(20.dp),
        color = ColorGlassSurface,
        border = BorderStroke(1.dp, ColorGlassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .height(106.dp)
            .offset { IntOffset(0, previewDragOffsetY.roundToInt().coerceIn(-48, 0)) }
            .pointerInput(trackId) {
                var totalDrag = 0f
                detectVerticalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onDragEnd = {
                        if (hasTrack && totalDrag < -swipeUpThresholdPx) {
                            onOpenLyrics()
                        }
                        previewDragOffsetY = 0f
                    },
                    onDragCancel = { previewDragOffsetY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        totalDrag += dragAmount
                        previewDragOffsetY = (previewDragOffsetY + dragAmount).coerceIn(-64f, 0f)
                    }
                )
            }
    ) {
        if (parsedLines.isNotEmpty()) {
            val effectivePos = sampledPosMs + lrcOffsetMs + manualOffsetMs
            val frameState = remember(parsedLines, effectivePos) {
                LrcParser.computeKaraokeFrameState(parsedLines, effectivePos)
            }
            val currentLine = if (frameState.activeIndex in parsedLines.indices) {
                parsedLines[frameState.activeIndex].text
            } else ""
            val nextLine1 = if (frameState.nextVocalIndex1 in parsedLines.indices) {
                parsedLines[frameState.nextVocalIndex1].text
            } else null
            val nextLine2 = if (frameState.nextVocalIndex2 in parsedLines.indices) {
                parsedLines[frameState.nextVocalIndex2].text
            } else null

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .padding(horizontal = Fr33Spacing.large, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AnimatedContent(
                    targetState = Triple(frameState.showInstrumentalDots, frameState.activeIndex, currentLine),
                    transitionSpec = {
                        if (targetState.first) {
                            (fadeIn(tween(70)) togetherWith fadeOut(tween(90)))
                                .using(SizeTransform(clip = false))
                        } else {
                            ((fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 3 }) togetherWith
                                (fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 3 }))
                                .using(SizeTransform(clip = false))
                        }
                    },
                    label = "karaoke_preview_transition"
                ) { (isDots, _, lineText) ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isDots) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                BouncingInstrumentalDots(
                                    isPlaying = isPlaying,
                                    dotSize = 7.dp,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start)
                                )
                            }
                        } else {
                            Text(
                                text = lineText,
                                style = Fr33Typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.5.sp,
                                    lineHeight = 21.sp
                                ),
                                color = ColorTextPrimary,
                                softWrap = true,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!nextLine1.isNullOrBlank()) {
                            Text(
                                text = nextLine1,
                                style = Fr33Typography.bodySmall.copy(lineHeight = 17.sp),
                                color = Color.White.copy(alpha = 0.48f),
                                softWrap = true,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!nextLine2.isNullOrBlank()) {
                            Text(
                                text = nextLine2,
                                style = Fr33Typography.bodySmall.copy(lineHeight = 17.sp),
                                color = Color.White.copy(alpha = 0.28f),
                                softWrap = true,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Fr33Spacing.large),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Article,
                            contentDescription = null,
                            tint = ColorTextArtist,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(Fr33Spacing.small))
                        Text(
                            text = "Letras & Karaoke",
                            style = Fr33Typography.labelLarge,
                            color = ColorTextPrimary
                        )
                    }
                    Text(
                        text = "Abrir",
                        style = Fr33Typography.labelSmall,
                        color = ColorTextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun BouncingInstrumentalDots(
    isPlaying: Boolean,
    dotSize: Dp,
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
) {
    val density = LocalDensity.current
    val bouncePx = remember(density) { with(density) { 6.dp.toPx() } }

    Row(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isPlaying) {
            val infiniteTransition = rememberInfiniteTransition(label = "bouncing_dots")
            repeat(3) { idx ->
                val offsetY by infiniteTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 0f,
                    animationSpec = infiniteRepeatable(
                        animation = keyframes {
                            durationMillis = 960
                            0f at 0 using FastOutSlowInEasing
                            -bouncePx at 220 using FastOutSlowInEasing
                            0f at 440 using FastOutSlowInEasing
                            0f at 960
                        },
                        repeatMode = RepeatMode.Restart,
                        initialStartOffset = StartOffset(idx * 160)
                    ),
                    label = "dot_y_$idx"
                )
                val alpha by infiniteTransition.animateFloat(
                    initialValue = 0.45f,
                    targetValue = 0.45f,
                    animationSpec = infiniteRepeatable(
                        animation = keyframes {
                            durationMillis = 960
                            0.45f at 0 using FastOutSlowInEasing
                            1.0f at 220 using FastOutSlowInEasing
                            0.45f at 440 using FastOutSlowInEasing
                            0.45f at 960
                        },
                        repeatMode = RepeatMode.Restart,
                        initialStartOffset = StartOffset(idx * 160)
                    ),
                    label = "dot_alpha_$idx"
                )
                Box(
                    modifier = Modifier
                        .size(dotSize)
                        .graphicsLayer {
                            translationY = offsetY
                            this.alpha = alpha
                        }
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        } else {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .size(dotSize)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.35f))
                )
            }
        }
    }
}

@Composable
private fun GlassCircleButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(ColorGlassSurface)
            .border(1.dp, ColorGlassBorder, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
