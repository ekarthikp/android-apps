package com.ekarthikp.taipeitalk.core

import kotlin.math.max
import kotlin.math.min

/** Pure time math for the evening cut-off (minutes since midnight). */
object ZenClock {
    const val DAY = 24 * 60

    /** Minutes added to the lock time: earned minutes count only once the day's lessons are done. */
    fun bonus(goalMet: Boolean, earnedMin: Int): Int = if (goalMet) max(0, earnedMin) else 0

    /** When tonight's cut-off starts, never later than midnight. */
    fun lockMinute(lockAt: Int, goalMet: Boolean, earnedMin: Int): Int = min(DAY, lockAt + bonus(goalMet, earnedMin))

    /** Cut off before the morning unlock and from the lock time on. */
    fun locked(minute: Int, wakeAt: Int, lockMinute: Int): Boolean = minute < wakeAt || minute >= lockMinute

    /** Careful lessons still needed (with the lessons already done) to reopen apps at [minute]; 0 when open or at night. */
    fun lessonsToReopen(minute: Int, wakeAt: Int, lockAt: Int, goalMet: Boolean, earnedMin: Int, lessonMinutes: Int): Int {
        if (minute < wakeAt) return 0
        val lock = lockMinute(lockAt, goalMet, earnedMin)
        if (minute < lock) return 0
        val needed = minute + 1 - (lockAt + bonus(goalMet, earnedMin))
        return if (needed <= 0) 0 else (needed + max(1, lessonMinutes) - 1) / max(1, lessonMinutes)
    }
}
