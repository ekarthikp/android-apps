package com.ekarthikp.pocketagent

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A chat message waiting to be sent at a set time. */
data class ScheduledMessage(
    val id: Long,
    val app: String,
    val contact: String,
    val message: String,
    val at: Long,
    val status: String,
    val note: String = "",
)

/**
 * Keeps the list of scheduled messages, sets an alarm for each, and sends them when they are
 * due. Sending works the screen of the other app, which Android only allows while the phone is
 * unlocked, so a message that comes due on a locked phone is sent right after the next unlock.
 */
object Scheduler {
    const val PENDING = "pending"
    const val SENDING = "sending"
    const val SENT = "sent"
    const val FAILED = "failed"
    const val MISSED = "missed"

    const val ACTION_ALARM = "com.ekarthikp.pocketagent.SCHEDULED_MESSAGE"

    private const val FILE = "schedule.json"
    private const val CHANNEL_ID = "scheduled"
    private const val MAX_LATE_MS = 12L * 60 * 60 * 1000
    private const val KEEP_FINISHED = 15

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val runLock = Mutex()
    private val main = Handler(Looper.getMainLooper())

    private val _items = MutableStateFlow<List<ScheduledMessage>>(emptyList())
    val items: StateFlow<List<ScheduledMessage>> = _items

    @Volatile
    private var loaded = false

    /** Messages we already tried to wake the phone for, so the screen is not woken again and again. */
    private val wakeTried = java.util.Collections.synchronizedSet(HashSet<Long>())

    /** True when this app woke the phone itself, so it should lock it again afterwards. */
    @Volatile
    private var wokeByUs = false

    // ---- Storage ----

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val file = File(context.applicationContext.filesDir, FILE)
        val list = ArrayList<ScheduledMessage>()
        if (file.exists()) {
            try {
                val array = JSONArray(file.readText())
                for (i in 0 until array.length()) {
                    val o = array.getJSONObject(i)
                    var status = o.optString("status", PENDING)
                    var note = o.optString("note", "")
                    if (status == SENDING) {
                        // The app stopped in the middle of sending. Never send twice.
                        status = FAILED
                        note = "The app was closed while sending. Check the chat to see if it went."
                    }
                    list.add(
                        ScheduledMessage(
                            id = o.optLong("id"),
                            app = o.optString("app", "WhatsApp"),
                            contact = o.optString("contact", ""),
                            message = o.optString("message", ""),
                            at = o.optLong("at"),
                            status = status,
                            note = note,
                        )
                    )
                }
            } catch (_: Exception) {
            }
        }
        _items.value = list
        loaded = true
    }

    @Synchronized
    private fun store(context: Context, list: List<ScheduledMessage>) {
        val pending = list.filter { it.status == PENDING || it.status == SENDING }
        val finished = list.filter { it.status != PENDING && it.status != SENDING }.takeLast(KEEP_FINISHED)
        val kept = (finished + pending).sortedBy { it.at }
        _items.value = kept
        try {
            val array = JSONArray()
            for (m in kept) {
                array.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("app", m.app)
                        .put("contact", m.contact)
                        .put("message", m.message)
                        .put("at", m.at)
                        .put("status", m.status)
                        .put("note", m.note)
                )
            }
            val dir = context.applicationContext.filesDir
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(array.toString())
            tmp.renameTo(File(dir, FILE))
        } catch (_: Exception) {
        }
    }

    private fun update(context: Context, id: Long, status: String, note: String) {
        store(context, _items.value.map { if (it.id == id) it.copy(status = status, note = note) else it })
    }

    // ---- Adding and removing ----

    fun add(context: Context, app: String, contact: String, message: String, at: Long): ScheduledMessage {
        val app0 = context.applicationContext
        load(app0)
        val item = ScheduledMessage(System.currentTimeMillis(), app, contact, message, at, PENDING)
        store(app0, _items.value + item)
        arm(app0, item)
        return item
    }

    /** Cancels a waiting message, or clears a finished one from the list. */
    fun remove(context: Context, id: Long) {
        val app0 = context.applicationContext
        load(app0)
        val item = _items.value.firstOrNull { it.id == id } ?: return
        if (item.status == SENDING) return
        disarm(app0, item)
        store(app0, _items.value.filterNot { it.id == id })
    }

    // ---- Alarms ----

    private fun alarmIntent(context: Context, item: ScheduledMessage): PendingIntent {
        val intent = Intent(context, ScheduleReceiver::class.java).setAction(ACTION_ALARM)
        return PendingIntent.getBroadcast(
            context,
            (item.id % Int.MAX_VALUE).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun arm(context: Context, item: ScheduledMessage) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = alarmIntent(context, item)
        val at = maxOf(item.at, System.currentTimeMillis() + 1000)
        try {
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }
        } catch (_: Exception) {
            try {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } catch (_: Exception) {
            }
        }
    }

    private fun disarm(context: Context, item: ScheduledMessage) {
        try {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarmIntent(context, item))
        } catch (_: Exception) {
        }
    }

    /** Sets the alarms again. Android drops them when the phone restarts or the app is updated. */
    fun rearm(context: Context) {
        val app0 = context.applicationContext
        load(app0)
        for (item in _items.value) {
            if (item.status == PENDING) arm(app0, item)
        }
    }

    // ---- Sending ----

    private fun unlocked(context: Context): Boolean {
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return power.isInteractive && !keyguard.isKeyguardLocked
    }

    /** Sends every message that is due, one after another. Safe to call at any time. */
    fun runDue(context: Context) {
        val app0 = context.applicationContext
        scope.launch {
            runLock.withLock {
                load(app0)
                val due = _items.value
                    .filter { it.status == PENDING && it.at <= System.currentTimeMillis() + 20_000 }
                    .sortedBy { it.at }
                for (item in due) {
                    val late = System.currentTimeMillis() - item.at
                    if (late > MAX_LATE_MS) {
                        update(app0, item.id, MISSED, "The phone was not unlocked within 12 hours of the set time, so it was not sent.")
                        notify(app0, item, "Scheduled message not sent", "To ${item.contact}: more than 12 hours late, so it was skipped.")
                        continue
                    }
                    // After a restart the control service can take a moment to come up.
                    var waited = 0
                    while (ControlService.instance == null && waited < 20) {
                        delay(500)
                        waited++
                    }
                    if (ControlService.instance == null) {
                        update(app0, item.id, FAILED, "App control was off at the set time, so it could not be sent.")
                        notify(app0, item, "Scheduled message not sent", "To ${item.contact}: app control is off. Turn it on in Pocket Agent settings.")
                        continue
                    }
                    if (!unlocked(app0)) {
                        val keyguard = app0.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                        if (!keyguard.isDeviceLocked && wakeTried.add(item.id)) {
                            // No PIN is needed right now (no screen lock, or Extend Unlock is keeping
                            // the phone unlocked), so the screen can be woken and the message sent.
                            // WakeActivity calls runDue again once the screen is on.
                            if (wake(app0)) break
                        }
                        // Stays pending. ControlService calls runDue again when the phone is unlocked.
                        notify(app0, item, "Message to ${item.contact} is ready", "It will be sent as soon as you unlock the phone.")
                        break
                    }
                    send(app0, item)
                    delay(2000)
                }
                if (wokeByUs && _items.value.none { it.status == PENDING && it.at <= System.currentTimeMillis() + 20_000 }) {
                    // Put the phone back the way it was found.
                    wokeByUs = false
                    delay(1500)
                    main.post { ControlService.instance?.lockScreen() }
                }
            }
        }
    }

    /** Turns the screen on through a see-through screen of our own. False if it could not start. */
    private fun wake(context: Context): Boolean {
        val launcher: Context = ControlService.instance ?: return false
        return try {
            launcher.startActivity(
                Intent(context, WakeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Called by WakeActivity when the screen is on and the lock screen is out of the way. */
    fun onWoken(context: Context) {
        wokeByUs = true
        main.postDelayed({ runDue(context) }, 1200)
    }

    /** Sends a waiting message right away instead of at its set time. */
    fun sendNow(context: Context, id: Long) {
        val app0 = context.applicationContext
        load(app0)
        val item = _items.value.firstOrNull { it.id == id && it.status == PENDING } ?: return
        disarm(app0, item)
        store(app0, _items.value.map { if (it.id == id) it.copy(at = System.currentTimeMillis()) else it })
        runDue(app0)
    }

    private suspend fun send(context: Context, item: ScheduledMessage) {
        // Let a task the user started in the chat finish first.
        var waited = 0
        while (Agent.isBusy && waited < 180) {
            delay(1000)
            waited++
        }
        update(context, item.id, SENDING, "")
        var lock: PowerManager.WakeLock? = null
        try {
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketAgent:scheduled")
            lock.acquire(120_000L)
        } catch (_: Exception) {
        }
        main.post {
            try {
                Toast.makeText(context, "Pocket Agent: sending your scheduled message to ${item.contact}", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
            }
        }
        delay(1200)
        val result = try {
            Macros.sendMessage(
                ownPackage = context.packageName,
                app = item.app,
                contact = item.contact,
                message = item.message,
                openApp = { name -> Tools.openAppByName(context, name) },
            )
        } catch (e: Exception) {
            "Something went wrong while sending: " + (e.message ?: e.javaClass.simpleName)
        }
        try {
            lock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        val firstLine = result.lineSequence().firstOrNull()?.replace(" Do not send it again.", "") ?: result
        val ok = result.startsWith("Sent.") || result.startsWith("Send was pressed and the message box is now empty")
        update(context, item.id, if (ok) SENT else FAILED, firstLine)
        notify(context, item, if (ok) "Scheduled message sent" else "Scheduled message not sent", firstLine)
        Agent.note(context, "Scheduled message to ${item.contact} (${formatTime(item.at)}): $firstLine")
    }

    private fun notify(context: Context, item: ScheduledMessage, title: String, text: String) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(CHANNEL_ID, "Scheduled messages", NotificationManager.IMPORTANCE_HIGH)
            channel.description = "Tells you when a scheduled message is sent, waiting or could not be sent"
            manager.createNotificationChannel(channel)
            val open = PendingIntent.getActivity(
                context,
                3,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_agent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            manager.notify((item.id % 100_000).toInt() + 1000, notification)
        } catch (_: Exception) {
            // Notifications are a courtesy; the Settings tab shows the outcome too.
        }
    }

    // ---- Reading a time the way people write it ----

    fun formatTime(at: Long): String =
        SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(at))

    private val WEEKDAYS = listOf(
        "sunday" to Calendar.SUNDAY, "monday" to Calendar.MONDAY, "tuesday" to Calendar.TUESDAY,
        "wednesday" to Calendar.WEDNESDAY, "thursday" to Calendar.THURSDAY, "friday" to Calendar.FRIDAY,
        "saturday" to Calendar.SATURDAY,
    )

    /**
     * Turns words like day="tomorrow", time="7 am" into a moment in time. The two are read
     * together, so "tomorrow at 7 am" in either one also works. Returns null if no time of day
     * can be found. [now] is passed in so this can be tested.
     */
    fun parseWhen(day: String, time: String, now: Long): Long? {
        var text = (day + " " + time).lowercase().replace(' ', ' ').replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return null
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        var dayFixed = false

        // A full date, 2026-11-28.
        val date = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").find(text)
        if (date != null) {
            cal.set(Calendar.YEAR, date.groupValues[1].toInt())
            cal.set(Calendar.MONTH, date.groupValues[2].toInt() - 1)
            cal.set(Calendar.DAY_OF_MONTH, date.groupValues[3].toInt())
            dayFixed = true
            text = text.replace(date.value, " ")
        }
        var weekday = -1
        if (!dayFixed) {
            when {
                text.contains("day after tomorrow") -> {
                    cal.add(Calendar.DAY_OF_YEAR, 2)
                    dayFixed = true
                }
                text.contains("tomorrow") || text.contains("tmrw") || text.contains("tmr") -> {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                    dayFixed = true
                }
                text.contains("today") || text.contains("tonight") || text.contains("this evening") ||
                    text.contains("this morning") || text.contains("this afternoon") -> dayFixed = true
                else -> {
                    for ((name, value) in WEEKDAYS) {
                        if (text.contains(name) || Regex("\\b" + name.substring(0, 3) + "\\b").containsMatchIn(text)) {
                            weekday = value
                            break
                        }
                    }
                }
            }
        }

        // The time of day.
        var hour = -1
        var minute = 0
        var half = ""
        val withMinutes = Regex("(\\d{1,2})[:.](\\d{2})\\s*(a\\.?m\\.?|p\\.?m\\.?)?").find(text)
        val hourOnly = Regex("(\\d{1,2})\\s*(a\\.?m\\.?|p\\.?m\\.?)").find(text)
        val bare = Regex("(?:^|at |\\s)(\\d{1,2})(?:\\s*o'?clock)?(?:$|\\s)").find(" $text ")
        when {
            withMinutes != null -> {
                hour = withMinutes.groupValues[1].toInt()
                minute = withMinutes.groupValues[2].toInt()
                half = withMinutes.groupValues[3]
            }
            hourOnly != null -> {
                hour = hourOnly.groupValues[1].toInt()
                half = hourOnly.groupValues[2]
            }
            text.contains("noon") || text.contains("midday") -> hour = 12
            text.contains("midnight") -> hour = 0
            bare != null -> hour = bare.groupValues[1].toInt()
        }
        if (hour < 0) return null
        half = half.replace(".", "")
        if (half == "pm" && hour < 12) hour += 12
        if (half == "am" && hour == 12) hour = 0
        if (half.isEmpty() && hour in 1..11 &&
            (text.contains("evening") || text.contains("tonight") || text.contains("afternoon") || text.contains("night"))
        ) {
            hour += 12
        }
        if (hour !in 0..23 || minute !in 0..59) return null

        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        if (weekday >= 0) {
            // The next time that weekday comes round (today only if the time is still ahead).
            var guard = 0
            while ((cal.get(Calendar.DAY_OF_WEEK) != weekday || cal.timeInMillis <= now) && guard < 8) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                guard++
            }
        } else if (!dayFixed && cal.timeInMillis <= now) {
            // No day given and the time has passed today: the user means tomorrow.
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }
}

/**
 * A see-through screen whose only job is to turn the display on and move a lock screen that
 * needs no PIN out of the way, so a scheduled message can be sent. It never asks for or handles
 * the PIN; if the phone needs one, the message simply waits for the user to unlock.
 */
class WakeActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val app = applicationContext
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isKeyguardLocked) {
            Scheduler.onWoken(app)
            finish()
            return
        }
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                Scheduler.onWoken(app)
                finish()
            }

            override fun onDismissCancelled() {
                finish()
            }

            override fun onDismissError() {
                finish()
            }
        })
        // Never linger on screen.
        Handler(Looper.getMainLooper()).postDelayed({ if (!isFinishing) finish() }, 20_000)
    }
}

/** Receives the alarm for a scheduled message, and restores alarms after a restart or update. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        Agent.init(app)
        when (intent?.action) {
            Scheduler.ACTION_ALARM -> {
                // Keep the broadcast open briefly so the app stays awake while sending starts.
                val pending = goAsync()
                Scheduler.runDue(app)
                Handler(Looper.getMainLooper()).postDelayed({
                    try {
                        pending.finish()
                    } catch (_: Exception) {
                    }
                }, 8000)
            }
            else -> Scheduler.rearm(app)
        }
    }
}
