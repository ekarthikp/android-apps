package com.ekarthikp.taipeitalk.data

import android.content.Context
import com.ekarthikp.taipeitalk.core.Calibration
import com.ekarthikp.taipeitalk.core.Progress
import com.ekarthikp.taipeitalk.core.ProgressJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.LocalDate

data class Settings(
    val showPinyin: Boolean = true,
    val showChars: Boolean = false,
    val hideTextWhileListening: Boolean = true,
    val speechRate: Float = 0.9f,
    val ttsEngine: String = "",
    val voiceName: String = "",
    val recognizer: String = "",
    val speakingOn: Boolean = true,
    val speakingPausedUntil: Long = 0L,
    val dailyGoal: Int = 50,
    val reminderOn: Boolean = true,
    val reminderHour: Int = 19,
    val reminderMinute: Int = 0,
    val tripDate: String = "2026-12-30",
    val tripEnd: String = "2027-01-07",
    val sounds: Boolean = true,
    val autoplay: Boolean = true,
    val calLow: Float = 0f,
    val calHigh: Float = 0f,
    val onboarded: Boolean = false,
    val coachPause: Float = 1f,
) {
    fun speakingActive(now: Long = System.currentTimeMillis()) = speakingOn && now >= speakingPausedUntil
    val calibration: Calibration? get() = if (calLow > 0f && calHigh > calLow * 1.1f) Calibration(calLow, calHigh) else null
    val trip: LocalDate? get() = try { if (tripDate.isEmpty()) null else LocalDate.parse(tripDate) } catch (_: Exception) { null }
    val tripLast: LocalDate? get() = try { if (tripEnd.isEmpty()) null else LocalDate.parse(tripEnd) } catch (_: Exception) { null }
}

class SettingsStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Settings> = _state.asStateFlow()
    val value: Settings get() = _state.value

    private fun load(): Settings {
        val d = Settings()
        return Settings(
            showPinyin = prefs.getBoolean("showPinyin", d.showPinyin),
            showChars = prefs.getBoolean("showChars", d.showChars),
            hideTextWhileListening = prefs.getBoolean("hideText", d.hideTextWhileListening),
            speechRate = prefs.getFloat("speechRate", d.speechRate),
            ttsEngine = prefs.getString("ttsEngine", d.ttsEngine) ?: "",
            voiceName = prefs.getString("voiceName", d.voiceName) ?: "",
            recognizer = prefs.getString("recognizer", d.recognizer) ?: "",
            speakingOn = prefs.getBoolean("speakingOn", d.speakingOn),
            speakingPausedUntil = prefs.getLong("speakingPausedUntil", 0L),
            dailyGoal = prefs.getInt("dailyGoal", d.dailyGoal),
            reminderOn = prefs.getBoolean("reminderOn", d.reminderOn),
            reminderHour = prefs.getInt("reminderHour", d.reminderHour),
            reminderMinute = prefs.getInt("reminderMinute", d.reminderMinute),
            tripDate = prefs.getString("tripDate", d.tripDate) ?: d.tripDate,
            tripEnd = prefs.getString("tripEnd", d.tripEnd) ?: d.tripEnd,
            sounds = prefs.getBoolean("sounds", d.sounds),
            autoplay = prefs.getBoolean("autoplay", d.autoplay),
            calLow = prefs.getFloat("calLow", 0f),
            calHigh = prefs.getFloat("calHigh", 0f),
            onboarded = prefs.getBoolean("onboarded", false),
            coachPause = prefs.getFloat("coachPause", 1f),
        )
    }

    fun update(f: (Settings) -> Settings) {
        _state.update(f)
        val s = _state.value
        prefs.edit()
            .putBoolean("showPinyin", s.showPinyin)
            .putBoolean("showChars", s.showChars)
            .putBoolean("hideText", s.hideTextWhileListening)
            .putFloat("speechRate", s.speechRate)
            .putString("ttsEngine", s.ttsEngine)
            .putString("voiceName", s.voiceName)
            .putString("recognizer", s.recognizer)
            .putBoolean("speakingOn", s.speakingOn)
            .putLong("speakingPausedUntil", s.speakingPausedUntil)
            .putInt("dailyGoal", s.dailyGoal)
            .putBoolean("reminderOn", s.reminderOn)
            .putInt("reminderHour", s.reminderHour)
            .putInt("reminderMinute", s.reminderMinute)
            .putString("tripDate", s.tripDate)
            .putString("tripEnd", s.tripEnd)
            .putBoolean("sounds", s.sounds)
            .putBoolean("autoplay", s.autoplay)
            .putFloat("calLow", s.calLow)
            .putFloat("calHigh", s.calHigh)
            .putBoolean("onboarded", s.onboarded)
            .putFloat("coachPause", s.coachPause)
            .apply()
    }
}

/** Progress kept as JSON in the app's private files. Writes are serialised and always save the latest state. */
class ProgressStore(ctx: Context, private val scope: CoroutineScope) {
    private val file = File(ctx.filesDir, "progress.json")
    private val backup = File(ctx.filesDir, "progress.bak.json")
    private val _state = MutableStateFlow(Progress())
    val state: StateFlow<Progress> = _state.asStateFlow()
    val value: Progress get() = _state.value
    private val loaded = CompletableDeferred<Unit>()
    private val mutex = Mutex()

    init {
        scope.launch(Dispatchers.IO) {
            val p = read(file) ?: read(backup)
            if (p != null) _state.value = p
            loaded.complete(Unit)
        }
    }

    private fun read(f: File): Progress? = try {
        if (f.exists()) ProgressJson.fromJson(f.readText()) else null
    } catch (_: Exception) {
        null
    }

    suspend fun awaitLoaded() = loaded.await()
    val isLoaded: Boolean get() = loaded.isCompleted

    fun update(f: (Progress) -> Progress) {
        _state.update(f)
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val json = ProgressJson.toJson(_state.value)
                    val tmp = File(file.parentFile, "progress.tmp")
                    tmp.writeText(json)
                    if (file.exists()) file.copyTo(backup, overwrite = true)
                    if (!tmp.renameTo(file)) {
                        file.writeText(json)
                        tmp.delete()
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    fun reset() = update { Progress() }
}
