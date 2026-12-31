package com.fr33music.core.database.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "fr33music_settings_prefs")

@Singleton
class SettingsDataStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private val KEY_CROSSFADE = booleanPreferencesKey("is_crossfade_enabled")
        private val KEY_WARN_ON_MOBILE_DATA = booleanPreferencesKey("warn_on_mobile_data")
        private val KEY_CONFIRM_BEFORE_DELETE = booleanPreferencesKey("confirm_before_delete")
        private val KEY_AUTO_DOWNLOAD_ON_ADD = booleanPreferencesKey("auto_download_on_add")
        private val KEY_ARTIST_QUICK_ACTION_ADD_TO_PLAYLIST = booleanPreferencesKey("artist_quick_action_add_to_playlist")
        private val KEY_TRANSLATION_MODE = stringPreferencesKey("lyrics_translation_mode")
        private val KEY_TRANSLATION_API_KEY = stringPreferencesKey("lyrics_translation_api_key")
        private val KEY_GENIUS_API_TOKEN = stringPreferencesKey("genius_api_token")
        const val TRANSLATION_MODE_STANDARD = "standard"
        const val TRANSLATION_MODE_AI = "ai"
    }

    val isCrossfadeEnabled: Flow<Boolean> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            prefs[KEY_CROSSFADE] ?: false
        }

    val warnOnMobileData: Flow<Boolean> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            prefs[KEY_WARN_ON_MOBILE_DATA] ?: true
        }

    val confirmBeforeDelete: Flow<Boolean> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            prefs[KEY_CONFIRM_BEFORE_DELETE] ?: true
        }

    val autoDownloadOnAdd: Flow<Boolean> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            prefs[KEY_AUTO_DOWNLOAD_ON_ADD] ?: true
        }

    val artistQuickActionAddToPlaylist: Flow<Boolean> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            prefs[KEY_ARTIST_QUICK_ACTION_ADD_TO_PLAYLIST] ?: true
        }

    val translationMode: Flow<String> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            prefs[KEY_TRANSLATION_MODE] ?: TRANSLATION_MODE_STANDARD
        }

    val translationApiKey: Flow<String> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            prefs[KEY_TRANSLATION_API_KEY] ?: ""
        }

    val geniusApiToken: Flow<String> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            prefs[KEY_GENIUS_API_TOKEN] ?: ""
        }

    suspend fun setCrossfadeEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_CROSSFADE] = enabled
        }
    }

    suspend fun setWarnOnMobileData(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_WARN_ON_MOBILE_DATA] = enabled
        }
    }

    suspend fun setConfirmBeforeDelete(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_CONFIRM_BEFORE_DELETE] = enabled
        }
    }

    suspend fun setAutoDownloadOnAdd(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_AUTO_DOWNLOAD_ON_ADD] = enabled
        }
    }

    suspend fun setArtistQuickActionAddToPlaylist(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_ARTIST_QUICK_ACTION_ADD_TO_PLAYLIST] = enabled
        }
    }

    suspend fun setTranslationMode(mode: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_TRANSLATION_MODE] = mode
        }
    }

    suspend fun setTranslationApiKey(apiKey: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_TRANSLATION_API_KEY] = apiKey.trim()
        }
    }

    suspend fun setGeniusApiToken(token: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_GENIUS_API_TOKEN] = token.trim()
        }
    }
}
