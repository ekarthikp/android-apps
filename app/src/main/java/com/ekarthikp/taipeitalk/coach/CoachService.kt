package com.ekarthikp.taipeitalk.coach

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ekarthikp.taipeitalk.Graph
import com.ekarthikp.taipeitalk.MainActivity
import com.ekarthikp.taipeitalk.R
import com.ekarthikp.taipeitalk.core.Item
import com.ekarthikp.taipeitalk.notify.Reminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Hands-free audio lessons (Pimsleur style) that keep playing with the screen off. */
class CoachService : Service() {
    data class State(
        val running: Boolean = false,
        val index: Int = 0,
        val total: Int = 0,
        val itemId: String? = null,
        val phase: String = "",
        val englishFirst: Boolean = true,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopEverything()
            return START_NOT_STICKY
        }
        val ids = intent?.getStringArrayListExtra(EXTRA_IDS).orEmpty()
        val englishFirst = intent?.getBooleanExtra(EXTRA_EN_FIRST, true) ?: true
        val pause = intent?.getFloatExtra(EXTRA_PAUSE, 1f) ?: 1f
        startInForeground()
        if (ids.isEmpty()) {
            stopEverything()
            return START_NOT_STICKY
        }
        acquireWake()
        job?.cancel()
        job = scope.launch { runLoop(ids, englishFirst, pause) }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val open = PendingIntent.getActivity(
            this, 10, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 11, Intent(this, CoachService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n: Notification = NotificationCompat.Builder(this, Reminders.CHANNEL_COACH)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Audio coach is playing")
            .setContentText("Listen and answer out loud. Tap Stop when you're done.")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
        } catch (_: Exception) {
        }
    }

    private fun acquireWake() {
        if (wake?.isHeld == true) return
        wake = try {
            (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TaipeiTalk:coach").apply { acquire(60 * 60_000L) }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun runLoop(ids: List<String>, englishFirst: Boolean, pause: Float) {
        val course = Graph.awaitCourse()
        val items: List<Item> = ids.mapNotNull { course.item(it) }
        val speaker = Graph.speaker
        speaker.prepareEnglish()
        var done = 0
        for ((i, item) in items.withIndex()) {
            _state.value = State(true, i, items.size, item.id, "", englishFirst)
            val gap = ((1800 + item.syllableCount * 450) * pause).toLong()
            if (englishFirst) {
                phase("How do you say…")
                speaker.sayEnglish("How do you say: ${item.en}?")
                phase("Your turn — say it out loud")
                delay(gap)
                phase("Listen")
                speaker.say(item.phrase.text)
                delay(900)
                phase("Again, slowly — repeat")
                speaker.say(item.phrase.text, 0.6f)
                delay(gap)
                speaker.say(item.phrase.text)
            } else {
                phase("Listen — what does it mean?")
                speaker.say(item.phrase.text)
                delay((gap * 0.8f).toLong())
                speaker.say(item.phrase.text)
                delay(1500)
                phase("Meaning")
                speaker.sayEnglish(item.en)
                delay(700)
                phase("Repeat after me")
                speaker.say(item.phrase.text, 0.7f)
                delay(gap)
            }
            done++
            delay(900)
        }
        val today = LocalDate.now().toEpochDay()
        Graph.progress.update { p -> p.copy(coachItems = p.coachItems + done).addXp(done, today).recordStudy(today) }
        speaker.sayEnglish("Great work. That's the end of this round.")
        stopEverything()
    }

    private fun phase(text: String) {
        _state.value = _state.value.copy(phase = text)
    }

    private fun stopEverything() {
        job?.cancel()
        try { Graph.speaker.stop() } catch (_: Exception) {}
        _state.value = State()
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        _state.value = State()
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.ekarthikp.taipeitalk.COACH_STOP"
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_EN_FIRST = "enFirst"
        private const val EXTRA_PAUSE = "pause"
        private const val NOTIFICATION_ID = 42

        private val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state.asStateFlow()

        fun start(ctx: Context, ids: List<String>, englishFirst: Boolean, pause: Float) {
            val i = Intent(ctx, CoachService::class.java)
                .putStringArrayListExtra(EXTRA_IDS, ArrayList(ids))
                .putExtra(EXTRA_EN_FIRST, englishFirst)
                .putExtra(EXTRA_PAUSE, pause)
            _state.value = State(true, 0, ids.size, ids.firstOrNull(), "Starting…", englishFirst)
            try {
                ContextCompat.startForegroundService(ctx, i)
            } catch (_: Exception) {
                _state.value = State()
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.startService(Intent(ctx, CoachService::class.java).setAction(ACTION_STOP))
            } catch (_: Exception) {
            }
            _state.value = State()
        }
    }
}
