package com.ekarthikp.taipeitalk.zen

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import com.ekarthikp.taipeitalk.core.ZenClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.max
import kotlin.math.min

/**
 * Zen Mode, evening cut-off style.
 *
 * The phone is free during the day. At the lock time (8 PM by default) apps are cut off completely until the
 * morning, with no free minutes and no emergency passes. Finishing today's lessons (the daily goal, careful
 * answers only) pushes the lock later, and every further careful session pushes it later still: more lessons,
 * more phone time. Calls, texts, maps, camera and the other essentials always work.
 *
 * Shared by the app UI and the accessibility service (same process).
 */
class ZenManager(private val ctx: Context, private val dailyGoal: () -> Int) {
    data class State(
        val enabled: Boolean = false,
        val strict: Boolean = true,
        /** true: every app except essentials and [allowed]; false: only [blocked]. */
        val everything: Boolean = true,
        val blocked: Set<String> = emptySet(),
        val allowed: Set<String> = DEFAULT_ALLOWED,
        /** Minute of the day when the cut-off starts if no time was earned. */
        val lockAt: Int = 20 * 60,
        /** Minute of the day when the night cut-off ends. */
        val wakeAt: Int = 6 * 60,
        /** Minutes a careful lesson pushes the lock later (reviews and roleplays earn a bit less). */
        val lessonMinutes: Int = 20,
        /** Minutes a rushed session (under 70% right first time) takes away. */
        val penaltyMinutes: Int = 10,
        val day: Long = 0,
        /** Careful XP earned today; reaching the daily goal is what makes earned minutes count. */
        val earnedXp: Int = 0,
        /** Net minutes earned today. */
        val earnedMin: Int = 0,
        val goalDay: Long = -1,
        val daysGoalMet: Int = 0,
        val unlockAt: Long = 0,
        val lastNote: String = "",
        val blockedToday: Int = 0,
        val warnedDay: Long = -1,
        val nudgedDay: Long = -1,
    ) {
        fun goalMet(daily: Int): Boolean = earnedXp >= daily
        fun xpLeft(daily: Int): Int = max(0, daily - earnedXp)
        fun goalProgress(daily: Int): Float = if (daily <= 0) 1f else (earnedXp.toFloat() / daily).coerceIn(0f, 1f)

        /** Minute of the day when tonight's cut-off starts (never later than midnight). */
        fun lockMinute(daily: Int): Int = ZenClock.lockMinute(lockAt, goalMet(daily), earnedMin)

        fun lockedAt(minute: Int, daily: Int): Boolean = ZenClock.locked(minute, wakeAt, lockMinute(daily))

        /** Careful lessons still needed to reopen apps at [minute], or 0 if open. */
        fun lessonsToReopen(minute: Int, daily: Int): Int =
            ZenClock.lessonsToReopen(minute, wakeAt, lockAt, goalMet(daily), earnedMin, lessonMinutes)
    }

    /** What a finished session changed. */
    data class Change(val goalJustMet: Boolean, val lockBefore: Int, val lockAfter: Int, val minutes: Int)

    private val prefs = ctx.getSharedPreferences("zen3", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(rolled(load()))
    val state: StateFlow<State> = _state.asStateFlow()
    val value: State get() = _state.value

    @Volatile
    var serviceConnected = false

    private fun today(): Long = LocalDate.now().toEpochDay()

    fun daily(): Int = dailyGoal()

    private fun load(): State = State(
        enabled = prefs.getBoolean("enabled", false),
        strict = prefs.getBoolean("strict", true),
        everything = prefs.getBoolean("everything", true),
        blocked = prefs.getStringSet("blocked", null)?.toSet() ?: emptySet(),
        allowed = prefs.getStringSet("allowed", null)?.toSet() ?: DEFAULT_ALLOWED,
        lockAt = prefs.getInt("lockAt", 20 * 60),
        wakeAt = prefs.getInt("wakeAt", 6 * 60),
        lessonMinutes = prefs.getInt("lessonMinutes", 20),
        penaltyMinutes = prefs.getInt("penaltyMinutes", 10),
        day = prefs.getLong("day", 0),
        earnedXp = prefs.getInt("earnedXp", 0),
        earnedMin = prefs.getInt("earnedMin", 0),
        goalDay = prefs.getLong("goalDay", -1),
        daysGoalMet = prefs.getInt("daysGoalMet", 0),
        unlockAt = prefs.getLong("unlockAt", 0),
        lastNote = prefs.getString("lastNote", "") ?: "",
        blockedToday = prefs.getInt("blockedToday", 0),
        warnedDay = prefs.getLong("warnedDay", -1),
        nudgedDay = prefs.getLong("nudgedDay", -1),
    )

    private fun save(s: State) {
        prefs.edit()
            .putBoolean("enabled", s.enabled)
            .putBoolean("strict", s.strict)
            .putBoolean("everything", s.everything)
            .putStringSet("blocked", s.blocked)
            .putStringSet("allowed", s.allowed)
            .putInt("lockAt", s.lockAt)
            .putInt("wakeAt", s.wakeAt)
            .putInt("lessonMinutes", s.lessonMinutes)
            .putInt("penaltyMinutes", s.penaltyMinutes)
            .putLong("day", s.day)
            .putInt("earnedXp", s.earnedXp)
            .putInt("earnedMin", s.earnedMin)
            .putLong("goalDay", s.goalDay)
            .putInt("daysGoalMet", s.daysGoalMet)
            .putLong("unlockAt", s.unlockAt)
            .putString("lastNote", s.lastNote)
            .putInt("blockedToday", s.blockedToday)
            .putLong("warnedDay", s.warnedDay)
            .putLong("nudgedDay", s.nudgedDay)
            .apply()
    }

    @Synchronized
    private fun set(f: (State) -> State) {
        val n = f(rolled(_state.value))
        if (n != _state.value) {
            _state.value = n
            save(n)
        }
    }

    private fun rolled(s: State): State {
        val t = today()
        if (s.day == t) return s
        return s.copy(day = t, earnedXp = 0, earnedMin = 0, lastNote = "", blockedToday = 0)
    }

    fun rollover() = set { it }

    /** True while Zen is on and the cut-off is active. */
    fun lockedNow(): Boolean {
        val s = rolled(value)
        return s.enabled && s.lockedAt(nowMinute(), dailyGoal())
    }

    /** True if [pkg] must be cut off right now. */
    fun shouldBlock(pkg: String): Boolean {
        val s = rolled(value)
        if (!s.enabled || pkg == ctx.packageName) return false
        if (!s.lockedAt(nowMinute(), dailyGoal())) return false
        if (Essentials.isEssential(ctx, pkg)) return false
        return if (s.everything) pkg !in s.allowed && Essentials.isLaunchable(ctx, pkg) else pkg in s.blocked
    }

    /** Adds a finished session: careful XP toward the daily goal and minutes that move the lock. */
    fun credit(carefulXp: Int, minutes: Int, note: String): Change {
        val daily = dailyGoal()
        var change = Change(false, 0, 0, minutes)
        set { s ->
            val before = s.lockMinute(daily)
            val wasMet = s.goalMet(daily)
            var n = s.copy(earnedXp = s.earnedXp + max(0, carefulXp), earnedMin = s.earnedMin + minutes, lastNote = note)
            val met = n.goalMet(daily)
            if (met && !wasMet && n.goalDay != n.day) n = n.copy(goalDay = n.day, daysGoalMet = n.daysGoalMet + 1)
            change = Change(met && !wasMet, before, n.lockMinute(daily), minutes)
            n
        }
        return change
    }

    fun noteBlocked() = set { it.copy(blockedToday = it.blockedToday + 1) }
    fun markWarned() = set { it.copy(warnedDay = it.day) }
    fun markNudged() = set { it.copy(nudgedDay = it.day) }

    /** In strict mode, changes that loosen Zen need a 10-minute wait, then stay open for 15 minutes. */
    fun settingsLocked(now: Long = System.currentTimeMillis()): Boolean {
        val s = value
        if (!s.enabled || !s.strict) return false
        return !(s.unlockAt in 1..now && now < s.unlockAt + 15 * 60_000L)
    }

    fun unlockPending(now: Long = System.currentTimeMillis()): Long =
        if (value.unlockAt > now) value.unlockAt - now else 0L

    fun requestUnlock() = set { it.copy(unlockAt = System.currentTimeMillis() + 10 * 60_000L) }

    fun relock() = set { it.copy(unlockAt = 0) }

    /** Turning on is always allowed; anything that loosens Zen is refused while strict mode is locked. */
    fun setEnabled(on: Boolean): Boolean {
        if (!on && settingsLocked()) return false
        set { if (on && !it.enabled) it.copy(enabled = true, unlockAt = 0) else it.copy(enabled = on) }
        return true
    }

    fun setStrict(on: Boolean): Boolean {
        if (!on && settingsLocked()) return false
        set { it.copy(strict = on) }
        return true
    }

    fun setEverything(on: Boolean): Boolean {
        if (!on && settingsLocked()) return false
        set { it.copy(everything = on) }
        return true
    }

    fun setBlocked(pkgs: Set<String>): Boolean {
        val clean = pkgs - ctx.packageName
        if (settingsLocked() && !clean.containsAll(value.blocked)) return false
        set { it.copy(blocked = clean) }
        return true
    }

    fun setAllowed(pkgs: Set<String>): Boolean {
        if (settingsLocked() && !value.allowed.containsAll(pkgs)) return false
        set { it.copy(allowed = pkgs - ctx.packageName) }
        return true
    }

    fun setLockAt(minute: Int): Boolean {
        val m = minute.coerceIn(17 * 60, 23 * 60)
        if (m > value.lockAt && settingsLocked()) return false
        set { it.copy(lockAt = m) }
        return true
    }

    fun setWakeAt(minute: Int): Boolean {
        val m = minute.coerceIn(4 * 60, 11 * 60)
        if (m < value.wakeAt && settingsLocked()) return false
        set { it.copy(wakeAt = m) }
        return true
    }

    fun setLessonMinutes(m: Int): Boolean {
        val v = m.coerceIn(5, 45)
        if (v > value.lessonMinutes && settingsLocked()) return false
        set { it.copy(lessonMinutes = v) }
        return true
    }

    fun setPenaltyMinutes(m: Int): Boolean {
        val v = m.coerceIn(0, 30)
        if (v < value.penaltyMinutes && settingsLocked()) return false
        set { it.copy(penaltyMinutes = v) }
        return true
    }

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
        const val DAY = ZenClock.DAY

        fun nowMinute(): Int {
            val t = LocalTime.now()
            return t.hour * 60 + t.minute
        }

        /** "8:00 PM" (or "20:00", following the phone's locale); 24:00 reads "midnight". */
        fun fmt(minute: Int): String {
            if (minute >= DAY) return "midnight"
            return LocalTime.of(minute / 60, minute % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        }

        /** Apps people usually want to cut off (shown first in "only chosen apps"). */
        val SUGGESTED = setOf(
            "com.instagram.android", "com.google.android.youtube", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "com.facebook.katana", "com.twitter.android", "com.reddit.frontpage", "com.netflix.mediaclient",
            "com.snapchat.android", "com.instagram.barcelona", "com.pinterest", "tv.twitch.android.app",
            "com.android.chrome", "com.sec.android.app.sbrowser",
        )

        /**
         * Open by default in "everything" mode: calling and messaging apps (so an incoming call is never blocked),
         * plus translation, photos and two-factor apps. Editable.
         */
        val DEFAULT_ALLOWED = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "jp.naver.line.android", "org.telegram.messenger", "org.thoughtcrime.securesms",
            "com.facebook.orca", "com.google.android.apps.tachyon", "us.zoom.videomeetings", "com.microsoft.teams",
            "com.tencent.mm", "com.kakao.talk", "com.skype.raider",
            "com.google.android.apps.translate", "com.sec.android.gallery3d", "com.google.android.apps.photos",
            "com.google.android.apps.authenticator2", "com.azure.authenticator",
        )
    }
}

/** Apps that are never cut off, so the phone stays safe and usable. */
object Essentials {
    private val STATIC = setOf(
        // system
        "android", "com.android.systemui", "com.android.settings", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.google.android.gms", "com.google.android.gsf", "com.android.documentsui", "com.google.android.documentsui",
        "com.android.intentresolver",
        // calls
        "com.android.phone", "com.android.server.telecom", "com.google.android.dialer", "com.samsung.android.dialer",
        "com.android.dialer", "com.samsung.android.incallui", "com.android.incallui",
        // texts and contacts
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms", "com.android.messaging",
        "com.google.android.contacts", "com.samsung.android.app.contacts", "com.android.contacts",
        // getting around and the camera
        "com.google.android.apps.maps", "com.google.android.GoogleCamera", "com.android.camera", "com.android.camera2",
        "com.sec.android.app.camera",
        // clock, calculator, calendar
        "com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock",
        "com.google.android.calculator", "com.sec.android.app.popupcalculator", "com.android.calculator2",
        "com.google.android.calendar", "com.samsung.android.calendar", "com.android.calendar",
        // paying and safety
        "com.google.android.apps.walletnfcrel", "com.samsung.android.spay", "com.google.android.apps.safetyhub",
        "com.android.emergency", "com.samsung.android.emergency",
        // launchers and accessibility
        "com.sec.android.app.launcher", "com.google.android.apps.nexuslauncher", "com.android.launcher3",
        "com.google.android.marvin.talkback", "com.samsung.accessibility",
    )

    @Volatile private var dynamic: Set<String> = emptySet()
    @Volatile private var loadedAt = 0L
    private val launchable = HashMap<String, Boolean>()
    private var launchableAt = 0L

    private fun refresh(ctx: Context) {
        val pm = ctx.packageManager
        val out = HashSet<String>()
        fun add(p: String?) {
            if (!p.isNullOrEmpty() && p != "android") out += p
        }
        try {
            add((ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage)
        } catch (_: Exception) {
        }
        try {
            add(Telephony.Sms.getDefaultSmsPackage(ctx))
        } catch (_: Exception) {
        }
        try {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).forEach { add(it.activityInfo.packageName) }
        } catch (_: Exception) {
        }
        try {
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.enabledInputMethodList?.forEach { add(it.packageName) }
        } catch (_: Exception) {
        }
        for (intent in listOf(Intent(MediaStore.ACTION_IMAGE_CAPTURE), Intent(AlarmClock.ACTION_SHOW_ALARMS), Intent(Intent.ACTION_DIAL))) {
            try {
                add(pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName)
            } catch (_: Exception) {
            }
        }
        dynamic = out
        loadedAt = System.currentTimeMillis()
    }

    fun isEssential(ctx: Context, pkg: String): Boolean {
        if (pkg in STATIC) return true
        if (System.currentTimeMillis() - loadedAt > 10 * 60_000L) refresh(ctx)
        return pkg in dynamic
    }

    /** Only apps with a launcher icon are cut off in "everything" mode (never system windows or dialogs). */
    @Synchronized
    fun isLaunchable(ctx: Context, pkg: String): Boolean {
        val now = System.currentTimeMillis()
        if (now - launchableAt > 10 * 60_000L) {
            launchable.clear()
            launchableAt = now
        }
        return launchable.getOrPut(pkg) {
            try {
                ctx.packageManager.getLaunchIntentForPackage(pkg) != null
            } catch (_: Exception) {
                false
            }
        }
    }
}
