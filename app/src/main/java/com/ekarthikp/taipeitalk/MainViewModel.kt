package com.ekarthikp.taipeitalk

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ekarthikp.taipeitalk.audio.PitchRecorder
import com.ekarthikp.taipeitalk.audio.Sfx
import com.ekarthikp.taipeitalk.audio.SpeechInput
import com.ekarthikp.taipeitalk.coach.CoachService
import com.ekarthikp.taipeitalk.core.Achievement
import com.ekarthikp.taipeitalk.core.Achievements
import com.ekarthikp.taipeitalk.core.Calibration
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.core.Exercise
import com.ekarthikp.taipeitalk.core.ExerciseGenerator
import com.ekarthikp.taipeitalk.core.HanziDict
import com.ekarthikp.taipeitalk.core.Item
import com.ekarthikp.taipeitalk.core.LessonRecord
import com.ekarthikp.taipeitalk.core.Phrase
import com.ekarthikp.taipeitalk.core.Pinyin
import com.ekarthikp.taipeitalk.core.RpLine
import com.ekarthikp.taipeitalk.core.SpeechScore
import com.ekarthikp.taipeitalk.core.SpeechScorer
import com.ekarthikp.taipeitalk.core.ToneAnalysis
import com.ekarthikp.taipeitalk.core.ToneAnalyzer
import com.ekarthikp.taipeitalk.core.ZenRules
import com.ekarthikp.taipeitalk.notify.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

sealed class Screen {
    data object Home : Screen()
    data object Session : Screen()
    data class Roleplay(val id: String) : Screen()
    data object Roleplays : Screen()
    data object ToneLab : Screen()
    data object Sounds : Screen()
    data object Culture : Screen()
    data object Hokkien : Screen()
    data class UnitPhrases(val unitId: String) : Screen()
    data class ShowCard(val itemId: String) : Screen()
    data object Zen : Screen()
    data object ZenApps : Screen()
    data object Settings : Screen()
    data object Coach : Screen()
    data object Onboarding : Screen()
}

enum class Tab { LEARN, PRACTICE, PHRASES, ME }
enum class SessionType { LESSON, REVIEW, WEAK, LISTENING, ZEN, UNIT }

data class AnswerState(
    val correct: Boolean,
    val title: String,
    val meaning: String?,
    val pinyin: String?,
    val skipped: Boolean = false,
)

/** What a finished session did to tonight's Zen lock. */
data class ZenResult(
    val minutes: Int,
    val carefulXp: Int,
    val headline: String,
    val detail: String,
    val goalMet: Boolean,
    val goalJustMet: Boolean,
    val xpLeft: Int,
    val daily: Int,
    val lockBefore: Int,
    val lockAfter: Int,
)

data class SessionSummary(
    val title: String,
    val xp: Int,
    val accuracy: Float,
    val graded: Int,
    val correct: Int,
    val zen: ZenResult?,
    val streak: Int,
    val perfect: Boolean,
    val itemIds: List<String>,
    val achievements: List<Achievement>,
    val goalReached: Boolean,
)

data class SessionUi(
    val type: SessionType,
    val title: String,
    val lessonId: String?,
    val exercises: List<Exercise>,
    val origin: List<Int>,
    val itemOfOrigin: List<String>,
    val index: Int = 0,
    val answer: AnswerState? = null,
    val firstTry: Map<Int, Boolean> = emptyMap(),
    val speakingSkipped: Boolean = false,
    val summary: SessionSummary? = null,
) {
    val current: Exercise? get() = exercises.getOrNull(index)
    val progress: Float get() = if (exercises.isEmpty()) 0f else index.toFloat() / exercises.size
}

data class SpeakUi(
    val phase: Phase = Phase.IDLE,
    val partial: String = "",
    val level: Float = 0f,
    val result: SpeechScore? = null,
    val error: String? = null,
    val attempts: Int = 0,
) {
    enum class Phase { IDLE, LISTENING, RESULT }
}

data class RpEntry(val who: String, val phrase: Phrase, val en: String, val isYou: Boolean, val score: Float? = null)

data class RoleplayUi(
    val id: String,
    val line: Int = 0,
    val entries: List<RpEntry> = emptyList(),
    val waiting: Waiting = Waiting.NPC,
    val revealed: Set<Int> = emptySet(),
    val hint: Boolean = false,
    val tries: Int = 0,
    val checkChoice: Int? = null,
    val scores: List<Float> = emptyList(),
    val hints: Int = 0,
    val checksRight: Int = 0,
    val checksTotal: Int = 0,
    val stars: Int = 0,
    val xp: Int = 0,
    val zen: ZenResult? = null,
) {
    enum class Waiting { NPC, YOU, CHECK, DONE }
}

data class ToneTarget(val ch: String, val syllables: List<String>, val label: String) {
    val tones: List<Int> get() = syllables.map { Pinyin.tone(it) }
}

data class ToneLabUi(
    val target: ToneTarget? = null,
    val recording: Boolean = false,
    val live: List<Float> = emptyList(),
    val analysis: ToneAnalysis? = null,
    val error: String? = null,
    val calStep: Int = 0,
    val calHigh: Float = 0f,
)

data class AppEntry(val pkg: String, val label: String, val suggested: Boolean, val icon: ImageBitmap?)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Graph.settings.state
    val progress = Graph.progress.state
    val zen = Graph.zen.state
    val speaker get() = Graph.speaker
    val ttsStatus = Graph.speaker.status
    val speechInput = SpeechInput(app)
    private val rnd = Random(System.nanoTime())

    private val _course = MutableStateFlow<Course?>(null)
    val course: StateFlow<Course?> = _course.asStateFlow()
    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Home))
    val stack: StateFlow<List<Screen>> = _stack.asStateFlow()
    private val _tab = MutableStateFlow(Tab.LEARN)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    private val _session = MutableStateFlow<SessionUi?>(null)
    val session: StateFlow<SessionUi?> = _session.asStateFlow()
    private val _speak = MutableStateFlow(SpeakUi())
    val speak: StateFlow<SpeakUi> = _speak.asStateFlow()
    private val _roleplay = MutableStateFlow<RoleplayUi?>(null)
    val roleplay: StateFlow<RoleplayUi?> = _roleplay.asStateFlow()
    private val _tone = MutableStateFlow(ToneLabUi())
    val tone: StateFlow<ToneLabUi> = _tone.asStateFlow()
    private val _apps = MutableStateFlow<List<AppEntry>?>(null)
    val apps: StateFlow<List<AppEntry>?> = _apps.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()
    private val _needMic = MutableStateFlow(false)
    val needMic: StateFlow<Boolean> = _needMic.asStateFlow()

    private var hanzi: HanziDict? = null
    private var speakJob: Job? = null
    private var rpJob: Job? = null
    private var toneJob: Job? = null
    @Volatile
    private var stopToneFlag = false

    init {
        Graph.ensureLoaded()
        viewModelScope.launch {
            try {
                val c = Graph.awaitCourse()
                Graph.progress.awaitLoaded()
                _course.value = c
                if (!settings.value.onboarded) _stack.value = listOf(Screen.Home, Screen.Onboarding)
            } catch (e: Throwable) {
                _loadError.value = e.message ?: e.toString()
            }
            hanzi = Graph.awaitHanzi()
        }
        Reminders.schedule(app)
    }

    fun today(): Long = LocalDate.now().toEpochDay()
    fun message(text: String) {
        _messages.tryEmit(text)
    }

    // ------------------------------------------------------------------ navigation
    fun go(screen: Screen) {
        _stack.update { it + screen }
    }

    fun back(): Boolean {
        val st = _stack.value
        if (st.size <= 1) return false
        val top = st.last()
        stopAudio()
        when (top) {
            is Screen.Session -> _session.value = null
            is Screen.Roleplay -> { rpJob?.cancel(); _roleplay.value = null }
            is Screen.ToneLab -> stopToneRecording()
            is Screen.Onboarding -> Graph.settings.update { it.copy(onboarded = true) }
            else -> {}
        }
        _stack.value = st.dropLast(1)
        return true
    }

    fun home() {
        stopAudio()
        _session.value = null
        _roleplay.value = null
        _stack.value = listOf(Screen.Home)
    }

    fun setTab(t: Tab) {
        _tab.value = t
    }

    private fun replaceTop(screen: Screen) {
        _stack.update { st -> if (st.last()::class == screen::class) st.dropLast(1) + screen else st + screen }
    }

    fun stopAudio() {
        speakJob?.cancel()
        _speak.value = SpeakUi()
        speaker.stop()
    }

    fun onResume() {
        Graph.zen.rollover()
    }

    fun finishOnboarding(startFirstLesson: Boolean) {
        Graph.settings.update { it.copy(onboarded = true) }
        _stack.value = listOf(Screen.Home)
        if (startFirstLesson) course.value?.lessons?.firstOrNull()?.let { startLesson(it.id) }
    }

    // ------------------------------------------------------------------ audio helpers
    fun play(text: String, slow: Boolean = false, pitch: Float = 1f) {
        speakJob?.cancel()
        speaker.play(text, slow, pitch)
    }

    fun playItem(id: String, slow: Boolean = false) {
        course.value?.item(id)?.let { play(it.phrase.text, slow) }
    }

    private fun speakingActive() = settings.value.speakingActive() && speechInput.available()

    fun micGranted(): Boolean =
        ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun micRequestHandled() {
        _needMic.value = false
    }

    // ------------------------------------------------------------------ sessions
    private fun knownIds(): Set<String> = progress.value.items.filter { it.value.seen > 0 }.keys

    fun nextLessonId(): String? {
        val c = course.value ?: return null
        val p = progress.value
        return c.lessons.firstOrNull { !p.lessonDone(it.id) }?.id ?: c.lessons.minByOrNull { p.lessons[it.id]?.lastDay ?: 0 }?.id
    }

    fun startLesson(lessonId: String) {
        val c = course.value ?: return
        val lesson = c.lesson(lessonId) ?: return
        val ex = ExerciseGenerator(c, rnd).lesson(lesson, knownIds(), speakingActive())
        startSession(SessionType.LESSON, lesson.title, lessonId, ex)
    }

    fun dueCount(): Int = progress.value.dueItems(today()).size

    fun startReview() {
        val c = course.value ?: return
        val known = knownIds()
        if (known.isEmpty()) { message("Finish your first lesson, then come back to review."); return }
        val due = progress.value.dueItems(today())
        val ids = (due + known.sortedBy { progress.value.items[it]?.last ?: 0 }).distinct().take(12)
        startSession(SessionType.REVIEW, "Review", null, ExerciseGenerator(c, rnd).review(ids, known, speakingActive()))
    }

    fun startWeak() {
        val c = course.value ?: return
        val known = knownIds()
        val weak = progress.value.weakItems(12)
        if (weak.isEmpty()) { message("No weak phrases yet — nice! Try a review instead."); return }
        startSession(SessionType.WEAK, "Weak phrases", null, ExerciseGenerator(c, rnd).review(weak, known, speakingActive()))
    }

    fun startListening() {
        val c = course.value ?: return
        val known = knownIds()
        if (known.size < 6) { message("Learn a few more phrases first (finish a couple of lessons)."); return }
        val ids = known.shuffled(rnd).take(12)
        startSession(SessionType.LISTENING, "Listening drill", null, ExerciseGenerator(c, rnd).review(ids, known, false, 12, listeningOnly = true))
    }

    fun startUnitPractice(unitId: String) {
        val c = course.value ?: return
        val unit = c.unit(unitId) ?: return
        val ids = unit.lessons.flatMap { it.itemIds }
        val known = knownIds() + ids
        startSession(SessionType.UNIT, unit.title, null, ExerciseGenerator(c, rnd).review(ids.shuffled(rnd).take(12), known, speakingActive()))
    }

    /** "Study now" from Zen: the next lesson (lessons count most), or a review once every lesson is done. */
    fun startZenReview() {
        val c = course.value
        if (c == null) {
            viewModelScope.launch {
                Graph.awaitCourse()
                Graph.progress.awaitLoaded()
                delay(300)
                startZenReview()
            }
            return
        }
        val next = nextLessonId()
        if (next != null) {
            startLesson(next)
            return
        }
        val known = knownIds()
        val due = progress.value.dueItems(today())
        val ids = (due + known.shuffled(rnd)).distinct().take(10)
        startSession(SessionType.ZEN, "Zen review", null, ExerciseGenerator(c, rnd).review(ids, known, speakingActive(), 10))
    }

    private fun startSession(type: SessionType, title: String, lessonId: String?, ex: List<Exercise>) {
        if (ex.isEmpty()) { message("Nothing to practise yet."); return }
        stopAudio()
        _session.value = SessionUi(type, title, lessonId, ex, ex.indices.toList(), ex.map { it.itemId })
        if (_stack.value.last() !is Screen.Session) go(Screen.Session)
        autoPlayCurrent()
    }

    private fun autoPlayCurrent() {
        if (!settings.value.autoplay) return
        val ex = _session.value?.current ?: return
        val c = course.value ?: return
        val text = when (ex) {
            is Exercise.Intro, is Exercise.ListenPicture, is Exercise.ListenMeaning, is Exercise.Tones -> c.item(ex.itemId)?.phrase?.text
            is Exercise.Build -> if (ex.listen) c.item(ex.itemId)?.phrase?.text else null
            is Exercise.Speak -> if (!ex.recall) c.item(ex.itemId)?.phrase?.text else null
            is Exercise.Respond -> c.item(ex.questionId)?.phrase?.text
            is Exercise.MeaningAudio -> null
        } ?: return
        viewModelScope.launch {
            delay(350)
            if (_session.value?.current == ex) speaker.play(text)
        }
    }

    private val praise = listOf("Nice!", "很好！ Great!", "Correct!", "太棒了！", "You got it!", "Spot on!", "對！ Right!")

    fun answer(correct: Boolean) {
        val s = _session.value ?: return
        if (s.answer != null) return
        val ex = s.current ?: return
        val item = course.value?.item(ex.itemId)
        if (settings.value.sounds) if (correct) Sfx.correct() else Sfx.wrong()
        val orig = s.origin[s.index]
        val ft = if (ex.graded && orig !in s.firstTry) s.firstTry + (orig to correct) else s.firstTry
        _session.value = s.copy(
            answer = AnswerState(correct, if (correct) praise.random(rnd) else "Not quite", item?.en, item?.phrase?.pinyin),
            firstTry = ft,
        )
        if (!correct && item != null && ex !is Exercise.Speak) speaker.play(item.phrase.text)
    }

    fun continueSession() {
        val s = _session.value ?: return
        val ex = s.current
        var exercises = s.exercises
        var origin = s.origin
        val ans = s.answer
        if (ex != null && ex.graded && ex !is Exercise.Speak && ans != null && !ans.correct && !ans.skipped) {
            val orig = s.origin[s.index]
            if (origin.count { it == orig } < 2) {
                exercises = exercises + ex
                origin = origin + orig
            }
        }
        speakJob?.cancel()
        _speak.value = SpeakUi()
        speaker.stop()
        val next = s.index + 1
        val moved = s.copy(exercises = exercises, origin = origin, index = next, answer = null)
        if (next >= exercises.size) {
            finishSession(moved)
            return
        }
        _session.value = moved
        autoPlayCurrent()
    }

    fun skipSpeakingForNow() {
        Graph.settings.update { it.copy(speakingPausedUntil = System.currentTimeMillis() + 60 * 60_000L) }
        speakJob?.cancel()
        _speak.value = SpeakUi()
        val s = _session.value ?: return
        val keep = s.exercises.indices.filter { it <= s.index || s.exercises[it] !is Exercise.Speak }
        _session.value = s.copy(
            exercises = keep.map { s.exercises[it] },
            origin = keep.map { s.origin[it] },
            speakingSkipped = true,
            answer = AnswerState(true, "Speaking paused for an hour", null, null, skipped = true),
        )
    }

    private fun finishSession(s: SessionUi) {
        val today = today()
        val graded = s.firstTry.size
        val correct = s.firstTry.count { it.value }
        val accuracy = if (graded == 0) 1f else correct.toFloat() / graded
        val perItem = LinkedHashMap<String, Boolean>()
        for ((orig, ok) in s.firstTry) {
            val id = s.itemOfOrigin.getOrNull(orig) ?: continue
            perItem[id] = (perItem[id] ?: true) && ok
        }
        val perfect = graded > 0 && correct == graded
        val xp = when (s.type) {
            SessionType.LESSON -> 10 + correct / 2 + if (perfect) 5 else 0
            SessionType.ZEN -> 6 + correct / 2
            else -> 8 + correct / 2
        }
        val zenResult = creditZen(s.title, accuracy, xp, if (s.type == SessionType.LESSON) 1f else 0.67f, s.speakingSkipped)
        val goal = settings.value.dailyGoal
        val before = progress.value.xpOn(today)
        Graph.progress.update { p ->
            var np = p
            for ((id, ok) in perItem) np = np.withItemResult(id, ok, today)
            if (s.type == SessionType.LESSON && s.lessonId != null) {
                val r = np.lessons[s.lessonId] ?: LessonRecord()
                np = np.copy(lessons = np.lessons + (s.lessonId to LessonRecord(max(r.best, (accuracy * 100).roundToInt()), r.times + 1, today)))
            }
            np.addXp(xp, today).recordStudy(today).copy(
                sessions = np.sessions + 1,
                perfectLessons = np.perfectLessons + if (perfect && s.type == SessionType.LESSON) 1 else 0,
                minutesEarned = np.minutesEarned + max(0, zenResult?.minutes ?: 0),
            )
        }
        val ach = awardAchievements()
        val p = progress.value
        _session.value = s.copy(
            summary = SessionSummary(
                title = s.title, xp = xp, accuracy = accuracy, graded = graded, correct = correct,
                zen = zenResult, streak = p.currentStreak(today),
                perfect = perfect, itemIds = perItem.keys.toList(), achievements = ach,
                goalReached = before < goal && p.xpOn(today) >= goal,
            ),
        )
        if (settings.value.sounds) Sfx.done()
    }

    /**
     * Records a finished session for Zen Mode: careful XP toward today's lessons, and minutes that push
     * tonight's lock later. Always recorded, so turning Zen on later in the day counts what was already done.
     * Returns what to show, or null when Zen is off.
     */
    private fun creditZen(title: String, accuracy: Float, xp: Int, weight: Float, speakingSkipped: Boolean): ZenResult? {
        val zen = Graph.zen
        val z = zen.value
        val base = max(5, (z.lessonMinutes * weight).roundToInt())
        val e = ZenRules.forSession(accuracy, base, z.penaltyMinutes, speakingSkipped)
        val careful = ZenRules.carefulXp(accuracy, xp, speakingSkipped)
        val change = zen.credit(careful, e.minutes, "$title: ${e.headline}")
        if (!z.enabled) return null
        val now = zen.value
        val daily = zen.daily()
        return ZenResult(
            minutes = e.minutes, carefulXp = careful, headline = e.headline, detail = e.detail,
            goalMet = now.goalMet(daily), goalJustMet = change.goalJustMet, xpLeft = now.xpLeft(daily), daily = daily,
            lockBefore = change.lockBefore, lockAfter = change.lockAfter,
        )
    }

    private fun awardAchievements(): List<Achievement> {
        val c = course.value ?: return emptyList()
        val today = today()
        val fresh = Achievements.earned(progress.value, c, today)
        if (fresh.isNotEmpty()) Graph.progress.update { p -> p.copy(achievements = p.achievements + fresh.associate { it.id to today }) }
        return fresh
    }

    fun closeSession() {
        _session.value = null
        stopAudio()
        if (_stack.value.last() is Screen.Session) _stack.update { it.dropLast(1) }
    }

    // ------------------------------------------------------------------ speaking
    fun startSpeaking(options: List<Phrase>, accept: List<String>, onResult: (SpeechScore) -> Unit = {}) {
        if (!micGranted()) {
            _needMic.value = true
            return
        }
        speaker.stop()
        speakJob?.cancel()
        val attempts = _speak.value.attempts
        _speak.value = SpeakUi(phase = SpeakUi.Phase.LISTENING, attempts = attempts)
        speakJob = viewModelScope.launch {
            delay(120)
            var results: List<String>? = null
            var failed: String? = null
            speechInput.listen(settings.value.recognizer).collect { ev ->
                when (ev) {
                    is SpeechInput.Event.Level -> _speak.update { it.copy(level = ((ev.rmsDb + 2f) / 12f).coerceIn(0f, 1f)) }
                    is SpeechInput.Event.Partial -> _speak.update { it.copy(partial = ev.text) }
                    is SpeechInput.Event.Final -> results = ev.results
                    is SpeechInput.Event.Failed -> failed = ev.message
                    else -> {}
                }
            }
            val res = results
            if (res == null || res.isEmpty()) {
                _speak.update { it.copy(phase = SpeakUi.Phase.RESULT, result = null, error = failed ?: SpeechInput.message(7), attempts = it.attempts + 1) }
                return@launch
            }
            val dict = hanzi ?: Graph.awaitHanzi().also { hanzi = it }
            val score = withContext(Dispatchers.Default) { SpeechScorer.score(options, accept, res, dict) }
            _speak.update { it.copy(phase = SpeakUi.Phase.RESULT, result = score, error = null, attempts = it.attempts + 1) }
            Graph.progress.update { it.copy(speakCount = it.speakCount + 1, speakSum = it.speakSum + score.score) }
            onResult(score)
        }
    }

    fun cancelSpeaking() {
        speakJob?.cancel()
        _speak.update { it.copy(phase = SpeakUi.Phase.IDLE, partial = "") }
    }

    fun resetSpeak() {
        speakJob?.cancel()
        _speak.value = SpeakUi()
    }

    // ------------------------------------------------------------------ roleplays
    fun startRoleplay(id: String) {
        val c = course.value ?: return
        if (c.roleplay(id) == null) return
        stopAudio()
        rpJob?.cancel()
        _roleplay.value = RoleplayUi(id)
        replaceTop(Screen.Roleplay(id))
        advanceRoleplay()
    }

    fun restartRoleplay() {
        _roleplay.value?.id?.let { startRoleplay(it) }
    }

    private fun advanceRoleplay() {
        rpJob?.cancel()
        rpJob = viewModelScope.launch {
            val c = course.value ?: return@launch
            while (true) {
                val st = _roleplay.value ?: return@launch
                val rp = c.roleplay(st.id) ?: return@launch
                if (st.line >= rp.lines.size) {
                    finishRoleplay()
                    return@launch
                }
                when (val line = rp.lines[st.line]) {
                    is RpLine.Npc -> {
                        val cast = rp.castMember(line.who)
                        _roleplay.update { it?.copy(entries = it.entries + RpEntry(line.who, line.phrase, line.en, false), waiting = RoleplayUi.Waiting.NPC) }
                        delay(250)
                        speaker.say(line.phrase.text, settings.value.speechRate, cast?.pitch ?: 1f)
                        delay(300)
                        if (line.check != null) {
                            _roleplay.update { it?.copy(waiting = RoleplayUi.Waiting.CHECK, checkChoice = null) }
                            return@launch
                        }
                        _roleplay.update { it?.copy(line = it.line + 1) }
                    }
                    is RpLine.You -> {
                        _roleplay.update { it?.copy(waiting = RoleplayUi.Waiting.YOU, hint = false, tries = 0) }
                        _speak.value = SpeakUi()
                        return@launch
                    }
                }
            }
        }
    }

    fun replayRoleplayLine(entry: RpEntry) {
        val c = course.value ?: return
        val st = _roleplay.value ?: return
        val pitch = c.roleplay(st.id)?.castMember(entry.who)?.pitch ?: 1f
        play(entry.phrase.text, false, pitch)
    }

    fun toggleReveal(index: Int) {
        _roleplay.update { it?.copy(revealed = if (index in it.revealed) it.revealed - index else it.revealed + index) }
    }

    fun answerCheck(choice: Int) {
        val c = course.value ?: return
        val st = _roleplay.value ?: return
        if (st.checkChoice != null) return
        val line = c.roleplay(st.id)?.lines?.getOrNull(st.line) as? RpLine.Npc ?: return
        val right = choice == line.check?.answer
        if (settings.value.sounds) if (right) Sfx.correct() else Sfx.wrong()
        _roleplay.update { it?.copy(checkChoice = choice, checksTotal = it.checksTotal + 1, checksRight = it.checksRight + if (right) 1 else 0) }
    }

    fun continueAfterCheck() {
        _roleplay.update { it?.copy(line = it.line + 1, checkChoice = null, waiting = RoleplayUi.Waiting.NPC) }
        advanceRoleplay()
    }

    fun roleplaySpeak() {
        val c = course.value ?: return
        val st = _roleplay.value ?: return
        val line = c.roleplay(st.id)?.lines?.getOrNull(st.line) as? RpLine.You ?: return
        startSpeaking(line.options, line.accept) { score -> onRoleplaySpoken(line, score) }
    }

    private fun onRoleplaySpoken(line: RpLine.You, score: SpeechScore) {
        val st = _roleplay.value ?: return
        if (score.passed) {
            if (settings.value.sounds) Sfx.correct()
            val phrase = line.options.getOrNull(score.option) ?: line.options.first()
            val shown = if (score.byPattern) Phrase(listOf(com.ekarthikp.taipeitalk.core.Token(score.heard, score.heardPinyin))) else phrase
            _roleplay.value = st.copy(
                entries = st.entries + RpEntry("you", shown, line.en, true, score.score),
                scores = st.scores + score.score, line = st.line + 1, waiting = RoleplayUi.Waiting.NPC,
            )
            viewModelScope.launch {
                delay(700)
                _speak.value = SpeakUi()
                advanceRoleplay()
            }
        } else {
            _roleplay.value = st.copy(tries = st.tries + 1)
        }
    }

    fun roleplayHint() {
        _roleplay.update { it?.copy(hint = true, hints = it.hints + if (it.hint) 0 else 1) }
        val c = course.value ?: return
        val st = _roleplay.value ?: return
        val line = c.roleplay(st.id)?.lines?.getOrNull(st.line) as? RpLine.You ?: return
        play(line.options.first().text)
    }

    /** Choose a reply by tapping (when speaking isn't possible). Counts for less. */
    fun roleplayChoose(optionIndex: Int) {
        val c = course.value ?: return
        val st = _roleplay.value ?: return
        val line = c.roleplay(st.id)?.lines?.getOrNull(st.line) as? RpLine.You ?: return
        val phrase = line.options.getOrNull(optionIndex) ?: return
        _roleplay.value = st.copy(
            entries = st.entries + RpEntry("you", phrase, line.en, true, 0.5f),
            scores = st.scores + 0.5f, line = st.line + 1, waiting = RoleplayUi.Waiting.NPC,
        )
        _speak.value = SpeakUi()
        viewModelScope.launch {
            speaker.say(phrase.text)
            advanceRoleplay()
        }
    }

    private fun finishRoleplay() {
        val st = _roleplay.value ?: return
        val avg = if (st.scores.isEmpty()) 0f else st.scores.average().toFloat()
        val checkPart = if (st.checksTotal == 0) 1f else st.checksRight.toFloat() / st.checksTotal
        val overall = avg * 0.8f + checkPart * 0.2f - st.hints * 0.03f
        val stars = when {
            overall >= 0.88f -> 3
            overall >= 0.72f -> 2
            else -> 1
        }
        val xp = 10 + stars * 5
        val today = today()
        val zenResult = creditZen("Roleplay", overall.coerceIn(0f, 1f), xp, 0.8f, false)
        Graph.progress.update { p ->
            p.addXp(xp, today).recordStudy(today).copy(
                roleplays = p.roleplays + (st.id to max(p.roleplays[st.id] ?: 0, stars)),
                sessions = p.sessions + 1,
                minutesEarned = p.minutesEarned + max(0, zenResult?.minutes ?: 0),
            )
        }
        awardAchievements()
        if (settings.value.sounds) Sfx.done()
        _roleplay.value = st.copy(waiting = RoleplayUi.Waiting.DONE, stars = stars, xp = xp, zen = zenResult)
    }

    // ------------------------------------------------------------------ tone lab
    fun openToneLab(target: ToneTarget? = null) {
        _tone.update { it.copy(target = target ?: it.target ?: defaultToneTarget(), analysis = null, error = null, live = emptyList()) }
        if (_stack.value.last() !is Screen.ToneLab) go(Screen.ToneLab)
    }

    private fun defaultToneTarget() = ToneTarget("媽", listOf("mā"), "mom")

    fun toneTargetFor(item: Item) = ToneTarget(item.phrase.text, item.phrase.syllables, item.en)
    fun toneTargetFor(ch: String, py: String, label: String): ToneTarget {
        val syls = py.trim().split(Regex("\\s+")).flatMap { splitSyllables(it) }
        return ToneTarget(ch, syls, label)
    }

    /** Split joined pinyin like "qǐngwèn" into syllables using tone marks as anchors (good enough for drills). */
    private fun splitSyllables(word: String): List<String> {
        val count = word.count { Pinyin.split(it.toString()).tone in 1..4 }
        if (count <= 1) return listOf(word)
        val out = ArrayList<String>()
        val vowels = "aeiouüāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜ"
        var start = 0
        var seenVowel = false
        var i = 0
        while (i < word.length) {
            val c = word[i]
            if (c in vowels) seenVowel = true
            else if (seenVowel && i + 1 < word.length && word[i + 1] in vowels && c != 'n' && c != 'r' && c != '\'') {
                out += word.substring(start, i)
                start = i
                seenVowel = false
            } else if (c == '\'') {
                out += word.substring(start, i)
                start = i + 1
                seenVowel = false
            } else if (seenVowel && (c == 'n' || c == 'r') && i + 1 < word.length && word[i + 1] in vowels && !(c == 'n' && i + 1 < word.length && word[i + 1] == 'g')) {
                out += word.substring(start, i)
                start = i
                seenVowel = false
            }
            i++
        }
        out += word.substring(start)
        return out.filter { it.isNotEmpty() }
    }

    fun setToneTarget(t: ToneTarget) {
        stopToneRecording()
        _tone.update { it.copy(target = t, analysis = null, error = null, live = emptyList()) }
        play(t.ch)
    }

    fun recordTone() {
        if (!micGranted()) {
            _needMic.value = true
            return
        }
        val target = _tone.value.target ?: return
        speaker.stop()
        toneJob?.cancel()
        stopToneFlag = false
        _tone.update { it.copy(recording = true, analysis = null, error = null, live = emptyList()) }
        toneJob = viewModelScope.launch {
            try {
                val cal = settings.value.calibration
                val pa = PitchRecorder().record(4000, { stopToneFlag }) { a ->
                    val f = a.f0.toList()
                    val voiced = f.filter { it > 0f }.sorted()
                    val c = cal ?: if (voiced.isNotEmpty()) Calibration.around(voiced[voiced.size / 2]) else null
                    val levels = f.map { hz -> if (hz > 0f && c != null) c.level(hz) else Float.NaN }
                    _tone.update { it.copy(live = levels) }
                }
                val analysis = withContext(Dispatchers.Default) { ToneAnalyzer.analyze(pa.f0, target.tones, cal) }
                _tone.update {
                    it.copy(
                        recording = false, analysis = analysis,
                        error = if (!analysis.heardAnything) "I couldn't hear a clear voice. Hold the phone closer and speak up." else null,
                    )
                }
                if (analysis.heardAnything && analysis.graded.isNotEmpty()) {
                    val good = analysis.score >= 0.999f
                    Graph.progress.update { it.copy(toneTries = it.toneTries + 1, toneGood = it.toneGood + if (good) 1 else 0) }
                    if (settings.value.sounds) if (good) Sfx.correct() else Sfx.wrong()
                    awardAchievements()
                }
            } catch (e: Exception) {
                _tone.update { it.copy(recording = false, error = e.message ?: "Recording failed") }
            }
        }
    }

    fun stopToneRecording() {
        stopToneFlag = true
    }

    /** Two recordings: a high steady 媽, then a low 馬. Sets the voice range for tone checking. */
    fun calibrateStep() {
        if (!micGranted()) {
            _needMic.value = true
            return
        }
        val step = _tone.value.calStep
        val next = if (step == 0) 1 else step
        speaker.stop()
        stopToneFlag = false
        _tone.update { it.copy(calStep = next, recording = true, error = null, live = emptyList(), analysis = null) }
        toneJob?.cancel()
        toneJob = viewModelScope.launch {
            try {
                val pa = PitchRecorder().record(3000, { stopToneFlag }) { a ->
                    _tone.update { it.copy(live = a.f0.map { hz -> if (hz > 0f) (Calibration.st(hz) - Calibration.st(80f)) / 4f else Float.NaN }) }
                }
                val voiced = ToneAnalyzer.clean(pa.f0).filter { it > 0f }.sorted()
                if (voiced.size < 15) {
                    _tone.update { it.copy(recording = false, error = "Too short or too quiet — try again, holding the sound for a second.") }
                    return@launch
                }
                val med = voiced[voiced.size / 2]
                if (next == 1) {
                    _tone.update { it.copy(recording = false, calStep = 2, calHigh = med) }
                } else {
                    val high = _tone.value.calHigh
                    if (high <= med * 1.12f) {
                        _tone.update { it.copy(recording = false, calStep = 1, error = "The two notes were too close. Make 媽 higher and 馬 lower, then try again.") }
                        return@launch
                    }
                    Graph.settings.update { it.copy(calLow = med * 0.95f, calHigh = high * 1.02f) }
                    _tone.update { it.copy(recording = false, calStep = 0) }
                    message("Voice range saved. Tone checks are now tuned to you.")
                }
            } catch (e: Exception) {
                _tone.update { it.copy(recording = false, error = e.message ?: "Recording failed") }
            }
        }
    }

    fun cancelCalibration() {
        stopToneFlag = true
        _tone.update { it.copy(calStep = 0, recording = false) }
    }

    // ------------------------------------------------------------------ favourites, coach, zen
    fun toggleFavorite(id: String) {
        Graph.progress.update { p -> p.copy(favorites = if (id in p.favorites) p.favorites - id else p.favorites + id) }
    }

    fun startCoach(ids: List<String>, englishFirst: Boolean) {
        if (ids.isEmpty()) { message("Nothing to play yet — learn a few phrases first."); return }
        CoachService.start(getApplication(), ids, englishFirst, settings.value.coachPause)
    }

    fun stopCoach() = CoachService.stop(getApplication())

    fun loadApps() {
        if (_apps.value != null) return
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val list = withContext(Dispatchers.IO) {
                val pm = ctx.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(intent, 0)
                    .distinctBy { it.activityInfo.packageName }
                    .filter { it.activityInfo.packageName != ctx.packageName && !com.ekarthikp.taipeitalk.zen.Essentials.isEssential(ctx, it.activityInfo.packageName) }
                    .map { ri ->
                        val pkg = ri.activityInfo.packageName
                        val icon = try { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() } catch (_: Exception) { null }
                        AppEntry(pkg, ri.loadLabel(pm).toString(), pkg in com.ekarthikp.taipeitalk.zen.ZenManager.SUGGESTED, icon)
                    }
                    .sortedWith(compareBy({ !it.suggested }, { it.label.lowercase() }))
            }
            _apps.value = list
        }
    }

    fun resetProgress() {
        Graph.progress.reset()
        message("Progress reset.")
    }

    // ------------------------------------------------------------------ demo (emulator screenshots only)
    /** Puts the app into a sample state for one screen. MainActivity only calls this on an emulator. */
    fun demo(shot: String) {
        viewModelScope.launch {
            val c = Graph.awaitCourse()
            Graph.progress.awaitLoaded()
            _course.value = c
            hanzi = Graph.awaitHanzi()
            speaker.stop()
            val today = today()
            if (progress.value.xpTotal == 0) {
                Graph.progress.update { p0 ->
                    var np = p0
                    for (l in c.lessons.take(7)) {
                        np = np.copy(lessons = np.lessons + (l.id to LessonRecord(if (l.index % 2 == 0) 100 else 88, 1, today - 1)))
                        for (id in l.itemIds) np = np.withItemResult(id, true, today - 2)
                    }
                    np.copy(
                        xpTotal = 420, streak = 6, bestStreak = 6, lastStudyDay = today, speakCount = 24, speakSum = 20.4f,
                        minutesEarned = 95, sessions = 12, roleplays = mapOf("rp_door" to 3),
                        xpByDay = mapOf(today to 35L, today - 1 to 50L, today - 2 to 30L, today - 3 to 60L, today - 4 to 20L, today - 5 to 45L)
                            .mapValues { it.value.toInt() },
                        achievements = mapOf("first_lesson" to today, "streak3" to today, "words50" to today, "speaker" to today, "actor" to today),
                        favorites = setOf("cesuo", "qingdao101", "xiexie"),
                    )
                }
                Graph.zen.setEnabled(true)
                Graph.zen.credit(20, 20, "Lesson: Careful work: full time")
            }
            Graph.settings.update { it.copy(onboarded = true) }
            _session.value = null
            _roleplay.value = null
            _speak.value = SpeakUi()
            fun session(ex: Exercise, answer: AnswerState? = null) {
                val list = List(12) { ex }
                _session.value = SessionUi(SessionType.LESSON, "Her parents", "u3l2", list, list.indices.toList(), list.map { it.itemId }, index = 4, answer = answer)
                _stack.value = listOf(Screen.Home, Screen.Session)
            }
            fun item(id: String) = c.item(id)!!
            when (shot) {
                "onboarding" -> {
                    Graph.settings.update { it.copy(onboarded = false) }
                    _stack.value = listOf(Screen.Home, Screen.Onboarding)
                }
                "learn" -> { _tab.value = Tab.LEARN; _stack.value = listOf(Screen.Home) }
                "practice" -> { _tab.value = Tab.PRACTICE; _stack.value = listOf(Screen.Home) }
                "phrases" -> { _tab.value = Tab.PHRASES; _stack.value = listOf(Screen.Home) }
                "me" -> { _tab.value = Tab.ME; _stack.value = listOf(Screen.Home) }
                "intro" -> session(Exercise.Intro("shushu"))
                "picture" -> session(Exercise.ListenPicture("zhenzhunaicha", listOf("xiaolongbao", "zhenzhunaicha", "mangguobing", "niuroumian")))
                "meaning" -> session(Exercise.ListenMeaning("duochi", listOf("chibaole", "duochi", "ganbei", "kaidongle")))
                "build" -> {
                    val words = item("wonanpengyou").phrase.words
                    session(Exercise.Build("wonanpengyou", (words + item("taikeqi").phrase.words.take(2)).shuffled(Random(3)), false))
                }
                "speak" -> {
                    session(Exercise.Speak("xiexie", recall = false))
                    _speak.value = SpeakUi(
                        phase = SpeakUi.Phase.RESULT, attempts = 1,
                        result = SpeechScore(0.86f, listOf(com.ekarthikp.taipeitalk.core.SylMark("xiè", 0), com.ekarthikp.taipeitalk.core.SylMark("xie", 1)), "謝謝", "xiè xiè", false, 0),
                    )
                }
                "tones" -> session(Exercise.Tones("haochi", listOf(listOf(3, 1), listOf(2, 1), listOf(3, 4), listOf(4, 1)), 0))
                "respond" -> session(Exercise.Respond("chibaole", "duochi", listOf("buhejiu", "chibaole", "henxihuan")))
                "wrong" -> session(
                    Exercise.ListenPicture("jichengche", listOf("jieyun", "jichengche", "gaotie", "huochezhan")),
                    AnswerState(false, "Not quite", item("jichengche").en, item("jichengche").phrase.pinyin),
                )
                "summary" -> {
                    val list = c.lesson("u3l2")!!.itemIds.map { Exercise.Intro(it) as Exercise }
                    _session.value = SessionUi(
                        SessionType.LESSON, "Her parents", "u3l2", list, list.indices.toList(), list.map { it.itemId }, index = list.size,
                        summary = SessionSummary(
                            "Her parents", 19, 0.93f, 15, 14,
                            ZenResult(20, 19, "Careful work: full time", "85%+ right on the first try.", true, true, 0, 50, 20 * 60, 21 * 60),
                            6, false, c.lesson("u3l2")!!.itemIds, listOf(Achievements.ALL[1]), true,
                        ),
                    )
                    _stack.value = listOf(Screen.Home, Screen.Session)
                }
                "roleplay" -> {
                    val rp = c.roleplay("rp_door")!!
                    val l0 = rp.lines[0] as RpLine.Npc
                    val l1 = rp.lines[1] as RpLine.You
                    val l2 = rp.lines[2] as RpLine.Npc
                    _roleplay.value = RoleplayUi(
                        "rp_door", line = 3, waiting = RoleplayUi.Waiting.YOU, revealed = setOf(0),
                        entries = listOf(RpEntry(l0.who, l0.phrase, l0.en, false), RpEntry("you", l1.options[0], l1.en, true, 0.94f), RpEntry(l2.who, l2.phrase, l2.en, false)),
                        scores = listOf(0.94f),
                    )
                    _stack.value = listOf(Screen.Home, Screen.Roleplay("rp_door"))
                }
                "tonelab" -> {
                    val target = ToneTarget("你好", listOf("nǐ", "hǎo"), "hello")
                    val f0 = ArrayList<Float>()
                    repeat(12) { f0 += 0f }
                    for (k in 0 until 26) f0 += 150f + k * 2.4f
                    repeat(3) { f0 += 0f }
                    for (k in 0 until 30) f0 += 132f - k * 1.0f
                    repeat(12) { f0 += 0f }
                    val cal = Calibration(96f, 196f)
                    _tone.value = ToneLabUi(target = target, analysis = ToneAnalyzer.analyze(f0, target.tones, cal))
                    _stack.value = listOf(Screen.Home, Screen.ToneLab)
                }
                "zen" -> _stack.value = listOf(Screen.Home, Screen.Zen)
                "zenapps" -> _stack.value = listOf(Screen.Home, Screen.Zen, Screen.ZenApps)
                "unit" -> _stack.value = listOf(Screen.Home, Screen.UnitPhrases("u4"))
                "culture" -> _stack.value = listOf(Screen.Home, Screen.Culture)
                "hokkien" -> _stack.value = listOf(Screen.Home, Screen.Hokkien)
                "sounds" -> _stack.value = listOf(Screen.Home, Screen.Sounds)
                "showcard" -> _stack.value = listOf(Screen.Home, Screen.ShowCard("qingdao101"))
                "settings" -> _stack.value = listOf(Screen.Home, Screen.Settings)
                "coach" -> _stack.value = listOf(Screen.Home, Screen.Coach)
                "roleplays" -> _stack.value = listOf(Screen.Home, Screen.Roleplays)
            }
        }
    }

    override fun onCleared() {
        speakJob?.cancel()
        rpJob?.cancel()
        toneJob?.cancel()
        super.onCleared()
    }
}
