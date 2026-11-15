package com.kk.moveburst

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

object Palette {
    val Bg = Color(0xFF14121F)
    val BgRest = Color(0xFF132238)
    val CardBg = Color(0xFF221F33)
    val Muted = Color(0xFFB3ADD1)
    val Accent = Color(0xFF8B5CF6)
    val Low = Color(0xFF4ECDC4)
    val Medium = Color(0xFFFFB84D)
    val High = Color(0xFFFF5C8A)
    val Rest = Color(0xFF5B8DEF)
    val DarkText = Color(0xFF14121F)
}

fun energyColor(energy: Energy): Color = when (energy) {
    Energy.LOW -> Palette.Low
    Energy.MEDIUM -> Palette.Medium
    Energy.HIGH -> Palette.High
}

fun formatSeconds(secs: Int): String =
    if (secs >= 60) "${secs / 60}:${String.format(Locale.US, "%02d", secs % 60)}" else secs.toString()

fun formatDuration(secs: Int): String {
    val m = secs / 60
    val s = secs % 60
    return when {
        m == 0 -> "$s sec"
        s == 0 -> "$m min"
        else -> "$m min $s sec"
    }
}

// ------------------------------------------------------------------ Home

@Composable
fun HomeScreen(state: UiState, vm: MoveBurstViewModel, inner: PaddingValues) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(inner)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp)
    ) {
        Text("Move Burst ⚡", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(4.dp))
        Text(state.greeting, fontSize = 16.sp, color = Palette.Muted)

        Spacer(Modifier.height(20.dp))
        Panel {
            Text("This week", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(12.dp))
            WeekDots(state.stats.last7)
            Spacer(Modifier.height(10.dp))
            val n = state.stats.daysMoved
            val msg = if (n == 0) "Fresh start. There are no streaks to break here."
            else "$n ${if (n == 1) "day" else "days"} moved in the last 7. Missed days never reset anything."
            Text(msg, fontSize = 14.sp, color = Palette.Muted)
        }

        SectionLabel("How's your energy right now?")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Energy.entries.forEach { e ->
                ChoiceChip(e.label, e == state.energy, energyColor(e), Modifier.weight(1f)) {
                    vm.selectEnergy(e)
                }
            }
        }

        SectionLabel("How long?")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoveBurstViewModel.LENGTHS.forEach { m ->
                ChoiceChip("$m min", m == state.minutes, Palette.Accent, Modifier.weight(1f)) {
                    vm.selectMinutes(m)
                }
            }
        }

        Spacer(Modifier.height(28.dp))
        BigButton(
            label = "▶  START  ·  ${state.minutes} min",
            fill = energyColor(state.energy),
            textColor = Palette.DarkText,
            fontSize = 24.sp,
            verticalPadding = 24.dp,
        ) { vm.start(state.energy, state.minutes) }

        Spacer(Modifier.height(12.dp))
        BigButton("🎲  Surprise me", Palette.CardBg, Color.White, 18.sp) { vm.surprise() }

        Spacer(Modifier.height(24.dp))
        Panel {
            val xpInLevel = state.stats.xp % 100
            Text(
                "Level ${state.stats.level}  ·  ${state.stats.xp} XP",
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { xpInLevel / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = Palette.Accent,
                trackColor = Color.White.copy(alpha = 0.12f),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "${state.stats.workouts} workouts  ·  ${state.stats.totalSeconds / 60} min moved  ·  " +
                    "${100 - xpInLevel} XP to next level",
                fontSize = 14.sp, color = Palette.Muted
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToggleChip(
                if (state.soundOn) "🔊 Sound on" else "🔇 Sound off",
                state.soundOn, Modifier.weight(1f)
            ) { vm.toggleSound() }
            ToggleChip(
                if (state.vibrateOn) "📳 Buzz on" else "📴 Buzz off",
                state.vibrateOn, Modifier.weight(1f)
            ) { vm.toggleVibrate() }
        }

        Spacer(Modifier.height(20.dp))
        Text(state.tip, fontSize = 14.sp, color = Palette.Muted)
    }
}

// --------------------------------------------------------------- Workout

@Composable
fun WorkoutScreen(w: WorkoutUi, vm: MoveBurstViewModel, inner: PaddingValues) {
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    BackHandler { confirmStop = true }

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val ec = energyColor(w.energy)
    val bg by animateColorAsState(if (w.isRest) Palette.BgRest else Palette.Bg, label = "bg")
    val ex = w.focus.exercise

    val phase: String
    val phaseColor: Color
    when {
        w.isReady -> { phase = "GET READY"; phaseColor = Palette.Accent }
        w.isRest -> { phase = "BREATHE"; phaseColor = Palette.Rest }
        else -> { phase = "MOVE!"; phaseColor = ec }
    }
    val emoji = if (w.isRest) "😌" else ex?.emoji.orEmpty()
    val title = if (w.isRest) "Rest" else ex?.name.orEmpty()
    val cue = if (w.isRest) "Shake it out. Sip some water." else ex?.cue.orEmpty()

    Column(
        Modifier
            .fillMaxSize()
            .background(bg)
            .padding(inner)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Move ${w.workNumber} of ${w.totalWork}",
            fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Palette.Muted
        )
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { w.progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = ec,
            trackColor = Color.White.copy(alpha = 0.12f),
        )

        Spacer(Modifier.height(24.dp))
        Text(phase, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = phaseColor, letterSpacing = 3.sp)
        Spacer(Modifier.height(8.dp))
        PopText(emoji, key = "${w.index}-$title", fontSize = 72.sp)
        Text(
            title, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(cue, fontSize = 17.sp, color = Palette.Muted, textAlign = TextAlign.Center)
        Text(
            formatSeconds(w.remainingSec),
            fontSize = 96.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
            color = if (w.paused) Palette.Muted else Color.White
        )
        Text(w.push, fontSize = 17.sp, color = Color.White, textAlign = TextAlign.Center)
        if (w.isRest && ex != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Up next: ${ex.emoji} ${ex.name}",
                fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Palette.Rest,
                textAlign = TextAlign.Center
            )
        }

        Spacer(Modifier.weight(1f))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton(
                if (w.isRest) "🔀 Swap next" else "🔀 Swap",
                Palette.CardBg, Color.White, 15.sp, Modifier.weight(1f)
            ) { vm.swap() }
            BigButton(
                if (w.paused) "▶ Resume" else "⏸ Pause",
                if (w.paused) ec else Palette.CardBg,
                if (w.paused) Palette.DarkText else Color.White,
                15.sp, Modifier.weight(1f)
            ) { vm.togglePause() }
            BigButton("⏭ Skip", Palette.CardBg, Color.White, 15.sp, Modifier.weight(1f)) { vm.skip() }
        }
        Text(
            "I'm done for now (it still counts!)",
            fontSize = 15.sp, color = Palette.Muted, textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { vm.stopEarly() }
                .padding(vertical = 14.dp)
        )
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop here?") },
            text = { Text("Whatever you've done so far still counts.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = false
                    vm.stopEarly()
                }) { Text("Stop & save") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text("Keep going") }
            },
        )
    }
}

// ------------------------------------------------------------------ Done

@Composable
fun DoneScreen(d: DoneUi, stats: StatsSnapshot, vm: MoveBurstViewModel, inner: PaddingValues) {
    BackHandler { vm.goHome() }
    val counted = d.xp > 0

    Column(
        Modifier
            .fillMaxSize()
            .padding(inner)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PopText(d.emoji, key = "done-${d.emoji}-${d.movedSec}", fontSize = 96.sp, startScale = 0f)
        Spacer(Modifier.height(12.dp))
        Text(
            d.headline, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (counted) "${formatDuration(d.movedSec)} of movement  ·  +${d.xp} XP"
            else "Not quite enough time to log this one, but you started. That's the hardest part.",
            fontSize = 18.sp, color = Palette.Muted, textAlign = TextAlign.Center
        )
        if (d.levelUp) {
            Spacer(Modifier.height(16.dp))
            Text(
                "LEVEL UP! You're now level ${d.level} 🚀",
                fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.Medium,
                textAlign = TextAlign.Center
            )
        }

        Spacer(Modifier.height(28.dp))
        Panel {
            Text("This week", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(12.dp))
            WeekDots(stats.last7)
        }

        if (counted) {
            Spacer(Modifier.height(20.dp))
            Text(d.win, fontSize = 16.sp, color = Color.White, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(28.dp))
        BigButton("🔥  Bonus round  ·  2 min", energyColor(d.energy), Palette.DarkText, 20.sp) {
            vm.start(d.energy, 2)
        }
        Spacer(Modifier.height(12.dp))
        BigButton("🏠  Done for now", Palette.CardBg, Color.White, 18.sp) { vm.goHome() }
    }
}

// ------------------------------------------------------------ Components

@Composable
fun SectionLabel(text: String) {
    Spacer(Modifier.height(22.dp))
    Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
    Spacer(Modifier.height(10.dp))
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Palette.CardBg)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        content = content,
    )
}

@Composable
fun BigButton(
    label: String,
    fill: Color,
    textColor: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    verticalPadding: Dp = 16.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = fontSize, fontWeight = FontWeight.Bold, color = textColor, textAlign = TextAlign.Center)
    }
}

@Composable
fun ChoiceChip(label: String, selected: Boolean, color: Color, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .clip(shape)
            .background(if (selected) color else Palette.CardBg)
            .border(2.dp, if (selected) color else Color.White.copy(alpha = 0.2f), shape)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            color = if (selected) Palette.DarkText else Color.White, textAlign = TextAlign.Center
        )
    }
}

@Composable
fun ToggleChip(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .clip(shape)
            .background(Palette.CardBg)
            .border(2.dp, Color.White.copy(alpha = 0.2f), shape)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            color = if (on) Color.White else Palette.Muted
        )
    }
}

@Composable
fun WeekDots(days: List<Boolean>) {
    val today = LocalDate.now()
    Row(Modifier.fillMaxWidth()) {
        for (i in 0 until 7) {
            val done = days.getOrElse(i) { false }
            val isToday = i == 6
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (done) Palette.Accent else Color.Transparent)
                        .border(
                            2.dp,
                            when {
                                done -> Palette.Accent
                                isToday -> Color.White.copy(alpha = 0.6f)
                                else -> Color.White.copy(alpha = 0.27f)
                            },
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) Text("✓", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (isToday) "Today"
                    else today.minusDays((6 - i).toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                    fontSize = 12.sp,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                    color = if (isToday) Color.White else Palette.Muted,
                )
            }
        }
    }
}

/** Text that pops in with a bouncy scale whenever [key] changes. */
@Composable
fun PopText(text: String, key: Any, fontSize: TextUnit, startScale: Float = 0.7f) {
    val scale = remember(key) { Animatable(startScale) }
    LaunchedEffect(key) {
        scale.animateTo(
            1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioHighBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        )
    }
    Text(
        text,
        fontSize = fontSize,
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
    )
}
