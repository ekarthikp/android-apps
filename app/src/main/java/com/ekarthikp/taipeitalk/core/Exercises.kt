package com.ekarthikp.taipeitalk.core

import kotlin.random.Random

enum class ExKind { INTRO, LISTEN_PICTURE, LISTEN_MEANING, MEANING_AUDIO, TONES, BUILD, LISTEN_BUILD, SPEAK, RESPOND }

sealed class Exercise {
    abstract val itemId: String
    abstract val kind: ExKind
    open val graded: Boolean get() = true
    open val usesSpeech: Boolean get() = false

    /** New phrase card: picture, sound, meaning. */
    data class Intro(override val itemId: String) : Exercise() {
        override val kind get() = ExKind.INTRO
        override val graded get() = false
    }

    /** Hear the phrase, tap its picture. Options are item ids. */
    data class ListenPicture(override val itemId: String, val options: List<String>) : Exercise() {
        override val kind get() = ExKind.LISTEN_PICTURE
    }

    /** Hear the phrase, pick the English meaning. */
    data class ListenMeaning(override val itemId: String, val options: List<String>) : Exercise() {
        override val kind get() = ExKind.LISTEN_MEANING
    }

    /** Read the English, listen to options, pick the right Chinese. */
    data class MeaningAudio(override val itemId: String, val options: List<String>) : Exercise() {
        override val kind get() = ExKind.MEANING_AUDIO
    }

    /** Hear the word, pick its tones. */
    data class Tones(override val itemId: String, val options: List<List<Int>>, val answer: Int) : Exercise() {
        override val kind get() = ExKind.TONES
    }

    /** Put word tiles in order. listen = true: built from audio instead of English. */
    data class Build(override val itemId: String, val tiles: List<Token>, val listen: Boolean) : Exercise() {
        override val kind get() = if (listen) ExKind.LISTEN_BUILD else ExKind.BUILD
    }

    /** Say the phrase. recall = true hides the pinyin (say it from the English / picture). */
    data class Speak(override val itemId: String, val recall: Boolean) : Exercise() {
        override val kind get() = ExKind.SPEAK
        override val usesSpeech get() = true
    }

    /** Hear a question, choose the right reply. itemId is the correct reply. */
    data class Respond(override val itemId: String, val questionId: String, val options: List<String>) : Exercise() {
        override val kind get() = ExKind.RESPOND
    }
}

class ExerciseGenerator(private val course: Course, private val rnd: Random = Random.Default) {

    private fun plain(item: Item): String =
        item.phrase.syllables.joinToString(" ") { Pinyin.split(it).base } + "|" +
            item.phrase.words.filter { it.isLatin }.joinToString { it.chars.lowercase() }

    private fun enKey(item: Item) = item.en.lowercase().trim()

    /** Pick [n] distractor items: distinct meaning, distinct sound, preferring the same lesson and unit. */
    private fun distractors(item: Item, pool: List<Item>, n: Int, extra: (Item) -> Boolean = { true }): List<Item> {
        val usedEn = mutableSetOf(enKey(item))
        val usedSound = mutableSetOf(plain(item))
        val sorted = pool.filter { it.id != item.id && extra(it) }.shuffled(rnd).sortedBy {
            when {
                it.lessonId == item.lessonId -> 0
                it.unitId == item.unitId -> 1
                else -> 2
            }
        }
        val out = ArrayList<Item>()
        for (c in sorted) {
            if (out.size >= n) break
            if (enKey(c) in usedEn || plain(c) in usedSound) continue
            out += c
            usedEn += enKey(c)
            usedSound += plain(c)
        }
        return out
    }

    private fun pictureDistractors(item: Item, pool: List<Item>): List<Item>? {
        if (!item.pictureOk) return null
        val usedPic = mutableSetOf(item.pic)
        val picks = ArrayList<Item>()
        val cands = distractors(item, pool, 12) { it.pictureOk }
        for (c in cands) {
            if (picks.size >= 3) break
            if (c.pic in usedPic) continue
            usedPic += c.pic
            picks += c
        }
        return if (picks.size == 3) picks else null
    }

    private fun options(item: Item, others: List<Item>): List<String> = (others.map { it.id } + item.id).shuffled(rnd)

    fun toneable(item: Item): Boolean {
        val n = item.syllableCount
        if (n !in 1..3) return false
        if (item.phrase.words.any { it.isLatin }) return false
        val tones = item.phrase.tones
        if (tones.all { it == 5 }) return false
        if (Pinyin.hasThirdToneSandhi(tones)) return false
        return item.phrase.words.size <= 2
    }

    private fun toneExercise(item: Item): Exercise.Tones? {
        if (!toneable(item)) return null
        val correct = item.phrase.tones
        val variants = LinkedHashSet<List<Int>>()
        variants += correct
        val positions = correct.indices.filter { correct[it] in 1..4 }
        var guard = 0
        while (variants.size < 4 && guard++ < 60) {
            val v = correct.toMutableList()
            val p = positions.random(rnd)
            v[p] = (1..4).filter { it != correct[p] }.random(rnd)
            if (positions.size > 1 && rnd.nextFloat() < 0.35f) {
                val q = positions.random(rnd)
                if (q != p) v[q] = (1..4).filter { it != correct[q] }.random(rnd)
            }
            if (Pinyin.hasThirdToneSandhi(v)) continue
            variants += v
        }
        if (variants.size < 3) return null
        val list = variants.toList().shuffled(rnd)
        return Exercise.Tones(item.id, list, list.indexOf(correct))
    }

    private fun build(item: Item, pool: List<Item>, listen: Boolean): Exercise.Build? {
        val words = item.phrase.words
        if (words.size < 2) return null
        val answerKeys = words.map { it.display.lowercase() }.toSet()
        val extra = pool.asSequence().filter { it.id != item.id }.flatMap { it.phrase.words.asSequence() }
            .filter { it.display.lowercase() !in answerKeys }
            .distinctBy { it.display.lowercase() }.toList().shuffled(rnd).take(if (words.size >= 5) 2 else 3)
        return Exercise.Build(item.id, (words + extra).shuffled(rnd), listen)
    }

    private fun recognition(item: Item, pool: List<Item>, preferPicture: Boolean, avoid: ExKind?): Exercise {
        val pics = if (preferPicture && avoid != ExKind.LISTEN_PICTURE) pictureDistractors(item, pool) else null
        if (pics != null) return Exercise.ListenPicture(item.id, options(item, pics))
        val choices = mutableListOf<() -> Exercise?>()
        if (avoid != ExKind.LISTEN_MEANING) choices.add {
            distractors(item, pool, 3).takeIf { it.size == 3 }?.let { Exercise.ListenMeaning(item.id, options(item, it)) }
        }
        if (avoid != ExKind.MEANING_AUDIO) choices.add {
            distractors(item, pool, 2).takeIf { it.size == 2 }?.let { Exercise.MeaningAudio(item.id, options(item, it)) }
        }
        if (avoid != ExKind.TONES) choices.add { toneExercise(item) }
        for (c in choices.shuffled(rnd)) c()?.let { return it }
        val d = distractors(item, pool, 3)
        return Exercise.ListenMeaning(item.id, options(item, d))
    }

    private fun production(item: Item, pool: List<Item>, speaking: Boolean, recall: Boolean): Exercise {
        val multi = item.phrase.words.size >= 2
        val r = rnd.nextFloat()
        if (speaking && (!multi || r < 0.55f)) return Exercise.Speak(item.id, recall)
        if (multi) build(item, pool, listen = rnd.nextBoolean())?.let { return it }
        return recognition(item, pool, preferPicture = false, avoid = ExKind.LISTEN_PICTURE)
    }

    private fun respond(answer: Item, question: Item, pool: List<Item>): Exercise.Respond? {
        val sameQuestion = course.repliesTo[question.id].orEmpty().toSet()
        val others = distractors(answer, pool, 2) { it.id !in sameQuestion && it.id != question.id && it.replyTo != null }
        val fill = if (others.size < 2) distractors(answer, pool, 2 - others.size) {
            it.id !in sameQuestion && it.id != question.id && others.none { o -> o.id == it.id }
        } else emptyList()
        val all = others + fill
        if (all.size < 2) return null
        return Exercise.Respond(answer.id, question.id, options(answer, all))
    }

    private fun respondPairs(items: List<Item>, known: Set<String>): List<Pair<Item, Item>> {
        val pairs = LinkedHashMap<String, Pair<Item, Item>>()
        for (it in items) {
            val q = it.replyTo?.let { id -> course.item(id) }
            if (q != null && (q.id in known || items.any { x -> x.id == q.id })) pairs[it.id] = it to q
            course.repliesTo[it.id]?.forEach { aid ->
                val a = course.item(aid)
                if (a != null && (a.id in known || items.any { x -> x.id == a.id })) pairs[a.id] = a to it
            }
        }
        return pairs.values.toList()
    }

    /** A lesson: introduce new phrases, recognise them, then produce them. About 15 graded exercises. */
    fun lesson(lesson: Lesson, alreadyKnown: Set<String>, speaking: Boolean): List<Exercise> {
        val items = lesson.itemIds.mapNotNull { course.item(it) }
        val pool = course.itemsThrough(lesson.id).ifEmpty { course.itemList }
        val phaseA = ArrayList<Exercise>()
        val firstKind = HashMap<String, ExKind>()
        for (it in items) {
            if (it.id !in alreadyKnown) phaseA += Exercise.Intro(it.id)
            val ex = recognition(it, pool, preferPicture = true, avoid = null)
            firstKind[it.id] = ex.kind
            phaseA += ex
        }
        val known = alreadyKnown + items.map { it.id }
        val responds = respondPairs(items, known).shuffled(rnd).take(2).mapNotNull { (a, q) -> respond(a, q, pool) }
        val production = items.shuffled(rnd).map { production(it, pool, speaking, recall = it.id in alreadyKnown) }
        val target = 15
        val bCount = (target - items.size - production.size - responds.size).coerceIn(0, items.size)
        val phaseB = items.shuffled(rnd).take(bCount).map { recognition(it, pool, preferPicture = false, avoid = firstKind[it.id]) }
        // Make sure a lesson with longer phrases has at least one tile-building exercise.
        val prodFinal = production.toMutableList()
        if (prodFinal.none { it is Exercise.Build }) {
            val multi = items.filter { it.phrase.words.size >= 2 }
            if (multi.isNotEmpty()) build(multi.random(rnd), pool, listen = false)?.let { prodFinal += it }
        }
        return phaseA + phaseB + (prodFinal + responds).shuffled(rnd)
    }

    /** Mixed review of known phrases (spaced repetition, weak words, Zen quick review). */
    fun review(ids: List<String>, known: Set<String>, speaking: Boolean, maxExercises: Int = 12, listeningOnly: Boolean = false): List<Exercise> {
        val items = ids.mapNotNull { course.item(it) }.take(maxExercises)
        if (items.isEmpty()) return emptyList()
        val pool = course.itemList.filter { it.id in known }.let { if (it.size < 8) course.itemList else it }
        val out = ArrayList<Exercise>()
        for (it in items) {
            val r = rnd.nextFloat()
            val multi = it.phrase.words.size >= 2
            val ex: Exercise = when {
                listeningOnly -> when {
                    multi && r < 0.3f -> build(it, pool, listen = true) ?: recognition(it, pool, true, null)
                    else -> recognition(it, pool, preferPicture = r < 0.5f, avoid = ExKind.MEANING_AUDIO)
                }
                speaking && r < 0.35f -> Exercise.Speak(it.id, recall = rnd.nextFloat() < 0.6f)
                multi && r < 0.55f -> build(it, pool, listen = rnd.nextBoolean()) ?: recognition(it, pool, true, null)
                else -> recognition(it, pool, preferPicture = r < 0.75f, avoid = null)
            }
            out += ex
        }
        val responds = respondPairs(items, known).shuffled(rnd).take(2).mapNotNull { (a, q) -> respond(a, q, pool) }
        return (out + responds).shuffled(rnd)
    }

    /** Words for a tone drill made from known phrases. */
    fun toneDrillItems(known: Set<String>, n: Int): List<Item> =
        course.itemList.filter { it.id in known && toneable(it) }.shuffled(rnd).take(n)
}
