package com.mangazone.reader.ui.detail

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.data.db.ChapterEntity
import com.mangazone.reader.data.db.MangaEntity
import com.mangazone.reader.data.db.ReadingProgressEntity
import com.mangazone.reader.data.db.SourceEntity
import com.mangazone.reader.data.download.DownloadState
import com.mangazone.reader.data.download.Downloads
import com.mangazone.reader.data.net.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DetailViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val c = (app as MangaZoneApp).container
    val mangaId: String = handle.get<String>("mangaId").orEmpty()

    val manga: StateFlow<MangaEntity?> = c.db.mangaDao().observe(mangaId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val chapters: StateFlow<List<ChapterEntity>> = c.db.chapterDao().observeForManga(mangaId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val progress: StateFlow<ReadingProgressEntity?> = c.db.progressDao().observe(mangaId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val downloads: StateFlow<Map<String, DownloadState>> = Downloads.observeManga(app, mangaId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val source: StateFlow<SourceEntity?> = manga
        .map { it?.sourceId }
        .distinctUntilChanged()
        .map { id -> id?.let { c.sources.entity(it) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            _error.value = null
            try {
                c.manga.refreshDetails(mangaId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.friendlyMessage()
            } finally {
                _refreshing.value = false
            }
        }
    }

    fun toggleBookmark() {
        val m = manga.value ?: return
        viewModelScope.launch { c.manga.setBookmarked(mangaId, !m.isBookmarked) }
    }

    fun download(chapter: ChapterEntity) {
        viewModelScope.launch { c.manga.download(mangaId, listOf(chapter.id)) }
    }

    fun downloadAll(unreadOnly: Boolean) {
        val ids = chapters.value
            .filter { !it.isDownloaded && (!unreadOnly || !it.isRead) }
            .sortedBy { it.sortKey }
            .map { it.id }
        viewModelScope.launch { c.manga.download(mangaId, ids) }
    }

    fun deleteDownload(chapter: ChapterEntity) {
        viewModelScope.launch { c.manga.deleteDownload(mangaId, chapter.id) }
    }

    fun deleteAllDownloads() {
        viewModelScope.launch { c.manga.deleteAllDownloads(mangaId) }
    }

    fun setRead(chapter: ChapterEntity, read: Boolean) {
        viewModelScope.launch { c.manga.setRead(chapter.id, read) }
    }

    fun markAllRead(read: Boolean) {
        viewModelScope.launch { c.manga.setAllRead(mangaId, read) }
    }

    fun continueTarget(chaptersAsc: List<ChapterEntity>, progress: ReadingProgressEntity?): ChapterEntity? =
        c.manga.continueTarget(chaptersAsc, progress)
}
