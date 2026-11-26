package com.ekarthikp.pocketagent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/**
 * Keeps the app alive while the assistant works on a task, including while another app is on
 * screen. Shows a notification with a Stop button for as long as the task runs.
 */
class AgentService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var inForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, "Task in progress", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Shown while Pocket Agent is working on a task"
        manager.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_TASK) {
            Agent.stop()
            if (!inForeground) stopSelf()
            return START_NOT_STICKY
        }
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Agent.isBusy) {
            // The task already ended before the service came up.
            shutdown()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            try {
                val power = getSystemService(Context.POWER_SERVICE) as PowerManager
                val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketAgent:task")
                lock.setReferenceCounted(false)
                lock.acquire(15 * 60 * 1000L)
                wakeLock = lock
            } catch (_: Exception) {
            }
        }
        return START_NOT_STICKY
    }

    private fun goForeground(): Boolean {
        if (inForeground) return true
        return try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            inForeground = true
            true
        } catch (_: Exception) {
            // Not allowed right now (for example started from the background). The task still runs.
            false
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, AgentService::class.java).setAction(ACTION_STOP_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat_agent),
            "Stop",
            stop,
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle("Pocket Agent is working")
            .setContentText("Tap to open. Press Stop to end the task.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(stopAction)
            .build()
    }

    /** Ends the service. Only does so once it is in the foreground, to satisfy Android's rules. */
    private fun shutdown() {
        if (inForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "agent_task"
        private const val NOTIFICATION_ID = 41
        private const val ACTION_STOP_TASK = "com.ekarthikp.pocketagent.STOP_TASK"

        @Volatile
        private var instance: AgentService? = null

        private val main = Handler(Looper.getMainLooper())

        fun start(context: Context) {
            try {
                context.applicationContext.startForegroundService(
                    Intent(context.applicationContext, AgentService::class.java)
                )
            } catch (_: Exception) {
                // Starting is refused when the app is not visible. The task still runs.
            }
        }

        /** Called when a task ends. Safe to call from any thread. */
        fun finish() {
            main.post {
                val service = instance ?: return@post
                // If the service has not reached onStartCommand yet, it will see that the
                // task is over there and shut itself down.
                if (service.inForeground) service.shutdown()
            }
        }
    }
}
