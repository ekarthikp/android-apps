@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.ekarthikp.taipeitalk.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.AnswerState
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.R
import com.ekarthikp.taipeitalk.SessionSummary
import com.ekarthikp.taipeitalk.SessionType
import com.ekarthikp.taipeitalk.SessionUi
import com.ekarthikp.taipeitalk.SpeakUi
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.core.Exercise
import com.ekarthikp.taipeitalk.core.Item
import com.ekarthikp.taipeitalk.core.Pinyin
import com.ekarthikp.taipeitalk.core.SpeechScore
import com.ekarthikp.taipeitalk.core.Token
import com.ekarthikp.taipeitalk.data.Settings

@Composable
fun SessionScreen(vm: MainViewModel, course: Course) {
    val state by vm.session.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val session = state
    if (session == null) {
        Loading()
        return
    }
    val summary = session.summary
    if (summary != null) {
        SummaryView(vm, course, session, summary)
        return
    }
    var confirmQuit by remember { mutableStateOf(false) }
    BackHandler { confirmQuit = true }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 18.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { confirmQuit = true }) { AppIcon(R.drawable.ic_close, LocalPalette.current.subtle, 28.dp) }
            ProgressTrack(session.progress, Modifier.weight(1f), Brand.Green, 16.dp)
        }
        val ex = session.current
        if (ex != null) {
            key(session.index) { ExerciseView(vm, course, session, ex, settings) }
        }
    }
    if (confirmQuit) {
        AlertDialog(
            onDismissRequest = { confirmQuit = false },
            icon = { Art("😢", 56.dp) },
            title = { Text("Wait, don't go!", style = MaterialTheme.typography.headlineSmall) },
            text = { Text("You'll lose this session's progress" + if (vm.zen.value.enabled) " and it won't count toward tonight's lock." else ".") },
            confirmButton = { PushButton("Keep learning", { confirmQuit = false }, Modifier.width(190.dp)) },
            dismissButton = { TextButton(onClick = { confirmQuit = false; vm.closeSession() }) { Text("End session", color = Brand.Red, fontWeight = FontWeight.Bold) } },
        )
    }
}

@Composable
private fun ExerciseView(vm: MainViewModel, course: Course, session: SessionUi, ex: Exercise, settings: Settings) {
    val item = course.item(ex.itemId) ?: return
    when (ex) {
        is Exercise.Intro -> IntroView(vm, item, settings)
        is Exercise.ListenPicture -> ListenPictureView(vm, course, session, ex, item, settings)
        is Exercise.ListenMeaning -> ListenMeaningView(vm, course, session, ex, item, settings)
        is Exercise.MeaningAudio -> MeaningAudioView(vm, course, session, ex, item, settings)
        is Exercise.Tones -> TonesView(vm, session, ex, item)
        is Exercise.Build -> BuildView(vm, session, ex, item, settings)
        is Exercise.Speak -> SpeakView(vm, session, ex, item, settings)
        is Exercise.Respond -> RespondView(vm, course, session, ex, item, settings)
    }
}

@Composable
private fun ExerciseFrame(
    prompt: String,
    answer: AnswerState?,
    checkEnabled: Boolean,
    onCheck: () -> Unit,
    onContinue: () -> Unit,
    checkLabel: String = "Check",
    extra: String? = null,
    badge: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (badge != null) {
                Text(
                    badge.uppercase(), color = Brand.Purple, fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
                    letterSpacing = 1.sp, modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(prompt, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(18.dp))
            content()
            Spacer(Modifier.height(18.dp))
        }
        CheckBar(answer, checkEnabled, onCheck, onContinue, checkLabel, extra)
    }
}

private fun choiceState(id: Any, selected: Any?, correct: Any, checked: Boolean): Choice = when {
    !checked -> if (id == selected) Choice.SELECTED else Choice.IDLE
    id == correct -> Choice.CORRECT
    id == selected -> Choice.WRONG
    else -> Choice.DIM
}

@Composable
private fun NoteCard(text: String) {
    Card3D(Modifier.fillMaxWidth().padding(top = 14.dp), fill = if (LocalPalette.current.dark) null else Color(0xFFFFF7E0)) {
        Row {
            Art("💡", 28.dp)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun ToneBreakdown(item: Item) {
    val syls = item.phrase.syllables
    if (syls.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), modifier = Modifier.fillMaxWidth()) {
        syls.forEach { s ->
            val t = Pinyin.tone(s)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ToneCurve(t)
                Text(s, color = ToneColors.of(t), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** Speech-bubble prompt next to a big picture, like a character talking. */
@Composable
private fun PicturePrompt(pic: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Art(pic.ifEmpty { "💬" }, 96.dp)
        Spacer(Modifier.width(10.dp))
        Card3D(Modifier.weight(1f), padding = PaddingValues(14.dp)) { content() }
    }
}

// ------------------------------------------------------------------------------------------ Intro
@Composable
private fun IntroView(vm: MainViewModel, item: Item, settings: Settings) {
    ExerciseFrame("Listen, then say it", null, true, onCheck = { vm.continueSession() }, onContinue = {}, checkLabel = "Got it", badge = "New phrase") {
        Box(
            Modifier.size(168.dp).clip(CircleShape).background(LocalPalette.current.muted),
            contentAlignment = Alignment.Center,
        ) { Art(item.pic.ifEmpty { "💬" }, 124.dp) }
        Spacer(Modifier.height(16.dp))
        PhraseBlock(item.phrase, item.en, showPinyin = true, showChars = settings.showChars, big = true)
        item.literal?.let {
            Spacer(Modifier.height(4.dp))
            Text("Literally: “$it”", style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle)
        }
        Spacer(Modifier.height(16.dp))
        SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) })
        Spacer(Modifier.height(16.dp))
        ToneBreakdown(item)
        item.note?.let { NoteCard(it) }
        Spacer(Modifier.height(10.dp))
        Text(
            "Say it out loud three times, copying the melody.",
            style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle, textAlign = TextAlign.Center,
        )
    }
}

// ------------------------------------------------------------------------------------------ Listen → picture
@Composable
private fun ListenPictureView(vm: MainViewModel, course: Course, session: SessionUi, ex: Exercise.ListenPicture, item: Item, settings: Settings) {
    var selected by remember { mutableStateOf<String?>(null) }
    val answer = session.answer
    ExerciseFrame("Tap what you hear", answer, selected != null, { vm.answer(selected == ex.itemId) }, { vm.continueSession() }) {
        SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) })
        if (answer != null || !settings.hideTextWhileListening) {
            Spacer(Modifier.height(10.dp))
            PinyinText(item.phrase, MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(20.dp))
        ex.options.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { id ->
                    val o = course.item(id)
                    if (o != null) {
                        PictureOption(
                            o.pic, if (answer != null) o.en else null,
                            choiceState(id, selected, ex.itemId, answer != null),
                            { if (answer == null) selected = id },
                            Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Listen → meaning
@Composable
private fun ListenMeaningView(vm: MainViewModel, course: Course, session: SessionUi, ex: Exercise.ListenMeaning, item: Item, settings: Settings) {
    var selected by remember { mutableStateOf<String?>(null) }
    val answer = session.answer
    ExerciseFrame("What does this mean?", answer, selected != null, { vm.answer(selected == ex.itemId) }, { vm.continueSession() }) {
        SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) })
        if (answer != null || !settings.hideTextWhileListening) {
            Spacer(Modifier.height(10.dp))
            PhraseBlock(item.phrase, null, showPinyin = true, showChars = settings.showChars)
        }
        Spacer(Modifier.height(20.dp))
        ex.options.forEach { id ->
            val o = course.item(id) ?: return@forEach
            TextOption(choiceState(id, selected, ex.itemId, answer != null), { if (answer == null) selected = id }, Modifier.padding(vertical = 5.dp)) {
                Text(o.en, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Meaning → audio
@Composable
private fun MeaningAudioView(vm: MainViewModel, course: Course, session: SessionUi, ex: Exercise.MeaningAudio, item: Item, settings: Settings) {
    var selected by remember { mutableStateOf<String?>(null) }
    val answer = session.answer
    ExerciseFrame("Which one means this?", answer, selected != null, { vm.answer(selected == ex.itemId) }, { vm.continueSession() }) {
        PicturePrompt(item.pic) {
            Text(item.en, style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(16.dp))
        Text("Tap each one to listen, then choose.", style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle)
        Spacer(Modifier.height(8.dp))
        ex.options.forEachIndexed { i, id ->
            val o = course.item(id) ?: return@forEachIndexed
            TextOption(
                choiceState(id, selected, ex.itemId, answer != null),
                {
                    vm.playItem(id)
                    if (answer == null) selected = id
                },
                Modifier.padding(vertical = 5.dp),
                leading = { SoundButton({ vm.playItem(id) }, size = 44.dp) },
            ) {
                if (answer != null || !settings.hideTextWhileListening) {
                    Column {
                        PinyinText(o.phrase, MaterialTheme.typography.titleMedium)
                        if (settings.showChars) Text(o.phrase.text, style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Text("Option ${'A' + i}", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Tones
@Composable
private fun TonesView(vm: MainViewModel, session: SessionUi, ex: Exercise.Tones, item: Item) {
    var selected by remember { mutableStateOf<Int?>(null) }
    val answer = session.answer
    val syls = item.phrase.syllables
    ExerciseFrame("Which tones do you hear?", answer, selected != null, { vm.answer(selected == ex.answer) }, { vm.continueSession() }, badge = "Tone training") {
        SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) })
        Spacer(Modifier.height(8.dp))
        Text("Meaning: ${item.en}", style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.subtle, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        ex.options.forEachIndexed { i, tones ->
            TextOption(choiceState(i, selected, ex.answer, answer != null), { if (answer == null) selected = i }, Modifier.padding(vertical = 5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    syls.forEachIndexed { k, s ->
                        val t = tones.getOrElse(k) { 5 }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(Pinyin.mark(Pinyin.split(s).base, t), color = ToneColors.of(t), style = MaterialTheme.typography.headlineSmall)
                            ToneCurve(t)
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Build
@Composable
private fun WordTile(token: Token, showChars: Boolean, onClick: () -> Unit, ghost: Boolean = false) {
    val p = LocalPalette.current
    if (ghost) {
        Box(Modifier.padding(4.dp).clip(RoundedCornerShape(14.dp)).background(p.cardBorder).padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(token.display, style = MaterialTheme.typography.titleMedium, color = Color.Transparent)
        }
        return
    }
    Tile(Modifier.padding(4.dp), Choice.IDLE, onClick, RoundedCornerShape(14.dp), PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            TokenPinyin(token, MaterialTheme.typography.titleMedium)
            if (showChars && !token.isLatin) Text(token.chars, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun BuildView(vm: MainViewModel, session: SessionUi, ex: Exercise.Build, item: Item, settings: Settings) {
    var chosen by remember { mutableStateOf(listOf<Int>()) }
    val answer = session.answer
    val p = LocalPalette.current
    ExerciseFrame(
        if (ex.listen) "Tap the words you hear" else "Build it in Chinese",
        answer, chosen.isNotEmpty(),
        {
            val built = chosen.map { ex.tiles[it].display.lowercase() }
            val target = item.phrase.words.map { it.display.lowercase() }
            vm.answer(built == target)
        },
        { vm.continueSession() },
    ) {
        if (ex.listen) {
            SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) })
        } else {
            PicturePrompt(item.pic) { Text(item.en, style = MaterialTheme.typography.titleLarge) }
        }
        Spacer(Modifier.height(18.dp))
        Column(Modifier.fillMaxWidth().heightIn(min = 120.dp)) {
            FlowRow(Modifier.fillMaxWidth().heightIn(min = 58.dp)) {
                chosen.forEach { idx -> WordTile(ex.tiles[idx], settings.showChars, { if (answer == null) chosen = chosen - idx }) }
            }
            Box(Modifier.fillMaxWidth().height(2.dp).background(p.cardBorder))
            Spacer(Modifier.height(56.dp))
            Box(Modifier.fillMaxWidth().height(2.dp).background(p.cardBorder))
        }
        Spacer(Modifier.height(20.dp))
        FlowRow(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            ex.tiles.forEachIndexed { idx, t ->
                if (idx in chosen) {
                    WordTile(t, false, {}, ghost = true)
                } else {
                    WordTile(t, settings.showChars, {
                        if (answer == null) {
                            chosen = chosen + idx
                            vm.play(t.chars)
                        }
                    })
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Speak
@Composable
private fun SpeakView(vm: MainViewModel, session: SessionUi, ex: Exercise.Speak, item: Item, settings: Settings) {
    val speak by vm.speak.collectAsStateWithLifecycle()
    val answer = session.answer
    var showHint by remember { mutableStateOf(false) }
    val listening = speak.phase == SpeakUi.Phase.LISTENING
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "SPEAKING", color = Brand.Blue, fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
                letterSpacing = 1.sp, modifier = Modifier.fillMaxWidth(),
            )
            Text(if (ex.recall) "Say it in Chinese" else "Say this out loud", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            if (ex.recall) {
                PicturePrompt(item.pic) {
                    Text(item.en, style = MaterialTheme.typography.titleLarge)
                    if (showHint || answer != null) {
                        Spacer(Modifier.height(6.dp))
                        PhraseBlock(item.phrase, null, showPinyin = true, showChars = settings.showChars, center = false)
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (showHint || answer != null) {
                    SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) }, size = 60.dp)
                } else {
                    TextButton(onClick = { showHint = true }) {
                        Art("💡", 20.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Show me (hint)", fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Box(Modifier.size(120.dp).clip(CircleShape).background(p.muted), contentAlignment = Alignment.Center) {
                    Art(item.pic.ifEmpty { "💬" }, 86.dp)
                }
                Spacer(Modifier.height(10.dp))
                PhraseBlock(item.phrase, item.en, showPinyin = true, showChars = settings.showChars, big = true)
                Spacer(Modifier.height(14.dp))
                SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) })
            }
            Spacer(Modifier.height(18.dp))
            if (answer == null) {
                MicButton(
                    onClick = {
                        if (listening) vm.cancelSpeaking()
                        else vm.startSpeaking(listOf(item.phrase), item.accept) { score -> if (score.passed) vm.answer(true) }
                    },
                    listening = listening, level = speak.level,
                )
                Text(
                    when {
                        listening -> "Listening… speak now"
                        speak.phase == SpeakUi.Phase.RESULT -> "Tap to try again"
                        else -> "Tap the mic and speak"
                    },
                    style = MaterialTheme.typography.labelLarge, color = p.subtle,
                )
                if (listening && speak.partial.isNotEmpty() && settings.showChars) {
                    Text(speak.partial, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (speak.phase == SpeakUi.Phase.RESULT) {
                Spacer(Modifier.height(12.dp))
                SpeakResult(speak.result, speak.error, settings.showChars)
            }
        }
        if (answer != null) {
            CheckBar(answer, true, {}, { vm.continueSession() })
        } else {
            Box(Modifier.fillMaxWidth().height(2.dp).background(p.cardBorder))
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PushButton("Can't speak now", { vm.skipSpeakingForNow() }, Modifier.weight(1f), BtnStyle.Secondary, height = 46.dp)
                if (speak.attempts >= 2) {
                    PushButton("Skip", { vm.answer(false) }, Modifier.width(110.dp), BtnStyle.Secondary, height = 46.dp)
                }
            }
        }
    }
}

@Composable
fun SpeakResult(result: SpeechScore?, error: String?, showChars: Boolean) {
    val p = LocalPalette.current
    if (result == null) {
        if (error != null) {
            Card3D(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Art("🤔", 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(error, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        return
    }
    val pct = (result.score * 100).toInt()
    val good = result.passed
    Card3D(Modifier.fillMaxWidth(), fill = if (p.dark) null else if (good) Brand.GoodBg else Brand.BadBg) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(if (good) (if (pct >= 95) "🤩" else "😊") else "🤔", 40.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    if (result.byPattern) "Accepted!" else "$pct%",
                    style = MaterialTheme.typography.headlineSmall, color = if (good) Brand.Good else Brand.Bad,
                )
                Text(
                    when {
                        result.byPattern -> "That works — nicely said."
                        pct >= 95 -> "Excellent pronunciation!"
                        good -> "Good — understandable!"
                        pct >= 50 -> "Close! Listen again and retry."
                        else -> "Not quite. Play it slowly, then try again."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (result.marks.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                result.marks.forEach { m ->
                    val c = when (m.status) {
                        0 -> Brand.Green
                        1 -> Brand.Orange
                        else -> Brand.Red
                    }
                    Text(
                        m.text, color = Color.White, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp)).background(c).padding(horizontal = 10.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("Green = clear · orange = tone a bit off · red = missed", style = MaterialTheme.typography.labelSmall, color = p.subtle)
        }
        if (result.heardPinyin.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("I heard: ${result.heardPinyin}", style = MaterialTheme.typography.bodyMedium)
            if (showChars) Text(result.heard, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ------------------------------------------------------------------------------------------ Respond
@Composable
private fun RespondView(vm: MainViewModel, course: Course, session: SessionUi, ex: Exercise.Respond, item: Item, settings: Settings) {
    val question = course.item(ex.questionId) ?: return
    var selected by remember { mutableStateOf<String?>(null) }
    val answer = session.answer
    ExerciseFrame(
        "Pick a good reply", answer, selected != null,
        { vm.answer(selected == ex.itemId) }, { vm.continueSession() },
        extra = if (answer != null) "They asked: ${question.en}" else null, badge = "Listening",
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Art("👵", 88.dp)
            Spacer(Modifier.width(10.dp))
            Card3D(Modifier.weight(1f), padding = PaddingValues(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SoundButton({ vm.playItem(question.id) }, size = 48.dp)
                    Spacer(Modifier.width(8.dp))
                    SlowButton({ vm.playItem(question.id, slow = true) }, size = 38.dp)
                }
                if (answer != null || !settings.hideTextWhileListening) {
                    Spacer(Modifier.height(8.dp))
                    PhraseBlock(question.phrase, if (answer != null) question.en else null, showPinyin = true, showChars = settings.showChars, center = false)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        ex.options.forEach { id ->
            val o = course.item(id) ?: return@forEach
            TextOption(
                choiceState(id, selected, ex.itemId, answer != null),
                { if (answer == null) selected = id },
                Modifier.padding(vertical = 5.dp),
                leading = { SoundButton({ vm.playItem(id) }, size = 44.dp) },
            ) {
                Column {
                    PinyinText(o.phrase, MaterialTheme.typography.titleMedium)
                    Text(o.en, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.subtle)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Summary
@Composable
private fun SummaryView(vm: MainViewModel, course: Course, session: SessionUi, s: SessionSummary) {
    BackHandler { vm.closeSession() }
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize()) {
        if (s.accuracy >= 0.7f) Confetti(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val art = when {
                s.perfect -> "🏆"
                s.accuracy >= 0.85f -> "🥳"
                s.accuracy >= 0.7f -> "🐻"
                else -> "💪"
            }
            Art(art, 150.dp)
            Text(
                when {
                    s.perfect -> "Perfect lesson!"
                    s.accuracy >= 0.85f -> "Lesson complete!"
                    s.accuracy >= 0.7f -> "Nice work!"
                    else -> "Keep going!"
                },
                style = MaterialTheme.typography.headlineMedium, color = if (s.accuracy >= 0.7f) Brand.GoldLip else Brand.Lantern,
            )
            Text(s.title, style = MaterialTheme.typography.titleMedium, color = p.subtle)
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SummaryStat("⭐", "+${s.xp}", "Total XP", Brand.Gold, Modifier.weight(1f))
                SummaryStat("🎯", "${(s.accuracy * 100).toInt()}%", "Accuracy", Brand.Green, Modifier.weight(1f))
                SummaryStat("🔥", "${s.streak}", "Streak", Brand.Orange, Modifier.weight(1f))
            }
            if (s.goalReached) {
                Spacer(Modifier.height(12.dp))
                Card3D(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art("🎯", 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Daily goal reached! 太棒了！", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            s.zen?.let { z -> ZenSummaryCard(z) }
            s.achievements.forEach { a ->
                Spacer(Modifier.height(10.dp))
                Card3D(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art(a.emoji, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Achievement unlocked", style = MaterialTheme.typography.labelMedium, color = Brand.Purple)
                            Text(a.title, style = MaterialTheme.typography.titleMedium)
                            Text(a.description, style = MaterialTheme.typography.bodySmall, color = p.subtle)
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Phrases in this session", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            s.itemIds.mapNotNull { course.item(it) }.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { vm.playItem(item.id) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Art(item.pic.ifEmpty { "💬" }, 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        PinyinText(item.phrase, MaterialTheme.typography.titleSmall)
                        Text(item.en, style = MaterialTheme.typography.bodySmall, color = p.subtle)
                    }
                    AppIcon(R.drawable.ic_volume, Brand.Blue, 22.dp)
                }
            }
            Spacer(Modifier.height(20.dp))
            PushButton("Continue", { vm.closeSession() }, Modifier.fillMaxWidth())
            val lessonId = session.lessonId
            if (session.type == SessionType.LESSON && lessonId != null && s.accuracy < 0.85f) {
                Spacer(Modifier.height(10.dp))
                PushButton("Try this lesson again", { vm.startLesson(lessonId) }, Modifier.fillMaxWidth(), BtnStyle.Secondary)
            }
        }
    }
}

@Composable
private fun ZenSummaryCard(z: com.ekarthikp.taipeitalk.ZenResult) {
    val p = LocalPalette.current
    val fmt: (Int) -> String = { com.ekarthikp.taipeitalk.zen.ZenManager.fmt(it) }
    val good = z.minutes > 0 || z.carefulXp > 0
    Spacer(Modifier.height(12.dp))
    Card3D(Modifier.fillMaxWidth(), fill = if (p.dark) null else if (good) Brand.GoodBg else Brand.BadBg) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(if (z.goalJustMet) "🔓" else if (good) "🧘" else "🐢", 44.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    when {
                        z.goalJustMet -> "Today's lessons done!"
                        z.goalMet && z.lockAfter > z.lockBefore -> "Lock moved to ${fmt(z.lockAfter)}"
                        z.goalMet -> "Lock stays at ${fmt(z.lockAfter)}"
                        z.carefulXp > 0 -> "+${z.carefulXp} careful XP"
                        else -> "This one didn't count"
                    },
                    style = MaterialTheme.typography.titleMedium, color = if (good) Brand.Good else Brand.Bad,
                )
                Text(
                    when {
                        z.goalJustMet -> "Your apps now lock at ${fmt(z.lockAfter)} instead of ${fmt(z.lockBefore)}. Every extra lesson buys more."
                        z.goalMet && z.lockAfter > z.lockBefore -> "+${z.lockAfter - z.lockBefore} min of phone time tonight."
                        z.goalMet -> z.headline
                        else -> "${z.xpLeft} more careful XP to finish today's lessons and push the ${fmt(z.lockBefore)} lock."
                    },
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                )
                Text(z.detail, style = MaterialTheme.typography.bodySmall, color = p.subtle)
            }
        }
    }
}

@Composable
private fun SummaryStat(emoji: String, value: String, label: String, color: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(color).padding(2.dp)) {
        Text(
            label.uppercase(), color = Color.White, fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp,
            letterSpacing = 0.6.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), textAlign = TextAlign.Center,
        )
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LocalPalette.current.card).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Art(emoji, 26.dp)
            Spacer(Modifier.width(6.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, color = color)
        }
    }
}
