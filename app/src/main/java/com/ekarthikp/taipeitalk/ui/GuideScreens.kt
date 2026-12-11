@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.ekarthikp.taipeitalk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.ekarthikp.taipeitalk.R
import com.ekarthikp.taipeitalk.Screen
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.core.Phrase

/** Small tappable chip with a speaker, used for example words. */
@Composable
private fun SoundChip(text: String, onClick: () -> Unit) {
    Tile(Modifier.padding(vertical = 3.dp), onClick = onClick, shape = RoundedCornerShape(12.dp), padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_volume, Brand.Blue, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
fun SoundsScreen(vm: MainViewModel, course: Course) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Sounds of Mandarin", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                Text(
                    "Mandarin has four tones plus a light neutral one. Same syllable, different melody, different word. Tap anything to hear it.",
                    style = MaterialTheme.typography.bodyMedium, color = p.subtle,
                )
                SectionTitle("The tones", Modifier.padding(0.dp))
            }
            items(course.tones) { t ->
                Card3D(Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = { vm.play(t.ch) }, padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ToneCurve(t.tone, Modifier.width(48.dp).height(30.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${t.py}  ·  ${t.name}", style = MaterialTheme.typography.titleMedium, color = ToneColors.of(t.tone))
                            Text(t.tip, style = MaterialTheme.typography.bodySmall, color = p.subtle)
                        }
                        AppIcon(R.drawable.ic_volume, Brand.Blue, 26.dp)
                    }
                }
            }
            item { SectionTitle("When tones change", Modifier.padding(0.dp)) }
            items(course.sandhi) { r ->
                Card3D(Modifier.fillMaxWidth().padding(vertical = 4.dp), padding = PaddingValues(14.dp)) {
                    Text(r.title, style = MaterialTheme.typography.titleMedium)
                    Text(r.body, style = MaterialTheme.typography.bodySmall, color = p.subtle)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        r.examples.forEach { ex -> SoundChip("${ex[1]} → ${ex[2]}") { vm.play(ex[0]) } }
                    }
                }
            }
            item { SectionTitle("Tricky sounds", Modifier.padding(0.dp)) }
            items(course.sounds) { g ->
                Card3D(Modifier.fillMaxWidth().padding(vertical = 4.dp), padding = PaddingValues(14.dp)) {
                    Text(g.title, style = MaterialTheme.typography.titleMedium)
                    Text(g.body, style = MaterialTheme.typography.bodySmall, color = p.subtle)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        g.words.forEach { w -> SoundChip(w.py) { vm.play(w.ch) } }
                    }
                }
            }
            item {
                SectionTitle("How Taiwan sounds", Modifier.padding(0.dp))
                Card3D(Modifier.fillMaxWidth(), fill = if (p.dark) null else Brand.SelBg, padding = PaddingValues(14.dp)) {
                    course.accent.forEach { line ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Text("•", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
                            Text(line, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                SectionTitle("Funny tone mistakes", Modifier.padding(0.dp))
            }
            items(course.funny) { f ->
                Card3D(Modifier.fillMaxWidth().padding(vertical = 4.dp), padding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { vm.play(f.a) }) {
                            Text(f.apy, style = MaterialTheme.typography.titleMedium, color = Brand.BlueLip)
                            Text(f.aen, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("≠", fontSize = 26.sp, color = p.subtle, modifier = Modifier.padding(horizontal = 10.dp))
                        Column(Modifier.weight(1f).clickable { vm.play(f.b) }) {
                            Text(f.bpy, style = MaterialTheme.typography.titleMedium, color = Brand.Lantern)
                            Text(f.ben, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(16.dp))
                PushButton("Practise in the Tone Lab", { vm.openToneLab() }, Modifier.fillMaxWidth(), BtnStyle.Blue, art = "🎵")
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
                Spacer(Modifier.height(10.dp))
            }
            items(course.culture) { tip ->
                Card3D(Modifier.fillMaxWidth().padding(vertical = 5.dp), padding = PaddingValues(14.dp)) {
                    Row {
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(LocalPalette.current.muted),
                            contentAlignment = Alignment.Center,
                        ) { Art(tip.pic, 38.dp) }
                        Spacer(Modifier.width(12.dp))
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
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Taiwanese for grandparents", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                Card3D(Modifier.fillMaxWidth(), fill = if (p.dark) null else Brand.SelBg, padding = PaddingValues(14.dp)) {
                    Row {
                        Art("👵", 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Many older Taiwanese speak Taiwanese Hokkien (台語). Phone voices can't speak it, so each word has a " +
                                "\"say it like\" spelling. Best of all: ask her to say them and copy her — she'll love it.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            items(course.hokkien) { w ->
                Card3D(Modifier.fillMaxWidth().padding(vertical = 5.dp), padding = PaddingValues(14.dp)) {
                    Text(w.en, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Say it like: ${w.sound}", style = MaterialTheme.typography.titleLarge, color = Brand.Lantern,
                    )
                    Text(
                        (if (settings.showChars) w.text + "  ·  " else "") + w.roman,
                        style = MaterialTheme.typography.bodySmall, color = p.subtle,
                    )
                    if (w.note.isNotEmpty()) Text(w.note, style = MaterialTheme.typography.bodySmall)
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
                    PushButton("Practise", { vm.startUnitPractice(unit.id) }, Modifier.weight(1f), art = "🔁")
                    PushButton(
                        "Hands-free", { vm.startCoach(unit.lessons.flatMap { it.itemIds }, true) }, Modifier.weight(1f),
                        BtnStyle.Blue, art = "🎧",
                    )
                }
            }
            unit.lessons.forEach { lesson ->
                item(key = "t_" + lesson.id) { SectionTitle(lesson.title) }
                lesson.tip?.let { tip ->
                    item(key = "tip_" + lesson.id) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
                            Art("💡", 18.dp, Modifier.padding(end = 6.dp, top = 1.dp))
                            Text(tip, style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle)
                        }
                    }
                }
                lesson.itemIds.mapNotNull { course.item(it) }.forEach { entry ->
                    item(key = entry.id) { PhraseRow(vm, entry, settings, entry.id in progress.favorites, itemStrength(progress, entry.id, today)) }
                }
            }
        }
    }
}

/**
 * Splits a phrase into balanced lines for the big "show this" text, breaking only between words.
 * Short phrases stay on one line.
 */
fun showCardLines(phrase: Phrase, maxPerLine: Int = 8): List<String> {
    val text = phrase.text
    val n = text.codePointCount(0, text.length)
    if (n <= maxPerLine) return listOf(text)
    val lineCount = (n + maxPerLine - 1) / maxPerLine
    val target = (n + lineCount - 1) / lineCount
    val lines = mutableListOf<String>()
    val cur = StringBuilder()
    for (tok in phrase.tokens) {
        val len = tok.chars.codePointCount(0, tok.chars.length)
        val curLen = cur.codePointCount(0, cur.length)
        if (cur.isNotEmpty() && !tok.isPunct && curLen + len > target) {
            lines += cur.toString()
            cur.setLength(0)
        }
        cur.append(tok.chars)
    }
    if (cur.isNotEmpty()) lines += cur.toString()
    return lines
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
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val lines = showCardLines(item.phrase)
                val longest = lines.maxOf { it.codePointCount(0, it.length) }.coerceAtLeast(1)
                val size = (maxWidth.value / longest * 0.92f).coerceIn(30f, 76f)
                Text(
                    lines.joinToString("\n"), fontSize = size.sp, lineHeight = (size * 1.25f).sp, textAlign = TextAlign.Center,
                    color = Color.Black, fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(18.dp))
            PinyinText(item.phrase, MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(item.en, style = MaterialTheme.typography.titleLarge, color = Color.DarkGray, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            SoundPair({ vm.playItem(item.id) }, { vm.playItem(item.id, slow = true) }, size = 80.dp)
            Spacer(Modifier.height(12.dp))
            Text("Turn the screen towards them, or play it out loud.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
        PushButton(
            "More phrases like this", { vm.go(Screen.UnitPhrases(item.unitId)) },
            Modifier.fillMaxWidth().padding(16.dp), BtnStyle.Secondary,
        )
    }
}
