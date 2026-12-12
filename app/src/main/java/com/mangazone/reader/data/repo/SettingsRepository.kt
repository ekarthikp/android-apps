package com.mangazone.reader.data.repo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class ReaderMode(val label: String) {
    WEBTOON("Webtoon · vertical scroll"),
    PAGED_LTR("Paged · left to right"),
    PAGED_RTL("Paged · right to left (manga)");

    companion object {
        fun from(value: String?): ReaderMode? = entries.firstOrNull { it.name == value }
    }
}

data class AppSettings(
    val backendUrl: String = "",
    val apiKey: String = "",
    val syncOnLaunch: Boolean = true,
    val useImageProxy: Boolean = false,
    val readerMode: ReaderMode = ReaderMode.WEBTOON,
    val volumeKeyPaging: Boolean = true,
    val keepScreenOn: Boolean = true,
    val wifiOnlyDownloads: Boolean = true,
    val amoledBlack: Boolean = false,
    val lastSyncAt: Long = 0,
    val lastSyncMessage: String = "",
    val seeded: Boolean = false,
) {
    val hasBackend: Boolean get() = backendUrl.isNotBlank()
}

class SettingsRepository(private val context: Context) {
    private object K {
        val backendUrl = stringPreferencesKey("backend_url")
        val apiKey = stringPreferencesKey("api_key")
        val syncOnLaunch = booleanPreferencesKey("sync_on_launch")
        val useImageProxy = booleanPreferencesKey("use_image_proxy")
        val readerMode = stringPreferencesKey("reader_mode")
        val volumeKeyPaging = booleanPreferencesKey("volume_key_paging")
        val keepScreenOn = booleanPreferencesKey("keep_screen_on")
        val wifiOnly = booleanPreferencesKey("wifi_only_downloads")
        val amoled = booleanPreferencesKey("amoled_black")
        val lastSyncAt = longPreferencesKey("last_sync_at")
        val lastSyncMessage = stringPreferencesKey("last_sync_message")
        val seeded = booleanPreferencesKey("seeded")
    }

    val settings: Flow<AppSettings> = context.settingsStore.data
        .catch { emit(emptyPreferences()) }
        .map { p ->
            AppSettings(
                backendUrl = p[K.backendUrl].orEmpty(),
                apiKey = p[K.apiKey].orEmpty(),
                syncOnLaunch = p[K.syncOnLaunch] ?: true,
                useImageProxy = p[K.useImageProxy] ?: false,
                readerMode = ReaderMode.from(p[K.readerMode]) ?: ReaderMode.WEBTOON,
                volumeKeyPaging = p[K.volumeKeyPaging] ?: true,
                keepScreenOn = p[K.keepScreenOn] ?: true,
                wifiOnlyDownloads = p[K.wifiOnly] ?: true,
                amoledBlack = p[K.amoled] ?: false,
                lastSyncAt = p[K.lastSyncAt] ?: 0L,
                lastSyncMessage = p[K.lastSyncMessage].orEmpty(),
                seeded = p[K.seeded] ?: false,
            )
        }

    suspend fun current(): AppSettings = settings.first()

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.settingsStore.edit { block(it) }
    }

    suspend fun setBackendUrl(value: String) = edit { it[K.backendUrl] = value.trim().trimEnd('/') }
    suspend fun setApiKey(value: String) = edit { it[K.apiKey] = value.trim() }
    suspend fun setSyncOnLaunch(value: Boolean) = edit { it[K.syncOnLaunch] = value }
    suspend fun setUseImageProxy(value: Boolean) = edit { it[K.useImageProxy] = value }
    suspend fun setReaderMode(value: ReaderMode) = edit { it[K.readerMode] = value.name }
    suspend fun setVolumeKeyPaging(value: Boolean) = edit { it[K.volumeKeyPaging] = value }
    suspend fun setKeepScreenOn(value: Boolean) = edit { it[K.keepScreenOn] = value }
    suspend fun setWifiOnly(value: Boolean) = edit { it[K.wifiOnly] = value }
    suspend fun setAmoled(value: Boolean) = edit { it[K.amoled] = value }
    suspend fun setSeeded() = edit { it[K.seeded] = true }

    suspend fun setLastSync(at: Long, message: String) = edit {
        it[K.lastSyncAt] = at
        it[K.lastSyncMessage] = message
    }
}
