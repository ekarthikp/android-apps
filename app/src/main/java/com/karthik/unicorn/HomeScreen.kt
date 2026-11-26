@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private class HomeTile(val label: String, val icon: ImageVector, val color: Color, val onClick: () -> Unit)

@Composable
fun HomeScreen(vm: ExplorerViewModel, openDrawer: () -> Unit) {
    val access by Access.state.collectAsStateWithLifecycle()
    val primary = Fs.primaryRoot()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Unicorn Explorer", fontSize = 20.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = openDrawer) { Icon(Icons.Default.Menu, contentDescription = "Menu") } },
                actions = {
                    IconButton(onClick = {
                        vm.browsePath(primary)
                        vm.openSearch(vm.current)
                        vm.setSearchEverywhere(vm.current, true)
                    }) { Icon(Icons.Default.Search, contentDescription = "Search everywhere") }
                    IconButton(onClick = { vm.go(Dest.Settings) }) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                },
                colors = barColors(),
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)) {
            for (v in vm.volumes) {
                item(key = "vol:" + v.path) {
                    StorageCard(v, onBrowse = { vm.browsePath(v.path) }, onMap = { vm.go(Dest.Analyzer(v.path)) })
                }
            }

            item(key = "library") {
                SectionTitle("Library")
                TileGrid(
                    listOf(
                        HomeTile("Images", Ic.Image, kindColor(FileKind.IMAGE)) { vm.browse(Loc.Cat(Category.IMAGES)) },
                        HomeTile("Videos", Ic.Video, kindColor(FileKind.VIDEO)) { vm.browse(Loc.Cat(Category.VIDEOS)) },
                        HomeTile("Music", Ic.Music, kindColor(FileKind.AUDIO)) { vm.browse(Loc.Cat(Category.AUDIO)) },
                        HomeTile("Documents", Ic.Doc, kindColor(FileKind.DOC)) { vm.browse(Loc.Cat(Category.DOCS)) },
                        HomeTile("APKs", Ic.Android, kindColor(FileKind.APK)) { vm.browse(Loc.Cat(Category.APKS)) },
                        HomeTile("Archives", Ic.Archive, kindColor(FileKind.ARCHIVE)) { vm.browse(Loc.Cat(Category.ARCHIVES)) },
                        HomeTile("Downloads", Ic.Download, Color(0xFF29B6F6)) { vm.browsePath(joinPath(primary, "Download")) },
                        HomeTile("Timeline", Ic.History, Color(0xFFFFB300)) { vm.browse(Loc.Cat(Category.RECENT)) },
                    )
                )
            }

            item(key = "tools") {
                SectionTitle("Tools")
                TileGrid(
                    listOf(
                        HomeTile("Apps & data", Ic.Apps, Color(0xFF7CB342)) { vm.go(Dest.Apps) },
                        HomeTile("Storage map", Ic.Chart, Color(0xFF42A5F5)) { vm.go(Dest.Analyzer(primary)) },
                        HomeTile("Clean up", Ic.Broom, Color(0xFF26A69A)) { vm.go(Dest.Cleaner) },
                        HomeTile("Vault", Icons.Default.Lock, Color(0xFFEF5350)) { vm.go(Dest.Vault) },
                        HomeTile("Ask Gemma", Ic.Sparkle, Color(0xFFEC4899)) { vm.go(Dest.Ai(null)) },
                        HomeTile("Recycle bin", Ic.History, Color(0xFF8D6E63)) { vm.go(Dest.Trash) },
                        HomeTile("App data", Ic.Android, Color(0xFFAB47BC)) { vm.browsePath(joinPath(primary, "Android/data")) },
                        HomeTile("Ask Claude", Ic.Swap, Color(0xFFFB8C00)) { vm.go(Dest.Claude(joinPath(primary, "Download"))) },
                    )
                )
            }

            if (Store.savedSearches.isNotEmpty()) {
                item(key = "smart") {
                    SectionTitle("Smart folders")
                    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (s in Store.savedSearches) {
                            InputChip(
                                selected = false,
                                onClick = { vm.browse(Loc.Smart(s)) },
                                label = { Text(s.name) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.Close, contentDescription = "Remove " + s.name,
                                        modifier = Modifier.size(16.dp).clickable { Store.removeSavedSearch(s.name) },
                                    )
                                },
                            )
                        }
                    }
                }
            }

            val tagCounts = Store.tags.values.groupingBy { it }.eachCount()
            if (tagCounts.isNotEmpty()) {
                item(key = "tags") {
                    SectionTitle("Tags")
                    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in TagColors.indices) {
                            val n = tagCounts[i] ?: continue
                            AssistChip(
                                onClick = { vm.browse(Loc.Tagged(i)) },
                                label = { Text(TagNames[i] + "  " + n) },
                                leadingIcon = { TagDot(i) },
                            )
                        }
                    }
                }
            }

            if (Store.bookmarks.isNotEmpty()) {
                item(key = "favs") { SectionTitle("Favourites") }
                for (b in Store.bookmarks) {
                    item(key = "fav:$b") {
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.browsePath(b) }.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Star, contentDescription = null, tint = LocalExtra.current.accent)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(nameOf(b), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                                Text(parentOf(b), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { Store.toggleBookmark(b) }) {
                                Icon(Icons.Default.Close, contentDescription = "Remove favourite", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            item(key = "access") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 22.dp),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Ic.Android, contentDescription = null, tint = if (access.ready) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            if (access.ready) {
                                Text("App data access is on (" + access.mode.label + ")", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("Android/data, Android/obb and app folders are open to you.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Text("See inside every app's data", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("Android hides Android/data from file managers. Shizuku or root opens it.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (!access.ready) TextButton(onClick = { vm.go(Dest.Settings) }) { Text("Set up") }
                    }
                }
            }

            item(key = "privacy") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 22.dp, start = 24.dp, end = 24.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Ic.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "No internet permission. No ads. No trackers.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageCard(v: Volume, onBrowse: () -> Unit, onMap: () -> Unit) {
    val accent = LocalExtra.current.accent
    val track = MaterialTheme.colorScheme.outlineVariant
    val frac = if (v.total > 0) (v.used.toFloat() / v.total.toFloat()).coerceIn(0f, 1f) else 0f
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onBrowse),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(76.dp)) {
                    val w = 8.dp.toPx()
                    val inset = w / 2f
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                    val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                    drawArc(color = track, startAngle = -90f, sweepAngle = 360f, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(width = w, cap = StrokeCap.Round))
                    drawArc(color = accent, startAngle = -90f, sweepAngle = 360f * frac, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(width = w, cap = StrokeCap.Round))
                }
                Text("" + (frac * 100).toInt() + "%", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (v.removable) Ic.SdCard else Ic.Phone, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(v.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                Text(formatSize(v.used) + " used of " + formatSize(v.total), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatSize(v.free) + " free", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Row {
                    TextButton(onClick = onBrowse, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Browse") }
                    TextButton(onClick = onMap, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Storage map") }
                }
            }
        }
    }
}

@Composable
private fun TileGrid(tiles: List<HomeTile>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        for (row in tiles.chunked(4)) {
            Row(Modifier.fillMaxWidth()) {
                for (t in row) {
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClick = t.onClick).padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val vivid = Store.settings.colorful
                        val bg = if (vivid) t.color.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerHigh
                        val tint = if (vivid) t.color else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
                        Box(Modifier.size(54.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
                            Icon(t.icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(t.label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onBackground)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
