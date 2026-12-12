package com.mangazone.reader.ui.reader

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.data.db.ChapterEntity
import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.PageRef
import com.mangazone.reader.data.model.effectiveReferer
import com.mangazone.reader.data.net.friendlyMessage
import com.mangazone.reader.data.repo.AppSettings
import com.mangazone.reader.data.repo.ReaderMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Volume keys reach the activity, not Compose; the activity forwards them here while a reader is open. */
object ReaderKeys {
    @Volatile
    var enabled: Boolean = false
    val events = MutableSharedFlow<Int>(extraBufferCapacity = 8)
}

data class ReaderUi(
    val loading: Boolean = true,
    val error: String? = null,
    val mangaTitle: String = "",
    val chapter: ChapterEntity? = null,
    val pages: List<PageRef> = emptyList(),
    val startPage: Int = 0,
    val startOffset: Int = 0,
    val currentPage: Int = 0,
    val prev: ChapterEntity? = null,
    val next: ChapterEntity? = null,
    val referer: String? = null,
    val mode: ReaderMode = ReaderMode.WEBTOON,
    /** Bumped whenever the reader must rebuild its list / pager state. */
    val session: Int = 0,
)

class ReaderViewModel(app: Application, private val handle: SavedStateHandle) : AndroidViewModel(app) {
    private val c = (app as MangaZoneApp).container
    private val mangaId: String = handle.get<String>("mangaId").orEmpty()
    private val startChapterId: String = handle.get<String>("chapterId").orEmpty()

    val settings: StateFlow<AppSettings> = c.settings.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _ui = MutableStateFlow(ReaderUi())
    val ui: StateFlow<ReaderUi> = _ui.asStateFlow()

    private var saveJob: Job? = null
    private var loadJob: Job? = null
    private var lastPosition: Pair<Int, Int>? = null
    private val markedRead = mutableSetOf<String>()

    init {
        val restored = handle.get<String>(KEY_CURRENT) ?: startChapterId
        loadJob = viewModelScope.launch { load(restored, useSavedProgress = true, forceRefresh = false) }
    }

    private suspend fun load(chapterId: String, useSavedProgress: Boolean, forceRefresh: Boolean) {
        _ui.update { it.copy(loading = true, error = null) }
        try {
            val manga = c.db.mangaDao().get(mangaId) ?: throw ConnectorException("This title is no longer in the library")
            val chaptersAsc = c.manga.chaptersAsc(mangaId)
            val chapter = chaptersAsc.firstOrNull { it.id == chapterId }
                ?: throw ConnectorException("This chapter is no longer available. Refresh the title and try again.")
            val config = c.sources.config(manga.sourceId)
            val pages = c.manga.pagesFor(manga, chapter, forceRefresh)
            val saved = if (useSavedProgress) c.db.progressDao().get(mangaId) else null
            val resume = saved != null && saved.lastChapterId == chapter.id
            val startPage = if (resume) saved!!.lastPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)) else 0
            val startOffset = if (resume) saved!!.scrollOffsetPx else 0
            val index = chaptersAsc.indexOfFirst { it.id == chapter.id }
            val mode = ReaderMode.from(manga.readerMode) ?: c.settings.current().readerMode
            handle[KEY_CURRENT] = chapter.id
            lastPosition = startPage to startOffset
            _ui.update {
                it.copy(
                    loading = false,
                    error = null,
                    mangaTitle = manga.title,
                    chapter = chapter,
                    pages = pages,
                    startPage = startPage,
                    startOffset = startOffset,
                    currentPage = startPage,
                    prev = chaptersAsc.getOrNull(index - 1),
                    next = if (index >= 0) chaptersAsc.getOrNull(index + 1) else null,
                    referer = config?.effectiveReferer(),
                    mode = mode,
                    session = it.session + 1,
                )
            }
            c.manga.saveProgress(mangaId, chapter.id, startPage, startOffset)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
        }
    }

    fun onPosition(page: Int, offset: Int) {
        val state = _ui.value
        val chapter = state.chapter ?: return
        if (state.pages.isEmpty()) return
        val p = page.coerceIn(0, state.pages.size - 1)
        if (p != state.currentPage) _ui.update { it.copy(currentPage = p) }
        lastPosition = p to offset
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(600)
            c.manga.saveProgress(mangaId, chapter.id, p, offset)
        }
        if (p >= state.pages.size - 1) markRead()
    }

    fun markRead() {
        val chapter = _ui.value.chapter ?: return
        if (chapter.isRead || !markedRead.add(chapter.id)) return
        viewModelScope.launch { c.manga.setRead(chapter.id, true) }
    }

    fun openChapter(chapterId: String) {
        saveNow()
        loadJob?.cancel()
        loadJob = viewModelScope.launch { load(chapterId, useSavedProgress = false, forceRefresh = false) }
    }

    fun goNext() {
        _ui.value.next?.let { openChapter(it.id) }
    }

    fun goPrev() {
        _ui.value.prev?.let { openChapter(it.id) }
    }

    fun retry(forceRefresh: Boolean) {
        val id = handle.get<String>(KEY_CURRENT) ?: startChapterId
        loadJob?.cancel()
        loadJob = viewModelScope.launch { load(id, useSavedProgress = true, forceRefresh = forceRefresh) }
    }

    fun cycleMode(): ReaderMode {
        val next = when (_ui.value.mode) {
            ReaderMode.WEBTOON -> ReaderMode.PAGED_LTR
            ReaderMode.PAGED_LTR -> ReaderMode.PAGED_RTL
            ReaderMode.PAGED_RTL -> ReaderMode.WEBTOON
        }
        _ui.update { it.copy(mode = next, startPage = it.currentPage, startOffset = 0, session = it.session + 1) }
        viewModelScope.launch { c.manga.setReaderMode(mangaId, next) }
        return next
    }

    private fun saveNow() {
        val chapter = _ui.value.chapter ?: return
        val (page, offset) = lastPosition ?: return
        c.appScope.launch { c.manga.saveProgress(mangaId, chapter.id, page, offset) }
    }

    override fun onCleared() {
        saveNow()
        super.onCleared()
    }

    private companion object {
        const val KEY_CURRENT = "current_chapter_id"
    }
}
