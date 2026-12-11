package com.ekarthikp.taipeitalk.core

/** One word of a phrase. pinyin holds the syllables separated by spaces; "" means punctuation. */
data class Token(val chars: String, val pinyin: String) {
    val isPunct: Boolean get() = pinyin.isEmpty()
    val isLatin: Boolean get() = !isPunct && chars.none { Pinyin.isHan(it) }
    val syllables: List<String> get() = if (pinyin.isEmpty()) emptyList() else pinyin.split(' ')
    /** Word pinyin as displayed, e.g. "zhēnzhū". */
    val display: String get() = if (isLatin) chars else Pinyin.joinWord(syllables)
}

class Phrase(val tokens: List<Token>) {
    /** Characters for text-to-speech and recognition. */
    val text: String = tokens.joinToString("") { it.chars }
    val words: List<Token> = tokens.filter { !it.isPunct }
    val syllables: List<String> = tokens.filter { !it.isPunct && !it.isLatin }.flatMap { it.syllables }
    val tones: List<Int> = syllables.map { Pinyin.tone(it) }

    /** "bú yòng, xièxie" style pinyin with punctuation attached. */
    val pinyin: String = buildString {
        for (t in tokens) {
            if (t.isPunct) {
                append(punctToLatin(t.chars))
            } else {
                if (isNotEmpty() && last() != ' ') append(' ')
                append(t.display)
            }
        }
    }.trim()

    val chars: String = text

    companion object {
        fun punctToLatin(p: String): String = when (p) {
            "，", "、" -> ","
            "？" -> "?"
            "！" -> "!"
            "。" -> "."
            "：" -> ":"
            "…" -> "…"
            else -> p
        }

        /** Parse "你好:nǐ-hǎo ， 謝謝:xiè-xie" (the authoring format) — used for small built-in lists. */
        fun fromSpec(spec: String): Phrase = Phrase(spec.trim().split(Regex("\\s+")).map { part ->
            val idx = part.indexOf(':')
            if (idx < 0) Token(part, "") else Token(part.substring(0, idx), part.substring(idx + 1).replace('-', ' '))
        })
    }
}

data class Item(
    val id: String,
    val phrase: Phrase,
    val en: String,
    val pic: String,
    val pictureOk: Boolean,
    val note: String?,
    val replyTo: String?,
    val accept: List<String>,
    val literal: String?,
    val unitId: String,
    val lessonId: String,
) {
    val isWord: Boolean get() = phrase.words.size == 1
    val syllableCount: Int get() = phrase.syllables.size
}

data class Lesson(
    val id: String,
    val title: String,
    val tip: String?,
    val itemIds: List<String>,
    val unitId: String,
    val index: Int,
    val globalIndex: Int,
)

data class CourseUnit(
    val id: String,
    val title: String,
    val subtitle: String,
    val track: String,
    val scene: String,
    val color: Long,
    val lessons: List<Lesson>,
    val roleplayIds: List<String>,
    val index: Int,
)

data class CastMember(val id: String, val name: String, val emoji: String, val pitch: Float)
data class Check(val question: String, val options: List<String>, val answer: Int)

sealed class RpLine {
    data class Npc(val who: String, val phrase: Phrase, val en: String, val check: Check?) : RpLine()
    data class You(val en: String, val options: List<Phrase>, val accept: List<String>) : RpLine()
}

data class Roleplay(
    val id: String,
    val title: String,
    val unitId: String,
    val scene: String,
    val setting: String,
    val cast: List<CastMember>,
    val lines: List<RpLine>,
) {
    fun castMember(id: String): CastMember? = cast.firstOrNull { it.id == id }
}

data class CultureTip(val pic: String, val title: String, val body: String)
data class HokkienWord(val text: String, val roman: String, val sound: String, val en: String, val note: String)
data class ToneInfo(val ch: String, val py: String, val tone: Int, val name: String, val tip: String)
data class WordRef(val ch: String, val py: String)
data class ToneSet(val title: String, val subtitle: String, val words: List<WordRef>)
data class SandhiRule(val title: String, val body: String, val examples: List<List<String>>)
data class SoundGroup(val title: String, val body: String, val words: List<WordRef>)
data class FunnyPair(val a: String, val apy: String, val aen: String, val b: String, val bpy: String, val ben: String)

class Course(
    val units: List<CourseUnit>,
    val itemList: List<Item>,
    val roleplays: List<Roleplay>,
    val culture: List<CultureTip>,
    val hokkien: List<HokkienWord>,
    val tones: List<ToneInfo>,
    val toneSets: List<ToneSet>,
    val sandhi: List<SandhiRule>,
    val sounds: List<SoundGroup>,
    val accent: List<String>,
    val funny: List<FunnyPair>,
) {
    val items: Map<String, Item> = itemList.associateBy { it.id }
    val lessons: List<Lesson> = units.flatMap { it.lessons }
    private val lessonById = lessons.associateBy { it.id }
    private val unitById = units.associateBy { it.id }
    private val roleplayById = roleplays.associateBy { it.id }

    fun item(id: String): Item? = items[id]
    fun lesson(id: String): Lesson? = lessonById[id]
    fun unit(id: String): CourseUnit? = unitById[id]
    fun roleplay(id: String): Roleplay? = roleplayById[id]

    /** Answers that reply to a question item. */
    val repliesTo: Map<String, List<String>> = itemList.filter { it.replyTo != null }.groupBy({ it.replyTo!! }, { it.id })

    /** All items of lessons up to and including [lessonId], in course order. */
    fun itemsThrough(lessonId: String): List<Item> {
        val target = lesson(lessonId)?.globalIndex ?: return emptyList()
        return lessons.filter { it.globalIndex <= target }.flatMap { l -> l.itemIds.mapNotNull { items[it] } }
    }
}

object CourseParser {
    private fun tokens(v: Any?): List<Token> = v.asArr().map { t ->
        val a = t.asArr()
        Token(a.getOrNull(0) as? String ?: "", a.getOrNull(1) as? String ?: "")
    }

    private fun phrase(v: Any?) = Phrase(tokens(v))

    private fun color(hex: String): Long {
        val h = hex.removePrefix("#")
        val v = h.toLongOrNull(16) ?: 0x888888L
        return if (h.length <= 6) 0xFF000000L or v else v
    }

    fun parse(text: String): Course {
        val root = Json.parse(text).asObj()
        val rawItems = root["items"].asArr().map { it.asObj() }
        val itemLesson = HashMap<String, Pair<String, String>>()
        var global = 0
        val units = root["units"].asArr().mapIndexed { ui, uv ->
            val u = uv.asObj()
            val unitId = u.str("id")
            val lessons = u["lessons"].asArr().mapIndexed { li, lv ->
                val l = lv.asObj()
                val ids = l.strList("items")
                ids.forEach { itemLesson[it] = unitId to l.str("id") }
                Lesson(l.str("id"), l.str("title"), l.strOrNull("tip"), ids, unitId, li, global++)
            }
            CourseUnit(
                id = unitId, title = u.str("title"), subtitle = u.str("subtitle"), track = u.str("track"),
                scene = u.str("scene"), color = color(u.str("color")), lessons = lessons,
                roleplayIds = u.strList("roleplays"), index = ui,
            )
        }
        val items = rawItems.map { o ->
            val id = o.str("id")
            val where = itemLesson[id] ?: ("" to "")
            Item(
                id = id, phrase = phrase(o["w"]), en = o.str("en"), pic = o.str("pic"),
                pictureOk = o.bool("pq", true) && o.str("pic").isNotEmpty(),
                note = o.strOrNull("note"), replyTo = o.strOrNull("reply"), accept = o.strList("accept"),
                literal = o.strOrNull("lit"), unitId = where.first, lessonId = where.second,
            )
        }
        val roleplays = root["roleplays"].asArr().map { rv ->
            val r = rv.asObj()
            Roleplay(
                id = r.str("id"), title = r.str("title"), unitId = r.str("unit"), scene = r.str("scene"),
                setting = r.str("setting"),
                cast = r["cast"].asArr().map { c ->
                    val m = c.asObj()
                    CastMember(m.str("id"), m.str("name"), m.str("emoji"), m.flt("pitch", 1f))
                },
                lines = r["lines"].asArr().map { lv ->
                    val l = lv.asObj()
                    if (l.str("who") == "you") {
                        RpLine.You(l.str("en"), l["options"].asArr().map { phrase(it) }, l.strList("accept"))
                    } else {
                        val ck = l["check"]?.asObj()
                        RpLine.Npc(
                            l.str("who"), phrase(l["w"]), l.str("en"),
                            ck?.let { Check(it.str("q"), it.strList("options"), it.int("answer")) },
                        )
                    }
                },
            )
        }
        fun words(v: Any?) = v.asArr().map { w -> val a = w.asArr(); WordRef(a[0] as String, a[1] as String) }
        return Course(
            units = units,
            itemList = items,
            roleplays = roleplays,
            culture = root["culture"].asArr().map { val o = it.asObj(); CultureTip(o.str("pic"), o.str("title"), o.str("body")) },
            hokkien = root["hokkien"].asArr().map {
                val o = it.asObj()
                HokkienWord(o.str("text"), o.str("roman"), o.str("sound"), o.str("en"), o.str("note"))
            },
            tones = root["tones"].asArr().map {
                val o = it.asObj()
                ToneInfo(o.str("ch"), o.str("py"), o.int("tone"), o.str("name"), o.str("tip"))
            },
            toneSets = root["toneSets"].asArr().map { val o = it.asObj(); ToneSet(o.str("title"), o.str("subtitle"), words(o["words"])) },
            sandhi = root["sandhi"].asArr().map {
                val o = it.asObj()
                SandhiRule(o.str("title"), o.str("body"), o["examples"].asArr().map { e -> e.asArr().map { x -> x as String } })
            },
            sounds = root["sounds"].asArr().map { val o = it.asObj(); SoundGroup(o.str("title"), o.str("body"), words(o["words"])) },
            accent = root["accent"].asArr().mapNotNull { it as? String },
            funny = root["funny"].asArr().map {
                val o = it.asObj()
                FunnyPair(o.str("a"), o.str("apy"), o.str("aen"), o.str("b"), o.str("bpy"), o.str("ben"))
            },
        )
    }
}
