package com.karthik.unicorn

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class RecentFile(val path: String, val time: Long)

/** How far someone got: page 12 of 80, or 12 minutes of 48 (in milliseconds). */
class Spot(val at: Long, val of: Long) {
    val part: Float get() = if (of > 0) (at.toDouble() / of).toFloat().coerceIn(0f, 1f) else 0f
}

/** What was opened, searched for and copied to lately. Compose state; write on the main thread. Never leaves the phone. */
object Recents {
    private const val SEP = "\u0001"
    private var sp: SharedPreferences? = null

    var opened by mutableStateOf<List<RecentFile>>(emptyList())
        private set
    var searches by mutableStateOf<List<String>>(emptyList())
        private set
    /** Folders things were copied or moved to. */
    var targets by mutableStateOf<List<String>>(emptyList())
        private set

    /** Where people stopped in films and long documents, oldest first. */
    var spots by mutableStateOf<Map<String, Spot>>(emptyMap())
        private set

    fun init(ctx: Context) {
        if (sp != null) return
        val p = ctx.applicationContext.getSharedPreferences("recents", Context.MODE_PRIVATE)
        opened = lines(p, "opened").mapNotNull { l ->
            val a = l.split(SEP)
            val t = a.getOrNull(1)?.toLongOrNull()
            if (a.size == 2 && t != null) RecentFile(a[0], t) else null
        }
        searches = lines(p, "searches")
        targets = lines(p, "targets")
        spots = lines(p, "spots").mapNotNull { l -> readSpot(l) }.toMap()
        sp = p
    }

    private fun lines(p: SharedPreferences, key: String) = (p.getString(key, "") ?: "").split("\n").filter { it.isNotEmpty() }

    private fun put(key: String, v: List<String>) { sp?.edit()?.putString(key, v.joinToString("\n"))?.apply() }

    fun open(path: String) {
        if (path.contains('\n') || path.contains(SEP) || path.contains("/vault_tmp/") || path.contains("/cache/")) return
        opened = (listOf(RecentFile(path, System.currentTimeMillis())) + opened.filter { it.path != path }).take(30)
        put("opened", opened.map { it.path + SEP + it.time })
    }

    fun forget(path: String) {
        opened = opened.filter { it.path != path }
        put("opened", opened.map { it.path + SEP + it.time })
        if (path in spots) putSpots(spots - path)
    }

    private fun readSpot(line: String): Pair<String, Spot>? {
        val a = line.split(SEP)
        val at = a.getOrNull(1)?.toLongOrNull()
        val of = a.getOrNull(2)?.toLongOrNull()
        return if (a.size == 3 && a[0].isNotEmpty() && at != null && of != null && at in 0..of) a[0] to Spot(at, of) else null
    }

    private fun putSpots(m: Map<String, Spot>) {
        spots = m
        put("spots", m.map { (k, v) -> k + SEP + v.at + SEP + v.of })
    }

    /** Remembers the place in a film or document. Barely started or nearly finished counts as nothing to go back to. */
    fun keepSpot(path: String, at: Long, of: Long) {
        if (of <= 0 || path.isEmpty() || path.contains('\n') || path.contains(SEP) || path.contains("/vault_tmp/") || path.contains("/cache/")) return
        val part = at.toDouble() / of
        val m = LinkedHashMap(spots)
        m.remove(path)
        if (part > 0.02 && part < 0.95) m[path] = Spot(at, of)
        while (m.size > 100) m.remove(m.keys.first())
        if (m != spots) putSpots(m)
    }

    fun search(q: String) {
        val t = q.trim().replace("\n", " ")
        if (t.length < 2) return
        searches = (listOf(t) + searches.filter { !it.equals(t, true) }).take(12)
        put("searches", searches)
    }

    fun clearSearches() { searches = emptyList(); put("searches", emptyList()) }

    fun target(dir: String) {
        if (dir.contains('\n')) return
        targets = (listOf(dir) + targets.filter { it != dir }).take(8)
        put("targets", targets)
    }

    fun clearAll() {
        opened = emptyList()
        searches = emptyList()
        targets = emptyList()
        spots = emptyMap()
        sp?.edit()?.putString("opened", "")?.putString("searches", "")?.putString("targets", "")?.putString("spots", "")?.apply()
    }

    fun pathChanged(old: String, new: String) {
        if (opened.any { it.path == old }) {
            opened = opened.map { if (it.path == old) RecentFile(new, it.time) else it }
            put("opened", opened.map { it.path + SEP + it.time })
        }
    }
}
