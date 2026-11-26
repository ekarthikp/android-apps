@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class AppFilter(val label: String) { USER("User"), SYSTEM("System"), ALL("All") }

private enum class AppSort(val label: String) {
    NAME("Name"), SIZE("Size"), DATA("Data size"), UPDATED("Last updated"), INSTALLED("Installed")
}

/** App manager: every installed app, its sizes, and every place it keeps data. */
@Composable
fun AppsScreen(onBack: () -> Unit, onBrowse: (String) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    var apps: List<AppEntry>? by remember { mutableStateOf<List<AppEntry>?>(null) }
    var sizes: Map<String, AppSizes> by remember { mutableStateOf<Map<String, AppSizes>>(emptyMap()) }
    var sizesLoading: Boolean by remember { mutableStateOf(false) }
    var usage: Boolean by remember { mutableStateOf(Apps.hasUsageAccess(ctx)) }
    var reloadTick: Int by remember { mutableIntStateOf(0) }
    var refreshOnResume: Boolean by remember { mutableStateOf(false) }

    var query: String by remember { mutableStateOf("") }
    var filter: AppFilter by remember { mutableStateOf(AppFilter.USER) }
    var sort: AppSort by remember { mutableStateOf(AppSort.NAME) }
    var sortMenu: Boolean by remember { mutableStateOf(false) }
    var tab: Int by remember { mutableIntStateOf(0) }
    var selected: AppEntry? by remember { mutableStateOf<AppEntry?>(null) }

    val access by Access.state.collectAsState()
    val elevated = access.mode != AccessMode.NONE && access.ready

    // Re-check usage access (and reload after an uninstall) when the user comes back to the app.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                val now = Apps.hasUsageAccess(ctx)
                if (now != usage) usage = now
                if (refreshOnResume) {
                    refreshOnResume = false
                    reloadTick++
                }
                try { Access.refresh(ctx) } catch (t: Throwable) { }
            }
        }
        val lc: Lifecycle = owner.lifecycle
        lc.addObserver(obs)
        val detach: () -> Unit = { lc.removeObserver(obs) }
        onDispose { detach() }
    }

    LaunchedEffect(reloadTick) {
        val list = withContext(Dispatchers.IO) { try { Apps.load(ctx) } catch (t: Throwable) { emptyList() } }
        apps = list
        val sel = selected
        if (sel != null) selected = list.firstOrNull { it.pkg == sel.pkg }
    }

    LaunchedEffect(apps, usage) {
        val list = apps ?: return@LaunchedEffect
        if (!usage) return@LaunchedEffect
        sizesLoading = true
        withContext(Dispatchers.IO) {
            val job = this
            Apps.allSizes(ctx, list.map { it.pkg }, { job.isActive }) { batch ->
                scope.launch { sizes = batch }
            }
        }
        sizesLoading = false
    }

    val all = apps
    val shown: List<AppEntry> = remember(all, query, filter, sort, sizes) {
        if (all == null) emptyList() else {
            val q = query.trim().lowercase(Locale.ROOT)
            val f = all.filter { a ->
                val kindOk = when (filter) {
                    AppFilter.USER -> !a.system
                    AppFilter.SYSTEM -> a.system
                    AppFilter.ALL -> true
                }
                kindOk && (q.isEmpty() || a.label.lowercase(Locale.ROOT).contains(q) || a.pkg.lowercase(Locale.ROOT).contains(q))
            }
            val byName = Comparator<AppEntry> { x, y -> naturalCompare(x.label, y.label) }
            when (sort) {
                AppSort.NAME -> f.sortedWith(byName)
                AppSort.SIZE -> f.sortedWith(compareByDescending<AppEntry> { sizes[it.pkg]?.total ?: it.apkBytes }.then(byName))
                AppSort.DATA -> f.sortedWith(compareByDescending<AppEntry> { sizes[it.pkg]?.dataAndCache ?: -1L }.then(byName))
                AppSort.UPDATED -> f.sortedWith(compareByDescending<AppEntry> { it.lastUpdate }.then(byName))
                AppSort.INSTALLED -> f.sortedWith(compareByDescending<AppEntry> { it.firstInstall }.then(byName))
            }
        }
    }

    Scaffold(topBar = {
        UnicornTopBar(
            "Apps", onBack,
            subtitle = if (all == null) "Loading" else "${shown.size} of ${all.size} apps",
            actions = {
                Box {
                    IconButton(onClick = { sortMenu = true }) { Icon(Ic.Sort, contentDescription = "Sort") }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        for (s in AppSort.values()) {
                            DropdownMenuItem(
                                text = { Text(if (s == sort) s.label + "  ✓" else s.label) },
                                onClick = { sort = s; sortMenu = false },
                            )
                        }
                    }
                }
                IconButton(onClick = { apps = null; sizes = emptyMap(); reloadTick++ }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload")
                }
            },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (!elevated) {
                Banner(
                    "Turn on Shizuku or root in Settings to open Android/data and see every app's files.",
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search apps") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, contentDescription = "Clear") }
                    }
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in AppFilter.values()) {
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                }
                Spacer(Modifier.weight(1f))
                Text(
                    sort.label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically).clickable { sortMenu = true },
                )
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Apps") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Data") })
            }
            when {
                all == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("Reading installed apps", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                all.isEmpty() -> EmptyState(Ic.Apps, "No apps found", "The app list could not be read.")
                tab == 0 -> AppList(shown, sizes, query) { selected = it }
                else -> DataTab(shown, sizes, usage, sizesLoading, query, onGrant = {
                    if (!Apps.openUsageAccessSettings(ctx)) toast(ctx, "Could not open usage access settings")
                }) { selected = it }
            }
        }
    }

    val sel = selected
    if (sel != null) {
        AppSheet(
            app = sel,
            sizes = sizes[sel.pkg],
            usage = usage,
            elevated = elevated,
            onDismiss = { selected = null },
            onBrowse = { path -> selected = null; onBrowse(path) },
            onUninstalling = { refreshOnResume = true },
            onGrant = { if (!Apps.openUsageAccessSettings(ctx)) toast(ctx, "Could not open usage access settings") },
        )
    }
}

@Composable
private fun Banner(text: String, modifier: Modifier = Modifier) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ic.Shield, contentDescription = null, tint = LocalExtra.current.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun AppIcon(pkg: String, size: Dp = 42.dp) {
    val ctx = LocalContext.current.applicationContext
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bmp: ImageBitmap? by produceState<ImageBitmap?>(initialValue = null, pkg, px) {
        value = Apps.icon(ctx, pkg, px)?.asImageBitmap()
    }
    val b = bmp
    if (b != null) {
        Image(bitmap = b, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)))
    } else {
        FileIconBox(FileKind.APK, size)
    }
}

@Composable
private fun AppList(list: List<AppEntry>, sizes: Map<String, AppSizes>, query: String, onOpen: (AppEntry) -> Unit) {
    if (list.isEmpty()) {
        EmptyState(Ic.Apps, if (query.isBlank()) "No apps in this group" else "No apps match \"$query\"")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list.size, key = { list[it].pkg }) { i ->
            val a = list[i]
            val s = sizes[a.pkg]
            AppRow(a, onClick = { onOpen(a) }) {
                Text(
                    formatSize(s?.total ?: a.apkBytes), fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AppRow(a: AppEntry, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(a.pkg)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                a.label + if (!a.enabled) "  (disabled)" else "",
                maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (a.enabled) 1f else 0.6f),
            )
            Text(a.pkg, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
private fun DataTab(
    list: List<AppEntry>,
    sizes: Map<String, AppSizes>,
    usage: Boolean,
    loading: Boolean,
    query: String,
    onGrant: () -> Unit,
    onOpen: (AppEntry) -> Unit,
) {
    if (!usage) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Usage access needed", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Android only tells an app how much data and cache other apps hold when you allow usage access. " +
                            "Turn it on for Unicorn Explorer, then come back here. Nothing leaves your phone.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(onClick = onGrant) { Text("Allow usage access") }
                }
            }
        }
        return
    }
    val ranked: List<AppEntry> = remember(list, sizes) {
        list.filter { sizes[it.pkg] != null }.sortedByDescending { sizes[it.pkg]?.dataAndCache ?: 0L }
    }
    if (ranked.isEmpty()) {
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            EmptyState(Ic.Chart, if (query.isBlank()) "No sizes to show" else "No apps match \"$query\"")
        }
        return
    }
    val totalData = ranked.sumOf { sizes[it.pkg]?.data ?: 0L }
    val totalCache = ranked.sumOf { sizes[it.pkg]?.cache ?: 0L }
    val max = (sizes[ranked[0].pkg]?.dataAndCache ?: 1L).coerceAtLeast(1L)
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "total") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("App data on this phone", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatSize(totalData + totalCache), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.accent)
                    Text(
                        "Data ${formatSize(totalData)}  ·  Cache ${formatSize(totalCache)}  ·  ${ranked.size} apps" +
                            if (loading) "  ·  still counting" else "",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(ranked.size, key = { ranked[it].pkg }) { i ->
            val a = ranked[i]
            val s = sizes[a.pkg] ?: AppSizes(0, 0, 0)
            Column(Modifier.fillMaxWidth().clickable { onOpen(a) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.pkg, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                        Text(
                            "Data ${formatSize(s.data)}  ·  Cache ${formatSize(s.cache)}",
                            maxLines = 1, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(formatSize(s.dataAndCache), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(6.dp))
                val frac = (s.dataAndCache.toFloat() / max.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { frac },
                    color = LocalExtra.current.accent,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
        }
    }
}

@Composable
private fun AppSheet(
    app: AppEntry,
    sizes: AppSizes?,
    usage: Boolean,
    elevated: Boolean,
    onDismiss: () -> Unit,
    onBrowse: (String) -> Unit,
    onUninstalling: () -> Unit,
    onGrant: () -> Unit,
) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var busy: OpState? by remember { mutableStateOf<OpState?>(null) }
    var confirmUninstall: Boolean by remember { mutableStateOf(false) }

    val locations: List<DataLocation>? by produceState<List<DataLocation>?>(initialValue = null, app.pkg, elevated) {
        value = null
        value = withContext(Dispatchers.IO) {
            val job = this
            try { Apps.dataMap(ctx, app) { job.isActive } } catch (t: Throwable) { emptyList() }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "header") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(app.pkg, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(app.pkg, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOf(
                                if (app.versionName.isNotBlank()) "Version ${app.versionName}" else "Version code ${app.versionCode}",
                                "Target SDK ${app.targetSdk}",
                                if (app.system) "System app" else "User app",
                                if (!app.enabled) "Disabled" else "",
                            ).filter { it.isNotEmpty() }.joinToString("  ·  "),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "actions") {
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilledTonalButton(onClick = {
                        if (!Opener.launch(ctx, app.pkg)) toast(ctx, "This app has no screen to open")
                    }) { Text("Open") }
                    OutlinedButton(onClick = {
                        if (!Opener.appInfo(ctx, app.pkg)) toast(ctx, "Could not open app info")
                    }) { Text("App info") }
                    OutlinedButton(onClick = { confirmUninstall = true }) {
                        Text("Uninstall", color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedButton(enabled = busy == null, onClick = {
                        val total = app.apkBytes
                        busy = OpState("Backing up APK", app.label, 0, total)
                        scope.launch {
                            var done = 0L
                            val result = withContext(Dispatchers.IO) {
                                Apps.backupApk(app, OpCallbacks(onProgress = { _, d ->
                                    done += d
                                    val now = done
                                    scope.launch { busy = busy?.copy(done = now) }
                                }))
                            }
                            busy = null
                            toast(ctx, if (result != null) "Saved to $result" else "Could not back up this APK")
                        }
                    }) { Text("Back up APK") }
                    OutlinedButton(onClick = {
                        val paths = listOf(app.apkPath) + app.splitPaths
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { Opener.share(ctx, paths.filter { it.isNotEmpty() }) }
                            if (!ok) toast(ctx, "Could not share this APK")
                        }
                    }) { Text("Share APK") }
                }
            }
            item(key = "sizes") {
                SectionTitle("Size")
                if (sizes != null) {
                    SizeLine("App", sizes.app)
                    SizeLine("Data", sizes.data)
                    SizeLine("Cache", sizes.cache)
                    SizeLine("Total", sizes.total, bold = true)
                } else {
                    SizeLine("APK files", app.apkBytes)
                    if (!usage) {
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Allow usage access to see data and cache.", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onGrant) { Text("Allow") }
                        }
                    }
                }
                Text(
                    "Installed ${formatDate(app.firstInstall)}  ·  Updated ${formatDate(app.lastUpdate)}",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            item(key = "maptitle") { SectionTitle("Where its data is") }
            val locs = locations
            if (locs == null) {
                item(key = "maploading") {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Measuring folders", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else if (locs.isEmpty()) {
                item(key = "mapempty") {
                    Text(
                        "No data locations could be read.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else {
                items(locs.size, key = { "loc" + locs[it].path }) { i -> LocationRow(locs[i], onBrowse) }
            }
            val granted = app.permissions.filter { it.granted }
            val denied = app.permissions.filter { !it.granted }
            item(key = "permtitle") { SectionTitle("Permissions") }
            if (app.permissions.isEmpty()) {
                item(key = "permnone") {
                    Text(
                        "This app asks for no permissions.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            } else {
                item(key = "permgranted") { PermissionGroup("Granted (${granted.size})", granted) }
                item(key = "permdenied") { PermissionGroup("Not granted (${denied.size})", denied) }
            }
            item(key = "bottom") { Spacer(Modifier.height(32.dp)) }
        }
    }

    val b = busy
    if (b != null) ProgressDialog(b, onCancel = null)

    if (confirmUninstall) {
        ConfirmDialog(
            title = "Uninstall ${app.label}?",
            text = if (app.system) "This is a system app. Android may only allow removing its updates." else "Android will ask you to confirm. The app's data is removed with it.",
            confirmLabel = "Uninstall",
            destructive = true,
            onConfirm = {
                confirmUninstall = false
                onUninstalling()
                if (!Opener.uninstall(ctx, app.pkg)) toast(ctx, "Could not start uninstall")
            },
            onDismiss = { confirmUninstall = false },
        )
    }
}

@Composable
private fun SizeLine(label: String, bytes: Long, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f), fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        Text(formatSize(bytes), fontSize = 14.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun LocationRow(loc: DataLocation, onBrowse: (String) -> Unit) {
    val present = loc.exists
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val icon = when {
            present == false -> Ic.Folder
            loc.browsable -> Ic.FolderOpen
            else -> Icons.Default.Warning
        }
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon, contentDescription = null, modifier = Modifier.size(20.dp),
                tint = if (present == false) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f) else LocalExtra.current.accent,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(loc.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                val sizeText = when {
                    present == false -> "None"
                    loc.bytes >= 0 -> formatSize(loc.bytes)
                    else -> ""
                }
                if (sizeText.isNotEmpty()) {
                    Text(sizeText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (present == false) MaterialTheme.colorScheme.onSurfaceVariant else LocalExtra.current.accent)
                }
            }
            Text(loc.path, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (loc.note.isNotEmpty()) {
                Text(loc.note, fontSize = 12.sp, color = if (loc.bytes < 0 && present != false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (loc.browsable && present != false) {
            TextButton(onClick = { onBrowse(loc.path) }) { Text("Browse") }
        }
    }
    HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

@Composable
private fun PermissionGroup(title: String, perms: List<AppPermission>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        if (perms.isEmpty()) {
            Text("None", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (p in perms) {
                    Text(
                        p.shortName, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}
