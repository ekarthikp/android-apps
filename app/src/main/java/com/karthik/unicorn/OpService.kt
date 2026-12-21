package com.karthik.unicorn

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

// check:allow stopSelf getSystemService packageName applicationContext

/**
 * Progress of the running file operation, mirrored by the view model, so [OpService] can keep the
 * process alive and show it in a notification while the user is in another app.
 */
object OpBus {
    internal const val CHANNEL = "file_ops"

    internal fun channel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, "File operations", NotificationManager.IMPORTANCE_LOW)
        ch.description = "Progress of copy, move, delete and zip"
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    /** The view model mirrors its op state here. null = nothing running. */
    val state: MutableStateFlow<OpState?> = MutableStateFlow(null)

    /** Set by the view model; called by the notification's Cancel action (on the main thread). */
    @Volatile var onCancel: (() -> Unit)? = null

    /** true between begin() and end(). Read by the service to decide whether to stay. */
    @Volatile internal var wanted: Boolean = false

    private val main = Handler(Looper.getMainLooper())

    /** Starts the foreground service. Never throws; when Android refuses, the operation simply runs without it. */
    fun begin(ctx: Context) {
        wanted = true
        try {
            val app = ctx.applicationContext
            ContextCompat.startForegroundService(app, Intent(app, OpService::class.java))
        } catch (t: Throwable) {
            // ForegroundServiceStartNotAllowedException (Android 12+, or the dataSync time limit is used up),
            // IllegalStateException on older versions, SecurityException: carry on without the service.
        }
    }

    /**
     * Stops the service. Never throws. The service stops itself (after it has called startForeground,
     * so Android never sees a foreground start that did not reach the foreground).
     */
    fun end(ctx: Context) {
        wanted = false
        try { main.post { try { if (!wanted) OpService.running?.finish() } catch (t: Throwable) { } } } catch (t: Throwable) { }
    }
}

/** Says how a long job ended when nobody was looking. Without a sound: it waits in the shade, and a tap opens the app. */
object JobDone {
    private const val ID = 4102

    fun tell(ctx: Context, text: String, bad: Boolean) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            OpBus.channel(nm)
            val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pi = PendingIntent.getActivity(ctx, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(
                ID,
                NotificationCompat.Builder(ctx, OpBus.CHANNEL).setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle(if (bad) "Not everything went through" else "Finished").setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(pi).setAutoCancel(true).setSilent(true).setPriority(NotificationCompat.PRIORITY_LOW).build(),
            )
        } catch (t: Throwable) { } // not allowed to notify: the app itself says it when it opens
    }

    fun clear(ctx: Context) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ID) } catch (t: Throwable) { }
    }
}

/**
 * Foreground service (type dataSync) that only reflects [OpBus.state]: it does not run the operation.
 * Android 14+: needs FOREGROUND_SERVICE_DATA_SYNC and the type in the manifest.
 * Android 15+: dataSync may run 6 hours per 24 hours; then onTimeout is called and we leave the
 * foreground at once (the operation itself keeps going in the view model).
 */
class OpService : Service() {
    companion object {
        private const val NOTIFICATION_ID = 4101
        private const val ACTION_CANCEL = "com.karthik.unicorn.OP_CANCEL"
        private const val MIN_UPDATE_MS = 500L
        private const val GRACE_MS = 3000L

        /** The live instance, touched on the main thread only. */
        @Volatile internal var running: OpService? = null
    }

    private var scope: CoroutineScope? = null
    private var inForeground = false
    private var finished = false
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            try { OpBus.onCancel?.invoke() } catch (t: Throwable) { }
            if (!inForeground) finish()
            return Service.START_NOT_STICKY
        }
        // A new begin() may reach an instance that was just finishing: it must still reach the foreground.
        finished = false
        // Must reach the foreground promptly after startForegroundService, even if we stop right away.
        if (!inForeground) {
            try {
                ensureChannel()
                ServiceCompat.startForeground(this, NOTIFICATION_ID, build(OpBus.state.value), foregroundType())
                inForeground = true
            } catch (t: Throwable) {
                finish()
                return Service.START_NOT_STICKY
            }
        }
        if (!OpBus.wanted) { finish(); return Service.START_NOT_STICKY }
        if (scope == null) observe()
        return Service.START_NOT_STICKY
    }

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0

    private fun observe() {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = s
        val startedAt = System.currentTimeMillis()
        s.launch {
            var seen = false
            // StateFlow is conflated: delaying in the collector shows the newest state at most twice a second.
            OpBus.state.collect { st ->
                if (st == null) {
                    val waited = System.currentTimeMillis() - startedAt
                    if (seen || !OpBus.wanted || waited > GRACE_MS) { finish(); return@collect }
                } else {
                    seen = true
                    notifyState(st)
                }
                delay(MIN_UPDATE_MS)
            }
        }
        // A start that never gets a state (begin() called but no operation followed) must not linger.
        s.launch {
            delay(GRACE_MS + 100)
            if (OpBus.state.value == null) finish()
        }
    }

    private fun notifyState(st: OpState) {
        if (!inForeground || finished) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, build(st))
        } catch (t: Throwable) { }
    }

    private fun ensureChannel() {
        try { OpBus.channel(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager) } catch (t: Throwable) { }
    }

    private fun build(st: OpState?): Notification {
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openPi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cancel = Intent(this, OpService::class.java).setAction(ACTION_CANCEL)
        val cancelPi = PendingIntent.getService(this, 1, cancel, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(this, OpBus.CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(st?.title ?: "Working")
            .setContentText(st?.detail ?: "")
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Cancel", cancelPi)
        if (st != null && st.total > 0) {
            val pct = ((st.done.toDouble() / st.total.toDouble()) * 1000.0).toInt().coerceIn(0, 1000)
            b.setProgress(1000, pct, false)
        } else {
            b.setProgress(0, 0, true)
        }
        return b.build()
    }

    /** Leaves the foreground, removes the notification and stops. Main thread. Safe to call twice. */
    internal fun finish() {
        if (finished) return
        finished = true
        try { scope?.cancel() } catch (t: Throwable) { }
        scope = null
        try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (t: Throwable) { }
        inForeground = false
        // stopSelf(id): a newer startForegroundService that is not yet delivered keeps the service alive,
        // so its onStartCommand can still reach the foreground (stopping it first would crash the app).
        try { stopSelf(lastStartId) } catch (t: Throwable) { }
    }

    /** Android 15+: the dataSync time budget is used up. Leave the foreground now; the operation carries on. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        finish()
        // Android requires stopSelf within seconds here; stop unconditionally (no later start can reach the foreground now).
        try { stopSelf() } catch (t: Throwable) { }
    }

    override fun onDestroy() {
        try { scope?.cancel() } catch (t: Throwable) { }
        scope = null
        if (running === this) running = null
        super.onDestroy()
    }
}

/** The one place the app asks for POST_NOTIFICATIONS (Android 13+). Everything works without it. */
object NotifyAsk {
    private const val PREFS = "notify"
    private const val KEY_REFUSED = "refused"

    /** Set by request(), consumed by NotifyAskHost. */
    internal val pending: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /** Asked already during this app start. */
    @Volatile internal var askedThisStart: Boolean = false

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun refusals(ctx: Context): Int = try { prefs(ctx).getInt(KEY_REFUSED, 0) } catch (t: Throwable) { 0 }

    internal fun recordRefusal(ctx: Context) {
        try { prefs(ctx).edit().putInt(KEY_REFUSED, refusals(ctx) + 1).apply() } catch (t: Throwable) { }
    }

    /** API 33+, POST_NOTIFICATIONS not granted, and the user has not refused twice. */
    fun needed(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            !granted && refusals(ctx) < 2
        } catch (t: Throwable) { false }
    }

    /** Any thread. NotifyAskHost shows the system prompt (at most once per app start). */
    fun request() {
        pending.value = true
    }
}

/** Placed once in AppRoot. Shows the notification permission prompt when NotifyAsk.request() was called. */
@Composable
fun NotifyAskHost() {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted: Boolean ->
        if (!granted) NotifyAsk.recordRefusal(ctx)
    }
    val want: Boolean by NotifyAsk.pending.collectAsState()
    LaunchedEffect(want) {
        if (!want) return@LaunchedEffect
        NotifyAsk.pending.value = false
        if (NotifyAsk.askedThisStart || Build.VERSION.SDK_INT < 33 || !NotifyAsk.needed(ctx)) return@LaunchedEffect
        NotifyAsk.askedThisStart = true
        try { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) } catch (t: Throwable) { }
    }
}
