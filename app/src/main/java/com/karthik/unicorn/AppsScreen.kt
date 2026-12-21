package com.karthik.unicorn

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class AppFilter(val label: String) { USER("Yours"), UNUSED("Not used lately"), SYSTEM("System"), ALL("All") }

private enum class AppSort(val label: String) { SIZE("Biggest first"), NAME("Name"), DATA("Most data first"), UPDATED("Updated lately"), INSTALLED("Installed lately") }

/** An app nobody opened for this long is worth a second look. */
private const val IDLE_MS = 45L * 86_400_000L

/** Installed apps: how much room each takes, which ones are never opened, and where they keep their files. */
@Composable
fun AppsScreen(onBack: () -> Unit, onBrowse: (String) -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    var apps: List<AppEntry>? by remember { mutableStateOf<List<AppEntry>?>(null) }
    var sizes: Map<String, AppSizes> by remember { mutableStateOf<Map<String, AppSizes>>(emptyMap()) }
    var used: Map<String, Long> by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var usage: Boolean by remember { mutableStateOf(Apps.hasUsageAccess(ctx)) }
    var reloadTick: Int by remember { mutableIntStateOf(0) }
    var refreshOnResume: Boolean by remember { mutableStateOf(false) }
    var query: String by remember { mutableStateOf("") }
    var filter: AppFilter by remember { mutableStateOf(AppFilter.USER) }
    var sort: AppSort by remember { mutableStateOf(AppSort.SIZE) }
    var sortMenu: Boolean by remember { mutableStateOf(false) }
    var selected: AppEntry? by remember { mutableStateOf<AppEntry?>(null) }
    val access by Access.state.collectAsState()
    val elevated = access.mode != AccessMode.NONE && access.ready

    // Looks again (also after an uninstall) when the user comes back from Android's settings.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                val now = Apps.hasUsageAccess(ctx)
                if (now != usage) usage = now
                if (refreshOnResume) { refreshOnResume = false; reloadTick++ }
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
        withContext(Dispatchers.IO) {
            val seen = Apps.lastUsed(ctx)
            scope.launch { used = seen }
            val job = this
            Apps.allSizes(ctx, list.map { it.pkg }, { job.isActive }) { batch -> scope.launch { sizes = batch } }
        }
    }

    val now = remember(apps) { System.currentTimeMillis() }
    fun idle(a: AppEntry): Boolean = !a.system && now - a.firstInstall > IDLE_MS && now - (used[a.pkg] ?: 0L) > IDLE_MS
    fun size(a: AppEntry): Long = sizes[a.pkg]?.total ?: a.apkBytes
    val all = apps
    val shown: List<AppEntry> = remember(all, query, filter, sort, sizes, used) {
        if (all == null) emptyList() else {
            val q = SmartQuery.flat(query.trim())
            val f = all.filter { a ->
                (when (filter) { AppFilter.USER -> !a.system; AppFilter.SYSTEM -> a.system; AppFilter.ALL -> true; AppFilter.UNUSED -> used.isNotEmpty() && idle(a) }) &&
                    (q.isEmpty() || SmartQuery.flat(a.label).contains(q) || a.pkg.lowercase(Locale.ROOT).contains(q))
            }
            val byName = Comparator<AppEntry> { x, y -> naturalCompare(x.label, y.label) }
            when (sort) {
                AppSort.NAME -> f.sortedWith(byName)
                AppSort.SIZE -> f.sortedWith(compareByDescending<AppEntry> { size(it) }.then(byName))
                AppSort.DATA -> f.sortedWith(compareByDescending<AppEntry> { sizes[it.pkg]?.dataAndCache ?: -1L }.then(byName))
                AppSort.UPDATED -> f.sortedWith(compareByDescending<AppEntry> { it.lastUpdate }.then(byName))
                AppSort.INSTALLED -> f.sortedWith(compareByDescending<AppEntry> { it.firstInstall }.then(byName))
            }
        }
    }
    val unusedCount = remember(all, used) { if (used.isEmpty()) 0 else (all ?: emptyList()).count { idle(it) } }
    val grant: () -> Unit = { if (!Apps.openUsageAccessSettings(ctx)) toast(ctx, "Couldn't open that setting") }

    Column(Modifier.fillMaxSize().background(look.bg)) {
        UnicornTopBar("Apps", onBack, subtitle = if (all == null) null else countLabel(shown.size) + if (shown.size == 1) " app" else " apps", actions = {
            Box {
                IconButton(onClick = { sortMenu = true }) { Icon(Ic.Sort, contentDescription = "Sort by") }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    for (s in AppSort.entries) DropdownMenuItem(
                        text = { Text(s.label) }, trailingIcon = if (s == sort) ({ Icon(Ic.Check, contentDescription = null) }) else null, onClick = { sort = s; sortMenu = false },
                    )
                }
            }
        })
        Field(query, { query = it }, "Search apps", Modifier.padding(horizontal = 16.dp), tag = "app-search")
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in AppFilter.entries) if (f != AppFilter.UNUSED || usage) Chip(f.label, filter == f, trailing = if (f == AppFilter.UNUSED && unusedCount > 0) countLabel(unusedCount) else null) { filter = f }
        }
        when {
            all == null -> Box(Modifier.fillMaxSize().padding(horizontal = 80.dp), contentAlignment = Alignment.Center) { HornProgress(-1f) }
            all.isEmpty() -> EmptyState(Ic.Apps, "No apps found", "Android didn't give the list.")
            else -> {
                val top = shown.firstOrNull()?.let { if (sort == AppSort.DATA) sizes[it.pkg]?.dataAndCache ?: 1L else size(it) }?.coerceAtLeast(1L) ?: 1L
                LazyColumn(Modifier.fillMaxSize(), contentPadding = endRoom()) {
                    if (!usage) item(key = "ask") { UsageCard(grant) }
                    else if (query.isBlank() && shown.isNotEmpty()) item(key = "sum") { AppsTotal(shown, sizes) }
                    if (!elevated && look.prefs.power) item(key = "power") { Text("To look inside Android/data, turn on Shizuku or root in Settings.", style = look.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                    if (shown.isEmpty()) item(key = "none") {
                        Text(if (query.isNotBlank()) "No app is called “${query.trim()}”" else if (filter == AppFilter.UNUSED) "You have opened every app in the last six weeks." else "Nothing here", style = look.small, modifier = Modifier.padding(20.dp))
                    }
                    items(shown.size, key = { i: Int -> shown[i].pkg }) { i: Int ->
                        val a = shown[i]
                        val bytes = if (sort == AppSort.DATA) sizes[a.pkg]?.dataAndCache ?: 0L else size(a)
                        val sub = when {
                            !a.enabled -> "Turned off"
                            filter == AppFilter.UNUSED -> used[a.pkg]?.let { "Last opened " + whenLabel(it).replaceFirstChar { c -> c.lowercase() } } ?: "Never opened"
                            sort == AppSort.UPDATED -> "Updated " + whenLabel(a.lastUpdate).replaceFirstChar { c -> c.lowercase() }
                            sort == AppSort.INSTALLED -> "Installed " + whenLabel(a.firstInstall).replaceFirstChar { c -> c.lowercase() }
                            sort == AppSort.DATA -> "of its own data"
                            else -> ""
                        }
                        Row(
                            Modifier.fillMaxWidth().press(shrink = 0.985f) { selected = a }.heightIn(min = 66.dp).padding(horizontal = 18.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(a.pkg, 46.dp, Modifier.alpha(if (a.enabled) 1f else 0.5f))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(a.label, style = look.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Spacer(Modifier.width(10.dp))
                                    Text(formatSize(bytes), style = look.figures)
                                }
                                if (sub.isNotEmpty()) Text(sub, style = look.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (sort == AppSort.SIZE || sort == AppSort.DATA) Bar(bytes.toFloat() / top, look.accent, Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    val sel = selected
    if (sel != null) AppSheet(
        app = sel, sizes = sizes[sel.pkg], used = used[sel.pkg], usage = usage, elevated = elevated,
        onDismiss = { selected = null }, onBrowse = { path -> selected = null; onBrowse(path) }, onUninstalling = { refreshOnResume = true }, onGrant = grant,
    )
}

/** A thin bar that shows how one thing compares with the biggest. */
@Composable
private fun Bar(f: Float, color: Color, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(look.raised)) {
        Box(Modifier.fillMaxWidth(f.coerceIn(0.01f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(color))
    }
}

@Composable
private fun UsageCard(onGrant: () -> Unit) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(look.panelShape).background(look.panel).padding(18.dp)) {
        Text("See what apps really take", style = look.subheading)
        Spacer(Modifier.height(4.dp))
        Text("The sizes below are the apps alone. Android shows their data and cache, and which ones you never open, once you allow “usage access”. It stays on your phone.", style = look.small)
        Spacer(Modifier.height(14.dp))
        Btn("Allow usage access", kind = BtnKind.SOFT, onClick = onGrant)
    }
}

@Composable
private fun AppsTotal(shown: List<AppEntry>, sizes: Map<String, AppSizes>) {
    val look = LocalLook.current
    val known = shown.mapNotNull { sizes[it.pkg] }
    val app = known.sumOf { it.app }
    val data = known.sumOf { it.data }
    val cache = known.sumOf { it.cache }
    val sum = app + data + cache
    val cs = remember(look) { distinctColors(listOf(look.accent, look.second, look.kind(FileKind.ARCHIVE))) }
    if (known.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
            Text("Adding it up", style = look.small)
            Spacer(Modifier.height(8.dp))
            HornProgress(-1f, height = 28.dp)
            Spacer(Modifier.height(14.dp))
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        CountUp(sum, look.screenTitle) { formatSize(it) }
        Spacer(Modifier.height(8.dp))
        val t = sum.coerceAtLeast(1L).toFloat()
        HornGauge(listOf(HornPart(app / t, cs[0]), HornPart(data / t, cs[1]), HornPart(cache / t, cs[2])), height = 28.dp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { Part(cs[0], "Apps", app); Part(cs[1], "Their data", data); Part(cs[2], "Cache", cache) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Part(c: Color, name: String, bytes: Long) {
    val look = LocalLook.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(c))
        Spacer(Modifier.width(6.dp))
        Text(name + " " + formatSize(bytes), style = look.small)
    }
}

@Composable
private fun AppIcon(pkg: String, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current.applicationContext
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bmp: ImageBitmap? by produceState<ImageBitmap?>(initialValue = null, pkg, px) { value = Apps.icon(ctx, pkg, px)?.asImageBitmap() }
    val b = bmp
    if (b != null) Image(bitmap = b, contentDescription = null, modifier = modifier.size(size).clip(RoundedCornerShape(size * 0.24f)))
    else Box(modifier.size(size).clip(RoundedCornerShape(size * 0.24f)).background(LocalLook.current.raised))
}

/** What a permission lets an app do, in words. Only the ones people care about. */
private fun permissionWords(name: String): String? = when (name.substringAfterLast('.')) {
    "CAMERA" -> "Camera"
    "RECORD_AUDIO" -> "Microphone"
    "ACCESS_FINE_LOCATION" -> "Exact location"
    "ACCESS_COARSE_LOCATION" -> "Rough location"
    "ACCESS_BACKGROUND_LOCATION" -> "Location all the time"
    "READ_CONTACTS", "WRITE_CONTACTS" -> "Contacts"
    "READ_CALENDAR", "WRITE_CALENDAR" -> "Calendar"
    "READ_SMS", "RECEIVE_SMS", "SEND_SMS" -> "Text messages"
    "READ_CALL_LOG", "WRITE_CALL_LOG" -> "Call history"
    "CALL_PHONE" -> "Make calls"
    "READ_PHONE_STATE" -> "Phone number and calls"
    "BODY_SENSORS" -> "Body sensors"
    "ACTIVITY_RECOGNITION" -> "Physical activity"
    "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO" -> "Photos and videos"
    "READ_MEDIA_AUDIO" -> "Music"
    "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE" -> "Files"
    "MANAGE_EXTERNAL_STORAGE" -> "All files"
    "BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "NEARBY_WIFI_DEVICES" -> "Nearby devices"
    "POST_NOTIFICATIONS" -> "Notifications"
    "INTERNET" -> "Internet"
    "SYSTEM_ALERT_WINDOW" -> "Show over other apps"
    "REQUEST_INSTALL_PACKAGES" -> "Install apps"
    "QUERY_ALL_PACKAGES" -> "See your other apps"
    else -> null
}

@Composable
private fun AppSheet(
    app: AppEntry, sizes: AppSizes?, used: Long?, usage: Boolean, elevated: Boolean,
    onDismiss: () -> Unit, onBrowse: (String) -> Unit, onUninstalling: () -> Unit, onGrant: () -> Unit,
) {
    val look = LocalLook.current
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy: OpState? by remember { mutableStateOf<OpState?>(null) }
    val locations: List<DataLocation>? by produceState<List<DataLocation>?>(initialValue = null, app.pkg, elevated) {
        value = null
        value = withContext(Dispatchers.IO) {
            val job = this
            try { Apps.dataMap(ctx, app) { job.isActive } } catch (t: Throwable) { emptyList() }
        }
    }

    USheet(onDismiss) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(app.pkg, 60.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, style = look.heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val seen = if (used != null) "Last opened " + whenLabel(used).replaceFirstChar { it.lowercase() } else if (usage && !app.system) "Never opened" else ""
                Text(listOf(if (app.system) "Part of Android" else "", if (!app.enabled) "Turned off" else "", seen).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { "Version " + app.versionName }, style = look.small)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("Open", Ic.OpenNew, Modifier.weight(1f)) { if (!Opener.launch(ctx, app.pkg)) toast(ctx, "This app has nothing to open") }
            Tile("Settings", Ic.Settings, Modifier.weight(1f)) { if (!Opener.appInfo(ctx, app.pkg)) toast(ctx, "Couldn't open its settings") }
            Tile("Share", Ic.Share, Modifier.weight(1f)) {
                val paths = listOf(app.apkPath) + app.splitPaths
                scope.launch { if (!withContext(Dispatchers.IO) { Opener.share(ctx, paths.filter { it.isNotEmpty() }) }) toast(ctx, "This app can't be shared") }
            }
            Tile("Back up", Ic.Save, Modifier.weight(1f)) {
                if (busy == null) {
                    busy = OpState("Backing up " + app.label, "", 0, app.apkBytes)
                    scope.launch {
                        var done = 0L
                        val result = withContext(Dispatchers.IO) {
                            Apps.backupApk(app, OpCallbacks(onProgress = { _, d -> done += d; val at = done; scope.launch { busy = busy?.copy(done = at) } }))
                        }
                        busy = null
                        toast(ctx, if (result != null) "Saved in " + placePath(parentOf(result)) else "The app couldn't be saved")
                    }
                }
            }
        }
        SectionTitle("Room it takes")
        if (sizes != null) {
            val cs = remember(look) { distinctColors(listOf(look.accent, look.second, look.kind(FileKind.ARCHIVE))) }
            val t = sizes.total.coerceAtLeast(1L).toFloat()
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(formatSize(sizes.total), style = look.screenTitle)
                Spacer(Modifier.height(8.dp))
                HornGauge(listOf(HornPart(sizes.app / t, cs[0]), HornPart(sizes.data / t, cs[1]), HornPart(sizes.cache / t, cs[2])), height = 28.dp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { Part(cs[0], "App", sizes.app); Part(cs[1], "Data", sizes.data); Part(cs[2], "Cache", sizes.cache) }
                if (sizes.cache > 50L * 1024 * 1024) Text("The cache can be cleared in the app's settings. It fills up again as you use the app.", style = look.small, modifier = Modifier.padding(top = 8.dp))
            }
        } else {
            InfoLine("App", formatSize(app.apkBytes))
            if (!usage) SheetRow(Ic.Chart, "Allow usage access", "To see its data and cache too") { onGrant() }
        }
        val words = remember(app) { app.permissions.filter { it.granted }.mapNotNull { permissionWords(it.name) }.distinct() }
        SectionTitle("What it is allowed to use")
        Text(if (words.isEmpty()) "Nothing worth mentioning" else words.joinToString(", "), style = look.body, modifier = Modifier.padding(horizontal = 20.dp))
        if (!usesInternet(app)) Text("It can't go online.", style = look.small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
        SectionTitle("Where its files are")
        val locs = locations
        if (locs == null) Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) { HornProgress(-1f) }
        else if (locs.isEmpty()) Text("Android doesn't show them.", style = look.small, modifier = Modifier.padding(horizontal = 20.dp))
        else for (l in locs) LocationRow(l, onBrowse)
        SectionTitle("About")
        InfoLine("Version", app.versionName.ifBlank { app.versionCode.toString() })
        InfoLine("Installed", formatDay(app.firstInstall))
        InfoLine("Updated", formatDay(app.lastUpdate))
        InfoLine("Package", app.pkg, onClick = { copyText(ctx, "Package", app.pkg) })
        if (look.prefs.power) InfoLine("Made for", "Android API " + app.targetSdk)
        if (look.prefs.power && app.permissions.isNotEmpty()) InfoLine("Permissions", app.permissions.joinToString("\n") { it.shortName + if (it.granted) "" else " (not given)" })
        Spacer(Modifier.height(12.dp))
        // Android asks before it removes anything, so there is no second question here.
        Btn(if (app.system) "Remove its updates" else "Uninstall", Modifier.fillMaxWidth().padding(horizontal = 16.dp), kind = BtnKind.DANGER, icon = Ic.Delete) {
            onUninstalling()
            if (!Opener.uninstall(ctx, app.pkg)) toast(ctx, "Android couldn't start removing it")
        }
    }
    val b = busy
    if (b != null) ProgressDialog(b, onCancel = null)
}

private fun usesInternet(a: AppEntry): Boolean = a.permissions.any { it.name == "android.permission.INTERNET" }

@Composable
private fun LocationRow(loc: DataLocation, onBrowse: (String) -> Unit) {
    val look = LocalLook.current
    val gone = loc.exists == false
    if (gone && !look.prefs.power) return
    val open = loc.browsable && !gone
    val m = if (open) Modifier.fillMaxWidth().press(shrink = 0.985f) { onBrowse(loc.path) } else Modifier.fillMaxWidth()
    Row(m.heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 8.dp).alpha(if (gone) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (open) Ic.FolderOpen else if (gone) Ic.Folder else Ic.Lock, contentDescription = null, tint = if (open) look.accent else look.mute, modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(loc.name, style = look.name)
            Text(if (gone) "Not there" else loc.note.ifEmpty { placePath(loc.path) }, style = look.small, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (loc.bytes >= 0 && !gone) Text(formatSize(loc.bytes), style = look.figures)
        if (open) Icon(Ic.ChevronRight, contentDescription = "Open the folder", tint = look.mute, modifier = Modifier.padding(start = 6.dp).size(20.dp))
    }
}
