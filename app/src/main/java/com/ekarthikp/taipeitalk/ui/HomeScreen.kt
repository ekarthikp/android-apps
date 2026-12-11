@file:OptIn(ExperimentalMaterial3Api::class)

package com.ekarthikp.taipeitalk.ui

import android.content.Intent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.CrashLog
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.R
import com.ekarthikp.taipeitalk.Screen
import com.ekarthikp.taipeitalk.Tab
import com.ekarthikp.taipeitalk.core.Achievements
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.core.CourseUnit
import com.ekarthikp.taipeitalk.core.Item
import com.ekarthikp.taipeitalk.core.Lesson
import com.ekarthikp.taipeitalk.core.Pinyin
import com.ekarthikp.taipeitalk.core.Progress
import com.ekarthikp.taipeitalk.core.Srs
import com.ekarthikp.taipeitalk.data.Settings
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.sin

@Composable
fun HomeScreen(vm: MainViewModel, course: Course) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.LEARN -> LearnTab(vm, course)
                Tab.PRACTICE -> PracticeTab(vm, course)
                Tab.PHRASES -> PhrasesTab(vm, course)
                Tab.ME -> MeTab(vm, course)
            }
        }
        BottomTabs(tab) { vm.setTab(it) }
    }
}

@Composable
private fun BottomTabs(tab: Tab, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(p.cardBorder))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf(Tab.LEARN to ("🏮" to "Learn"), Tab.PRACTICE to ("🎯" to "Practice"), Tab.PHRASES to ("💬" to "Phrases"), Tab.ME to ("🐻" to "Me"))
                .forEach { (t, v) ->
                    val sel = t == tab
                    Column(
                        Modifier.weight(1f).padding(horizontal = 4.dp).clip(RoundedCornerShape(14.dp))
                            .then(
                                if (sel) Modifier.background(if (p.dark) Color(0xFF16394D) else Brand.SelBg).border(2.dp, Brand.SelBorder, RoundedCornerShape(14.dp))
                                else Modifier,
                            )
                            .clickable { onSelect(t) }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Art(v.first, 30.dp)
                        Text(v.second, style = MaterialTheme.typography.labelMedium, color = if (sel) Brand.Blue else p.subtle, fontWeight = FontWeight.Bold)
                    }
                }
        }
    }
}

@Composable
fun HomeHeader(vm: MainViewModel) {
    val p by vm.progress.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val z by vm.zen.collectAsStateWithLifecycle()
    val today = vm.today()
    val xp = p.xpOn(today)
    val streak = p.currentStreak(today)
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatPill("🔥", "$streak", color = if (streak > 0) Brand.Orange else LocalPalette.current.subtle)
            StatPill("⭐", "$xp/${s.dailyGoal}", color = Brand.GoldLip)
            if (z.enabled) {
                val lockedNow = z.lockedAt(com.ekarthikp.taipeitalk.zen.ZenManager.nowMinute(), s.dailyGoal)
                StatPill(
                    if (lockedNow) "🔒" else "🌙",
                    if (lockedNow) "Locked" else com.ekarthikp.taipeitalk.zen.ZenManager.fmt(z.lockMinute(s.dailyGoal)),
                    onClick = { vm.go(Screen.Zen) }, color = if (lockedNow) Brand.RedLip else Brand.Teal,
                )
            }
            tripStatus(s)?.let { t ->
                StatPill(if (t.during) "🏝️" else "✈️", if (t.during) t.text.substringBefore(" in") else "${t.daysLeft}d", color = Brand.Blue)
            }
        }
        Spacer(Modifier.height(6.dp))
        ProgressTrack((xp.toFloat() / s.dailyGoal.coerceAtLeast(1)), Modifier.fillMaxWidth(), Brand.Gold, 12.dp)
    }
}

// ------------------------------------------------------------------------------------------ Learn
@Composable
fun LearnTab(vm: MainViewModel, course: Course) {
    val progress by vm.progress.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var dialogLesson by remember { mutableStateOf<String?>(null) }
    val nextId = remember(progress, course) { vm.nextLessonId() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item { HomeHeader(vm) }
        item { ContinueCard(vm, course, progress, nextId) }
        item { TripPlanCard(course, progress, settings) }
        items(course.units, key = { it.id }) { unit ->
            UnitBlock(vm, unit, progress, nextId) { dialogLesson = it }
        }
        item {
            Text(
                "Every unit is open — jump to whatever you need first.",
                style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle,
                modifier = Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center,
            )
        }
    }
    dialogLesson?.let { id -> LessonDialog(vm, course, id, progress) { dialogLesson = null } }
}

@Composable
private fun ContinueCard(vm: MainViewModel, course: Course, progress: Progress, nextId: String?) {
    val lesson = nextId?.let { course.lesson(it) } ?: return
    val unit = course.unit(lesson.unitId) ?: return
    val due = progress.dueItems(vm.today()).size
    Card3D(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), padding = PaddingValues(0.dp)) {
        Box(Modifier.fillMaxWidth().height(156.dp).clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))) {
            SceneImage(unit.scene, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))))
            Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                Text("UP NEXT · UNIT ${unit.index + 1}", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp)
                Text(lesson.title, color = Color.White, style = MaterialTheme.typography.headlineSmall)
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PushButton(
                if (progress.lessonDone(lesson.id)) "Practise" else "Start lesson", { vm.startLesson(lesson.id) },
                Modifier.weight(1f), BtnStyle.Primary,
            )
            if (due > 0) {
                PushButton("$due due", { vm.startReview() }, Modifier.width(128.dp), BtnStyle.Secondary, art = "🔁")
            }
        }
    }
}

@Composable
private fun TripPlanCard(course: Course, progress: Progress, settings: Settings) {
    val trip = tripStatus(settings) ?: return
    val left = course.lessons.count { !progress.lessonDone(it.id) }
    val familyLessons = course.units.filter { it.track == "family" }.flatMap { it.lessons }
    val familyDone = familyLessons.count { progress.lessonDone(it.id) }
    Card3D(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(if (trip.during) "🏝️" else "✈️", 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(trip.text, style = MaterialTheme.typography.titleMedium)
                val days = trip.daysLeft
                Text(
                    when {
                        trip.during -> "Use Phrases → Show for taxis and shops."
                        left == 0 -> "Every lesson done — keep reviewing out loud."
                        days != null && days > 0 -> "$left lessons left · about ${ceil(left / days.toDouble()).toInt()} a day"
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art("🫂", 22.dp)
            Spacer(Modifier.width(6.dp))
            Text("Her family track", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text("$familyDone/${familyLessons.size}", style = MaterialTheme.typography.labelLarge, color = Brand.Family)
        }
        Spacer(Modifier.height(6.dp))
        ProgressTrack(if (familyLessons.isEmpty()) 0f else familyDone / familyLessons.size.toFloat(), Modifier.fillMaxWidth(), Brand.Family, 12.dp)
    }
}

@Composable
private fun UnitBlock(vm: MainViewModel, unit: CourseUnit, progress: Progress, nextId: String?, onLesson: (String) -> Unit) {
    val color = Color(unit.color)
    val lip = lerp(color, Color.Black, 0.25f)
    val done = unit.lessons.count { progress.lessonDone(it.id) }
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Box(
            Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(140.dp)
                .clip(RoundedCornerShape(20.dp)).clickable { vm.go(Screen.UnitPhrases(unit.id)) },
        ) {
            SceneImage(unit.scene, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xD9000000), Color(0x40000000), Color.Transparent))))
            Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 16.dp, vertical = 12.dp).width(230.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(trackLabel(unit.track), trackColor(unit.track))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "UNIT ${unit.index + 1} · $done/${unit.lessons.size}", color = Color.White.copy(alpha = 0.9f),
                        fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 0.8.sp,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(unit.title, color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                Text(unit.subtitle, color = Color.White.copy(alpha = 0.92f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            unit.lessons.forEachIndexed { i, lesson ->
                val rec = progress.lessons[lesson.id]
                LessonNode(
                    lesson = lesson, color = color, lip = lip, done = (rec?.times ?: 0) > 0, best = rec?.best ?: 0,
                    isNext = lesson.id == nextId, onClick = { onLesson(lesson.id) },
                    modifier = Modifier.offset(x = (sin(i * 1.15) * 70).dp),
                )
            }
            unit.roleplayIds.forEachIndexed { k, rid ->
                RoleplayNode(vm, rid, progress.roleplays[rid] ?: 0, Modifier.offset(x = (sin((unit.lessons.size + k) * 1.15) * 70).dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PushButton("Phrases", { vm.go(Screen.UnitPhrases(unit.id)) }, Modifier.weight(1f), BtnStyle.Secondary, height = 44.dp, art = "📖")
            PushButton("Practise", { vm.startUnitPractice(unit.id) }, Modifier.weight(1f), BtnStyle.Secondary, height = 44.dp, art = "🔁")
        }
    }
}

@Composable
private fun LessonNode(lesson: Lesson, color: Color, lip: Color, done: Boolean, best: Int, isNext: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val bounce = rememberInfiniteTransition(label = "bounce")
    val dy by bounce.animateFloat(0f, -6f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dy")
    Column(modifier.padding(vertical = 4.dp).width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (isNext) {
            Box(
                Modifier.offset(y = dy.dp).clip(RoundedCornerShape(12.dp)).background(p.card).border(2.dp, p.cardBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) { Text("START", color = color, fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, letterSpacing = 1.sp) }
            Spacer(Modifier.height(6.dp))
        }
        val face = if (done || isNext) color else p.cardBorder
        val faceLip = if (done || isNext) lip else lerp(p.cardBorder, Color.Black, 0.12f)
        Box(contentAlignment = Alignment.Center) {
            if (isNext) Box(Modifier.size(92.dp).clip(CircleShape).border(6.dp, color.copy(alpha = 0.25f), CircleShape))
            RoundButton(onClick, size = 72.dp, color = face, lip = faceLip, shape = CircleShape) {
                when {
                    done && best >= 95 -> Art("👑", 40.dp)
                    done -> AppIcon(R.drawable.ic_check, Color.White, 38.dp)
                    isNext -> AppIcon(R.drawable.ic_star, Color.White, 38.dp)
                    else -> Text("${lesson.index + 1}", color = p.subtle, style = MaterialTheme.typography.headlineSmall)
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(lesson.title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
        if (done) Text("Best $best%", style = MaterialTheme.typography.labelSmall, color = p.subtle)
    }
}

@Composable
private fun RoleplayNode(vm: MainViewModel, id: String, stars: Int, modifier: Modifier) {
    val course by vm.course.collectAsStateWithLifecycle()
    val rp = course?.roleplay(id) ?: return
    Column(modifier.padding(vertical = 6.dp).width(170.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        RoundButton({ vm.startRoleplay(id) }, size = 72.dp, color = Brand.Purple, lip = Brand.PurpleLip) {
            Art("🎭", 44.dp)
        }
        Spacer(Modifier.height(2.dp))
        Text(rp.title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
        Text(
            if (stars > 0) "★".repeat(stars) + "☆".repeat(3 - stars) else "Speak it out",
            style = MaterialTheme.typography.labelMedium, color = if (stars > 0) Brand.GoldLip else Brand.PurpleLip,
            fontFamily = null,
        )
    }
}

@Composable
private fun LessonDialog(vm: MainViewModel, course: Course, lessonId: String, progress: Progress, onDismiss: () -> Unit) {
    val lesson = course.lesson(lessonId) ?: return
    val items = lesson.itemIds.mapNotNull { course.item(it) }
    val done = progress.lessonDone(lessonId)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(lesson.title, style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items.forEach { Art(it.pic.ifEmpty { "💬" }, 40.dp) }
                }
                Spacer(Modifier.height(10.dp))
                Text("${items.size} phrases · about 4 minutes", style = MaterialTheme.typography.labelLarge)
                lesson.tip?.let {
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Art("💡", 22.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(10.dp))
                items.forEach { Text("• ${it.en}", style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle) }
            }
        },
        confirmButton = {
            PushButton(if (done) "Practise again" else "Start", { onDismiss(); vm.startLesson(lessonId) }, Modifier.width(170.dp))
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

// ------------------------------------------------------------------------------------------ Practice
@Composable
fun PracticeTab(vm: MainViewModel, course: Course) {
    val progress by vm.progress.collectAsStateWithLifecycle()
    val zen by vm.zen.collectAsStateWithLifecycle()
    val today = vm.today()
    val due = progress.dueItems(today).size
    val weak = progress.weakItems(50).size
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { HomeHeader(vm) }
        item { SectionTitle("Practice") }
        if (zen.enabled) {
            item {
                Card3D(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), onClick = { vm.startZenReview() }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art("🧘", 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            val daily = vm.settings.collectAsStateWithLifecycle().value.dailyGoal
                            val lock = com.ekarthikp.taipeitalk.zen.ZenManager.fmt(zen.lockMinute(daily))
                            Text(if (zen.goalMet(daily)) "Push tonight's lock later" else "Beat the $lock lock", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (zen.goalMet(daily)) "Apps open until $lock. Each careful lesson adds about ${zen.lessonMinutes} min."
                                else "Today's lessons: ${zen.earnedXp}/$daily careful XP. Finish them and every lesson buys more time.",
                                style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle,
                            )
                        }
                        AppIcon(R.drawable.ic_chevron, LocalPalette.current.subtle)
                    }
                }
            }
        }
        val cards: List<Pair<Triple<String, String, String>, () -> Unit>> = listOf(
            Triple("🔁", "Review", if (due > 0) "$due phrases due" else "Keep phrases fresh") to { vm.startReview() },
            Triple("💪", "Weak phrases", if (weak > 0) "$weak to fix" else "None yet") to { vm.startWeak() },
            Triple("👂", "Listening drill", "Natural speed, no text") to { vm.startListening() },
            Triple("🎭", "Roleplays", "Her family, shops, taxis") to { vm.go(Screen.Roleplays) },
            Triple("🎵", "Tone Lab", "See your pitch line") to { vm.openToneLab() },
            Triple("🎧", "Audio coach", "Hands-free, screen off") to { vm.go(Screen.Coach) },
            Triple("🔤", "Sounds", "Tones & tricky sounds") to { vm.go(Screen.Sounds) },
            Triple("🏮", "Culture tips", "Meeting her family") to { vm.go(Screen.Culture) },
        )
        cards.chunked(2).forEach { row ->
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    row.forEach { (t, action) ->
                        Card3D(Modifier.weight(1f).padding(4.dp).heightIn(min = 140.dp), onClick = action) {
                            Art(t.first, 48.dp)
                            Spacer(Modifier.height(8.dp))
                            Text(t.second, style = MaterialTheme.typography.titleMedium)
                            Text(t.third, style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle)
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Art("💡", 24.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Say every answer out loud, even in tap exercises. Your mouth learns faster than your eyes.",
                    style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle,
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Phrases
private fun plainPinyin(item: Item): String =
    item.phrase.syllables.joinToString("") { Pinyin.split(it).base.replace('ü', 'v') }

@Composable
fun PhrasesTab(vm: MainViewModel, course: Course) {
    val progress by vm.progress.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    val q = query.trim().lowercase()
    val results = remember(q, filter, progress.favorites) {
        course.itemList.filter { item ->
            val unit = course.unit(item.unitId)
            val trackOk = when (filter) {
                "fav" -> item.id in progress.favorites
                "all" -> true
                else -> unit?.track == filter
            }
            val qOk = q.isEmpty() || item.en.lowercase().contains(q) ||
                plainPinyin(item).contains(q.replace(" ", "").replace('ü', 'v')) ||
                item.phrase.pinyin.lowercase().contains(q) || item.phrase.text.contains(query.trim())
            trackOk && qOk
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
                Text("Phrasebook", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Search English or pinyin — toilet, xiexie…") },
                    leadingIcon = { AppIcon(R.drawable.ic_search, LocalPalette.current.subtle) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { AppIcon(R.drawable.ic_close, LocalPalette.current.subtle) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    shape = RoundedCornerShape(16.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("all" to "All", "family" to "Her family", "taipei" to "Taipei", "basics" to "Basics", "fav" to "Saved").forEach { (k, label) ->
                        FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(label, fontWeight = FontWeight.Bold) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Card3D(Modifier.weight(1f), onClick = { vm.go(Screen.Culture) }, padding = PaddingValues(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Art("🏮", 32.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Culture tips", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    Card3D(Modifier.weight(1f), onClick = { vm.go(Screen.Hokkien) }, padding = PaddingValues(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Art("👵", 32.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Taiwanese", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
        if (results.isEmpty()) {
            item {
                Text(
                    if (filter == "fav") "Tap the bookmark on any phrase to save it here." else "No phrases match \"$query\".",
                    modifier = Modifier.padding(24.dp), color = LocalPalette.current.subtle,
                )
            }
        }
        var lastUnit = ""
        var headers = 0
        results.forEach { entry ->
            if (q.isEmpty() && entry.unitId != lastUnit) {
                lastUnit = entry.unitId
                val u = course.unit(entry.unitId)
                item(key = "h_" + entry.unitId + "_" + headers++) { SectionTitle(u?.let { "Unit ${it.index + 1} · ${it.title}" } ?: "") }
            }
            item(key = entry.id) { PhraseRow(vm, entry, settings, entry.id in progress.favorites) }
        }
    }
}

@Composable
fun PhraseRow(vm: MainViewModel, item: Item, settings: Settings, fav: Boolean, strength: Float? = null) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().clickable { vm.playItem(item.id) }.padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(p.muted), contentAlignment = Alignment.Center) {
            Art(item.pic.ifEmpty { "💬" }, 38.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (settings.showChars) Text(item.phrase.text, style = MaterialTheme.typography.titleMedium.copy(fontFamily = null))
            PinyinText(item.phrase, MaterialTheme.typography.titleMedium)
            Text(item.en, style = MaterialTheme.typography.bodyMedium, color = p.subtle)
            if (strength != null) {
                Spacer(Modifier.height(4.dp))
                ProgressTrack(strength, Modifier.width(90.dp), Brand.Green, 6.dp)
            }
        }
        IconButton(onClick = { vm.playItem(item.id, slow = true) }) { Art("🐢", 26.dp) }
        IconButton(onClick = { vm.go(Screen.ShowCard(item.id)) }) { AppIcon(R.drawable.ic_expand, Brand.Blue, 22.dp) }
        IconButton(onClick = { vm.toggleFavorite(item.id) }) {
            AppIcon(if (fav) R.drawable.ic_bookmark else R.drawable.ic_bookmark_off, if (fav) Brand.Gold else p.subtle, 24.dp)
        }
    }
}

// ------------------------------------------------------------------------------------------ Me
@Composable
fun MeTab(vm: MainViewModel, course: Course) {
    val p by vm.progress.collectAsStateWithLifecycle()
    val zenState by vm.zen.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val today = vm.today()
    var crash by remember { mutableStateOf(CrashLog.read(ctx)) }
    var showCrash by remember { mutableStateOf(false) }
    val pal = LocalPalette.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { HomeHeader(vm) }
        item {
            val lvl = p.level
            val from = Progress.xpForLevel(lvl)
            val to = Progress.xpForLevel(lvl + 1)
            Card3D(Modifier.fillMaxWidth().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Art("🐻", 64.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Level $lvl", style = MaterialTheme.typography.headlineSmall)
                        Text("${p.xpTotal} XP · ${to - p.xpTotal} to level ${lvl + 1}", style = MaterialTheme.typography.bodySmall, color = pal.subtle)
                        Spacer(Modifier.height(6.dp))
                        ProgressTrack((p.xpTotal - from).toFloat() / (to - from).coerceAtLeast(1), Modifier.fillMaxWidth(), Brand.Gold, 12.dp)
                    }
                }
            }
        }
        item { SectionTitle("Statistics") }
        item {
            val stats = listOf(
                Triple("🔥", "${p.currentStreak(today)}", "Day streak · best ${p.bestStreak}"),
                Triple("📚", "${p.learnedCount}", "Phrases learned"),
                Triple("🏅", "${p.masteredCount}", "Mastered"),
                Triple("🎤", if (p.speakCount == 0) "–" else "${(p.speakAverage * 100).toInt()}%", "Speaking score"),
                Triple("🧘", "${zenState.daysGoalMet}", "Days lessons done"),
                Triple("🎭", "${p.roleplays.size}/${course.roleplays.size}", "Roleplays done"),
            )
            Column(Modifier.padding(horizontal = 10.dp)) {
                stats.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { (e, v, label) ->
                            Card3D(Modifier.weight(1f).padding(4.dp), padding = PaddingValues(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Art(e, 34.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(v, style = MaterialTheme.typography.titleLarge)
                                        Text(label, style = MaterialTheme.typography.labelSmall, color = pal.subtle, maxLines = 2)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item { WeekChart(p, today) }
        item { SectionTitle("Achievements") }
        item {
            Column(Modifier.padding(horizontal = 10.dp)) {
                Achievements.ALL.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { a ->
                            val got = a.id in p.achievements
                            Card3D(Modifier.weight(1f).padding(4.dp), padding = PaddingValues(10.dp), fill = if (got) null else pal.muted) {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Art(a.emoji, 46.dp)
                                        if (!got) Box(Modifier.size(48.dp).background(pal.muted.copy(alpha = 0.65f)))
                                        if (!got) AppIcon(R.drawable.ic_lock, pal.subtle, 20.dp)
                                    }
                                    Text(a.title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
                                    Text(a.description, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, color = pal.subtle, maxLines = 3)
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        item { SectionTitle("More") }
        item {
            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PushButton("Zen Mode", { vm.go(Screen.Zen) }, Modifier.fillMaxWidth(), BtnStyle.Secondary, art = "🧘")
                PushButton("Settings", { vm.go(Screen.Settings) }, Modifier.fillMaxWidth(), BtnStyle.Secondary, art = "⚙️")
                if (crash != null) {
                    PushButton("View crash report", { showCrash = true }, Modifier.fillMaxWidth(), BtnStyle.Secondary, art = "🐞")
                }
            }
        }
    }
    val c = crash
    if (showCrash && c != null) {
        AlertDialog(
            onDismissRequest = { showCrash = false },
            title = { Text("Crash report") },
            text = { Text(c.take(4000), modifier = Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, c)
                    ctx.startActivity(Intent.createChooser(send, "Share crash report"))
                }) { Text("Share") }
            },
            dismissButton = {
                TextButton(onClick = { CrashLog.clear(ctx); crash = null; showCrash = false }) { Text("Clear") }
            },
        )
    }
}

@Composable
private fun WeekChart(p: Progress, today: Long) {
    val days = (6 downTo 0).map { today - it }
    val values = days.map { p.xpOn(it) }
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(10)
    val pal = LocalPalette.current
    Card3D(Modifier.fillMaxWidth().padding(14.dp)) {
        Text("XP this week", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(130.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceEvenly) {
            days.forEachIndexed { i, d ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom, modifier = Modifier.weight(1f)) {
                    if (values[i] > 0) Text("${values[i]}", style = MaterialTheme.typography.labelSmall, color = pal.subtle)
                    Box(
                        Modifier.width(24.dp).height((90f * values[i] / max).coerceAtLeast(4f).dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (d == today) Brand.Gold else Brand.Blue.copy(alpha = if (values[i] > 0) 0.85f else 0.25f)),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        LocalDate.ofEpochDay(d).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(2),
                        style = MaterialTheme.typography.labelSmall, fontWeight = if (d == today) FontWeight.ExtraBold else FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** Strength bar helper used by unit phrase lists. */
fun itemStrength(p: Progress, id: String, today: Long): Float? = p.items[id]?.let { Srs.strength(it, today) }
