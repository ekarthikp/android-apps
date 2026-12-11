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

/**
 * Watches which app is in front (window changes only — no screen content) and enforces Zen Mode.
 */
class ZenGuardService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var current: String? = null
    private var screenOn = true
    private var ticking = false
    private var imePackages: Set<String> = emptySet()
    private var lastToastPkg: String? = null
    private var lastBlockAt = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; stopTicking() }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenOn = true
                    current?.let { onForeground(it, fromEvent = false) }
                }
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val pkg = current
            val zen = Graph.zen
            if (!ticking || pkg == null || !screenOn || !zen.isBlocked(pkg)) {
                ticking = false
                return
            }
            val left = zen.consume(1)
            if (left <= 0) {
                ticking = false
                block(pkg)
                return
            }
            if (left == 60L) toast("1 minute of app time left")
            handler.postDelayed(this, 1000)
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
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == "com.android.systemui" || pkg in imePackages) return
        onForeground(pkg, fromEvent = true)
    }

    private fun onForeground(pkg: String, fromEvent: Boolean) {
        val zen = Graph.zen
        zen.rollover()
        val changed = pkg != current
        current = pkg
        if (!zen.isBlocked(pkg)) {
            stopTicking()
            lastToastPkg = null
            return
        }
        if (zen.value.balanceSec <= 0) {
            stopTicking()
            block(pkg)
            return
        }
        if (fromEvent && changed && lastToastPkg != pkg) {
            lastToastPkg = pkg
            toast("Zen: ${zen.value.balanceMinutes} min of app time left")
        }
        startTicking()
    }

    private fun startTicking() {
        if (ticking) return
        ticking = true
        handler.postDelayed(tick, 1000)
    }

    private fun stopTicking() {
        ticking = false
        handler.removeCallbacks(tick)
    }

    private fun block(pkg: String) {
        val now = System.currentTimeMillis()
        if (now - lastBlockAt < 700) return
        lastBlockAt = now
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
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        stopTicking()
        Graph.zen.serviceConnected = false
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
