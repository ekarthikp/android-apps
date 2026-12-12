@file:OptIn(ExperimentalMaterial3Api::class)

package com.mangazone.reader.ui.discover

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mangazone.reader.data.db.HistoryItem
import com.mangazone.reader.ui.components.BrandTitle
import com.mangazone.reader.ui.components.CoverImage
import com.mangazone.reader.ui.components.EmptyState
import com.mangazone.reader.ui.components.ErrorCard
import com.mangazone.reader.ui.components.MangaCard
import com.mangazone.reader.ui.components.SectionTitle
import com.mangazone.reader.ui.components.gridColumnsFor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun DiscoverScreen(
    onOpenManga: (String) -> Unit,
    onResume: (mangaId: String, chapterId: String) -> Unit,
    onOpenSources: () -> Unit,
    vm: DiscoverViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val referers by vm.referers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val gridState = rememberLazyGridState()

    LaunchedEffect(gridState) {
        snapshotFlow {
            val info = gridState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (last, total) -> if (total > 0 && last >= total - 4) vm.loadMore() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { BrandTitle() },
                actions = {
                    IconButton(onClick = { vm.reload() }) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            val columns = gridColumnsFor(maxWidth)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = gridState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                    val selectedName = state.sources.firstOrNull { it.id == state.selected }?.name
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = vm::onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(if (selectedName != null) "Search $selectedName" else "Search all sources") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = if (state.query.isNotEmpty() || state.activeQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = {
                                    vm.clearSearch()
                                    focus.clearFocus()
                                }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") }
                            }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            vm.submitSearch()
                            focus.clearFocus()
                        }),
                        shape = RoundedCornerShape(16.dp),
                    )
                }
                item(key = "chips", span = { GridItemSpan(maxLineSpan) }) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item(key = ALL_SOURCES) {
                            FilterChip(
                                selected = state.selected == ALL_SOURCES,
                                onClick = { vm.select(ALL_SOURCES) },
                                label = { Text("All sources") },
                            )
                        }
                        items(state.sources, key = { it.id }) { source ->
                            FilterChip(
                                selected = state.selected == source.id,
                                onClick = { vm.select(source.id) },
                                label = { Text(source.name, maxLines = 1) },
                            )
                        }
                    }
                }

                if (state.sourcesLoaded && state.sources.isEmpty()) {
                    item(key = "no-sources", span = { GridItemSpan(maxLineSpan) }) {
                        EmptyState(
                            title = "No sources enabled",
                            message = "Add a website, API or RSS feed, or enable one of your sources.",
                            actionLabel = "Manage sources",
                            onAction = onOpenSources,
                        )
                    }
                } else {
                    if (history.isNotEmpty() && state.activeQuery.isEmpty()) {
                        item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                            ContinueReadingRow(history, referers, onResume)
                        }
                    }
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                        SectionTitle(if (state.activeQuery.isEmpty()) "Latest" else "Results for “${state.activeQuery}”")
                    }
                    if (state.errors.isNotEmpty()) {
                        item(key = "errors", span = { GridItemSpan(maxLineSpan) }) {
                            ErrorCard(state.errors.joinToString("\n"), onRetry = { vm.reload() })
                        }
                    }
                    if (state.loading) {
                        item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(40.dp),
                                contentAlignment = Alignment.Center,
                            ) { CircularProgressIndicator() }
                        }
                    } else if (state.items.isEmpty() && state.errors.isEmpty()) {
                        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                            EmptyState(
                                title = if (state.activeQuery.isEmpty()) "Nothing here yet" else "No matches",
                                message = if (state.activeQuery.isEmpty()) {
                                    "These sources returned no titles. Pull a fresh list with refresh, or check the source in Sources."
                                } else {
                                    "Try another search or pick a different source."
                                },
                            )
                        }
                    }
                    items(state.items, key = { it.key }) { item ->
                        MangaCard(
                            title = item.summary.title,
                            coverUrl = item.summary.coverUrl,
                            referer = item.referer,
                            badge = if (state.selected == ALL_SOURCES) item.sourceName else null,
                            onClick = { scope.launch { onOpenManga(vm.open(item)) } },
                        )
                    }
                    if (state.loadingMore) {
                        item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) { CircularProgressIndicator() }
                        }
                    } else if (state.canLoadMore && state.items.isNotEmpty()) {
                        item(key = "load-more", span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                TextButton(onClick = { vm.loadMore() }) { Text("Load more") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueReadingRow(
    history: List<HistoryItem>,
    referers: Map<String, String>,
    onResume: (String, String) -> Unit,
) {
    Column {
        SectionTitle("Continue reading")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(history, key = { it.manga.id }) { h ->
                Column(
                    Modifier
                        .width(112.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onResume(h.manga.id, h.lastChapterId) },
                ) {
                    CoverImage(
                        url = h.manga.coverUrl,
                        referer = referers[h.manga.sourceId],
                        title = h.manga.title,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(3f / 4f),
                        corner = 14.dp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        h.manga.title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        h.chapterTitle ?: "Page ${h.lastPageIndex + 1}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
