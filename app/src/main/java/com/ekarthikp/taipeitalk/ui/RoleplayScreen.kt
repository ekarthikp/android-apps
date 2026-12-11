@file:OptIn(ExperimentalMaterial3Api::class)

package com.ekarthikp.taipeitalk.ui

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.RoleplayUi
import com.ekarthikp.taipeitalk.RpEntry
import com.ekarthikp.taipeitalk.SpeakUi
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.core.RpLine

@Composable
fun RoleplayListScreen(vm: MainViewModel, course: Course) {
    val progress by vm.progress.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Roleplays", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(
                    "Real conversations. They speak, you answer out loud. Tap a bubble to see the words.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(course.roleplays, key = { it.id }) { rp ->
                val unit = course.unit(rp.unitId)
                val stars = progress.roleplays[rp.id] ?: 0
                Card3D(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), onClick = { vm.startRoleplay(rp.id) },
                    padding = PaddingValues(0.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SceneImage(rp.scene, Modifier.size(100.dp).clip(RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)))
                        Column(Modifier.weight(1f).padding(12.dp)) {
                            if (unit != null) Pill(trackLabel(unit.track), trackColor(unit.track))
                            Spacer(Modifier.height(4.dp))
                            Text(rp.title, style = MaterialTheme.typography.titleMedium)
                            Text(rp.cast.joinToString(" ") { it.emoji } + "  " + rp.cast.joinToString(", ") { it.name }, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            Text(if (stars > 0) "★".repeat(stars) + "☆".repeat(3 - stars) else "Not tried yet", color = Brand.Gold, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RoleplayScreen(vm: MainViewModel, course: Course) {
    val st by vm.roleplay.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val speak by vm.speak.collectAsStateWithLifecycle()
    val ui = st ?: run { Loading(); return }
    val rp = course.roleplay(ui.id) ?: return
    val listState = rememberLazyListState()
    LaunchedEffect(ui.entries.size, ui.waiting) {
        val count = ui.entries.size + 1
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(rp.title, { vm.back() }) {
            IconButton(onClick = { vm.restartRoleplay() }) { Icon(Icons.Filled.Refresh, contentDescription = "Restart") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(12.dp)) {
            item {
                Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    Box(Modifier.fillMaxWidth().height(130.dp)) {
                        SceneImage(rp.scene, Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xC0000000)))))
                        Text(
                            rp.setting, color = Color.White, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
                        )
                    }
                }
            }
            itemsIndexed(ui.entries) { i, e ->
                Bubble(vm, rp.castMember(e.who)?.let { it.emoji to it.name } ?: ("🙂" to "You"), e, i, i in ui.revealed, settings.showChars)
            }
        }
        val pal = LocalPalette.current
        Box(Modifier.fillMaxWidth().height(2.dp).background(pal.cardBorder))
        Surface(color = if (pal.dark) pal.card else Color(0xFFF2FAFF), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                when (ui.waiting) {
                    RoleplayUi.Waiting.NPC -> {
                        Text("…", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                    RoleplayUi.Waiting.CHECK -> CheckPanel(vm, rp.lines.getOrNull(ui.line) as? RpLine.Npc, ui)
                    RoleplayUi.Waiting.YOU -> YouPanel(vm, rp.lines.getOrNull(ui.line) as? RpLine.You, ui, speak, settings.showChars, vm.speechInput.available() && settings.speakingActive())
                    RoleplayUi.Waiting.DONE -> DonePanel(vm, ui)
                }
            }
        }
    }
}

@Composable
private fun Bubble(vm: MainViewModel, who: Pair<String, String>, e: RpEntry, index: Int, revealed: Boolean, showChars: Boolean) {
    val mine = e.isYou
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!mine) {
            Art(who.first, 40.dp, Modifier.padding(end = 6.dp))
        }
        Column(
            Modifier.widthIn(max = 290.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(if (mine) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                .clickable { if (mine) vm.play(e.phrase.text) else vm.toggleReveal(index) }
                .padding(12.dp),
        ) {
            if (!mine) Text(who.second, style = MaterialTheme.typography.labelMedium, color = Brand.Lantern)
            if (mine || revealed) {
                if (showChars) Text(e.phrase.text, style = MaterialTheme.typography.titleMedium)
                PinyinText(e.phrase, MaterialTheme.typography.titleMedium)
                if (!mine) Text(e.en, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (mine && e.score != null) {
                    Text(
                        if (e.score >= 0.75f) "🎤 ${(e.score * 100).toInt()}%" else "👆 tapped", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            } else {
                Text("🔊 Listen… (tap to show the words)", style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!mine) {
            IconButton(onClick = { vm.replayRoleplayLine(e) }) { Text("🔁", fontSize = 18.sp) }
        }
    }
}

@Composable
private fun CheckPanel(vm: MainViewModel, line: RpLine.Npc?, ui: RoleplayUi) {
    val check = line?.check ?: return
    Text("👂 ${check.question}", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(8.dp))
    check.options.forEachIndexed { i, opt ->
        val state = when {
            ui.checkChoice == null -> Choice.IDLE
            i == check.answer -> Choice.CORRECT
            i == ui.checkChoice -> Choice.WRONG
            else -> Choice.DIM
        }
        TextOption(state, { vm.answerCheck(i) }, Modifier.padding(vertical = 4.dp)) {
            Text(opt, style = MaterialTheme.typography.titleMedium)
        }
    }
    if (ui.checkChoice != null) {
        Spacer(Modifier.height(8.dp))
        PushButton("Continue", { vm.continueAfterCheck() }, Modifier.fillMaxWidth())
    } else {
        TextButton(onClick = { vm.replayRoleplayLine(RpEntry(line.who, line.phrase, line.en, false)) }) { Text("🔁 Hear it again") }
    }
}

@Composable
private fun YouPanel(vm: MainViewModel, line: RpLine.You?, ui: RoleplayUi, speak: SpeakUi, showChars: Boolean, canSpeak: Boolean) {
    if (line == null) return
    val listening = speak.phase == SpeakUi.Phase.LISTENING
    Text("🗣️ Your turn: ${line.en}", style = MaterialTheme.typography.titleMedium)
    if (ui.hint || ui.tries >= 3 || !canSpeak) {
        Spacer(Modifier.height(6.dp))
        line.options.forEachIndexed { i, ph ->
            TextOption(Choice.IDLE, { if (!canSpeak || ui.tries >= 3) vm.roleplayChoose(i) else vm.play(ph.text) }, Modifier.padding(vertical = 3.dp)) {
                Column {
                    if (showChars) Text(ph.text, style = MaterialTheme.typography.bodyMedium)
                    PinyinText(ph, MaterialTheme.typography.titleMedium)
                }
            }
        }
        if (canSpeak && ui.tries < 3) {
            Text("Tap a line to hear it, then say it.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text("Tap the reply you'd say (speaking counts for more).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (canSpeak) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { vm.roleplayHint() }, enabled = !ui.hint) { Text("💡 Hint") }
            MicButton(
                onClick = { if (listening) vm.cancelSpeaking() else vm.roleplaySpeak() },
                listening = listening, level = speak.level, size = 68.dp,
            )
            Spacer(Modifier.width(72.dp))
        }
        if (speak.phase == SpeakUi.Phase.RESULT && (speak.result?.passed != true)) {
            SpeakResult(speak.result, speak.error, showChars)
        }
    }
}

@Composable
private fun DonePanel(vm: MainViewModel, ui: RoleplayUi) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row { repeat(3) { i -> Art("⭐", if (i == 1) 58.dp else 46.dp, Modifier.padding(horizontal = 2.dp).then(if (i < ui.stars) Modifier else Modifier.alpha(0.25f))) } }
        Text(
            when (ui.stars) {
                3 -> "Fantastic conversation!"
                2 -> "Nice! They understood you."
                else -> "Good start — try it again out loud."
            },
            style = MaterialTheme.typography.titleLarge,
        )
        Text("+${ui.xp} XP", style = MaterialTheme.typography.titleMedium, color = Brand.GoldLip, fontWeight = FontWeight.Bold)
        ui.zen?.let { z ->
            val fmt: (Int) -> String = { com.ekarthikp.taipeitalk.zen.ZenManager.fmt(it) }
            Text(
                when {
                    z.goalJustMet -> "🔓 Today's lessons done! Apps now lock at ${fmt(z.lockAfter)}."
                    z.goalMet && z.lockAfter > z.lockBefore -> "🧘 Lock moved to ${fmt(z.lockAfter)} (+${z.lockAfter - z.lockBefore} min)"
                    z.goalMet -> "🧘 ${z.headline}"
                    z.carefulXp > 0 -> "🧘 +${z.carefulXp} careful XP · ${z.xpLeft} to go"
                    else -> "🧘 ${z.headline}"
                },
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PushButton("Play again", { vm.restartRoleplay() }, Modifier.weight(1f), BtnStyle.Secondary)
            PushButton("Done", { vm.back() }, Modifier.weight(1f))
        }
    }
}
