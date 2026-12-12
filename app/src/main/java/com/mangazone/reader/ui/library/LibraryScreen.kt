@file:OptIn(ExperimentalMaterial3Api::class)

package com.mangazone.reader.ui.library

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.data.db.HistoryItem
import com.mangazone.reader.data.db.MangaWithSource
import com.mangazone.reader.data.model.effectiveReferer
import com.mangazone.reader.data.repo.toConfig
import com.mangazone.reader.ui.components.ConfirmDialog
import com.mangazone.reader.ui.components.CoverImage
import com.mangazone.reader.ui.components.EmptyState
import com.mangazone.reader.ui.components.MangaCard
import com.mangazone.reader.ui.components.gridColumnsFor
import com.mangazone.reader.ui.components.relativeTime
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as MangaZoneApp).container

    val bookmarks: StateFlow<List<MangaWithSource>> = c.db.mangaDao().observeBookmarked()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val history: StateFlow<List<HistoryItem>> = c.db.mangaDao().observeHistory(300)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val downloaded: StateFlow<List<MangaWithSource>> = c.db.mangaDao().observeDownloaded()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val referers: StateFlow<Map<String, String>> = c.sources.observeSources()
        .map { list -> list.associate { it.id to it.toConfig().effectiveReferer() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun clearHistory() {
        viewModelScope.launch { c.manga.clearHistory() }
    }
}

private enum class LibraryTab(val label: String) { BOOKMARKS("Bookmarked"), HISTORY("History"), DOWNLOADS("Downloaded") }

@Composable
fun LibraryScreen(
    onOpenManga: (String) -> Unit,
    onResume: (mangaId: String, chapterId: String) -> Unit,
    vm: LibraryViewModel = viewModel(),
) {
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val downloaded by vm.downloaded.collectAsStateWithLifecycle()
    val referers by vm.referers.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(LibraryTab.BOOKMARKS) }
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Library") },
                actions = {
                    if (tab == LibraryTab.HISTORY && history.isNotEmpty()) {
                        IconButton(onClick = { confirmClear = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Clear history")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                items(LibraryTab.entries.toList(), key = { it.name }) { t ->
                    val count = when (t) {
                        LibraryTab.BOOKMARKS -> bookmarks.size
                        LibraryTab.HISTORY -> history.size
                        LibraryTab.DOWNLOADS -> downloaded.size
                    }
                    FilterChip(
                        selected = tab == t,
                        onClick = { tab = t },
                        label = { Text(if (count > 0) "${t.label} · $count" else t.label) },
                    )
                }
            }
            when (tab) {
                LibraryTab.BOOKMARKS -> MangaGrid(
                    items = bookmarks,
                    referers = referers,
                    emptyTitle = "No bookmarks yet",
                    emptyMessage = "Open a title and tap Bookmark to keep it here.",
                    onOpen = onOpenManga,
                )
                LibraryTab.DOWNLOADS -> MangaGrid(
                    items = downloaded,
                    referers = referers,
                    emptyTitle = "Nothing downloaded",
                    emptyMessage = "Download chapters from a title's page to read them offline.",
                    onOpen = onOpenManga,
                )
                LibraryTab.HISTORY -> HistoryList(history, referers, onResume, onOpenManga)
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "Clear reading history?",
            message = "Reading positions for every title will be forgotten. Bookmarks and downloads stay.",
            confirmLabel = "Clear",
            onConfirm = { vm.clearHistory() },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun MangaGrid(
    items: List<MangaWithSource>,
    referers: Map<String, String>,
    emptyTitle: String,
    emptyMessage: String,
    onOpen: (String) -> Unit,
) {
    if (items.isEmpty()) {
        EmptyState(title = emptyTitle, message = emptyMessage)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(gridColumnsFor(maxWidth)),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(items, key = { it.manga.id }) { m ->
                MangaCard(
                    title = m.manga.title,
                    coverUrl = m.manga.coverUrl,
                    referer = referers[m.manga.sourceId],
                    badge = m.sourceName,
                    onClick = { onOpen(m.manga.id) },
                )
            }
        }
    }
}

@Composable
private fun HistoryList(
    history: List<HistoryItem>,
    referers: Map<String, String>,
    onResume: (String, String) -> Unit,
    onOpen: (String) -> Unit,
) {
    if (history.isEmpty()) {
        EmptyState(title = "No history", message = "Titles you read show up here with your place saved.")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        items(history, key = { it.manga.id }) { h ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onResume(h.manga.id, h.lastChapterId) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(
                    url = h.manga.coverUrl,
                    referer = referers[h.manga.sourceId],
                    title = h.manga.title,
                    modifier = Modifier
                        .width(56.dp)
                        .aspectRatio(3f / 4f),
                    corner = 10.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        h.manga.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(h.chapterTitle, "page ${h.lastPageIndex + 1}").joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${h.sourceName} · ${relativeTime(h.updatedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = { onOpen(h.manga.id) }) {
                    Icon(Icons.Filled.Info, contentDescription = "Title details")
                }
            }
        }
    }
}
