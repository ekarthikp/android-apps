package com.netwatch.monitor

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.core.content.FileProvider
import java.io.File
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- formatting ----------

fun fmtBytes(b: Long): String {
    if (b < 1024) return "$b B"
    val kb = b / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

fun fmtTime(ts: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts))

fun fmtAgo(ts: Long): String {
    if (ts <= 0) return "—"
    val s = (System.currentTimeMillis() - ts) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60}m ago"
        s < 86400 -> "${s / 3600}h ago"
        else -> "${s / 86400}d ago"
    }
}

// ---------- shared components ----------

@Composable
fun ScreenHeader(title: String, subtitle: String) {
    Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SectionCard(
    title: String? = null,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}

@Composable
fun Pill(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f)) {
        Text(
            text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun AppIcon(pkg: String?, label: String, resolver: AppResolver, size: Dp = 40.dp) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, pkg) {
        value = withContext(Dispatchers.IO) { resolver.icon(pkg) }
    }
    val b = bmp
    if (b != null) {
        Image(bitmap = b, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp)))
    } else {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(label.take(1).uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
fun MeterBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(6.dp)
                .clip(RoundedCornerShape(3.dp)).background(color),
        )
    }
}

@Composable
fun RangeChips(range: Range, onRange: (Range) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Range.entries.forEach { r ->
            FilterChip(selected = r == range, onClick = { onRange(r) }, label = { Text(r.label) })
        }
    }
}

@Composable
fun StatTile(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.height(8.dp))
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun BarChart(values: IntArray, labels: List<String>, color: Color) {
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val track = MaterialTheme.colorScheme.outlineVariant
    Column {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val n = values.size
            if (n == 0) return@Canvas
            val slot = size.width / n
            val bw = slot * 0.62f
            val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            values.forEachIndexed { i, v ->
                val x = i * slot + (slot - bw) / 2
                drawRoundRect(track, topLeft = Offset(x, 0f), size = Size(bw, size.height), cornerRadius = r, alpha = 0.35f)
                val h = size.height * v / max
                if (v > 0) {
                    drawRoundRect(color, topLeft = Offset(x, size.height - h), size = Size(bw, h), cornerRadius = r)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            labels.forEach { l ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(l, fontSize = 10.sp, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun EmptyNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    )
}

@Composable
fun StatusCard(running: Boolean, blocking: Boolean, onToggle: () -> Unit) {
    val t = rememberInfiniteTransition(label = "pulse")
    val pulse by t.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    val accent = if (running) Teal else Coral
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(14.dp).alpha(if (running) pulse else 1f).clip(CircleShape).background(accent),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (running) "Monitoring" else "Not monitoring",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        !running -> "Tap Start to watch every app's connections"
                        blocking -> "Logging connections · blocking trackers"
                        else -> "Logging connections · blocking off"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = onToggle,
                colors = if (running) ButtonDefaults.buttonColors(containerColor = Coral, contentColor = Color.White)
                else ButtonDefaults.buttonColors(),
            ) { Text(if (running) "Stop" else "Start") }
        }
    }
}

// ---------- Server details & rules ----------

const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

data class DomainInfo(
    val domain: String,
    val appLabel: String? = null,
    val pkg: String? = null,
    val ts: Long = 0,
    val qtype: Int? = null,
    val answers: String = "",
)

/** The "site" an address belongs to, e.g. graph.facebook.com -> facebook.com. */
fun parentDomain(domain: String): String? {
    val parts = domain.split('.')
    if (parts.size < 3) return null
    val second = parts[parts.size - 2]
    val take = if (parts.last().length == 2 && second.length <= 3 && parts.size >= 4) 3 else 2
    if (parts.size <= take) return null
    return parts.takeLast(take).joinToString(".")
}

@Composable
fun InfoLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun DomainDialog(vm: MainViewModel, info: DomainInfo, onDismiss: () -> Unit) {
    val blockedRules by vm.blockedRules.collectAsStateWithLifecycle()
    val allowedRules by vm.allowedRules.collectAsStateWithLifecycle()
    val d = info.domain
    val exact = when {
        d in allowedRules -> Rule.ALLOW
        d in blockedRules -> Rule.BLOCK
        else -> null
    }
    val effective = VpnState.ruleFor(d)
    val verdict = Trackers.classify(d)
    val firstParty = verdict != null && Trackers.exempt(verdict, info.pkg)
    val parent = parentDomain(d)
    val viaParent = if (exact == null && effective != null) " (from a rule for a parent address)" else ""

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Server details") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SelectionContainer {
                    Text(d, fontFamily = FontFamily.Monospace, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                if (info.appLabel != null) {
                    InfoLine("App", info.appLabel + (info.pkg?.let { "\n$it" } ?: ""))
                }
                if (info.ts > 0) {
                    InfoLine("Seen", SimpleDateFormat("d MMM, HH:mm:ss", Locale.getDefault()).format(Date(info.ts)))
                }
                info.qtype?.let { InfoLine("Lookup type", Packets.typeName(it)) }
                InfoLine(
                    "What it is",
                    when {
                        verdict == null -> "Not on the tracker list"
                        firstParty -> "${verdict.company}: this app's own company, so it isn't counted as a tracker here"
                        !verdict.autoBlock -> "Looks like analytics collection (a guess from its name). Only blocked if you block it."
                        else -> "Tracker: ${verdict.company}"
                    },
                )
                if (info.answers.isNotEmpty()) InfoLine("IP addresses", info.answers.replace(", ", "\n"))
                InfoLine(
                    "Your rule",
                    when (effective) {
                        Rule.BLOCK -> "Blocked$viaParent"
                        Rule.ALLOW -> "Always allowed$viaParent"
                        null -> "None (default behaviour)"
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (exact != Rule.BLOCK) {
                    Button(
                        onClick = { vm.setRule(d, Rule.BLOCK) },
                        colors = ButtonDefaults.buttonColors(containerColor = Coral, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Block this address") }
                }
                if (parent != null && parent !in blockedRules) {
                    OutlinedButton(onClick = { vm.setRule(parent, Rule.BLOCK) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Block all of $parent", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (exact != Rule.ALLOW) {
                    OutlinedButton(onClick = { vm.setRule(d, Rule.ALLOW) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Always allow")
                    }
                }
                if (exact != null) {
                    TextButton(onClick = { vm.setRule(d, null) }, modifier = Modifier.fillMaxWidth()) { Text("Remove my rule") }
                }
                Text(
                    "Rules apply to every app and take effect on the next lookup. Apps can remember an address " +
                        "for a few minutes, so reopen the app to see the change straight away.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

fun shareFile(ctx: Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    val send = Intent(Intent.ACTION_SEND)
        .setType(XLSX_MIME)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, f.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Export NetWatch data"))
}

// ---------- Location (Nord / WireGuard) ----------

@Composable
fun LocationCard(vm: MainViewModel, running: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val routes by vm.routes.collectAsStateWithLifecycle()
    val selected by vm.selectedRoute.collectAsStateWithLifecycle()
    val status by vm.tunnelStatus.collectAsStateWithLifecycle()
    val ip by vm.ip.collectAsStateWithLifecycle()
    val checking by vm.ipChecking.collectAsStateWithLifecycle()
    val diag by vm.diag.collectAsStateWithLifecycle()
    var showDetails by remember { mutableStateOf(false) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val msg = vm.importRoute(uri)
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
    LaunchedEffect(running, status, selected) {
        if (status.startsWith("Connecting")) return@LaunchedEffect
        delay(1200)
        vm.checkIp()
    }
    val sel = routes.firstOrNull { it.id == selected }
    val labelCounts = routes.groupingBy { it.label }.eachCount()
    fun chipText(r: RouteItem): String =
        if ((labelCounts[r.label] ?: 0) > 1) "${r.flag} ${r.label} · ${r.tag}" else "${r.flag} ${r.label}"

    SectionCard("Location", "Send your traffic through a Nord server while NetWatch keeps watching") {
        val connected = status.startsWith("Connected")
        val statusLine = when {
            sel == null && running -> "🏠 Direct: your normal connection"
            sel == null -> "🏠 Direct"
            !running -> "${sel.flag} ${sel.label} selected. Press Start to connect"
            status.isNotEmpty() -> "${sel.flag} $status"
            else -> "${sel.flag} ${sel.label}"
        }
        Text(
            statusLine,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = when {
                sel != null && running && connected -> Teal
                sel != null && running -> Amber
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
        val d = diag
        if (sel != null && running && d != null) {
            Text(
                "Server ${d.endpoint} · tries ${d.attempts} · replies ${d.responses + d.cookies}" +
                    if (d.connected) " · ↑${fmtBytes(d.tx)} ↓${fmtBytes(d.rx)}" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val info = ip
            val waiting = sel != null && running && !connected
            Text(
                if (waiting) {
                    "Your IP: waiting for the ${sel?.label ?: ""} connection…"
                } else if (info != null && info.ip.isNotEmpty()) {
                    "Your IP: ${info.ip}\n${Routes.flag(info.country.lowercase(Locale.US))} " +
                        listOf(info.city, info.country).filter { it.isNotEmpty() }.joinToString(", ") +
                        if (info.org.isNotEmpty()) " · ${info.org}" else ""
                } else if (checking) "Checking your IP…" else "Your IP: not checked yet",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { scope.launch { vm.checkIp() } }, enabled = !checking && !waiting) { Text("Check IP") }
        }
        if (sel != null && running) {
            TextButton(onClick = { showDetails = true }) { Text("Connection details") }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(selected = selected == null, onClick = { vm.selectRoute(null) }, label = { Text("🏠 Direct") })
            }
            items(routes, key = { it.id }) { r ->
                FilterChip(selected = selected == r.id, onClick = { vm.selectRoute(r.id) }, label = { Text(chipText(r)) })
            }
        }
        if (routes.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Add the WireGuard files you downloaded from Nord Account: US, India, UK, Taiwan, or anywhere else.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Add location file") }
    }
    if (showDetails) ConnectionDetailsDialog(vm) { showDetails = false }
}

@Composable
fun ConnectionDetailsDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val diag by vm.diag.collectAsStateWithLifecycle()
    val summary = remember { vm.routeSummary() }
    val d = diag
    val verdict = when {
        d == null -> "The connection isn't running."
        d.connected -> "Connected. Last handshake ${fmtAgo(d.lastHandshake)}."
        d.looped > 0 -> "NetWatch's connection packets couldn't leave your phone (${d.looped} came back). Please send me this report."
        d.error.isNotEmpty() -> "Your phone couldn't send to the server: ${d.error}. Check your internet connection."
        d.rejected > 0 && d.responses == 0 ->
            "The server answered, but its replies didn't match this file. The file may belong to a different server. " +
                "Download a fresh file for this server from Nord Account."
        d.cookies > 0 && d.responses == 0 ->
            "The server is busy and asked NetWatch to retry. It's retrying automatically. If it stays like this, try another server."
        d.attempts > 0 && d.lastAny == 0L ->
            "Nord's server hasn't answered at all. WireGuard servers stay silent when they don't recognise the key. " +
                "Download a fresh file (pick a server marked Verified), and try switching between Wi-Fi and mobile data " +
                "in case this network blocks UDP port 51820."
        else -> "Connecting…"
    }
    val report = buildString {
        appendLine("NetWatch connection details")
        appendLine(summary)
        if (d != null) {
            appendLine("Endpoint used: ${d.endpoint} (${d.candidates} address${if (d.candidates == 1) "" else "es"} to try)")
            appendLine("Replied from: ${d.repliedFrom.ifEmpty { "nobody yet" }}")
            appendLine("Packets stuck on phone: ${d.looped}")
            appendLine("Handshake attempts: ${d.attempts}")
            appendLine("Handshake replies: ${d.responses} · busy replies: ${d.cookies} · rejected: ${d.rejected}")
            appendLine("Data packets received: ${d.data}")
            appendLine("Last packet from server: ${if (d.lastAny > 0) fmtAgo(d.lastAny) else "never"}")
            appendLine("Sent ${fmtBytes(d.tx)} · received ${fmtBytes(d.rx)}")
            if (d.error.isNotEmpty()) appendLine("Error: ${d.error}")
        }
        append("Status: $verdict")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connection details") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(verdict, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                SelectionContainer {
                    Text(report, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "This report has no private keys in it, so it's safe to share.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = {
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("NetWatch details", report))
                Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
            }) { Text("Copy") }
        },
    )
}

// ---------- Dashboard ----------

@Composable
fun DashboardScreen(
    modifier: Modifier,
    vm: MainViewModel,
    running: Boolean,
    onToggle: () -> Unit,
    onOpenApp: (Int) -> Unit,
    onOpenUsageSettings: () -> Unit,
) {
    val dash by vm.dash.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val blocking by vm.block.collectAsStateWithLifecycle()
    val trackers by vm.trackers.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<DomainInfo?>(null) }
    dialog?.let { info -> DomainDialog(vm, info) { dialog = null } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("NetWatch", "What your apps are talking to") }
        item { StatusCard(running, blocking, onToggle) }
        item { LocationCard(vm, running) }
        item { RangeChips(range, vm::setRange) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile("Connections looked up", dash.totals.lookups.toString(), Teal, Modifier.weight(1f))
                    StatTile("Apps active", dash.totals.apps.toString(), Violet, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile("Tracker attempts", trackers.attempts.toString(), Amber, Modifier.weight(1f))
                    StatTile("Trackers blocked", trackers.blocked.toString(), Coral, Modifier.weight(1f))
                }
            }
        }
        item {
            SectionCard("Data sent & received", "From Android's own per-app counters") {
                if (!dash.usageAccess) {
                    Text(
                        "Allow Usage access so NetWatch can show how much data each app uploads and downloads.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onOpenUsageSettings) { Text("Grant usage access") }
                } else {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("↑ Sent", color = Amber, style = MaterialTheme.typography.labelLarge)
                            Text(fmtBytes(dash.totalTx), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("↓ Received", color = Teal, style = MaterialTheme.typography.labelLarge)
                            Text(fmtBytes(dash.totalRx), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        item {
            SectionCard(
                "Activity",
                if (range == Range.TODAY) "Lookups per hour today" else "Lookups per day",
            ) {
                BarChart(dash.buckets, dash.bucketLabels, Teal)
            }
        }
        item {
            val top = dash.apps
                .sortedByDescending { if (dash.usageAccess) it.rx + it.tx else it.lookups.toLong() }
                .filter { if (dash.usageAccess) it.rx + it.tx > 0 else it.lookups > 0 }
                .take(6)
            val max = top.maxOfOrNull { if (dash.usageAccess) it.rx + it.tx else it.lookups.toLong() }?.coerceAtLeast(1) ?: 1
            SectionCard("Top apps", if (dash.usageAccess) "By data used" else "By connections") {
                if (top.isEmpty()) EmptyNote("Nothing yet. Start monitoring and use your phone for a bit.")
                top.forEach { a ->
                    val v = if (dash.usageAccess) a.rx + a.tx else a.lookups.toLong()
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenApp(a.uid) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(a.pkg, a.label, vm.resolver, 34.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row {
                                Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(
                                    if (dash.usageAccess) fmtBytes(v) else "$v",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            MeterBar(v.toFloat() / max, Teal)
                        }
                    }
                }
            }
        }
        item {
            SectionCard("Most contacted servers") {
                if (dash.topDomains.isEmpty()) EmptyNote("No lookups recorded yet.")
                dash.topDomains.forEach { d ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { dialog = DomainInfo(d.domain, ts = d.lastTs, answers = d.answers) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            d.domain,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (d.tracker) {
                            Pill("TRACKER", Amber)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("${d.count}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// ---------- Trackers ----------

@Composable
fun TrackersScreen(modifier: Modifier, vm: MainViewModel, running: Boolean, onToggle: () -> Unit, onOpenApp: (Int) -> Unit) {
    val trackers by vm.trackers.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val blocking by vm.block.collectAsStateWithLifecycle()
    val unprotected by vm.unprotected.collectAsStateWithLifecycle()
    var byCompany by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Trackers", "Who's watching inside your apps") }
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Block trackers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (!running) "Monitoring is off. Start it to block."
                            else if (blocking) "${Trackers.companyCount} tracking companies blocked"
                            else "Trackers are logged but not blocked",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = blocking, onCheckedChange = { vm.setBlock(it) })
                }
                if (!running) {
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onToggle) { Text("Start monitoring") }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Tracking attempts", trackers.attempts.toString(), Amber, Modifier.weight(1f))
                StatTile("Blocked", trackers.blocked.toString(), Coral, Modifier.weight(1f))
                StatTile("Apps with trackers", trackers.apps.size.toString(), Violet, Modifier.weight(1f))
            }
        }
        item { RangeChips(range, vm::setRange) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !byCompany, onClick = { byCompany = false }, label = { Text("By app") })
                FilterChip(selected = byCompany, onClick = { byCompany = true }, label = { Text("By company") })
            }
        }
        if (!byCompany) {
            if (trackers.apps.isEmpty()) item { EmptyNote("No tracker activity recorded in this period.") }
            items(trackers.apps, key = { "a" + it.uid }) { a ->
                val protectedApp = a.pkg == null || a.pkg !in unprotected
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenApp(a.uid) },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(a.pkg, a.label, vm.resolver)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(a.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${a.attempts} attempts · ${a.blocked} blocked",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (a.pkg != null) {
                                Switch(checked = protectedApp, onCheckedChange = { vm.setProtected(a.pkg, it) })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            a.companies.take(4).joinToString(" · ") +
                                if (a.companies.size > 4) " +${a.companies.size - 4} more" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = Amber,
                        )
                        if (!protectedApp) {
                            Spacer(Modifier.height(4.dp))
                            Text("Protection off for this app", style = MaterialTheme.typography.labelSmall, color = Coral)
                        }
                    }
                }
            }
        } else {
            if (trackers.companies.isEmpty()) item { EmptyNote("No tracking companies seen in this period.") }
            val max = trackers.companies.maxOfOrNull { it.attempts }?.coerceAtLeast(1) ?: 1
            items(trackers.companies, key = { "c" + it.company }) { c ->
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.company, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${c.attempts}", style = MaterialTheme.typography.titleMedium, color = Amber)
                    }
                    Spacer(Modifier.height(6.dp))
                    MeterBar(c.attempts.toFloat() / max, Amber)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "In ${c.apps} app${if (c.apps == 1) "" else "s"} · ${c.blocked} blocked",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        c.domains.take(3).joinToString(", "),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ---------- Apps ----------

@Composable
fun AppsScreen(modifier: Modifier, vm: MainViewModel, onOpenApp: (Int) -> Unit, onOpenUsageSettings: () -> Unit) {
    val dash by vm.dash.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader("Apps", "Who used what") }
        item { RangeChips(range, vm::setRange) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppSort.entries.forEach { s ->
                    FilterChip(selected = s == sort, onClick = { vm.setSort(s) }, label = { Text(s.label) })
                }
            }
        }
        if (!dash.usageAccess) {
            item {
                SectionCard {
                    Text("Data amounts need Usage access.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onOpenUsageSettings) { Text("Grant usage access") }
                }
            }
        }
        if (dash.loaded && dash.apps.isEmpty()) item { EmptyNote("No app activity in this period yet.") }
        items(dash.apps, key = { it.uid }) { a ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onOpenApp(a.uid) },
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.pkg, a.label, vm.resolver)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${a.lookups} lookups · ${a.domains} servers",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (a.rx + a.tx > 0) {
                            Text(
                                "↑ ${fmtBytes(a.tx)}   ↓ ${fmtBytes(a.rx)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    if (a.trackers > 0) Pill("${a.trackers} TRACKER", Amber)
                }
            }
        }
    }
}

// ---------- Live ----------

@Composable
fun LiveScreen(modifier: Modifier, vm: MainViewModel, running: Boolean, onToggle: () -> Unit) {
    val live by vm.live.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<DomainInfo?>(null) }
    dialog?.let { info -> DomainDialog(vm, info) { dialog = null } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { ScreenHeader("Live", "Every connection, as it happens. Tap one for details") }
        if (!running) {
            item {
                SectionCard {
                    Text("Monitoring is off.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onToggle) { Text("Start monitoring") }
                }
            }
        }
        item {
            OutlinedTextField(
                value = filter,
                onValueChange = vm::setFilter,
                placeholder = { Text("Filter by server or app package") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (live.isEmpty()) item { EmptyNote("No connections yet.") }
        items(live) { l ->
            val meta = vm.resolver.meta(l.uid)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable {
                        dialog = DomainInfo(l.domain, meta.label, meta.pkg ?: l.pkg, l.ts, l.qtype, l.answers)
                    }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(meta.pkg ?: l.pkg, meta.label, vm.resolver, 32.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            meta.label,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(fmtTime(l.ts), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        l.domain,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (l.blocked) Coral else MaterialTheme.colorScheme.onSurface,
                    )
                    if (l.tracker || l.answers.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (l.blocked) {
                                Pill("BLOCKED", Coral)
                                Spacer(Modifier.width(6.dp))
                            } else if (l.tracker) {
                                Pill("TRACKER", Amber)
                                Spacer(Modifier.width(6.dp))
                            }
                            if (l.answers.isNotEmpty()) {
                                Text(
                                    "→ " + l.answers,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------- Settings ----------

@Composable
fun SettingsScreen(modifier: Modifier, vm: MainViewModel, onOpenUsageSettings: () -> Unit) {
    val ctx = LocalContext.current
    val blocking by vm.block.collectAsStateWithLifecycle()
    val dash by vm.dash.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    val blockedRules by vm.blockedRules.collectAsStateWithLifecycle()
    val allowedRules by vm.allowedRules.collectAsStateWithLifecycle()
    val routes by vm.routes.collectAsStateWithLifecycle()
    var exporting by remember { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<File?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(XLSX_MIME)) { uri ->
        val f = pendingFile
        if (uri != null && f != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
                        true
                    } catch (e: Exception) {
                        false
                    }
                }
                Toast.makeText(ctx, if (ok) "Saved ${f.name}" else "Couldn't save the file", Toast.LENGTH_SHORT).show()
            }
        }
    }
    fun runExport(save: Boolean) {
        if (exporting) return
        exporting = true
        scope.launch {
            try {
                val f = vm.exportExcel()
                if (save) {
                    pendingFile = f
                    saveLauncher.launch(f.name)
                } else {
                    shareFile(ctx, f)
                }
            } catch (e: Exception) {
                Toast.makeText(ctx, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                exporting = false
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("Settings", "Control how NetWatch works") }
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Block known trackers", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Turn protection off for a single app from the Trackers tab if it misbehaves.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = blocking, onCheckedChange = { vm.setBlock(it) })
                }
            }
        }
        item {
            SectionCard("Export to Excel", "Last 7 days: connections, apps, data used, tracker companies, servers and your rules") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { runExport(save = false) }, enabled = !exporting) {
                        Text(if (exporting) "Preparing…" else "Share")
                    }
                    OutlinedButton(onClick = { runExport(save = true) }, enabled = !exporting) { Text("Save to phone") }
                }
            }
        }
        item {
            SectionCard("Your rules", "Addresses you blocked or always allow, in every app") {
                if (blockedRules.isEmpty() && allowedRules.isEmpty()) {
                    EmptyNote("No rules yet. Tap any connection in Live to block or allow it.")
                }
                blockedRules.sorted().forEach { dom -> RuleRow(dom, "BLOCKED", Coral) { vm.setRule(dom, null) } }
                allowedRules.sorted().forEach { dom -> RuleRow(dom, "ALLOWED", Teal) { vm.setRule(dom, null) } }
            }
        }
        item {
            SectionCard("Locations", "WireGuard files from Nord Account. Your keys stay on this phone.") {
                if (routes.isEmpty()) EmptyNote("No locations yet. Add them from the Location card on Home.")
                routes.forEach { r ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${r.flag} ${r.label}", modifier = Modifier.weight(1f))
                        Text(r.tag, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { vm.deleteRoute(r.id) }) { Text("Remove") }
                    }
                }
            }
        }
        item {
            SectionCard("Keep NetWatch always on") {
                Text(
                    "In Android's VPN settings, tap the gear next to NetWatch and switch on \"Always-on VPN\". " +
                        "It will then reconnect by itself, even after a restart.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = {
                    try {
                        ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                    } catch (e: Exception) {
                        ctx.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                }) { Text("Open VPN settings") }
            }
        }
        item {
            SectionCard("Usage access") {
                Text(
                    if (dash.usageAccess) "Granted. Data amounts per app are shown." else "Not granted. Needed for data sent/received per app.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!dash.usageAccess) {
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onOpenUsageSettings) { Text("Grant usage access") }
                }
            }
        }
        item {
            SectionCard("History") {
                Text(
                    "Connection history is kept on this phone only, for 7 days.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { confirmClear = true }) { Text("Clear history") }
            }
        }
        item {
            SectionCard("How it works") {
                val c = MaterialTheme.colorScheme.onSurfaceVariant
                val st = MaterialTheme.typography.bodySmall
                Text("• NetWatch runs a local VPN on your phone. Nothing leaves the device and there is no server.", style = st, color = c)
                Text("• It sees every server name an app looks up, which app asked, and blocks known tracker names.", style = st, color = c)
                Text("• Most traffic is encrypted (HTTPS), so it shows who an app talks to and how much, not the contents.", style = st, color = c)
                Text("• Android allows only one VPN at a time. To change your location while monitoring, add Nord WireGuard files under Location instead of running the Nord app.", style = st, color = c)
                Text("• With a location on, all IPv4 traffic is encrypted to that server. IPv6 is blocked so nothing leaks around it.", style = st, color = c)
                Text("• For full visibility set Settings > Network > Private DNS to Off or Automatic, and turn off \"Secure DNS\" in Chrome.", style = st, color = c)
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = { Text("This deletes all recorded connections. It can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { vm.clearHistory() }
                }) { Text("Clear", color = Coral) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun RuleRow(domain: String, tag: String, color: Color, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill(tag, color)
        Spacer(Modifier.width(8.dp))
        Text(
            domain,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRemove) { Text("Remove") }
    }
}

// ---------- App detail ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailScreen(vm: MainViewModel, onBack: () -> Unit) {
    val detail by vm.detail.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val dash by vm.dash.collectAsStateWithLifecycle()
    val unprotected by vm.unprotected.collectAsStateWithLifecycle()
    val d = detail
    var dialog by remember { mutableStateOf<DomainInfo?>(null) }
    dialog?.let { info -> DomainDialog(vm, info) { dialog = null } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(d?.label ?: "App", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { innerPadding ->
        if (d == null) {
            Box(Modifier.padding(innerPadding).fillMaxSize(), contentAlignment = Alignment.Center) { Text("Loading…") }
            return@Scaffold
        }
        val trackerDomains = d.domains.filter { it.tracker }
        val otherDomains = d.domains.filter { !it.tracker }
        LazyColumn(
            modifier = Modifier.padding(innerPadding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(d.pkg, d.label, vm.resolver, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(d.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            d.pkg ?: "UID ${d.uid}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item { RangeChips(range, vm::setRange) }
            if (d.pkg != null) {
                item {
                    val on = d.pkg !in unprotected
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Tracker protection", fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (on) "Known trackers in this app are blocked" else "Off. Trackers are logged, not blocked",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = on, onCheckedChange = { vm.setProtected(d.pkg, it) })
                        }
                    }
                }
            }
            item {
                SectionCard("Data used") {
                    if (!dash.usageAccess) {
                        EmptyNote("Grant Usage access in Settings to see data amounts.")
                    } else {
                        Row {
                            UsageCell("Wi-Fi ↑", d.wifiTx, Amber, Modifier.weight(1f))
                            UsageCell("Wi-Fi ↓", d.wifiRx, Teal, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row {
                            UsageCell("Mobile ↑", d.mobileTx, Amber, Modifier.weight(1f))
                            UsageCell("Mobile ↓", d.mobileRx, Teal, Modifier.weight(1f))
                        }
                    }
                }
            }
            item {
                SectionCard("Trackers (${trackerDomains.size})", "Tracking companies this app tried to reach") {
                    if (trackerDomains.isEmpty()) EmptyNote("No known trackers seen. Nice.")
                    trackerDomains.forEachIndexed { i, s ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DomainRow(s, Trackers.labelOf(s.domain)) {
                            dialog = DomainInfo(s.domain, d.label, d.pkg, s.lastTs, null, s.answers)
                        }
                    }
                }
            }
            item {
                SectionCard("Servers contacted (${otherDomains.size})") {
                    if (otherDomains.isEmpty()) EmptyNote("No other servers in this period.")
                    otherDomains.forEachIndexed { i, s ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DomainRow(s, null) {
                            dialog = DomainInfo(s.domain, d.label, d.pkg, s.lastTs, null, s.answers)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UsageCell(label: String, bytes: Long, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
        Text(fmtBytes(bytes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun DomainRow(s: DomainStat, company: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                s.domain,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("×${s.count}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (company != null) {
                Pill(company, Amber)
                Spacer(Modifier.width(6.dp))
            }
            if (s.blocked > 0) {
                Pill("BLOCKED ${s.blocked}", Coral)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                fmtAgo(s.lastTs) + if (s.answers.isNotEmpty()) " · " + s.answers else "",
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
