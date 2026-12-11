package com.ekarthikp.taipeitalk.zen

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.ekarthikp.taipeitalk.Graph
import com.ekarthikp.taipeitalk.notify.Reminders

/**
 * Watches which app is in front (window changes only — no screen content) and enforces the evening cut-off.
 * A light check every 20 seconds while the screen is on catches the moment the lock time arrives.
 */
class ZenGuardService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var current: String? = null
    private var screenOn = true
    private var imePackages: Set<String> = emptySet()
    private var lastBlockAt = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    handler.removeCallbacks(tick)
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenOn = true
                    current?.let { check(it) }
                    startTicking()
                }
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!screenOn) return
            current?.let { check(it) }
            nudges()
            handler.postDelayed(this, 20_000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Graph.zen.serviceConnected = true
        imePackages = try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList.map { it.packageName }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (_: Exception) {
        }
        startTicking()
    }

    private fun startTicking() {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 20_000)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == "com.android.systemui" || pkg in imePackages) return
        current = pkg
        check(pkg)
    }

    private fun check(pkg: String) {
        val zen = Graph.zen
        zen.rollover()
        if (zen.shouldBlock(pkg)) block(pkg)
    }

    /** One reminder an hour before the lock if today's lessons aren't done, and a toast five minutes before. */
    private fun nudges() {
        val zen = Graph.zen
        val s = zen.value
        if (!s.enabled) return
        val now = ZenManager.nowMinute()
        val daily = zen.daily()
        val lock = s.lockMinute(daily)
        if (now >= lock || now < s.wakeAt) return
        if (lock - now <= 60 && !s.goalMet(daily) && s.nudgedDay != s.day) {
            zen.markNudged()
            try {
                Reminders.notifyNow(
                    this, "🔒 Your apps lock at ${ZenManager.fmt(lock)}",
                    "Today's lessons: ${s.earnedXp}/$daily careful XP. Finish them to push the lock later.",
                )
            } catch (_: Exception) {
            }
        }
        if (lock - now <= 5 && s.warnedDay != s.day) {
            zen.markWarned()
            toast("Zen: apps lock at ${ZenManager.fmt(lock)} — a lesson pushes it later")
        }
    }

    private fun block(pkg: String) {
        val now = System.currentTimeMillis()
        if (now - lastBlockAt < 700) return
        lastBlockAt = now
        Graph.zen.noteBlocked()
        try {
            performGlobalAction(GLOBAL_ACTION_HOME)
        } catch (_: Exception) {
        }
        val i = Intent(this, BlockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(BlockActivity.EXTRA_PKG, pkg)
        }
        handler.postDelayed({
            try {
                startActivity(i)
            } catch (_: Exception) {
            }
        }, 250)
    }

    private fun toast(msg: String) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        Graph.zen.serviceConnected = false
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
