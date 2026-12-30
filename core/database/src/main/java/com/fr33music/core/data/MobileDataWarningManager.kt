package com.fr33music.core.data

import android.content.Context
import com.fr33music.core.database.datastore.SettingsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

data class MobileDataPrompt(
    val trackId: String,
    val trackTitle: String,
    val isDownload: Boolean = false,
    val onContinue: () -> Unit,
    val onCancel: () -> Unit = {}
)

@Singleton
class MobileDataWarningManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsDataStore: SettingsDataStore,
    private val audioCacheManager: AudioCacheManager
) {
    private val _pendingPrompt = MutableStateFlow<MobileDataPrompt?>(null)
    val pendingPrompt: StateFlow<MobileDataPrompt?> = _pendingPrompt.asStateFlow()

    fun isTrackLocallyAvailable(trackId: String): Boolean {
        return audioCacheManager.getPermanentFile(trackId) != null ||
            audioCacheManager.getCachedFile(trackId) != null
    }

    suspend fun shouldWarnForTrack(trackId: String, extraLocallyAvailable: Boolean = false): Boolean {
        if (extraLocallyAvailable || isTrackLocallyAvailable(trackId)) return false
        if (!NetworkUtils.isUsingMobileData(context)) return false
        return settingsDataStore.warnOnMobileData.first()
    }

    suspend fun shouldWarnForTracks(trackIds: List<String>): Boolean {
        val hasUncached = trackIds.any { !isTrackLocallyAvailable(it) }
        if (!hasUncached) return false
        if (!NetworkUtils.isUsingMobileData(context)) return false
        return settingsDataStore.warnOnMobileData.first()
    }

    fun requestConfirmation(
        trackId: String,
        trackTitle: String,
        isDownload: Boolean = false,
        onContinue: () -> Unit,
        onCancel: () -> Unit = {}
    ) {
        _pendingPrompt.value = MobileDataPrompt(
            trackId = trackId,
            trackTitle = trackTitle,
            isDownload = isDownload,
            onContinue = onContinue,
            onCancel = onCancel
        )
    }

    fun cancelAndExit() {
        val prompt = _pendingPrompt.value
        _pendingPrompt.value = null
        prompt?.onCancel?.invoke()
    }

    fun continueOnce() {
        val prompt = _pendingPrompt.value
        _pendingPrompt.value = null
        prompt?.onContinue?.invoke()
    }

    suspend fun continueAndDisableWarning() {
        settingsDataStore.setWarnOnMobileData(false)
        val prompt = _pendingPrompt.value
        _pendingPrompt.value = null
        prompt?.onContinue?.invoke()
    }
}
