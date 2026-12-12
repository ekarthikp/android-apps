package com.mangazone.reader

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.mangazone.reader.data.db.MangaZoneDatabase
import com.mangazone.reader.data.net.Http
import com.mangazone.reader.data.repo.MangaRepository
import com.mangazone.reader.data.repo.SettingsRepository
import com.mangazone.reader.data.repo.SourceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hand-wired dependencies shared by screens and the download worker. */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val db: MangaZoneDatabase = MangaZoneDatabase.build(app)
    val settings = SettingsRepository(app)
    val http = Http(app)
    val sources = SourceRepository(app, db, http, settings)
    val manga = MangaRepository(app, db, http, sources, settings)
}

class MangaZoneApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch {
            runCatching { container.sources.seedIfNeeded() }
            val s = runCatching { container.settings.current() }.getOrNull() ?: return@launch
            if (s.syncOnLaunch && s.hasBackend) {
                // "Sync APK" step: pull the latest website registry on every launch.
                runCatching { container.sources.syncFromBackend() }
            }
        }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { container.http.imageClient }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(400L * 1024 * 1024)
                .build()
        }
        .respectCacheHeaders(false)
        .crossfade(true)
        .build()
}
