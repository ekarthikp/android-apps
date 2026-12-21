package com.karthik.unicorn

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class RecentFile(val path: String, val time: Long)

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
        sp?.edit()?.putString("opened", "")?.putString("searches", "")?.putString("targets", "")?.apply()
    }

    fun pathChanged(old: String, new: String) {
        if (opened.any { it.path == old }) {
            opened = opened.map { if (it.path == old) RecentFile(new, it.time) else it }
            put("opened", opened.map { it.path + SEP + it.time })
        }
    }
}
