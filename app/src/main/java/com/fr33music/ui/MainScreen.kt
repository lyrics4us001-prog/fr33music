package com.fr33music.ui

import android.app.Activity
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fr33music.core.data.MobileDataWarningManager
import com.fr33music.core.designsystem.theme.ColorBackground
import com.fr33music.core.designsystem.theme.ColorNavBar
import com.fr33music.core.designsystem.theme.ColorPrimary
import com.fr33music.core.designsystem.theme.ColorSurface
import com.fr33music.core.designsystem.theme.ColorSurfaceBorder
import com.fr33music.core.designsystem.theme.ColorTextPrimary
import com.fr33music.core.designsystem.theme.ColorTextSecondary
import com.fr33music.core.designsystem.theme.ColorTextTertiary
import com.fr33music.core.designsystem.theme.Fr33Spacing
import com.fr33music.core.designsystem.theme.Fr33Typography
import com.fr33music.core.player.PlayerRepository
import com.fr33music.feature.home.HomeScreen
import com.fr33music.feature.library.LibraryScreen
import com.fr33music.feature.player.PlayerScreen
import com.fr33music.feature.search.SearchScreen
import com.fr33music.ui.settings.EqualizerScreen
import com.fr33music.ui.settings.SettingsScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class NavTab(val title: String, val icon: ImageVector) {
    HOME("Principal", Icons.Default.Home),
    SEARCH("Buscar", Icons.Default.Search),
    LIBRARY("Biblioteca", Icons.Default.MusicNote),
    SETTINGS("Ajustes", Icons.Default.Settings)
}

@HiltViewModel
class MainViewModel @Inject constructor(
    val playerRepository: PlayerRepository,
    val mobileDataWarningManager: MobileDataWarningManager
) : ViewModel() {
    fun cancelMobileDataPrompt() {
        mobileDataWarningManager.cancelAndExit()
    }

    fun continueMobileDataOnce() {
        mobileDataWarningManager.continueOnce()
    }

    fun continueAndDisableMobileDataWarning() {
        viewModelScope.launch {
            mobileDataWarningManager.continueAndDisableWarning()
        }
    }
}

@Composable
fun MainScreen(
    viewModel: MainViewModel = hiltViewModel()
) {
    val playbackState by viewModel.playerRepository.playbackState.collectAsStateWithLifecycle()
    val mobileDataPrompt by viewModel.mobileDataWarningManager.pendingPrompt.collectAsStateWithLifecycle()
    var currentTab by remember { mutableStateOf(NavTab.SEARCH) }
    var isPlayerExpanded by remember { mutableStateOf(false) }
    var showEqualizerScreen by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(isPlayerExpanded, lifecycleOwner) {
        val window = (context as? Activity)?.window
        fun applyKeepScreenOn(isResumed: Boolean) {
            if (isPlayerExpanded && isResumed) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        applyKeepScreenOn(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> applyKeepScreenOn(true)
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> applyKeepScreenOn(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(playbackState.error) {
        val err = playbackState.error
        if (!err.isNullOrBlank()) {
            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
        }
    }

    BackHandler(enabled = !isPlayerExpanded && !showEqualizerScreen) {
        Log.d("Fr33Playback", "Back en pantalla raíz -> moveTaskToBack(true)")
        (context as? Activity)?.moveTaskToBack(true)
    }

    BackHandler(enabled = isPlayerExpanded) {
        Log.d("Fr33Playback", "Back en PlayerScreen -> ocultar overlay sin tocar reproductor")
        isPlayerExpanded = false
    }

    BackHandler(enabled = !isPlayerExpanded && showEqualizerScreen) {
        Log.d("Fr33Playback", "Back en EqualizerScreen -> volver a Ajustes")
        showEqualizerScreen = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorBackground)
    ) {
        Scaffold(
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    MiniPlayer(
                        playbackState = playbackState,
                        onPlayPauseClick = { viewModel.playerRepository.togglePlayPause() },
                        onClick = { isPlayerExpanded = true }
                    )

                    HorizontalDivider(color = ColorSurfaceBorder, thickness = 0.8.dp)
                    NavigationBar(
                        containerColor = ColorNavBar,
                        contentColor = ColorTextPrimary
                    ) {
                        NavTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = tab.title
                                    )
                                },
                                label = { Text(text = tab.title) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ColorPrimary,
                                    selectedTextColor = ColorTextPrimary,
                                    indicatorColor = ColorPrimary.copy(alpha = 0.14f),
                                    unselectedIconColor = ColorTextTertiary,
                                    unselectedTextColor = ColorTextSecondary
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            val saveableStateHolder = rememberSaveableStateHolder()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                saveableStateHolder.SaveableStateProvider(key = currentTab) {
                    when (currentTab) {
                        NavTab.HOME -> HomeScreen()
                        NavTab.SEARCH -> SearchScreen(
                            onTrackSelected = {
                                isPlayerExpanded = true
                            }
                        )
                        NavTab.LIBRARY -> LibraryScreen()
                        NavTab.SETTINGS -> {
                            if (showEqualizerScreen) {
                                EqualizerScreen(onBack = { showEqualizerScreen = false })
                            } else {
                                SettingsScreen(onOpenEqualizer = { showEqualizerScreen = true })
                            }
                        }
                    }
                }
            }
        }

        // Full Screen Player Overlay
        AnimatedVisibility(
            visible = isPlayerExpanded,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            PlayerScreen(
                onCollapse = { isPlayerExpanded = false },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Diálogo global de advertencia de uso de datos móviles
        mobileDataPrompt?.let { prompt ->
            val actionLabel = if (prompt.isDownload) "descargar" else "reproducir"
            AlertDialog(
                onDismissRequest = {
                    viewModel.cancelMobileDataPrompt()
                    if (isPlayerExpanded) isPlayerExpanded = false
                },
                containerColor = ColorSurface,
                title = {
                    Text(
                        text = "Uso de datos móviles",
                        color = ColorTextPrimary,
                        style = Fr33Typography.titleMedium
                    )
                },
                text = {
                    Text(
                        text = "\"${prompt.trackTitle.ifBlank { "Esta canción" }}\" no está descargada ni en caché. Al $actionLabel con datos móviles se consumirá tu plan de datos y esto puede generar costes adicionales.",
                        color = ColorTextSecondary,
                        style = Fr33Typography.bodyMedium
                    )
                },
                confirmButton = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(Fr33Spacing.small)
                    ) {
                        Button(
                            onClick = { viewModel.continueMobileDataOnce() },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = ColorPrimary)
                        ) {
                            Text(text = "Continuar", color = ColorTextPrimary)
                        }
                        OutlinedButton(
                            onClick = { viewModel.continueAndDisableMobileDataWarning() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Continuar y desactivar esta advertencia",
                                color = ColorTextPrimary
                            )
                        }
                        TextButton(
                            onClick = {
                                viewModel.cancelMobileDataPrompt()
                                if (isPlayerExpanded) isPlayerExpanded = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(text = "Cancelar y salir", color = ColorTextSecondary)
                        }
                    }
                }
            )
        }
    }
}
