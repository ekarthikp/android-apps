@file:OptIn(ExperimentalMaterial3Api::class)

package com.mangazone.reader.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mangazone.reader.R
import com.mangazone.reader.data.connector.formatNumber
import com.mangazone.reader.data.db.ChapterEntity
import com.mangazone.reader.data.download.DownloadState
import com.mangazone.reader.data.model.effectiveReferer
import com.mangazone.reader.data.repo.toConfig
import com.mangazone.reader.ui.components.ConfirmDialog
import com.mangazone.reader.ui.components.CoverImage
import com.mangazone.reader.ui.components.EmptyState
import com.mangazone.reader.ui.components.ErrorCard
import com.mangazone.reader.ui.components.Pill
import com.mangazone.reader.ui.components.SectionTitle
import com.mangazone.reader.ui.components.openInBrowser
import com.mangazone.reader.ui.components.relativeTime
import com.mangazone.reader.ui.theme.MZ

@Composable
fun DetailScreen(
    onBack: () -> Unit,
    onRead: (mangaId: String, chapterId: String) -> Unit,
    vm: DetailViewModel = viewModel(),
) {
    val manga by vm.manga.collectAsStateWithLifecycle()
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val source by vm.source.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var menuOpen by remember { mutableStateOf(false) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var synopsisExpanded by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var chapterToDelete by remember { mutableStateOf<ChapterEntity?>(null) }

    val referer = remember(source) { source?.toConfig()?.effectiveReferer() }
    val chaptersAsc = remember(chapters) { chapters.sortedBy { it.sortKey } }
    val shown = remember(chapters, newestFirst) { if (newestFirst) chapters else chaptersAsc }
    val target = remember(chaptersAsc, progress) { vm.continueTarget(chaptersAsc, progress) }
    val downloadedCount = remember(chapters) { chapters.count { it.isDownloaded } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(manga?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (refreshing) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        IconButton(onClick = { vm.refresh() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                        }
                    }
                    val web = manga?.webUrl
                    if (web != null && web.startsWith("http")) {
                        IconButton(onClick = { openInBrowser(context, web) }) {
                            Icon(painterResource(R.drawable.ic_external), contentDescription = "Open in browser")
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Download all chapters") }, onClick = {
                                menuOpen = false
                                vm.downloadAll(unreadOnly = false)
                            })
                            DropdownMenuItem(text = { Text("Download unread") }, onClick = {
                                menuOpen = false
                                vm.downloadAll(unreadOnly = true)
                            })
                            DropdownMenuItem(text = { Text("Mark all read") }, onClick = {
                                menuOpen = false
                                vm.markAllRead(true)
                            })
                            DropdownMenuItem(text = { Text("Mark all unread") }, onClick = {
                                menuOpen = false
                                vm.markAllRead(false)
                            })
                            if (downloadedCount > 0) {
                                DropdownMenuItem(text = { Text("Delete downloads") }, onClick = {
                                    menuOpen = false
                                    confirmDeleteAll = true
                                })
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        val m = manga
        if (m == null) {
            Box(
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item(key = "header") {
                Row(Modifier.padding(16.dp)) {
                    CoverImage(
                        url = m.coverUrl,
                        referer = referer,
                        title = m.title,
                        modifier = Modifier
                            .width(124.dp)
                            .aspectRatio(3f / 4f),
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(m.title, style = MaterialTheme.typography.titleLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            source?.let { Pill(it.name, MZ.Cyan) }
                            m.status?.takeIf { it.isNotBlank() }?.let { Pill(it.take(24), MZ.Emerald) }
                        }
                        Text(
                            buildString {
                                append("${chapters.size} chapters")
                                if (downloadedCount > 0) append(" · $downloadedCount offline")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "actions") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(onClick = { vm.toggleBookmark() }) {
                        Icon(
                            painterResource(if (m.isBookmarked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (m.isBookmarked) "Bookmarked" else "Bookmark")
                    }
                    Button(
                        onClick = { target?.let { onRead(m.id, it.id) } },
                        enabled = target != null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        val label = when {
                            target == null -> "No chapters yet"
                            progress?.lastChapterId == target.id -> "Continue"
                            chaptersAsc.any { it.isRead } -> "Next chapter"
                            else -> "Start reading"
                        }
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val synopsis = m.synopsis
            if (!synopsis.isNullOrBlank()) {
                item(key = "synopsis") {
                    Text(
                        synopsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (synopsisExpanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { synopsisExpanded = !synopsisExpanded }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
            val err = error
            if (err != null) {
                item(key = "error") {
                    ErrorCard(err, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), onRetry = { vm.refresh() })
                }
            }
            item(key = "chapters-header") {
                SectionTitle(
                    "${chapters.size} chapters",
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    TextButton(onClick = { newestFirst = !newestFirst }) {
                        Text(if (newestFirst) "Newest first" else "Oldest first")
                    }
                }
            }
            if (chapters.isEmpty()) {
                item(key = "chapters-empty") {
                    if (refreshing) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }
                    } else {
                        EmptyState(
                            title = "No chapters found",
                            message = "The source returned no chapters for this title. Refresh, or check the chapter selectors of the source.",
                        )
                    }
                }
            }
            items(shown, key = { it.id }) { ch ->
                ChapterRow(
                    chapter = ch,
                    isCurrent = progress?.lastChapterId == ch.id,
                    page = if (progress?.lastChapterId == ch.id) progress?.lastPageIndex else null,
                    download = downloads[ch.id],
                    onClick = { onRead(m.id, ch.id) },
                    onToggleRead = { vm.setRead(ch, !ch.isRead) },
                    onDownload = { vm.download(ch) },
                    onDelete = { chapterToDelete = ch },
                    onCancel = { vm.deleteDownload(ch) },
                )
                HorizontalDivider(
                    Modifier.padding(start = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
    }

    if (confirmDeleteAll) {
        ConfirmDialog(
            title = "Delete downloads?",
            message = "All downloaded chapters of this title will be removed from the phone.",
            confirmLabel = "Delete",
            onConfirm = { vm.deleteAllDownloads() },
            onDismiss = { confirmDeleteAll = false },
        )
    }
    chapterToDelete?.let { ch ->
        ConfirmDialog(
            title = "Delete download?",
            message = "Remove the offline copy of “${ch.title}”?",
            confirmLabel = "Delete",
            onConfirm = { vm.deleteDownload(ch) },
            onDismiss = { chapterToDelete = null },
        )
    }
}

@Composable
private fun ChapterRow(
    chapter: ChapterEntity,
    isCurrent: Boolean,
    page: Int?,
    download: DownloadState?,
    onClick: () -> Unit,
    onToggleRead: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                chapter.title,
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    isCurrent -> MZ.Rose
                    chapter.isRead -> muted.copy(alpha = 0.6f)
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val parts = buildList {
                if (chapter.chapterNum >= 0 && !chapter.title.contains(formatNumber(chapter.chapterNum))) {
                    add("Ch. ${formatNumber(chapter.chapterNum)}")
                }
                chapter.uploadDate?.let { add(relativeTime(it)) }
                if (page != null) add("page ${page + 1}")
                when (download) {
                    is DownloadState.Running -> add(if (download.total > 0) "downloading ${download.done}/${download.total}" else "downloading")
                    DownloadState.Queued -> add("queued")
                    is DownloadState.Failed -> add("download failed: ${download.message}")
                    null -> Unit
                }
            }
            if (parts.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    parts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (download is DownloadState.Failed) MaterialTheme.colorScheme.error else muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onToggleRead) {
            Icon(
                Icons.Filled.Done,
                contentDescription = if (chapter.isRead) "Mark unread" else "Mark read",
                tint = if (chapter.isRead) MZ.Emerald else muted.copy(alpha = 0.45f),
            )
        }
        when {
            chapter.isDownloaded -> IconButton(onClick = onDelete) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Downloaded. Tap to delete", tint = MZ.Emerald)
            }
            download is DownloadState.Running -> IconButton(onClick = onCancel) {
                if (download.total > 0) {
                    CircularProgressIndicator(
                        progress = { download.done.toFloat() / download.total },
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                    )
                } else {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                }
            }
            download == DownloadState.Queued -> IconButton(onClick = onCancel) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = muted)
            }
            download is DownloadState.Failed -> IconButton(onClick = onDownload) {
                Icon(Icons.Filled.Warning, contentDescription = "Retry download", tint = MaterialTheme.colorScheme.error)
            }
            else -> IconButton(onClick = onDownload) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = "Download chapter", tint = muted)
            }
        }
    }
}
