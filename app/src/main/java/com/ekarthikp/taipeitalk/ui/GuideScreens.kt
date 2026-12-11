@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.ekarthikp.taipeitalk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.Screen
import com.ekarthikp.taipeitalk.core.Course

@Composable
fun SoundsScreen(vm: MainViewModel, course: Course) {
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Sounds of Mandarin", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                Text(
                    "Mandarin has four tones plus a light neutral one. Same syllable, different melody, different word. Tap anything to hear it.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SectionTitle("The tones", Modifier.padding(0.dp))
            }
            items(course.tones) { t ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { vm.play(t.ch) },
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ToneCurve(t.tone, Modifier.width(48.dp).height(30.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${t.py}  ·  ${t.name}", style = MaterialTheme.typography.titleMedium, color = ToneColors.of(t.tone))
                            Text(t.tip, style = MaterialTheme.typography.bodySmall)
                        }
                        AppIcon(com.ekarthikp.taipeitalk.R.drawable.ic_volume, Brand.Blue, 26.dp)
                    }
                }
            }
            item { SectionTitle("When tones change", Modifier.padding(0.dp)) }
            items(course.sandhi) { r ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text(r.title, style = MaterialTheme.typography.titleMedium)
                        Text(r.body, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            r.examples.forEach { ex ->
                                AssistChip(onClick = { vm.play(ex[0]) }, label = { Text("${ex[1]} → ${ex[2]}") })
                            }
                        }
                    }
                }
            }
            item { SectionTitle("Tricky sounds", Modifier.padding(0.dp)) }
            items(course.sounds) { g ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text(g.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(g.body, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            g.words.forEach { w -> AssistChip(onClick = { vm.play(w.ch) }, label = { Text("🔊 ${w.py}") }) }
                        }
                    }
                }
            }
            item {
                SectionTitle("How Taiwan sounds", Modifier.padding(0.dp))
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        course.accent.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp)) }
                    }
                }
                SectionTitle("Funny tone mistakes", Modifier.padding(0.dp))
            }
            items(course.funny) { f ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { vm.play(f.a) }) {
                            Text(f.apy, style = MaterialTheme.typography.titleMedium)
                            Text(f.aen, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("≠", fontSize = 26.sp, modifier = Modifier.padding(horizontal = 10.dp))
                        Column(Modifier.weight(1f).clickable { vm.play(f.b) }) {
                            Text(f.bpy, style = MaterialTheme.typography.titleMedium)
                            Text(f.ben, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                Button(onClick = { vm.openToneLab() }, modifier = Modifier.fillMaxWidth()) { Text("🎵 Practise tones in the Tone Lab") }
            }
        }
    }
}

@Composable
fun CultureScreen(vm: MainViewModel, course: Course) {
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Culture tips", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                SceneImage("family", Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(20.dp)))
                Spacer(Modifier.height(8.dp))
            }
            items(course.culture) { tip ->
                Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.padding(14.dp)) {
                        Art(tip.pic, 40.dp, Modifier.padding(end = 10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tip.title, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(2.dp))
                            Text(tip.body, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HokkienScreen(vm: MainViewModel, course: Course) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Taiwanese for grandparents", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "Many older Taiwanese speak Taiwanese Hokkien (台語). Phone voices can't speak it, so each word has a " +
                            "\"say it like\" spelling. Best of all: ask her to say them and copy her — she'll love it.",
                        modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            items(course.hokkien) { w ->
                Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Say it like: ${w.sound}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                        Text(w.en, style = MaterialTheme.typography.titleMedium)
                        Text(
                            (if (settings.showChars) w.text + "  ·  " else "") + w.roman,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (w.note.isNotEmpty()) Text(w.note, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
fun UnitPhrasesScreen(vm: MainViewModel, course: Course, unitId: String) {
    val unit = course.unit(unitId) ?: return
    val progress by vm.progress.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val today = vm.today()
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(unit.title, { vm.back() })
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                SceneImage(unit.scene, Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(20.dp)))
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { vm.startUnitPractice(unit.id) }, modifier = Modifier.weight(1f)) { Text("🔁 Practise") }
                    Button(onClick = { vm.startCoach(unit.lessons.flatMap { it.itemIds }, true) }, modifier = Modifier.weight(1f)) { Text("🎧 Listen hands-free") }
                }
            }
            unit.lessons.forEach { lesson ->
                item(key = "t_" + lesson.id) { SectionTitle(lesson.title) }
                lesson.tip?.let { tip ->
                    item(key = "tip_" + lesson.id) {
                        Text(
                            "💡 $tip", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
                lesson.itemIds.mapNotNull { course.item(it) }.forEach { entry ->
                    item(key = entry.id) { PhraseRow(vm, entry, settings, entry.id in progress.favorites, itemStrength(progress, entry.id, today)) }
                }
            }
        }
    }
}

/** Big text to show someone (a taxi driver, a shop assistant). */
@Composable
fun ShowCardScreen(vm: MainViewModel, course: Course, itemId: String) {
    val item = course.item(itemId) ?: return
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    Column(Modifier.fillMaxSize().background(Color.White)) {
        ScreenTopBar("Show this", { vm.back() })
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(item.phrase.text, fontSize = 64.sp, lineHeight = 76.sp, textAlign = TextAlign.Center, color = Color.Black, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            PinyinText(item.phrase, MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(item.en, style = MaterialTheme.typography.titleLarge, color = Color.DarkGray, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) }, size = 80.dp)
            Spacer(Modifier.height(12.dp))
            Text("Turn the screen towards them, or play it out loud.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
        Button(onClick = { vm.go(Screen.UnitPhrases(item.unitId)) }, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("More phrases like this")
        }
    }
}
