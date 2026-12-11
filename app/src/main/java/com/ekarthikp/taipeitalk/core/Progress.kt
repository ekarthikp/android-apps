package com.ekarthikp.taipeitalk.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Spaced-repetition memory of one phrase. Days are epoch days. */
data class ItemState(
    val reps: Int = 0,
    val ease: Float = 2.5f,
    val interval: Int = 0,
    val due: Long = 0,
    val lapses: Int = 0,
    val seen: Int = 0,
    val right: Int = 0,
    val last: Long = -1,
)

object Srs {
    fun update(s: ItemState?, correct: Boolean, today: Long): ItemState {
        val st = s ?: ItemState()
        return if (correct) {
            val reps = st.reps + 1
            val interval = when (reps) {
                1 -> 1
                2 -> 3
                else -> max(st.interval + 1, (st.interval * st.ease).roundToInt())
            }.coerceAtMost(180)
            st.copy(
                reps = reps, interval = interval, ease = min(3.0f, st.ease + 0.05f), due = today + interval,
                seen = st.seen + 1, right = st.right + 1, last = today,
            )
        } else {
            st.copy(
                reps = 0, interval = 0, ease = max(1.3f, st.ease - 0.2f), due = today,
                lapses = st.lapses + 1, seen = st.seen + 1, last = today,
            )
        }
    }

    /** 0..1, how firmly the phrase is remembered right now (for the strength bars). */
    fun strength(s: ItemState?, today: Long): Float {
        if (s == null || s.seen == 0) return 0f
        val level = (min(s.reps, 5) / 5f).coerceAtLeast(0.15f)
        val overdue = today - s.due
        if (overdue <= 0) return level
        val decay = 0.5.pow(overdue.toDouble() / max(1, s.interval).toDouble()).toFloat()
        return (level * decay).coerceIn(0.05f, 1f)
    }

    fun isDue(s: ItemState?, today: Long) = s != null && s.seen > 0 && s.due <= today
    fun isMastered(s: ItemState?) = s != null && s.interval >= 21
}

data class LessonRecord(val best: Int = 0, val times: Int = 0, val lastDay: Long = -1)

data class Progress(
    val items: Map<String, ItemState> = emptyMap(),
    val lessons: Map<String, LessonRecord> = emptyMap(),
    val roleplays: Map<String, Int> = emptyMap(),
    val xpByDay: Map<Long, Int> = emptyMap(),
    val xpTotal: Int = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val lastStudyDay: Long = -1,
    val freezes: Int = 1,
    val speakCount: Int = 0,
    val speakSum: Float = 0f,
    val toneTries: Int = 0,
    val toneGood: Int = 0,
    val minutesEarned: Int = 0,
    val perfectLessons: Int = 0,
    val sessions: Int = 0,
    val coachItems: Int = 0,
    val achievements: Map<String, Long> = emptyMap(),
    val favorites: Set<String> = emptySet(),
) {
    fun xpOn(day: Long): Int = xpByDay[day] ?: 0
    val learnedCount: Int get() = items.values.count { it.seen > 0 }
    val masteredCount: Int get() = items.values.count { Srs.isMastered(it) }
    val speakAverage: Float get() = if (speakCount == 0) 0f else speakSum / speakCount
    fun lessonDone(id: String) = (lessons[id]?.times ?: 0) > 0

    /** Streak as it stands today (0 if it has lapsed). */
    fun currentStreak(today: Long): Int = when {
        lastStudyDay < 0 -> 0
        today - lastStudyDay <= 1 -> streak
        today - lastStudyDay == 2L && freezes > 0 -> streak
        else -> 0
    }

    fun studiedToday(today: Long) = lastStudyDay == today

    fun recordStudy(today: Long): Progress {
        if (lastStudyDay == today) return this
        var f = freezes
        val newStreak = when {
            lastStudyDay == today - 1 -> streak + 1
            lastStudyDay == today - 2 && f > 0 -> { f -= 1; streak + 1 }
            else -> 1
        }
        if (newStreak > 0 && newStreak % 7 == 0) f = min(2, f + 1)
        return copy(streak = newStreak, bestStreak = max(bestStreak, newStreak), lastStudyDay = today, freezes = f)
    }

    fun addXp(xp: Int, today: Long): Progress {
        if (xp <= 0) return this
        val trimmed = xpByDay.filterKeys { it > today - 60 }
        return copy(xpTotal = xpTotal + xp, xpByDay = trimmed + (today to (trimmed[today] ?: 0) + xp))
    }

    fun withItemResult(id: String, correct: Boolean, today: Long): Progress =
        copy(items = items + (id to Srs.update(items[id], correct, today)))

    fun dueItems(today: Long): List<String> =
        items.filter { Srs.isDue(it.value, today) }.entries.sortedWith(compareBy({ it.value.due }, { -it.value.lapses })).map { it.key }

    fun weakItems(limit: Int): List<String> =
        items.filter { it.value.seen > 0 && (it.value.lapses > 0 || it.value.right * 2 < it.value.seen) }
            .entries.sortedWith(compareByDescending<Map.Entry<String, ItemState>> { it.value.lapses }.thenBy { it.value.right })
            .take(limit).map { it.key }

    val level: Int get() = levelFor(xpTotal)

    companion object {
        /** Level n needs 50·n·(n+1)/2 XP in total. */
        fun levelFor(xp: Int): Int {
            var lvl = 1
            while (xp >= xpForLevel(lvl + 1)) lvl++
            return lvl
        }

        fun xpForLevel(level: Int): Int = 25 * (level - 1) * level
    }
}

object ProgressJson {
    fun toJson(p: Progress): String = Json.write(
        mapOf(
            "v" to 1,
            "items" to p.items.mapValues { (_, s) ->
                listOf(s.reps, s.ease, s.interval, s.due, s.lapses, s.seen, s.right, s.last)
            },
            "lessons" to p.lessons.mapValues { (_, r) -> listOf(r.best, r.times, r.lastDay) },
            "roleplays" to p.roleplays,
            "xpByDay" to p.xpByDay.mapKeys { it.key.toString() },
            "xpTotal" to p.xpTotal,
            "streak" to p.streak,
            "bestStreak" to p.bestStreak,
            "lastStudyDay" to p.lastStudyDay,
            "freezes" to p.freezes,
            "speakCount" to p.speakCount,
            "speakSum" to p.speakSum,
            "toneTries" to p.toneTries,
            "toneGood" to p.toneGood,
            "minutesEarned" to p.minutesEarned,
            "perfectLessons" to p.perfectLessons,
            "sessions" to p.sessions,
            "coachItems" to p.coachItems,
            "achievements" to p.achievements.mapValues { it.value },
            "favorites" to p.favorites.toList(),
        ),
    )

    fun fromJson(text: String): Progress {
        val o = Json.parse(text).asObj()
        fun num(l: List<Any?>, i: Int): Number = (l.getOrNull(i) as? Number) ?: 0
        return Progress(
            items = o["items"].asObj().mapValues { (_, v) ->
                val l = v.asArr()
                ItemState(
                    reps = num(l, 0).toInt(), ease = num(l, 1).toFloat().takeIf { it > 0f } ?: 2.5f,
                    interval = num(l, 2).toInt(), due = num(l, 3).toLong(), lapses = num(l, 4).toInt(),
                    seen = num(l, 5).toInt(), right = num(l, 6).toInt(), last = num(l, 7).toLong(),
                )
            },
            lessons = o["lessons"].asObj().mapValues { (_, v) ->
                val l = v.asArr()
                LessonRecord(num(l, 0).toInt(), num(l, 1).toInt(), num(l, 2).toLong())
            },
            roleplays = o["roleplays"].asObj().mapValues { (it.value as? Number)?.toInt() ?: 0 },
            xpByDay = o["xpByDay"].asObj().entries.mapNotNull { (k, v) ->
                val d = k.toLongOrNull() ?: return@mapNotNull null
                d to ((v as? Number)?.toInt() ?: 0)
            }.toMap(),
            xpTotal = o.int("xpTotal"),
            streak = o.int("streak"),
            bestStreak = o.int("bestStreak"),
            lastStudyDay = o.long("lastStudyDay", -1),
            freezes = o.int("freezes", 1),
            speakCount = o.int("speakCount"),
            speakSum = o.flt("speakSum"),
            toneTries = o.int("toneTries"),
            toneGood = o.int("toneGood"),
            minutesEarned = o.int("minutesEarned"),
            perfectLessons = o.int("perfectLessons"),
            sessions = o.int("sessions"),
            coachItems = o.int("coachItems"),
            achievements = o["achievements"].asObj().mapValues { (it.value as? Number)?.toLong() ?: 0L },
            favorites = o.strList("favorites").toSet(),
        )
    }
}

data class Achievement(val id: String, val emoji: String, val title: String, val description: String)

object Achievements {
    val ALL = listOf(
        Achievement("first_lesson", "🐣", "First steps", "Finish your first lesson"),
        Achievement("streak3", "🔥", "On fire", "Study 3 days in a row"),
        Achievement("streak7", "📆", "Week warrior", "Study 7 days in a row"),
        Achievement("streak30", "🏆", "Unstoppable", "Study 30 days in a row"),
        Achievement("words50", "📚", "50 phrases", "Learn 50 phrases"),
        Achievement("words150", "🗣️", "Chatterbox", "Learn 150 phrases"),
        Achievement("words300", "🎓", "Phrase master", "Learn 300 phrases"),
        Achievement("perfect", "💎", "Flawless", "Finish a lesson with no mistakes"),
        Achievement("speaker", "🎤", "Brave speaker", "Speak 25 phrases out loud"),
        Achievement("tones", "🎵", "Tone tuner", "Get 10 good tones in the Tone Lab"),
        Achievement("actor", "🎭", "Actor", "Finish your first roleplay"),
        Achievement("family_ready", "🫂", "Meet the parents", "Finish every lesson in the family units"),
        Achievement("taipei_ready", "🏙️", "Taipei ready", "Finish food, transport and shopping units"),
        Achievement("newyear", "🎆", "新年快樂!", "Finish the New Year in Taipei unit"),
        Achievement("zen60", "🧘", "Earned it", "Push your Zen lock 60 minutes later"),
        Achievement("coach50", "🎧", "Hands-free hero", "Practise 50 phrases with the audio coach"),
        Achievement("xp1000", "⭐", "1,000 XP", "Collect 1,000 XP"),
    )

    private fun unitsDone(p: Progress, c: Course, ids: List<String>) =
        ids.all { uid -> c.unit(uid)?.lessons?.all { p.lessonDone(it.id) } ?: false }

    fun earned(p: Progress, c: Course, today: Long): List<Achievement> = ALL.filter { a ->
        a.id !in p.achievements && when (a.id) {
            "first_lesson" -> p.lessons.values.any { it.times > 0 }
            "streak3" -> p.bestStreak >= 3
            "streak7" -> p.bestStreak >= 7
            "streak30" -> p.bestStreak >= 30
            "words50" -> p.learnedCount >= 50
            "words150" -> p.learnedCount >= 150
            "words300" -> p.learnedCount >= 300
            "perfect" -> p.perfectLessons > 0
            "speaker" -> p.speakCount >= 25
            "tones" -> p.toneGood >= 10
            "actor" -> p.roleplays.isNotEmpty()
            "family_ready" -> unitsDone(p, c, listOf("u3", "u4", "u6", "u7"))
            "taipei_ready" -> unitsDone(p, c, listOf("u8", "u9", "u10"))
            "newyear" -> unitsDone(p, c, listOf("u13"))
            "zen60" -> p.minutesEarned >= 60
            "coach50" -> p.coachItems >= 50
            "xp1000" -> p.xpTotal >= 1000
            else -> false
        }
    }
}

/** How study turns into Zen minutes. */
object ZenRules {
    const val PASS = 0.70f

    data class Earning(val minutes: Int, val headline: String, val detail: String)

    fun forSession(accuracy: Float, baseMinutes: Int, penaltyMinutes: Int, speakingSkipped: Boolean): Earning {
        val raw = when {
            accuracy >= 0.95f -> Earning((baseMinutes * 1.2f).roundToInt(), "Focused! +20% bonus", "95%+ right on the first try.")
            accuracy >= 0.85f -> Earning(baseMinutes, "Careful work: full time", "85%+ right on the first try.")
            accuracy >= PASS -> Earning(
                (baseMinutes * 0.5f).roundToInt(), "Half time",
                "Get 85% or more on the first try to earn the full ${baseMinutes} minutes.",
            )
            else -> Earning(
                -penaltyMinutes, "Too rushed: no time",
                if (penaltyMinutes > 0) "Under 70% on the first try costs $penaltyMinutes minutes and doesn't count toward today's lessons. Slow down, listen twice, then answer."
                else "Under 70% on the first try doesn't count toward today's lessons. Slow down, listen twice, then answer.",
            )
        }
        if (speakingSkipped && raw.minutes > 0) {
            return raw.copy(minutes = (raw.minutes * 0.75f).roundToInt(), detail = raw.detail + " Speaking was off, so −25%.")
        }
        return raw
    }

    /** XP that counts toward the daily goal: all of it for careful work, half for so-so, none when rushed. */
    fun carefulXp(accuracy: Float, xp: Int, speakingSkipped: Boolean): Int {
        val base = when {
            accuracy >= 0.85f -> xp
            accuracy >= PASS -> xp / 2
            else -> 0
        }
        return if (speakingSkipped) (base * 0.75f).roundToInt() else base
    }
}
