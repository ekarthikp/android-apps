package com.ekarthikp.taipeitalk.zen

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import kotlin.math.max

/**
 * Zen Mode: chosen apps stay locked until you have earned time by studying.
 * Shared by the app UI and the accessibility service (same process).
 */
class ZenManager(private val ctx: Context) {
    data class State(
        val enabled: Boolean = false,
        val strict: Boolean = true,
        val blocked: Set<String> = emptySet(),
        val balanceSec: Long = 0,
        val day: Long = 0,
        val freeMinutes: Int = 5,
        val lessonMinutes: Int = 15,
        val penaltyMinutes: Int = 5,
        val emergencyLeft: Int = 2,
        val unlockAt: Long = 0,
        val earnedToday: Int = 0,
        val usedTodaySec: Long = 0,
        val lastNote: String = "",
    ) {
        val balanceMinutes: Int get() = ((balanceSec + 59) / 60).toInt()
    }

    private val prefs = ctx.getSharedPreferences("zen", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()
    val value: State get() = _state.value

    @Volatile
    var serviceConnected = false

    private fun today(): Long = LocalDate.now().toEpochDay()

    private fun load(): State = State(
        enabled = prefs.getBoolean("enabled", false),
        strict = prefs.getBoolean("strict", true),
        blocked = prefs.getStringSet("blocked", emptySet())?.toSet() ?: emptySet(),
        balanceSec = prefs.getLong("balanceSec", 0),
        day = prefs.getLong("day", 0),
        freeMinutes = prefs.getInt("freeMinutes", 5),
        lessonMinutes = prefs.getInt("lessonMinutes", 15),
        penaltyMinutes = prefs.getInt("penaltyMinutes", 5),
        emergencyLeft = prefs.getInt("emergencyLeft", 2),
        unlockAt = prefs.getLong("unlockAt", 0),
        earnedToday = prefs.getInt("earnedToday", 0),
        usedTodaySec = prefs.getLong("usedTodaySec", 0),
        lastNote = prefs.getString("lastNote", "") ?: "",
    )

    private fun save(s: State) {
        prefs.edit()
            .putBoolean("enabled", s.enabled)
            .putBoolean("strict", s.strict)
            .putStringSet("blocked", s.blocked)
            .putLong("balanceSec", s.balanceSec)
            .putLong("day", s.day)
            .putInt("freeMinutes", s.freeMinutes)
            .putInt("lessonMinutes", s.lessonMinutes)
            .putInt("penaltyMinutes", s.penaltyMinutes)
            .putInt("emergencyLeft", s.emergencyLeft)
            .putLong("unlockAt", s.unlockAt)
            .putInt("earnedToday", s.earnedToday)
            .putLong("usedTodaySec", s.usedTodaySec)
            .putString("lastNote", s.lastNote)
            .apply()
    }

    @Synchronized
    private fun set(f: (State) -> State) {
        val n = f(rolled(_state.value))
        _state.value = n
        save(n)
    }

    private fun rolled(s: State): State {
        val t = today()
        if (s.day == t) return s
        return s.copy(day = t, balanceSec = s.freeMinutes * 60L, emergencyLeft = 2, earnedToday = 0, usedTodaySec = 0, lastNote = "")
    }

    fun rollover() = set { it }

    fun isBlocked(pkg: String): Boolean = value.enabled && pkg in value.blocked

    /** Add (or with a negative number, remove) minutes. */
    fun earn(minutes: Int, note: String) = set {
        it.copy(
            balanceSec = max(0, it.balanceSec + minutes * 60L),
            earnedToday = it.earnedToday + max(0, minutes),
            lastNote = note,
        )
    }

    /** Use up seconds of app time; returns the seconds left. */
    fun consume(seconds: Long): Long {
        set { it.copy(balanceSec = max(0, it.balanceSec - seconds), usedTodaySec = it.usedTodaySec + seconds) }
        return value.balanceSec
    }

    fun emergency(): Boolean {
        if (value.emergencyLeft <= 0) return false
        set { it.copy(emergencyLeft = it.emergencyLeft - 1, balanceSec = it.balanceSec + 5 * 60, lastNote = "Emergency 5 minutes") }
        return true
    }

    /** In strict mode, settings that loosen Zen need a 10-minute wait, then stay open for 15 minutes. */
    fun settingsLocked(now: Long = System.currentTimeMillis()): Boolean {
        val s = value
        if (!s.enabled || !s.strict) return false
        return !(s.unlockAt in 1..now && now < s.unlockAt + 15 * 60_000L)
    }

    fun unlockPending(now: Long = System.currentTimeMillis()): Long =
        if (value.unlockAt > now) value.unlockAt - now else 0L

    fun requestUnlock() = set { it.copy(unlockAt = System.currentTimeMillis() + 10 * 60_000L) }

    fun relock() = set { it.copy(unlockAt = 0) }

    fun setEnabled(on: Boolean) = set {
        if (on && !it.enabled) it.copy(enabled = true, unlockAt = 0) else it.copy(enabled = on)
    }

    fun setStrict(on: Boolean) = set { it.copy(strict = on) }
    fun setBlocked(pkgs: Set<String>) = set { it.copy(blocked = pkgs - ctx.packageName) }
    fun setFreeMinutes(m: Int) = set { it.copy(freeMinutes = m.coerceIn(0, 60)) }
    fun setLessonMinutes(m: Int) = set { it.copy(lessonMinutes = m.coerceIn(5, 60)) }
    fun setPenaltyMinutes(m: Int) = set { it.copy(penaltyMinutes = m.coerceIn(0, 15)) }

    fun serviceEnabled(): Boolean {
        val me = ComponentName(ctx, ZenGuardService::class.java)
        val list = try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        } catch (_: Exception) {
            ""
        }
        return list.split(':').any {
            val c = ComponentName.unflattenFromString(it)
            c != null && c.packageName == me.packageName && c.className == me.className
        }
    }

    companion object {
        /** Apps people usually want to lock, if installed. */
        val SUGGESTED = listOf(
            "com.instagram.android", "com.google.android.youtube", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "com.facebook.katana", "com.twitter.android", "com.reddit.frontpage", "com.netflix.mediaclient",
            "com.snapchat.android", "com.instagram.barcelona", "com.pinterest", "tv.twitch.android.app",
        )

        /** Never lockable, so the phone stays usable. */
        val NEVER = setOf(
            "com.android.systemui", "com.android.settings", "com.google.android.dialer", "com.samsung.android.dialer",
            "com.android.phone", "com.google.android.apps.maps", "com.sec.android.app.launcher",
            "com.google.android.apps.nexuslauncher", "com.android.camera", "com.sec.android.app.camera",
        )
    }
}
