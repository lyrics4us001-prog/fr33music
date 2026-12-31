package com.fr33music.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.Coil
import com.fr33music.core.data.CoverManager
import com.fr33music.core.data.NetworkUtils
import com.fr33music.core.database.dao.SearchHistoryDao
import com.fr33music.core.database.dao.TrackDao
import com.fr33music.core.database.datastore.SettingsDataStore
import com.fr33music.core.database.download.DownloadRepository
import com.fr33music.core.domain.model.ThumbnailResolver
import com.fr33music.core.extractor.ExtractorInfo
import com.fr33music.core.updater.ApkInstaller
import com.fr33music.core.updater.UpdateChecker
import com.fr33music.core.updater.UpdateDownloader
import com.fr33music.core.updater.model.UpdateInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject

data class SettingsUiState(
    val appVersion: String = "1.0.0",
    val extractorVersion: String = ExtractorInfo.VERSION,
    val isCheckingUpdate: Boolean = false,
    val isDownloadingUpdate: Boolean = false,
    val isUpdatingHdCovers: Boolean = false,
    val hdCoversProgress: String? = null,
    val downloadProgress: Float = 0f,
    val availableUpdate: UpdateInfo? = null,
    val showNoUpdateToast: Boolean = false,
    val updateError: String? = null,
    val feedbackMessage: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsDataStore: SettingsDataStore,
    private val searchHistoryDao: SearchHistoryDao,
    private val trackDao: TrackDao,
    private val coverManager: CoverManager,
    private val downloadRepository: DownloadRepository,
    private val updateChecker: UpdateChecker,
    private val updateDownloader: UpdateDownloader,
    private val apkInstaller: ApkInstaller,
    private val okHttpClient: OkHttpClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(appVersion = getAppVersionName())
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    val warnOnMobileData: StateFlow<Boolean> = settingsDataStore.warnOnMobileData
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val confirmBeforeDelete: StateFlow<Boolean> = settingsDataStore.confirmBeforeDelete
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val autoDownloadOnAdd: StateFlow<Boolean> = settingsDataStore.autoDownloadOnAdd
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val artistQuickActionAddToPlaylist: StateFlow<Boolean> = settingsDataStore.artistQuickActionAddToPlaylist
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val translationMode: StateFlow<String> = settingsDataStore.translationMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsDataStore.TRANSLATION_MODE_STANDARD)

    val translationApiKey: StateFlow<String> = settingsDataStore.translationApiKey
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val geniusApiToken: StateFlow<String> = settingsDataStore.geniusApiToken
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    fun setWarnOnMobileData(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setWarnOnMobileData(enabled)
        }
    }

    fun setConfirmBeforeDelete(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setConfirmBeforeDelete(enabled)
        }
    }

    fun setAutoDownloadOnAdd(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setAutoDownloadOnAdd(enabled)
        }
    }

    fun setArtistQuickActionAddToPlaylist(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setArtistQuickActionAddToPlaylist(enabled)
        }
    }

    fun setTranslationMode(mode: String) {
        viewModelScope.launch {
            settingsDataStore.setTranslationMode(mode)
        }
    }

    fun setTranslationApiKey(apiKey: String) {
        viewModelScope.launch {
            settingsDataStore.setTranslationApiKey(apiKey)
            _uiState.update { it.copy(feedbackMessage = "Configuración de traducción guardada") }
        }
    }

    fun setGeniusApiToken(token: String) {
        viewModelScope.launch {
            settingsDataStore.setGeniusApiToken(token)
            _uiState.update { it.copy(feedbackMessage = "Token de Genius guardado") }
        }
    }

    fun checkForUpdates() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpdate = true, updateError = null, showNoUpdateToast = false) }
            val currentVersion = _uiState.value.appVersion
            val result = updateChecker.checkForUpdate(currentVersion)
            result.fold(
                onSuccess = { updateInfo ->
                    if (updateInfo != null) {
                        _uiState.update {
                            it.copy(
                                isCheckingUpdate = false,
                                availableUpdate = updateInfo
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isCheckingUpdate = false,
                                showNoUpdateToast = true
                            )
                        }
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            updateError = "Error al verificar actualizaciones: ${error.message}"
                        )
                    }
                }
            )
        }
    }

    fun downloadAndInstallUpdate() {
        val update = _uiState.value.availableUpdate ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isDownloadingUpdate = true, downloadProgress = 0f, updateError = null) }
            val result = updateDownloader.downloadApk(update.downloadUrl) { progress ->
                _uiState.update { it.copy(downloadProgress = progress) }
            }
            result.fold(
                onSuccess = { apkFile ->
                    _uiState.update { it.copy(isDownloadingUpdate = false, availableUpdate = null) }
                    apkInstaller.installApk(apkFile)
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isDownloadingUpdate = false,
                            updateError = "Error al descargar: ${error.message}"
                        )
                    }
                }
            )
        }
    }

    fun dismissUpdateDialog() {
        _uiState.update { it.copy(availableUpdate = null) }
    }

    fun onNoUpdateToastShown() {
        _uiState.update { it.copy(showNoUpdateToast = false) }
    }

    fun clearUpdateError() {
        _uiState.update { it.copy(updateError = null) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            searchHistoryDao.clearHistory()
            _uiState.update { it.copy(feedbackMessage = "Historial de búsqueda eliminado") }
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearAppCache() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val imageLoader = Coil.imageLoader(context)
                imageLoader.diskCache?.clear()
                imageLoader.memoryCache?.clear()
                context.cacheDir.deleteRecursively()
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(feedbackMessage = "Caché de red e imágenes limpiada") }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(feedbackMessage = "Error al limpiar caché: ${e.message}") }
                }
            }
        }
    }

    fun clearAllDownloadedAudios() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                downloadRepository.clearAllDownloadedAudios()
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(feedbackMessage = "Archivos de audio descargados eliminados") }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(feedbackMessage = "Error al borrar audios: ${e.message}") }
                }
            }
        }
    }

    fun clearFeedbackMessage() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun upgradeLocalCoversToHd() {
        if (_uiState.value.isUpdatingHdCovers) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!NetworkUtils.isNetworkAvailable(context)) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(feedbackMessage = "Se necesita conexión a internet para actualizar portadas") }
                }
                return@launch
            }
            _uiState.update { it.copy(isUpdatingHdCovers = true, hdCoversProgress = "Preparando...") }
            var upgradedCount = 0
            try {
                val tracks = trackDao.getAllTracksSync()
                val candidates = linkedMapOf<String, String?>()
                for (track in tracks) {
                    val cleanId = ThumbnailResolver.extractVideoId(track.id) ?: track.id
                    if (!coverManager.isMaxHdCached(cleanId)) {
                        candidates[cleanId] = track.thumbnailUrl
                    }
                }
                val downloadsDir = File(context.filesDir, "downloads")
                downloadsDir.listFiles { f ->
                    f.isFile && f.name.endsWith(".jpg", ignoreCase = true)
                }?.forEach { file ->
                    val videoId = ThumbnailResolver.extractVideoId(file.nameWithoutExtension) ?: return@forEach
                    if (!candidates.containsKey(videoId) && !coverManager.isMaxHdCached(videoId)) {
                        candidates[videoId] = null
                    }
                }

                val entries = candidates.entries.toList()
                val total = entries.size
                if (total == 0) {
                    withContext(Dispatchers.Main) {
                        _uiState.update {
                            it.copy(
                                isUpdatingHdCovers = false,
                                hdCoversProgress = null,
                                feedbackMessage = "Todas las portadas ya están en máxima resolución HD"
                            )
                        }
                    }
                    return@launch
                }

                entries.forEachIndexed { index, (videoId, knownUrl) ->
                    withContext(Dispatchers.Main) {
                        _uiState.update { it.copy(hdCoversProgress = "$index / $total") }
                    }
                    val outcome = coverManager.ensureBestThumbnailSaved(
                        trackId = videoId,
                        knownUrl = knownUrl,
                        forceRecheck = true
                    )
                    if (outcome?.saved == true) {
                        upgradedCount++
                    }
                }

                val msg = if (upgradedCount > 0) {
                    "Portadas actualizadas a HD: $upgradedCount de $total"
                } else {
                    "Revisadas $total portadas; no hay versiones de mayor resolución disponibles"
                }
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            isUpdatingHdCovers = false,
                            hdCoversProgress = null,
                            feedbackMessage = msg
                        )
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            isUpdatingHdCovers = false,
                            hdCoversProgress = null,
                            feedbackMessage = "Error al actualizar portadas: ${e.message}"
                        )
                    }
                }
            }
        }
    }

    private fun getAppVersionName(): String {
        return try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            packageInfo.versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }
}
