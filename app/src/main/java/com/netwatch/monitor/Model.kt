package com.netwatch.monitor

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.ConcurrentHashMap

data class Lookup(
    val ts: Long,
    val uid: Int,
    val pkg: String?,
    val domain: String,
    val qtype: Int,
    val answers: String,
    val tracker: Boolean,
    val blocked: Boolean,
)

data class DomainStat(
    val domain: String,
    val count: Int,
    val lastTs: Long,
    val tracker: Boolean,
    val blocked: Int,
    val answers: String,
)

data class AppLookupStat(
    val uid: Int,
    val pkg: String?,
    val count: Int,
    val domains: Int,
    val trackers: Int,
    val lastTs: Long,
)

data class TrackerPair(
    val uid: Int,
    val pkg: String?,
    val domain: String,
    val count: Int,
    val blocked: Int,
    val lastTs: Long,
)

data class Totals(
    val lookups: Int = 0,
    val trackers: Int = 0,
    val blocked: Int = 0,
    val domains: Int = 0,
    val apps: Int = 0,
)

enum class Rule { ALLOW, BLOCK }

/** Shared state between the VPN service and the UI (same process). */
object VpnState {
    val running = MutableStateFlow(false)

    /** Location connection status text ("" when running direct). */
    val tunnelStatus = MutableStateFlow("")

    /** Flag + name of the location in use, or null for direct. */
    val routeName = MutableStateFlow<String?>(null)

    /** The live WireGuard tunnel, for the diagnostics screen. */
    @Volatile
    var activeTunnel: com.netwatch.monitor.wg.WgTunnel? = null

    /** Our own connection packets that came back into the VPN (would mean they couldn't leave the phone). */
    val loopedPackets = java.util.concurrent.atomic.AtomicInteger()

    @Volatile
    var blockTrackers = true

    /** Package names where tracker blocking is switched off (app broke, etc.). */
    @Volatile
    var unprotected: Set<String> = emptySet()

    /** Your own rules: addresses you blocked or always allow (a rule also covers sub-addresses). */
    @Volatile
    var blockedDomains: Set<String> = emptySet()

    @Volatile
    var allowedDomains: Set<String> = emptySet()

    fun shouldBlock(pkg: String?): Boolean = blockTrackers && (pkg == null || pkg !in unprotected)

    /** The most specific rule matching [domain], if any. */
    fun ruleFor(domain: String): Rule? {
        val allowed = allowedDomains
        val blocked = blockedDomains
        if (allowed.isEmpty() && blocked.isEmpty()) return null
        var d = domain
        while (true) {
            if (d in allowed) return Rule.ALLOW
            if (d in blocked) return Rule.BLOCK
            val dot = d.indexOf('.')
            if (dot < 0 || dot == d.length - 1) return null
            d = d.substring(dot + 1)
        }
    }

    fun load(ctx: Context) {
        val p = prefs(ctx)
        blockTrackers = p.getBoolean("block", true)
        unprotected = p.getStringSet("unprotected", emptySet())?.toSet() ?: emptySet()
        blockedDomains = p.getStringSet("rule_block", emptySet())?.toSet() ?: emptySet()
        allowedDomains = p.getStringSet("rule_allow", emptySet())?.toSet() ?: emptySet()
    }

    private val _events = MutableSharedFlow<Lookup>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<Lookup> = _events

    fun emit(l: Lookup) {
        _events.tryEmit(l)
    }

    fun prefs(ctx: Context) = ctx.getSharedPreferences("netwatch", Context.MODE_PRIVATE)
}

class LookupDb private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "netwatch.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE lookups (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, " +
                "uid INTEGER NOT NULL, pkg TEXT, domain TEXT NOT NULL, qtype INTEGER NOT NULL, " +
                "answers TEXT, tracker INTEGER NOT NULL, blocked INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX idx_lookups_ts ON lookups(ts)")
        db.execSQL("CREATE INDEX idx_lookups_uid ON lookups(uid, ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun insert(l: Lookup) {
        val v = ContentValues().apply {
            put("ts", l.ts)
            put("uid", l.uid)
            put("pkg", l.pkg)
            put("domain", l.domain)
            put("qtype", l.qtype)
            put("answers", l.answers)
            put("tracker", if (l.tracker) 1 else 0)
            put("blocked", if (l.blocked) 1 else 0)
        }
        writableDatabase.insert("lookups", null, v)
    }

    fun recent(limit: Int, filter: String): List<Lookup> {
        val out = ArrayList<Lookup>()
        val like = "%" + filter.trim().lowercase() + "%"
        readableDatabase.rawQuery(
            "SELECT ts, uid, pkg, domain, qtype, answers, tracker, blocked FROM lookups " +
                "WHERE domain LIKE ? OR IFNULL(pkg,'') LIKE ? ORDER BY id DESC LIMIT ?",
            arrayOf(like, like, limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Lookup(
                        ts = c.getLong(0),
                        uid = c.getInt(1),
                        pkg = if (c.isNull(2)) null else c.getString(2),
                        domain = c.getString(3),
                        qtype = c.getInt(4),
                        answers = if (c.isNull(5)) "" else c.getString(5),
                        tracker = c.getInt(6) != 0,
                        blocked = c.getInt(7) != 0,
                    )
                )
            }
        }
        return out
    }

    /** Oldest-first rows for export. */
    fun exportRows(since: Long, limit: Int): List<Lookup> {
        val out = ArrayList<Lookup>()
        readableDatabase.rawQuery(
            "SELECT ts, uid, pkg, domain, qtype, answers, tracker, blocked FROM lookups " +
                "WHERE ts >= ? ORDER BY id DESC LIMIT ?",
            arrayOf(since.toString(), limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Lookup(
                        ts = c.getLong(0),
                        uid = c.getInt(1),
                        pkg = if (c.isNull(2)) null else c.getString(2),
                        domain = c.getString(3),
                        qtype = c.getInt(4),
                        answers = if (c.isNull(5)) "" else c.getString(5),
                        tracker = c.getInt(6) != 0,
                        blocked = c.getInt(7) != 0,
                    )
                )
            }
        }
        out.reverse()
        return out
    }

    fun totals(since: Long): Totals {
        readableDatabase.rawQuery(
            "SELECT COUNT(*), IFNULL(SUM(tracker),0), IFNULL(SUM(blocked),0), COUNT(DISTINCT domain), " +
                "COUNT(DISTINCT uid) FROM lookups WHERE ts >= ?",
            arrayOf(since.toString()),
        ).use { c ->
            if (c.moveToFirst()) {
                return Totals(c.getInt(0), c.getInt(1), c.getInt(2), c.getInt(3), c.getInt(4))
            }
        }
        return Totals()
    }

    fun buckets(since: Long, bucketMs: Long, n: Int): IntArray {
        val out = IntArray(n)
        readableDatabase.rawQuery(
            "SELECT (ts - ?) / ? AS b, COUNT(*) FROM lookups WHERE ts >= ? GROUP BY b",
            arrayOf(since.toString(), bucketMs.toString(), since.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val b = c.getLong(0).toInt()
                if (b in 0 until n) out[b] = c.getInt(1)
            }
        }
        return out
    }

    fun topDomains(since: Long, limit: Int): List<DomainStat> = domainQuery(
        "SELECT domain, COUNT(*) c, MAX(ts), MAX(tracker), SUM(blocked), MAX(IFNULL(answers,'')) " +
            "FROM lookups WHERE ts >= ? GROUP BY domain ORDER BY c DESC LIMIT ?",
        arrayOf(since.toString(), limit.toString()),
    )

    fun appDomains(uid: Int, since: Long): List<DomainStat> = domainQuery(
        "SELECT domain, COUNT(*) c, MAX(ts), MAX(tracker), SUM(blocked), MAX(IFNULL(answers,'')) " +
            "FROM lookups WHERE uid = ? AND ts >= ? GROUP BY domain ORDER BY c DESC LIMIT 500",
        arrayOf(uid.toString(), since.toString()),
    )

    private fun domainQuery(sql: String, args: Array<String>): List<DomainStat> {
        val out = ArrayList<DomainStat>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                out.add(
                    DomainStat(
                        domain = c.getString(0),
                        count = c.getInt(1),
                        lastTs = c.getLong(2),
                        tracker = c.getInt(3) != 0,
                        blocked = c.getInt(4),
                        answers = if (c.isNull(5)) "" else c.getString(5),
                    )
                )
            }
        }
        return out
    }

    fun perApp(since: Long): List<AppLookupStat> {
        val out = ArrayList<AppLookupStat>()
        readableDatabase.rawQuery(
            "SELECT uid, MAX(pkg), COUNT(*), COUNT(DISTINCT domain), IFNULL(SUM(tracker),0), MAX(ts) " +
                "FROM lookups WHERE ts >= ? GROUP BY uid",
            arrayOf(since.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    AppLookupStat(
                        uid = c.getInt(0),
                        pkg = if (c.isNull(1)) null else c.getString(1),
                        count = c.getInt(2),
                        domains = c.getInt(3),
                        trackers = c.getInt(4),
                        lastTs = c.getLong(5),
                    )
                )
            }
        }
        return out
    }

    fun trackerPairs(since: Long): List<TrackerPair> {
        val out = ArrayList<TrackerPair>()
        readableDatabase.rawQuery(
            "SELECT uid, MAX(pkg), domain, COUNT(*), IFNULL(SUM(blocked),0), MAX(ts) FROM lookups " +
                "WHERE tracker = 1 AND ts >= ? GROUP BY uid, domain",
            arrayOf(since.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    TrackerPair(
                        uid = c.getInt(0),
                        pkg = if (c.isNull(1)) null else c.getString(1),
                        domain = c.getString(2),
                        count = c.getInt(3),
                        blocked = c.getInt(4),
                        lastTs = c.getLong(5),
                    )
                )
            }
        }
        return out
    }

    fun prune(before: Long) {
        writableDatabase.delete("lookups", "ts < ?", arrayOf(before.toString()))
    }

    fun clear() {
        writableDatabase.delete("lookups", null, null)
    }

    companion object {
        @Volatile
        private var instance: LookupDb? = null

        fun get(ctx: Context): LookupDb =
            instance ?: synchronized(this) {
                instance ?: LookupDb(ctx.applicationContext).also { instance = it }
            }
    }
}

data class AppMeta(val uid: Int, val label: String, val pkg: String?)

class AppResolver(ctx: Context) {
    private val pm: PackageManager = ctx.applicationContext.packageManager
    private val cache = ConcurrentHashMap<Int, AppMeta>()
    private val icons = ConcurrentHashMap<String, ImageBitmap>()

    fun meta(uid: Int): AppMeta = cache.getOrPut(uid) { resolve(uid) }

    private fun specialName(uid: Int): String? {
        if (uid < 0) {
            return when (uid) {
                -4 -> "Uninstalled apps"
                -5 -> "Hotspot / tethering"
                else -> "Unknown app"
            }
        }
        return when (uid % 100000) {
            0 -> "Android (kernel)"
            1000 -> "Android System"
            1001 -> "Phone service"
            1013 -> "Media server"
            1051 -> "DNS resolver"
            1073 -> "Network stack"
            else -> null
        }
    }

    private fun resolve(uid: Int): AppMeta {
        val special = specialName(uid)
        val pkgs = if (uid >= 0) {
            try {
                pm.getPackagesForUid(uid)
            } catch (e: Exception) {
                null
            }
        } else null
        if (special != null) return AppMeta(uid, special, pkgs?.firstOrNull())
        if (pkgs.isNullOrEmpty()) return AppMeta(uid, "App #$uid", null)
        val pkg = pkgs.first()
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        val extra = if (pkgs.size > 1) " (+${pkgs.size - 1})" else ""
        return AppMeta(uid, label + extra, pkg)
    }

    fun icon(pkg: String?): ImageBitmap? {
        if (pkg == null) return null
        icons[pkg]?.let { return it }
        return try {
            val bmp = pm.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap()
            icons[pkg] = bmp
            bmp
        } catch (e: Exception) {
            null
        }
    }
}

class AppUsage(val uid: Int) {
    var wifiRx = 0L
    var wifiTx = 0L
    var mobileRx = 0L
    var mobileTx = 0L
    val rx get() = wifiRx + mobileRx
    val tx get() = wifiTx + mobileTx
    val total get() = rx + tx
}

object DataUsage {
    fun hasAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        if (mode == AppOpsManager.MODE_DEFAULT) {
            return ctx.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    @Suppress("DEPRECATION")
    fun query(ctx: Context, start: Long, end: Long): Map<Int, AppUsage> {
        val map = HashMap<Int, AppUsage>()
        if (!hasAccess(ctx)) return map
        val nsm = ctx.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        for (type in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
            try {
                val stats = nsm.querySummary(type, null, start, end)
                val bucket = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(bucket)
                    val u = map.getOrPut(bucket.uid) { AppUsage(bucket.uid) }
                    if (type == ConnectivityManager.TYPE_WIFI) {
                        u.wifiRx += bucket.rxBytes
                        u.wifiTx += bucket.txBytes
                    } else {
                        u.mobileRx += bucket.rxBytes
                        u.mobileTx += bucket.txBytes
                    }
                }
                stats.close()
            } catch (e: Exception) {
                // Mobile stats can be unavailable on older Android versions or Wi-Fi-only devices.
            }
        }
        return map
    }
}
