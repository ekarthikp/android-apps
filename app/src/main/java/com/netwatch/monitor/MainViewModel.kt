package com.netwatch.monitor

import android.app.Application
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

            val pairs = db.trackerPairs(since)
            val appTrackers = pairs.groupBy { it.uid }.map { (uid, list) ->
                val meta = resolver.meta(uid)
                AppTrackers(
                    uid = uid,
                    label = meta.label,
                    pkg = meta.pkg ?: list.firstNotNullOfOrNull { it.pkg },
                    attempts = list.sumOf { it.count },
                    blocked = list.sumOf { it.blocked },
                    companies = list.mapNotNull { Trackers.ownerOf(it.domain) }
                        .groupingBy { it }.eachCount().entries
                        .sortedByDescending { it.value }.map { it.key },
                )
            }.sortedByDescending { it.attempts }
            val companies = pairs.groupBy { Trackers.ownerOf(it.domain) ?: "Other" }.map { (company, list) ->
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
