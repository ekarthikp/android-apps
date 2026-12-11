// Local checks for the pure-Kotlin core (no Android needed).
// Run: tools/coretest/run.sh
import com.ekarthikp.taipeitalk.core.*
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

var failures = 0
fun check(cond: Boolean, msg: String) {
    if (!cond) { failures++; println("FAIL: $msg") }
}

fun main(args: Array<String>) {
    val root = File(args.getOrElse(0) { "." })
    val course = CourseParser.parse(File(root, "app/src/main/assets/course.json").readText())
    println("course: ${course.units.size} units, ${course.lessons.size} lessons, ${course.itemList.size} items, ${course.roleplays.size} roleplays")
    check(course.itemList.all { it.lessonId.isNotEmpty() }, "every item has a lesson")
    check(course.itemList.all { it.phrase.text.isNotEmpty() && it.phrase.pinyin.isNotEmpty() }, "items have text and pinyin")

    // Json round trip
    val sample = mapOf("a" to "你好 \"q\" \n", "b" to listOf(1, 2.5, true, null), "c" to mapOf("x" to -3))
    val again = Json.parse(Json.write(sample)).asObj()
    check(again.str("a") == "你好 \"q\" \n", "json string round trip")
    check(again["b"].asArr().size == 4, "json array")

    // Pinyin
    check(Pinyin.split("zhōng") == Pinyin.Syl("zhong", 1), "split zhong")
    check(Pinyin.split("lǜ").tone == 4 && Pinyin.split("lǜ").base == "lü", "split lü")
    check(Pinyin.mark("hao", 3) == "hǎo", "mark hao")
    check(Pinyin.mark("liu", 2) == "liú", "mark liu")
    check(Pinyin.mark("gui", 4) == "guì", "mark gui")
    check(Pinyin.mark("lv", 4) == "lǜ", "mark lv")
    check(Pinyin.mark("dou", 4) == "dòu", "mark dou")
    check(Pinyin.joinWord(listOf("píng", "ān")) == "píng'ān", "apostrophe")
    check(Pinyin.surfaceTones(listOf(3, 3)) == listOf(2, 3), "sandhi 33")
    check(Pinyin.surfaceTones(listOf(3, 3, 3)) == listOf(2, 2, 3), "sandhi 333")
    var roundTrips = 0
    for (it in course.itemList) for (s in it.phrase.syllables) {
        val sp = Pinyin.split(s)
        val back = Pinyin.mark(sp.base, sp.tone)
        if (back != s) println("  mark mismatch: $s -> $back") else roundTrips++
    }
    println("pinyin round trips: $roundTrips")
    println("sample pinyin: " + course.item("buyongxiexie")!!.phrase.pinyin + " | " + course.item("zhenzhunaicha")!!.phrase.pinyin)

    // Exercises
    val gen = ExerciseGenerator(course, Random(7))
    val counts = HashMap<ExKind, Int>()
    var known = emptySet<String>()
    for (lesson in course.lessons) {
        val ex = gen.lesson(lesson, known, speaking = true)
        val graded = ex.count { it.graded }
        if (graded < 8 || graded > 26) println("  lesson ${lesson.id} has $graded graded exercises")
        for (e in ex) {
            counts[e.kind] = (counts[e.kind] ?: 0) + 1
            when (e) {
                is Exercise.ListenPicture -> {
                    check(e.options.size == 4 && e.itemId in e.options, "${lesson.id} picture options")
                    val pics = e.options.map { course.item(it)!!.pic }
                    check(pics.toSet().size == 4, "${lesson.id} distinct pictures $pics")
                }
                is Exercise.ListenMeaning -> check(e.options.size == 4 && e.itemId in e.options && e.options.toSet().size == 4, "${lesson.id} meaning options ${e.options}")
                is Exercise.MeaningAudio -> check(e.options.size == 3 && e.itemId in e.options, "${lesson.id} audio options")
                is Exercise.Tones -> check(e.answer in e.options.indices && e.options[e.answer] == course.item(e.itemId)!!.phrase.tones, "${lesson.id} tones")
                is Exercise.Build -> {
                    val words = course.item(e.itemId)!!.phrase.words
                    check(words.all { w -> e.tiles.contains(w) }, "${lesson.id} build tiles")
                }
                is Exercise.Respond -> {
                    check(e.itemId in e.options && e.options.size >= 3, "${lesson.id} respond options")
                    val sameQ = course.repliesTo[e.questionId].orEmpty()
                    check(e.options.count { it in sameQ } == 1, "${lesson.id} respond has one right answer ${e.options} q=${e.questionId}")
                }
                else -> {}
            }
        }
        known = known + lesson.itemIds
    }
    println("exercise kinds over all lessons: $counts")
    val review = gen.review(known.shuffled(Random(1)).take(12), known, speaking = true)
    check(review.size >= 12, "review size ${review.size}")
    val listen = gen.review(known.toList().take(10), known, speaking = false, listeningOnly = true)
    check(listen.none { it is Exercise.Speak }, "listening only has no speaking")

    // Speech scoring
    val dict = HanziDict.parse(File(root, "app/src/main/assets/hanzi.txt").readLines().asSequence())
    println("hanzi dict: ${dict.size}")
    fun sc(id: String, vararg heard: String) = SpeechScorer.score(listOf(course.item(id)!!.phrase), course.item(id)!!.accept, heard.toList(), dict)
    check(sc("nihao", "你好").score == 1f, "nihao exact")
    check(sc("nihao", "妳好").score == 1f, "nihao homophone")
    check(sc("nihao", "李好").score < 0.75f, "nihao wrong")
    check(sc("yaoyibeinaicha", "我要1杯珍珠奶茶").score == 1f, "number variant ${sc("yaoyibeinaicha", "我要1杯珍珠奶茶")}")
    check(sc("qingdao101", "請到台北101").passed, "taipei 101")
    check(sc("yinduren", "我是英國人").passed, "pattern 我是*人")
    check(sc("lianggnian", "我們在一起2年了").score == 1f, "liang variant ${sc("lianggnian", "我們在一起2年了")}")
    check(sc("xiexie", "").score == 0f, "empty")
    check(sc("shi", "四").score in 0.3f..0.8f, "taiwan accent shi->si ${sc("shi", "四").score}")
    check(sc("jialine", "加line").score == 1f, "latin word")
    check(sc("tingbudong", "我聽不懂啊").passed, "extra particle")
    val s1 = sc("zhenzhunaicha", "真珠奶茶")
    check(s1.score == 1f, "homophone 真 for 珍: $s1")
    println("score sample: " + sc("buyongxiexie", "不用謝謝"))
    check(SpeechScorer.toChinese(105) == "一百零五", "105")
    check(SpeechScorer.toChinese(15) == "十五", "15")
    check(SpeechScorer.toChinese(350) == "三百五十", "350")
    check(SpeechScorer.toChinese(20000) == "二萬", "20000")
    check(SpeechScorer.toChinese(10500) == "一萬零五百", "10500 ${SpeechScorer.toChinese(10500)}")

    // Roleplay scoring against several options
    val rp = course.roleplay("rp_boba")!!
    val you = rp.lines.filterIsInstance<RpLine.You>().first()
    val r = SpeechScorer.score(you.options, you.accept, listOf("一杯珍珠奶茶"), dict)
    check(r.passed && r.option == 1, "roleplay option pick $r")

    // YIN and tone analysis on synthetic voices
    val sr = 16000
    fun voice(contourHz: (Float) -> Float, seconds: Float, phase0: Double = 0.0): FloatArray {
        val n = (sr * seconds).toInt()
        val out = FloatArray(n)
        var ph = phase0
        for (i in 0 until n) {
            val t = i / n.toFloat()
            val f = contourHz(t)
            ph += 2 * PI * f / sr
            var v = 0.0
            for (h in 1..8) v += sin(ph * h) / h
            val env = minOf(1f, i / 400f, (n - i) / 400f)
            out[i] = (0.25 * v * env).toFloat()
        }
        return out
    }
    fun toShorts(vararg parts: FloatArray): ShortArray {
        val all = parts.fold(FloatArray(0)) { a, b -> a + b }
        val rnd = Random(3)
        return ShortArray(all.size) { ((all[it] + (rnd.nextFloat() - 0.5f) * 0.004f) * 32767).toInt().coerceIn(-32768, 32767).toShort() }
    }
    fun silence(sec: Float) = FloatArray((sr * sec).toInt())
    fun run(samples: ShortArray): PitchAnalyzer {
        val pa = PitchAnalyzer(sr)
        var i = 0
        while (i < samples.size) {
            val n = minOf(512, samples.size - i)
            pa.push(samples.copyOfRange(i, i + n), n)
            i += n
        }
        return pa
    }
    val steady = run(toShorts(silence(0.2f), voice({ 180f }, 0.5f), silence(0.2f)))
    val voicedHz = steady.f0.filter { it > 0f }
    check(voicedHz.isNotEmpty() && voicedHz.all { abs(it - 180f) < 4f }, "steady 180Hz: ${voicedHz.take(5)} gate=${steady.gate}")
    check(steady.f0.take(15).all { it == 0f }, "silence is unvoiced")

    val cal = Calibration(110f, 210f)
    fun hzForLevel(level: Float): Float {
        val st = Calibration.st(110f) + (level - 1f) / 4f * cal.rangeSt
        return Math.pow(2.0, st / 12.0).toFloat()
    }
    fun toneVoice(tone: Int, sec: Float = 0.42f): FloatArray {
        val shape = ToneAnalyzer.target(tone)
        return voice({ t ->
            val pos = t * (shape.size - 1)
            val a = pos.toInt().coerceAtMost(shape.size - 2)
            val f = pos - a
            hzForLevel(shape[a] * (1 - f) + shape[a + 1] * f)
        }, sec)
    }
    for (tone in 1..4) {
        val pa = run(toShorts(silence(0.2f), toneVoice(tone), silence(0.25f)))
        val res = ToneAnalyzer.analyze(pa.f0, listOf(tone), cal)
        check(res.syllables[0].guessed == tone, "tone $tone guessed ${res.syllables[0].guessed}")
        val resNoCal = ToneAnalyzer.analyze(pa.f0, listOf(tone), null)
        if (resNoCal.syllables[0].guessed != tone) println("  (uncalibrated) tone $tone guessed ${resNoCal.syllables[0].guessed}")
    }
    // Two syllables with a short gap: 謝謝-like 4+4 and 你好 3+3 -> surface 2+3
    val pa2 = run(toShorts(silence(0.2f), toneVoice(4, 0.3f), silence(0.06f), toneVoice(4, 0.3f), silence(0.25f)))
    val r2 = ToneAnalyzer.analyze(pa2.f0, listOf(4, 4), cal)
    check(r2.syllables.map { it.guessed } == listOf(4, 4), "4-4 ${r2.syllables.map { it.guessed }}")
    val pa3 = run(toShorts(silence(0.2f), toneVoice(2, 0.3f), toneVoice(3, 0.35f), silence(0.25f)))
    val r3 = ToneAnalyzer.analyze(pa3.f0, listOf(3, 3), cal)
    check(r3.syllables.map { it.guessed } == listOf(2, 3), "ni hao surface 2-3 ${r3.syllables.map { it.guessed }}")
    check(r3.score == 1f, "ni hao score")

    // Progress
    var p = Progress()
    p = p.recordStudy(100).addXp(20, 100).withItemResult("nihao", true, 100)
    p = p.recordStudy(101)
    check(p.streak == 2, "streak 2")
    p = p.recordStudy(103) // missed 102, freeze used
    check(p.streak == 3 && p.freezes == 0, "freeze used: ${p.streak} ${p.freezes}")
    p = p.recordStudy(106)
    check(p.streak == 1, "streak reset")
    val p2 = ProgressJson.fromJson(ProgressJson.toJson(p.copy(favorites = setOf("a"), achievements = mapOf("x" to 5L))))
    check(p2 == p.copy(favorites = setOf("a"), achievements = mapOf("x" to 5L)), "progress json round trip")
    check(Progress.levelFor(0) == 1 && Progress.levelFor(50) == 2 && Progress.levelFor(149) == 2 && Progress.levelFor(150) == 3, "levels")
    check(ZenRules.forSession(0.5f, 15, 5, false).minutes == -5, "zen penalty")
    check(ZenRules.forSession(0.9f, 15, 5, true).minutes == 11, "zen speaking skipped")
    check(ZenRules.carefulXp(0.9f, 20, false) == 20 && ZenRules.carefulXp(0.75f, 20, false) == 10 && ZenRules.carefulXp(0.6f, 20, false) == 0, "careful xp")
    check(ZenRules.carefulXp(0.9f, 20, true) == 15, "careful xp, speaking off")
    // evening cut-off: 8 PM lock, 6 AM wake, 20 min per lesson
    check(ZenClock.lockMinute(1200, false, 60) == 1200, "lessons not done: lock stays at 8 PM")
    check(ZenClock.lockMinute(1200, true, 60) == 1260, "lessons done: 9 PM")
    check(ZenClock.lockMinute(1200, true, -30) == 1200, "never earlier than the base")
    check(ZenClock.lockMinute(1200, true, 600) == ZenClock.DAY, "capped at midnight")
    check(!ZenClock.locked(1199, 360, 1200) && ZenClock.locked(1200, 360, 1200), "locks at the minute")
    check(ZenClock.locked(120, 360, 1260) && !ZenClock.locked(360, 360, 1260), "night lock until 6 AM")
    check(ZenClock.lessonsToReopen(1270, 360, 1200, true, 60, 20) == 1, "one lesson reopens at 9:10 PM")
    check(ZenClock.lessonsToReopen(1320, 360, 1200, true, 60, 20) == 4, "four lessons at exactly 10 PM")
    check(ZenClock.lessonsToReopen(1250, 360, 1200, true, 60, 20) == 0, "open before the lock")
    check(ZenClock.lessonsToReopen(100, 360, 1200, true, 60, 20) == 0, "nothing reopens at night")

    println(if (failures == 0) "ALL CORE CHECKS PASSED" else "$failures FAILURES")
    if (failures > 0) System.exit(1)
}
