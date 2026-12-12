package com.mangazone.reader.ui.discover

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.data.db.HistoryItem
import com.mangazone.reader.data.db.SourceEntity
import com.mangazone.reader.data.model.MangaSummary
import com.mangazone.reader.data.model.SourceConfig
import com.mangazone.reader.data.model.effectiveReferer
import com.mangazone.reader.data.net.friendlyMessage
import com.mangazone.reader.data.repo.toConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

const val ALL_SOURCES = "__all__"

data class DiscoverItem(val summary: MangaSummary, val sourceName: String, val referer: String) {
    val key: String get() = summary.sourceId + "|" + summary.key
}

data class DiscoverUiState(
    val sources: List<SourceEntity> = emptyList(),
    val sourcesLoaded: Boolean = false,
    val selected: String = ALL_SOURCES,
    val query: String = "",
    val activeQuery: String = "",
    val items: List<DiscoverItem> = emptyList(),
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val canLoadMore: Boolean = false,
    val errors: List<String> = emptyList(),
)

class DiscoverViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as MangaZoneApp).container

    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state.asStateFlow()

    val history: StateFlow<List<HistoryItem>> = c.db.mangaDao().observeHistory(12)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Referer per source id, for covers of titles from any source (enabled or not). */
    val referers: StateFlow<Map<String, String>> = c.sources.observeSources()
        .map { list -> list.associate { it.id to it.toConfig().effectiveReferer() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private var configs: Map<String, SourceConfig> = emptyMap()
    private val nextPage = mutableMapOf<String, Int>()
    private val hasMore = mutableMapOf<String, Boolean>()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            c.sources.observeSources()
                .map { list -> list.filter { it.enabled } }
                .distinctUntilChanged()
                .collect { enabled ->
                    // On first launch the starter source is still being written; wait for it.
                    if (enabled.isEmpty() && !_state.value.sourcesLoaded && !c.settings.current().seeded) return@collect
                    configs = enabled.associate { it.id to it.toConfig() }
                    val prev = _state.value
                    val selected = if (prev.selected == ALL_SOURCES || enabled.any { it.id == prev.selected }) {
                        prev.selected
                    } else {
                        ALL_SOURCES
                    }
                    val changed = !prev.sourcesLoaded ||
                        prev.sources.map { it.id to it.configJson } != enabled.map { it.id to it.configJson }
                    _state.update { it.copy(sources = enabled, sourcesLoaded = true, selected = selected) }
                    if (changed) reload()
                }
        }
    }

    fun select(sourceId: String) {
        if (_state.value.selected == sourceId) return
        _state.update { it.copy(selected = sourceId) }
        reload()
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun submitSearch() {
        val q = _state.value.query.trim()
        _state.update { it.copy(activeQuery = q) }
        reload()
    }

    fun clearSearch() {
        _state.update { it.copy(query = "", activeQuery = "") }
        reload()
    }

    private fun targets(): List<String> {
        val s = _state.value
        return if (s.selected == ALL_SOURCES) s.sources.map { it.id } else s.sources.filter { it.id == s.selected }.map { it.id }
    }

    fun reload() {
        loadJob?.cancel()
        nextPage.clear()
        hasMore.clear()
        val targets = targets()
        if (targets.isEmpty()) {
            _state.update { it.copy(items = emptyList(), loading = false, loadingMore = false, canLoadMore = false, errors = emptyList()) }
            return
        }
        val query = _state.value.activeQuery
        _state.update { it.copy(loading = true, loadingMore = false, items = emptyList(), errors = emptyList(), canLoadMore = false) }
        loadJob = viewModelScope.launch {
            val batches = fetch(targets, query) { 1 }
            val merged = roundRobin(batches.map { it.items })
            _state.update {
                it.copy(
                    loading = false,
                    items = merged.distinctBy { item -> item.key },
                    errors = batches.mapNotNull { b -> b.error },
                    canLoadMore = hasMore.values.any { v -> v },
                )
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || !s.canLoadMore) return
        val targets = targets().filter { hasMore[it] == true }
        if (targets.isEmpty()) return
        val query = s.activeQuery
        _state.update { it.copy(loadingMore = true) }
        loadJob = viewModelScope.launch {
            val batches = fetch(targets, query) { id -> nextPage[id] ?: 2 }
            val merged = roundRobin(batches.map { it.items })
            _state.update {
                it.copy(
                    loadingMore = false,
                    items = (it.items + merged).distinctBy { item -> item.key },
                    errors = batches.mapNotNull { b -> b.error },
                    canLoadMore = hasMore.values.any { v -> v },
                )
            }
        }
    }

    /** Creates the Room row for a listing item and returns its id for navigation. */
    suspend fun open(item: DiscoverItem): String = c.manga.ensureManga(item.summary)

    private class Batch(val items: List<DiscoverItem>, val error: String?)

    private suspend fun fetch(targets: List<String>, query: String, pageFor: (String) -> Int): List<Batch> =
        coroutineScope {
            targets.map { id ->
                async {
                    val page = pageFor(id)
                    val cfg = configs[id]
                    val name = cfg?.name ?: id
                    try {
                        val result = c.manga.browse(id, query, page)
                        nextPage[id] = page + 1
                        hasMore[id] = result.hasMore
                        val referer = cfg?.effectiveReferer().orEmpty()
                        Batch(result.items.map { DiscoverItem(it, name, referer) }, null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        hasMore[id] = false
                        Batch(emptyList(), "$name: ${e.friendlyMessage()}")
                    }
                }
            }.awaitAll()
        }

    private fun <T> roundRobin(lists: List<List<T>>): List<T> {
        val out = ArrayList<T>()
        var i = 0
        while (true) {
            var any = false
            for (l in lists) {
                if (i < l.size) {
                    out += l[i]
                    any = true
                }
            }
            if (!any) break
            i++
        }
        return out
    }
}
