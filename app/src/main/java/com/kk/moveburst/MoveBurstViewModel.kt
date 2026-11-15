package com.kk.moveburst

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

enum class Screen { HOME, WORKOUT, DONE }

data class WorkoutUi(
    val energy: Energy,
    val plan: List<Segment>,
    val index: Int,          // -1 = "get ready" countdown
    val remainingSec: Int,
    val paused: Boolean,
    val progress: Float,     // 0..1 across the whole workout
    val push: String,        // encouragement line
) {
    /** The work segment the screen is about (and that Swap changes). */
    val focusIndex: Int
        get() = when {
            index < 0 -> 0
            plan[index].rest && index + 1 < plan.size -> index + 1
            else -> index
        }
    val focus: Segment get() = plan[focusIndex]
    val isRest: Boolean get() = index >= 0 && plan[index].rest
    val isReady: Boolean get() = index < 0
    val totalWork: Int get() = plan.count { !it.rest }
    val workNumber: Int get() = plan.take(focusIndex + 1).count { !it.rest }
}

data class DoneUi(
    val completed: Boolean,
    val movedSec: Int,
    val xp: Int,
    val levelUp: Boolean,
    val level: Int,
    val emoji: String,
    val headline: String,
    val win: String,
    val energy: Energy,
)

data class UiState(
    val loaded: Boolean = false,
    val screen: Screen = Screen.HOME,
    val energy: Energy = Energy.MEDIUM,
    val minutes: Int = 5,
    val soundOn: Boolean = true,
    val vibrateOn: Boolean = true,
    val stats: StatsSnapshot = StatsSnapshot(),
    val greeting: String = "",
    val tip: String = "",
    val workout: WorkoutUi? = null,
    val done: DoneUi? = null,
)

class MoveBurstViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = StatsRepository(app)
    private val feedback = Feedback(app)
    private val rng = Random(System.nanoTime())

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    // Timer bookkeeping (main thread only)
    private var tickerJob: Job? = null
    private var segDurationMs = 0L
    private var segEndAt = 0L
    private var pausedRemaining = 0L
    private var lastBeepSecond = -1
    private var movedMs = 0L
    private var doneBeforeMs = 0L
    private var totalPlanMs = 1L
    private var finishing = false

    init {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { repo.load() }
            feedback.soundOn = saved.soundOn
            feedback.vibrateOn = saved.vibrateOn
            _state.update {
                it.copy(
                    loaded = true,
                    energy = saved.energy,
                    minutes = saved.minutes,
                    soundOn = saved.soundOn,
                    vibrateOn = saved.vibrateOn,
                    stats = saved.stats,
                    greeting = GREETINGS.random(rng),
                    tip = TIPS.random(rng),
                )
            }
        }
    }

    // ---------------------------------------------------------------- Home

    fun selectEnergy(energy: Energy) {
        _state.update { it.copy(energy = energy) }
        persistChoice()
    }

    fun selectMinutes(minutes: Int) {
        _state.update { it.copy(minutes = minutes) }
        persistChoice()
    }

    private fun persistChoice() {
        val s = _state.value
        viewModelScope.launch(Dispatchers.IO) { repo.saveChoice(s.energy, s.minutes) }
    }

    fun toggleSound() {
        val on = !_state.value.soundOn
        feedback.soundOn = on
        _state.update { it.copy(soundOn = on) }
        viewModelScope.launch(Dispatchers.IO) { repo.setSound(on) }
    }

    fun toggleVibrate() {
        val on = !_state.value.vibrateOn
        feedback.vibrateOn = on
        _state.update { it.copy(vibrateOn = on) }
        viewModelScope.launch(Dispatchers.IO) { repo.setVibrate(on) }
    }

    fun surprise() {
        start(Energy.entries.random(rng), LENGTHS.random(rng))
    }

    fun goHome() {
        tickerJob?.cancel()
        tickerJob = null
        _state.update {
            it.copy(
                screen = Screen.HOME,
                workout = null,
                done = null,
                greeting = GREETINGS.random(rng),
                tip = TIPS.random(rng),
            )
        }
    }

    // ------------------------------------------------------------- Workout

    fun start(energy: Energy, minutes: Int) {
        val plan = WorkoutPlan.build(minutes, energy, rng)
        totalPlanMs = maxOf(1L, plan.sumOf { it.seconds * 1000L })
        movedMs = 0L
        doneBeforeMs = 0L
        finishing = false
        beginSegment(READY_MS)
        _state.update {
            it.copy(
                screen = Screen.WORKOUT,
                done = null,
                workout = WorkoutUi(
                    energy = energy,
                    plan = plan,
                    index = -1,
                    remainingSec = (READY_MS / 1000).toInt(),
                    paused = false,
                    progress = 0f,
                    push = "First up. Shake out your hands.",
                ),
            )
        }
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                tick()
                delay(100)
            }
        }
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    private fun beginSegment(durationMs: Long) {
        segDurationMs = durationMs
        segEndAt = now() + durationMs
        lastBeepSecond = -1
    }

    private fun tick() {
        val w = _state.value.workout ?: return
        if (w.paused || finishing) return
        val rem = segEndAt - now()
        if (rem <= 0) {
            advance()
            return
        }
        val secs = ((rem + 999) / 1000).toInt()
        if (secs <= 3 && secs != lastBeepSecond) {
            lastBeepSecond = secs
            feedback.tick()
        }
        val progress = if (w.isReady) 0f
        else ((doneBeforeMs + segDurationMs - rem).toFloat() / totalPlanMs).coerceIn(0f, 1f)
        if (secs != w.remainingSec || progress != w.progress) {
            _state.update { s -> s.copy(workout = s.workout?.copy(remainingSec = secs, progress = progress)) }
        }
    }

    private fun elapsedInSegment(paused: Boolean): Long {
        val remaining = if (paused) pausedRemaining else segEndAt - now()
        return (segDurationMs - remaining).coerceIn(0L, segDurationMs)
    }

    fun skip() = advance()

    private fun advance() {
        val w = _state.value.workout ?: return
        if (finishing) return
        if (w.index >= 0) {
            if (!w.plan[w.index].rest) movedMs += elapsedInSegment(w.paused)
            doneBeforeMs += segDurationMs
        }
        val next = w.index + 1
        if (next >= w.plan.size) {
            finish(completed = true)
            return
        }
        val seg = w.plan[next]
        beginSegment(seg.seconds * 1000L)
        _state.update { s ->
            s.copy(
                workout = w.copy(
                    index = next,
                    paused = false,
                    remainingSec = seg.seconds,
                    progress = (doneBeforeMs.toFloat() / totalPlanMs).coerceIn(0f, 1f),
                    push = PUSHES.random(rng),
                )
            )
        }
        if (seg.rest) feedback.rest() else feedback.go()
    }

    fun swap() {
        val w = _state.value.workout ?: return
        if (finishing) return
        val i = w.focusIndex
        val seg = w.plan[i]
        val current = seg.exercise ?: return
        val newPlan = w.plan.toMutableList()
        newPlan[i] = seg.copy(exercise = WorkoutPlan.swapFor(current, w.energy, rng))
        _state.update { s -> s.copy(workout = w.copy(plan = newPlan)) }
    }

    fun togglePause() {
        val w = _state.value.workout ?: return
        if (finishing) return
        if (w.paused) {
            segEndAt = now() + pausedRemaining
            _state.update { s -> s.copy(workout = w.copy(paused = false, push = "Back at it!")) }
        } else {
            pausedRemaining = maxOf(0L, segEndAt - now())
            _state.update { s -> s.copy(workout = w.copy(paused = true, push = "Paused. Take your time.")) }
        }
    }

    /** Wandered off to another app? Don't let the timer run away without you. */
    fun onAppBackgrounded() {
        val w = _state.value.workout ?: return
        if (_state.value.screen != Screen.WORKOUT || w.paused || finishing) return
        pausedRemaining = maxOf(0L, segEndAt - now())
        _state.update { s ->
            s.copy(workout = w.copy(paused = true, push = "Welcome back! Tap Resume when you're ready."))
        }
    }

    fun stopEarly() {
        val w = _state.value.workout ?: return
        if (finishing) return
        if (w.index >= 0 && !w.plan[w.index].rest) movedMs += elapsedInSegment(w.paused)
        finish(completed = false)
    }

    private fun finish(completed: Boolean) {
        finishing = true
        tickerJob?.cancel()
        tickerJob = null
        val s0 = _state.value
        val energy = s0.workout?.energy ?: s0.energy
        val moved = (movedMs / 1000).toInt()
        val oldLevel = s0.stats.level

        viewModelScope.launch {
            var xp = 0
            var stats = s0.stats
            if (moved >= MIN_SECONDS_TO_COUNT) {
                val result = withContext(Dispatchers.IO) {
                    val earned = repo.recordWorkout(moved, completed)
                    earned to repo.snapshot()
                }
                xp = result.first
                stats = result.second
                feedback.celebrate()
            }
            val counted = xp > 0
            val headline = when {
                !counted -> "Showing up counts."
                completed -> listOf("You did it!", "Absolute legend.", "Nailed it!").random(rng)
                else -> "That counts!"
            }
            _state.update {
                it.copy(
                    screen = Screen.DONE,
                    workout = null,
                    stats = stats,
                    done = DoneUi(
                        completed = completed,
                        movedSec = moved,
                        xp = xp,
                        levelUp = stats.level > oldLevel,
                        level = stats.level,
                        emoji = if (counted) CELEBRATE_EMOJI.random(rng) else "👋",
                        headline = headline,
                        win = WINS.random(rng),
                        energy = energy,
                    ),
                )
            }
        }
    }

    override fun onCleared() {
        feedback.release()
        super.onCleared()
    }

    companion object {
        const val READY_MS = 5000L
        const val MIN_SECONDS_TO_COUNT = 20
        val LENGTHS = listOf(3, 5, 10)

        val GREETINGS = listOf(
            "Tiny workout? Your brain will thank you.",
            "No plan needed. Just press start.",
            "A few minutes is enough. Seriously.",
            "Restless? Let's put that energy somewhere.",
            "Stuck? Moving is a great way to get unstuck.",
            "You don't have to feel ready to start.",
        )
        val TIPS = listOf(
            "Tip: Put your shoes on. That's the whole first step.",
            "Tip: Pair it with something you already do, like after brushing your teeth.",
            "Tip: Low-energy days count just as much. Pick 🐢 and go.",
            "Tip: Put on one song you love and move until it ends.",
            "Tip: Doing it badly still beats not doing it.",
            "Tip: Can't decide? Hit Surprise me and let the app choose.",
        )
        val PUSHES = listOf(
            "You're doing great.",
            "Wiggle it out!",
            "Tiny effort still counts.",
            "Breathe. Keep going.",
            "Your future self says thanks.",
            "Look at you go!",
            "Slow is fine. Moving is the point.",
            "Almost there-ish.",
        )
        val WINS = listOf(
            "Exercise can give your focus a boost for a while. Good moment to start that thing you've been putting off.",
            "Future you just got a little gift.",
            "That's a win. Go collect it.",
            "You turned 'I should' into 'I did'.",
            "Brain: refreshed. Body: happier.",
        )
        val CELEBRATE_EMOJI = listOf("🎉", "🏆", "🔥", "💪", "🌟", "🚀")
    }
}
