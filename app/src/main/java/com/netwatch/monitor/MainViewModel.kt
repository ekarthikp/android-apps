package com.netwatch.monitor

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class Range(val label: String) { TODAY("Today"), WEEK("Last 7 days") }

enum class AppSort(val label: String) { DATA("By data"), LOOKUPS("By lookups"), TRACKERS("By trackers") }

data class AppRow(
    val uid: Int,
    val label: String,
    val pkg: String?,
    val lookups: Int,
    val domains: Int,
    val trackers: Int,
    val lastTs: Long,
    val rx: Long,
    val tx: Long,
)

data class DashState(
    val loaded: Boolean = false,
    val totals: Totals = Totals(),
    val buckets: IntArray = IntArray(0),
    val bucketLabels: List<String> = emptyList(),
    val topDomains: List<DomainStat> = emptyList(),
    val apps: List<AppRow> = emptyList(),
    val totalRx: Long = 0,
    val totalTx: Long = 0,
    val usageAccess: Boolean = false,
)

data class AppTrackers(
    val uid: Int,
    val label: String,
    val pkg: String?,
    val attempts: Int,
    val blocked: Int,
    val companies: List<String>,
)

data class CompanyStat(
    val company: String,
    val attempts: Int,
    val blocked: Int,
    val apps: Int,
    val domains: List<String>,
)

data class TrackerState(
    val attempts: Int = 0,
    val blocked: Int = 0,
    val apps: List<AppTrackers> = emptyList(),
    val companies: List<CompanyStat> = emptyList(),
)

data class RouteItem(val id: String, val flag: String, val label: String, val tag: String)

data class TunnelDiag(
    val endpoint: String,
    val attempts: Int,
    val responses: Int,
    val cookies: Int,
    val data: Int,
    val rejected: Int,
    val lastAny: Long,
    val lastHandshake: Long,
    val tx: Long,
    val rx: Long,
    val error: String,
    val connected: Boolean,
    val candidates: Int,
    val repliedFrom: String,
    val looped: Int,
)

data class IpInfo(val ip: String, val city: String, val country: String, val org: String)

data class AppDetail(
    val uid: Int,
    val label: String,
    val pkg: String?,
    val wifiRx: Long,
    val wifiTx: Long,
    val mobileRx: Long,
    val mobileTx: Long,
    val domains: List<DomainStat>,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val db = LookupDb.get(app)
    val resolver = AppResolver(app)
    private val prefs = VpnState.prefs(app)
    private val mutex = Mutex()

    val running: StateFlow<Boolean> = VpnState.running

    private val _range = MutableStateFlow(Range.TODAY)
    val range = _range.asStateFlow()

    private val _sort = MutableStateFlow(AppSort.DATA)
    val sort = _sort.asStateFlow()

    private val _dash = MutableStateFlow(DashState())
    val dash = _dash.asStateFlow()

    private val _live = MutableStateFlow<List<Lookup>>(emptyList())
    val live = _live.asStateFlow()

    private val _filter = MutableStateFlow("")
    val filter = _filter.asStateFlow()

    private val _block: MutableStateFlow<Boolean>
    val block: StateFlow<Boolean>

    private val _unprotected: MutableStateFlow<Set<String>>
    val unprotected: StateFlow<Set<String>>

    private val _blockedRules: MutableStateFlow<Set<String>>
    val blockedRules: StateFlow<Set<String>>

    private val _allowedRules: MutableStateFlow<Set<String>>
    val allowedRules: StateFlow<Set<String>>

    val tunnelStatus: StateFlow<String> = VpnState.tunnelStatus
    val routeName: StateFlow<String?> = VpnState.routeName

    private val _routes = MutableStateFlow<List<RouteItem>>(emptyList())
    val routes = _routes.asStateFlow()

    private val _selectedRoute = MutableStateFlow<String?>(null)
    val selectedRoute = _selectedRoute.asStateFlow()

    private val _ip = MutableStateFlow<IpInfo?>(null)
    val ip = _ip.asStateFlow()

    private val _ipChecking = MutableStateFlow(false)
    val ipChecking = _ipChecking.asStateFlow()

    private val _diag = MutableStateFlow<TunnelDiag?>(null)
    val diag = _diag.asStateFlow()

    private val _trackers = MutableStateFlow(TrackerState())
    val trackers = _trackers.asStateFlow()

    private val _selectedUid = MutableStateFlow<Int?>(null)
    val selectedUid = _selectedUid.asStateFlow()

    private val _detail = MutableStateFlow<AppDetail?>(null)
    val detail = _detail.asStateFlow()

    private var usageCache: Map<Int, AppUsage> = emptyMap()
    private var usageKey: Range? = null
    private var usageAt = 0L

    init {
        VpnState.load(app)
        _block = MutableStateFlow(VpnState.blockTrackers)
        block = _block.asStateFlow()
        _unprotected = MutableStateFlow(VpnState.unprotected)
        unprotected = _unprotected.asStateFlow()
        _blockedRules = MutableStateFlow(VpnState.blockedDomains)
        blockedRules = _blockedRules.asStateFlow()
        _allowedRules = MutableStateFlow(VpnState.allowedDomains)
        allowedRules = _allowedRules.asStateFlow()
        loadRoutes()
    }

    private fun loadRoutes() {
        val ctx = getApplication<Application>()
        _routes.value = Routes.list(ctx).map { RouteItem(it.id, it.flag, it.label, it.serverTag) }
        _selectedRoute.value = Routes.selectedId(ctx)
    }

    /** Picks a location (null = direct). Restarts the VPN if it is running. */
    fun selectRoute(id: String?) {
        val ctx = getApplication<Application>()
        Routes.select(ctx, id)
        _selectedRoute.value = id
        _ip.value = null
        if (VpnState.running.value) {
            ctx.startService(Intent(ctx, MonitorVpnService::class.java).setAction(MonitorVpnService.ACTION_RESTART))
        }
    }

    /** Imports a WireGuard file. Returns a message for the user. */
    suspend fun importRoute(uri: Uri): String = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        try {
            var name = "Location"
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
            }
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext "Couldn't open that file"
            if (bytes.size > 64 * 1024) return@withContext "That file is too big to be a WireGuard config"
            val cfg = Routes.import(ctx, String(bytes, Charsets.UTF_8), name)
            withContext(Dispatchers.Main) { loadRoutes() }
            "Added ${cfg.flag} ${cfg.label} (${cfg.serverTag})"
        } catch (e: IllegalArgumentException) {
            e.message ?: "Not a valid WireGuard file"
        } catch (e: Exception) {
            "Couldn't import: ${e.message}"
        }
    }

    fun deleteRoute(id: String) {
        val ctx = getApplication<Application>()
        val wasSelected = Routes.selectedId(ctx) == id
        Routes.delete(ctx, id)
        loadRoutes()
        if (wasSelected) selectRoute(null)
    }

    fun refreshDiag() {
        val t = VpnState.activeTunnel
        _diag.value = t?.let {
            TunnelDiag(
                endpoint = it.endpointText(),
                attempts = it.initiationsSent.get(),
                responses = it.responsesReceived.get(),
                cookies = it.cookiesReceived.get(),
                data = it.dataReceived.get(),
                rejected = it.rejectedReceived.get(),
                lastAny = it.lastReceivedAny,
                lastHandshake = it.lastHandshakeMs(),
                tx = it.txBytes.get(),
                rx = it.rxBytes.get(),
                error = it.lastError ?: "",
                connected = it.isConnected,
                candidates = it.endpointCount(),
                repliedFrom = it.repliedFrom ?: "",
                looped = VpnState.loopedPackets.get(),
            )
        }
    }

    /** A readable summary of the selected location file, without any keys. */
    fun routeSummary(): String {
        val r = Routes.selected(getApplication()) ?: return "No location selected"
        return buildString {
            appendLine("Location: ${r.flag} ${r.label} (${r.name})")
            appendLine("Server: ${r.endpointHost}:${r.endpointPort}")
            appendLine("Exact server tried first: ${r.serverHost ?: "(none found in file name)"}")
            appendLine("Address: ${r.address}/${r.prefix}")
            appendLine("DNS: " + r.dns.joinToString(", ") { it.hostAddress ?: "" }.ifEmpty { "(none, using Nord 103.86.96.100)" })
            appendLine("MTU: ${r.mtu} · Keepalive: ${r.keepalive}s · Preshared key: ${if (r.psk != null) "yes" else "no"}")
            append("Server key starts: " + java.util.Base64.getEncoder().encodeToString(r.peerKey).take(8) + "…")
        }
    }

    /** Looks up the public IP the internet sees right now. */
    suspend fun checkIp() {
        if (_ipChecking.value) return
        _ipChecking.value = true
        try {
            _ip.value = withContext(Dispatchers.IO) {
                try {
                    val c = URL("https://ipinfo.io/json").openConnection() as HttpURLConnection
                    c.connectTimeout = 8000
                    c.readTimeout = 8000
                    c.setRequestProperty("Accept", "application/json")
                    val txt = c.inputStream.bufferedReader().use { it.readText() }
                    c.disconnect()
                    val j = JSONObject(txt)
                    IpInfo(j.optString("ip"), j.optString("city"), j.optString("country"), j.optString("org"))
                } catch (e: Exception) {
                    null
                }
            }
        } finally {
            _ipChecking.value = false
        }
    }

    /** Sets your own rule for [domain]: block it, always allow it, or (null) remove the rule. */
    fun setRule(domain: String, rule: Rule?) {
        var b = _blockedRules.value - domain
        var a = _allowedRules.value - domain
        when (rule) {
            Rule.BLOCK -> b = b + domain
            Rule.ALLOW -> a = a + domain
            null -> {}
        }
        _blockedRules.value = b
        _allowedRules.value = a
        VpnState.blockedDomains = b
        VpnState.allowedDomains = a
        prefs.edit()
            .putStringSet("rule_block", HashSet(b))
            .putStringSet("rule_allow", HashSet(a))
            .apply()
    }

    /** Builds an Excel workbook of the last 7 days and returns the file (in the app's cache). */
    suspend fun exportExcel(): File = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        val since = startOf(Range.WEEK)
        val now = System.currentTimeMillis()
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fun mb(b: Long): Double = Math.round(b / 1048576.0 * 100.0) / 100.0

        val rows = db.exportRows(since, 50_000)
        val connections = ArrayList<List<Any?>>(rows.size + 1)
        connections.add(listOf("Time", "App", "Package", "Server", "Type", "Tracker company", "Tracker", "Blocked", "IP addresses"))
        rows.forEach { l ->
            val m = resolver.meta(l.uid)
            connections.add(
                listOf(
                    timeFmt.format(Date(l.ts)), m.label, l.pkg ?: m.pkg ?: "", l.domain, Packets.typeName(l.qtype),
                    if (l.tracker) (Trackers.labelOf(l.domain) ?: "Blocked by you") else "",
                    if (l.tracker) "Yes" else "No", if (l.blocked) "Yes" else "No", l.answers,
                )
            )
        }

        val usage = DataUsage.query(ctx, since, now + 60_000)
        val perApp = db.perApp(since).associateBy { it.uid }
        val pairs = db.trackerPairs(since)
        val pairsByUid = pairs.groupBy { it.uid }
        val uids = HashSet<Int>(perApp.keys)
        usage.values.filter { it.total > 0 }.forEach { uids.add(it.uid) }
        val appRows = uids.map { uid ->
            val m = resolver.meta(uid)
            val ls = perApp[uid]
            val u = usage[uid]
            val tp = pairsByUid[uid].orEmpty()
            listOf<Any?>(
                m.label, m.pkg ?: ls?.pkg ?: "", ls?.count ?: 0, ls?.domains ?: 0,
                tp.sumOf { it.count }, tp.sumOf { it.blocked },
                mb(u?.tx ?: 0), mb(u?.rx ?: 0),
                mb(u?.wifiTx ?: 0), mb(u?.wifiRx ?: 0), mb(u?.mobileTx ?: 0), mb(u?.mobileRx ?: 0),
                tp.mapNotNull { Trackers.labelOf(it.domain) }.distinct().joinToString(", "),
            )
        }.sortedByDescending { (it[6] as Double) + (it[7] as Double) }
        val apps = ArrayList<List<Any?>>()
        apps.add(
            listOf(
                "App", "Package", "Lookups", "Servers", "Tracker attempts", "Blocked",
                "Sent (MB)", "Received (MB)", "Wi-Fi sent (MB)", "Wi-Fi received (MB)",
                "Mobile sent (MB)", "Mobile received (MB)", "Tracker companies",
            )
        )
        apps.addAll(appRows)

        val companies = ArrayList<List<Any?>>()
        companies.add(listOf("Company", "Attempts", "Blocked", "Apps", "Apps using it", "Servers"))
        pairs.groupBy { Trackers.labelOf(it.domain) ?: "Blocked by you" }
            .map { (company, list) ->
                listOf<Any?>(
                    company, list.sumOf { it.count }, list.sumOf { it.blocked }, list.map { it.uid }.toSet().size,
                    list.map { resolver.meta(it.uid).label }.distinct().joinToString(", "),
                    list.map { it.domain }.distinct().joinToString(", "),
                )
            }
            .sortedByDescending { it[1] as Int }
            .forEach { companies.add(it) }

        val servers = ArrayList<List<Any?>>()
        servers.add(listOf("Server", "Lookups", "Tracker company", "Blocked", "Last seen", "IP addresses"))
        db.topDomains(since, 5000).forEach { d ->
            servers.add(
                listOf(
                    d.domain, d.count, if (d.tracker) (Trackers.labelOf(d.domain) ?: "Blocked by you") else "",
                    d.blocked, timeFmt.format(Date(d.lastTs)), d.answers,
                )
            )
        }

        val rules = ArrayList<List<Any?>>()
        rules.add(listOf("Rule", "Address"))
        _blockedRules.value.sorted().forEach { rules.add(listOf("Block", it)) }
        _allowedRules.value.sorted().forEach { rules.add(listOf("Always allow", it)) }
        _unprotected.value.sorted().forEach { rules.add(listOf("Protection off for app", it)) }

        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        val file = File(dir, "NetWatch_$stamp.xlsx")
        Xlsx.write(
            file,
            listOf(
                XSheet("Connections", listOf(20.0, 22.0, 30.0, 40.0, 8.0, 22.0, 9.0, 9.0, 40.0), connections),
                XSheet("Apps", listOf(24.0, 32.0, 10.0, 10.0, 16.0, 10.0, 11.0, 14.0, 14.0, 18.0, 16.0, 19.0, 40.0), apps),
                XSheet("Tracker companies", listOf(24.0, 10.0, 10.0, 8.0, 40.0, 50.0), companies),
                XSheet("Servers", listOf(40.0, 10.0, 22.0, 10.0, 20.0, 40.0), servers),
                XSheet("My rules", listOf(24.0, 40.0), rules),
            ),
        )
        file
    }

    fun setProtected(pkg: String, protect: Boolean) {
        val next = if (protect) _unprotected.value - pkg else _unprotected.value + pkg
        _unprotected.value = next
        VpnState.unprotected = next
        prefs.edit().putStringSet("unprotected", HashSet(next)).apply()
    }

    fun setRange(r: Range) {
        _range.value = r
    }

    fun setSort(s: AppSort) {
        _sort.value = s
        _dash.value = _dash.value.copy(apps = sortApps(_dash.value.apps, s))
    }

    fun setFilter(f: String) {
        _filter.value = f
    }

    fun setBlock(b: Boolean) {
        _block.value = b
        VpnState.blockTrackers = b
        prefs.edit().putBoolean("block", b).apply()
    }

    fun select(uid: Int?) {
        _selectedUid.value = uid
        if (uid == null) _detail.value = null
    }

    suspend fun clearHistory() {
        withContext(Dispatchers.IO) { db.clear() }
        refresh()
    }

    private fun startOf(r: Range): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (r == Range.WEEK) c.add(Calendar.DAY_OF_YEAR, -6)
        return c.timeInMillis
    }

    private fun sortApps(list: List<AppRow>, s: AppSort): List<AppRow> = when (s) {
        AppSort.DATA -> list.sortedWith(compareByDescending<AppRow> { it.rx + it.tx }.thenByDescending { it.lookups })
        AppSort.LOOKUPS -> list.sortedWith(compareByDescending<AppRow> { it.lookups }.thenByDescending { it.rx + it.tx })
        AppSort.TRACKERS -> list.sortedWith(compareByDescending<AppRow> { it.trackers }.thenByDescending { it.lookups })
    }

    suspend fun refresh(): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            val r = _range.value
            val since = startOf(r)
            val now = System.currentTimeMillis()

            val access = DataUsage.hasAccess(ctx)
            if (usageKey != r || now - usageAt > 20_000) {
                usageCache = DataUsage.query(ctx, since, now + 60_000)
                usageKey = r
                usageAt = now
            }
            val usage = usageCache

            val totals = db.totals(since)
            val bucketMs: Long
            val n: Int
            val labels: List<String>
            if (r == Range.TODAY) {
                bucketMs = 3600_000L
                n = 24
                labels = (0 until 24).map { if (it % 6 == 0) it.toString() else "" }
            } else {
                bucketMs = 24 * 3600_000L
                n = 7
                val fmt = SimpleDateFormat("EEE", Locale.getDefault())
                labels = (0 until 7).map { fmt.format(Date(since + it * bucketMs + 3600_000L)) }
            }
            val buckets = db.buckets(since, bucketMs, n)
            val top = db.topDomains(since, 10)

            val lookupStats = db.perApp(since).associateBy { it.uid }
            val uids = HashSet<Int>()
            uids.addAll(lookupStats.keys)
            usage.values.filter { it.total > 0 }.forEach { uids.add(it.uid) }
            val rows = uids.map { uid ->
                val ls = lookupStats[uid]
                val u = usage[uid]
                val meta = resolver.meta(uid)
                AppRow(
                    uid = uid,
                    label = meta.label,
                    pkg = meta.pkg ?: ls?.pkg,
                    lookups = ls?.count ?: 0,
                    domains = ls?.domains ?: 0,
                    trackers = ls?.trackers ?: 0,
                    lastTs = ls?.lastTs ?: 0,
                    rx = u?.rx ?: 0,
                    tx = u?.tx ?: 0,
                )
            }
            _dash.value = DashState(
                loaded = true,
                totals = totals,
                buckets = buckets,
                bucketLabels = labels,
                topDomains = top,
                apps = sortApps(rows, _sort.value),
                totalRx = usage.values.sumOf { it.rx },
                totalTx = usage.values.sumOf { it.tx },
                usageAccess = access,
            )

            _live.value = db.recent(300, _filter.value)
            withContext(Dispatchers.Main) { refreshDiag() }

            val pairs = db.trackerPairs(since)
            val appTrackers = pairs.groupBy { it.uid }.map { (uid, list) ->
                val meta = resolver.meta(uid)
                AppTrackers(
                    uid = uid,
                    label = meta.label,
                    pkg = meta.pkg ?: list.firstNotNullOfOrNull { it.pkg },
                    attempts = list.sumOf { it.count },
                    blocked = list.sumOf { it.blocked },
                    companies = list.map { Trackers.labelOf(it.domain) ?: "Blocked by you" }
                        .groupingBy { it }.eachCount().entries
                        .sortedByDescending { it.value }.map { it.key },
                )
            }.sortedByDescending { it.attempts }
            val companies = pairs.groupBy { Trackers.labelOf(it.domain) ?: "Blocked by you" }.map { (company, list) ->
                CompanyStat(
                    company = company,
                    attempts = list.sumOf { it.count },
                    blocked = list.sumOf { it.blocked },
                    apps = list.map { it.uid }.toSet().size,
                    domains = list.groupBy { it.domain }
                        .entries.sortedByDescending { e -> e.value.sumOf { it.count } }
                        .map { it.key },
                )
            }.sortedByDescending { it.attempts }
            _trackers.value = TrackerState(
                attempts = pairs.sumOf { it.count },
                blocked = pairs.sumOf { it.blocked },
                apps = appTrackers,
                companies = companies,
            )

            val sel = _selectedUid.value
            if (sel != null) {
                val meta = resolver.meta(sel)
                val u = usage[sel]
                _detail.value = AppDetail(
                    uid = sel,
                    label = meta.label,
                    pkg = meta.pkg,
                    wifiRx = u?.wifiRx ?: 0,
                    wifiTx = u?.wifiTx ?: 0,
                    mobileRx = u?.mobileRx ?: 0,
                    mobileTx = u?.mobileTx ?: 0,
                    domains = db.appDomains(sel, since),
                )
            }
        }
    }
}
