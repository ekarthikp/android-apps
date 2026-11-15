package com.kk.moveburst

import android.content.Context
import java.time.LocalDate

data class StatsSnapshot(
    val xp: Int = 0,
    val workouts: Int = 0,
    val totalSeconds: Int = 0,
    val last7: List<Boolean> = List(7) { false }, // index 0 = six days ago, 6 = today
) {
    val level: Int get() = 1 + xp / 100
    val daysMoved: Int get() = last7.count { it }
}

data class SavedState(
    val energy: Energy,
    val minutes: Int,
    val soundOn: Boolean,
    val vibrateOn: Boolean,
    val stats: StatsSnapshot,
)

/**
 * Progress with no streaks to break: we count "days moved in the last 7",
 * so a missed day never wipes anything out. Call from a background thread.
 */
class StatsRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("moveburst", Context.MODE_PRIVATE)

    fun load(): SavedState = SavedState(
        energy = Energy.fromKey(prefs.getString(KEY_ENERGY, null)),
        minutes = prefs.getInt(KEY_MINUTES, 5),
        soundOn = prefs.getBoolean(KEY_SOUND, true),
        vibrateOn = prefs.getBoolean(KEY_VIBRATE, true),
        stats = snapshot(),
    )

    fun snapshot(): StatsSnapshot {
        val days = prefs.getStringSet(KEY_DAYS, null) ?: emptySet()
        val today = LocalDate.now()
        val last7 = (0 until 7).map { i -> days.contains(today.minusDays((6 - i).toLong()).toString()) }
        return StatsSnapshot(
            xp = prefs.getInt(KEY_XP, 0),
            workouts = prefs.getInt(KEY_WORKOUTS, 0),
            totalSeconds = prefs.getInt(KEY_SECONDS, 0),
            last7 = last7,
        )
    }

    fun saveChoice(energy: Energy, minutes: Int) {
        prefs.edit().putString(KEY_ENERGY, energy.name).putInt(KEY_MINUTES, minutes).apply()
    }

    fun setSound(on: Boolean) {
        prefs.edit().putBoolean(KEY_SOUND, on).apply()
    }

    fun setVibrate(on: Boolean) {
        prefs.edit().putBoolean(KEY_VIBRATE, on).apply()
    }

    /** Saves a workout and returns the XP earned. */
    fun recordWorkout(secondsMoved: Int, completed: Boolean): Int {
        var earned = 5 + secondsMoved / 6 + (if (completed) 10 else 0)

        val today = LocalDate.now()
        val days = HashSet(prefs.getStringSet(KEY_DAYS, null) ?: emptySet())
        if (days.add(today.toString())) earned += 10 // first workout of the day bonus

        // Keep only the last ~2 months of dates.
        val cutoff = today.minusDays(60)
        days.removeAll { day ->
            try {
                LocalDate.parse(day).isBefore(cutoff)
            } catch (e: RuntimeException) {
                true
            }
        }

        prefs.edit()
            .putStringSet(KEY_DAYS, days)
            .putInt(KEY_XP, prefs.getInt(KEY_XP, 0) + earned)
            .putInt(KEY_WORKOUTS, prefs.getInt(KEY_WORKOUTS, 0) + 1)
            .putInt(KEY_SECONDS, prefs.getInt(KEY_SECONDS, 0) + secondsMoved)
            .commit()
        return earned
    }

    private companion object {
        const val KEY_ENERGY = "energy"
        const val KEY_MINUTES = "minutes"
        const val KEY_SOUND = "sound"
        const val KEY_VIBRATE = "vibrate"
        const val KEY_DAYS = "days"
        const val KEY_XP = "xp"
        const val KEY_WORKOUTS = "workouts"
        const val KEY_SECONDS = "seconds"
    }
}
