@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.ekarthikp.taipeitalk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.ToneLabUi
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.core.ExerciseGenerator
import com.ekarthikp.taipeitalk.core.Pinyin
import com.ekarthikp.taipeitalk.core.ToneAnalyzer
import kotlin.random.Random

@Composable
fun ToneLabScreen(vm: MainViewModel, course: Course) {
    val ui by vm.tone.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val target = ui.target
    val fromLessons = remember(progress.items.size) {
        val known = progress.items.filter { it.value.seen > 0 }.keys
        ExerciseGenerator(course, Random(progress.items.size)).toneDrillItems(known, 14)
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Tone Lab", { vm.back() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (ui.calStep > 0) {
                CalibrationCard(vm, ui)
                Spacer(Modifier.height(12.dp))
            } else if (settings.calibration == null) {
                Card3D(Modifier.fillMaxWidth(), fill = if (LocalPalette.current.dark) null else Brand.SelBg, padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art("🎚️", 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Tune it to your voice", style = MaterialTheme.typography.titleMedium)
                            Text("20 seconds: one high note, one low note, so the checker knows your range.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    PushButton("Calibrate", { vm.calibrateStep() }, Modifier.fillMaxWidth(), BtnStyle.Blue, height = 44.dp)
                }
                Spacer(Modifier.height(12.dp))
            }
            if (target != null) {
                Card3D(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (settings.showChars) Text(target.ch, style = BigChinese)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            target.syllables.forEach { syl ->
                                Text(syl, style = MaterialTheme.typography.headlineMedium, color = ToneColors.of(Pinyin.tone(syl)))
                            }
                        }
                        Text(target.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pinyin.surfaceTones(target.tones).forEach { t -> ToneCurve(t) }
                        }
                        Spacer(Modifier.height(10.dp))
                        SoundPair({ vm.play(target.ch) }, { vm.play(target.ch, slow = true) }, size = 60.dp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                PitchChart(ui)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    MicButton(
                        onClick = { if (ui.recording) vm.stopToneRecording() else vm.recordTone() },
                        listening = ui.recording && ui.calStep == 0, level = 0.4f, size = 76.dp,
                    )
                }
                Text(
                    if (ui.recording) "Recording… say it, then pause" else "Tap the mic and say it once",
                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ui.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text("🤔 $it", style = MaterialTheme.typography.bodyMedium)
                }
                ToneVerdicts(ui)
            }
            SectionTitle("The four tones", Modifier.padding(0.dp))
            course.toneSets.forEach { set ->
                Text(set.subtitle.ifEmpty { set.title }, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    set.words.forEach { w ->
                        AssistChip(onClick = { vm.setToneTarget(vm.toneTargetFor(w.ch, w.py, w.py)) }, label = { Text("${w.ch} ${w.py}") })
                    }
                }
            }
            SectionTitle("Don't mix these up", Modifier.padding(0.dp))
            course.funny.forEach { f ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { vm.setToneTarget(vm.toneTargetFor(f.a, f.apy, f.aen)) }, label = { Text("${f.apy} · ${f.aen}") })
                    AssistChip(onClick = { vm.setToneTarget(vm.toneTargetFor(f.b, f.bpy, f.ben)) }, label = { Text("${f.bpy} · ${f.ben}") })
                }
            }
            if (fromLessons.isNotEmpty()) {
                SectionTitle("From your lessons", Modifier.padding(0.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fromLessons.forEach { item ->
                        AssistChip(onClick = { vm.setToneTarget(vm.toneTargetFor(item)) }, label = { Text("${item.phrase.pinyin} · ${item.en}") })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (settings.calibration != null && ui.calStep == 0) {
                TextButton(onClick = { vm.calibrateStep() }) { Text("🎚️ Recalibrate my voice range") }
            }
            Text(
                "How it works: the app tracks the pitch of your voice and compares its shape with each tone. " +
                    "Tones are about the shape of the melody, not how high your voice is.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun CalibrationCard(vm: MainViewModel, ui: ToneLabUi) {
    Card3D(Modifier.fillMaxWidth(), fill = if (LocalPalette.current.dark) null else Brand.GoodBg) {
        Column {
            Text("Step ${ui.calStep} of 2", style = MaterialTheme.typography.labelLarge)
            if (ui.calStep == 1) {
                Text("Say “mā” on a high, steady note — like singing “laaa” for one second.", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { vm.play("媽") }) { Text("🔊 Hear 媽 mā") }
            } else {
                Text("Now say “mǎ” low and relaxed, as low as is comfortable.", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { vm.play("馬") }) { Text("🔊 Hear 馬 mǎ") }
            }
            ui.error?.let { Text("🤔 $it", style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PushButton(
                    if (ui.recording) "Listening…" else "Record", { vm.calibrateStep() }, Modifier.weight(1f),
                    enabled = !ui.recording, height = 44.dp, icon = com.ekarthikp.taipeitalk.R.drawable.ic_mic,
                )
                PushButton("Cancel", { vm.cancelCalibration() }, Modifier.weight(1f), BtnStyle.Secondary, height = 44.dp)
            }
        }
    }
}

@Composable
private fun PitchChart(ui: ToneLabUi) {
    val analysis = ui.analysis
    val target = ui.target
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val userColor = Brand.Blue
    val targetColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val good = Brand.Good
    val bad = Brand.Bad
    Card3D(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
        Canvas(Modifier.fillMaxWidth().height(170.dp)) {
            val w = size.width
            val h = size.height
            fun yOf(level: Float) = h - ((level.coerceIn(0f, 6f) - 0.5f) / 5f) * h
            for (lv in 1..5) {
                drawLine(gridColor, Offset(0f, yOf(lv.toFloat())), Offset(w, yOf(lv.toFloat())), strokeWidth = 1f)
            }
            val levels: List<Float> = analysis?.frameLevels?.toList() ?: ui.live
            val start = analysis?.voicedStart ?: levels.indexOfFirst { !it.isNaN() }.coerceAtLeast(0)
            val end = analysis?.voicedEnd ?: levels.indexOfLast { !it.isNaN() }.coerceAtLeast(0)
            val span = (end - start).coerceAtLeast(1)
            val pad = span * 0.08f
            val x0 = start - pad
            val x1 = end + pad
            fun xOf(frame: Float) = ((frame - x0) / (x1 - x0)) * w
            // target shapes
            if (target != null) {
                val surface = Pinyin.surfaceTones(target.tones)
                val n = surface.size
                surface.forEachIndexed { i, tone ->
                    val seg = analysis?.syllables?.getOrNull(i)
                    val a = if (seg != null && seg.startFrame >= 0) seg.startFrame.toFloat() else start + span * i / n.toFloat()
                    val b = if (seg != null && seg.endFrame >= 0) seg.endFrame.toFloat() else start + span * (i + 1) / n.toFloat()
                    val pts = ToneAnalyzer.target(tone)
                    val p = Path()
                    pts.forEachIndexed { k, lv ->
                        val x = xOf(a + (b - a) * k / (pts.size - 1f))
                        if (k == 0) p.moveTo(x, yOf(lv)) else p.lineTo(x, yOf(lv))
                    }
                    drawPath(p, targetColor, style = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.cornerPathEffect(20f)))
                }
            }
            // user's pitch
            var prev: Offset? = null
            levels.forEachIndexed { f, lv ->
                if (lv.isNaN()) {
                    prev = null
                    return@forEachIndexed
                }
                val seg = analysis?.syllables?.firstOrNull { f in it.startFrame..it.endFrame }
                val color = when {
                    seg == null -> userColor
                    seg.expected == 5 -> userColor
                    seg.ok -> good
                    else -> bad
                }
                val pt = Offset(xOf(f.toFloat()), yOf(lv))
                val pv = prev
                if (pv != null) drawLine(color, pv, pt, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                else drawCircle(color, 2.dp.toPx(), pt)
                prev = pt
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("grey = target tone", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("your voice: green ok · red off", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ToneVerdicts(ui: ToneLabUi) {
    val a = ui.analysis ?: return
    val target = ui.target ?: return
    if (!a.heardAnything) return
    val syls = target.syllables
    Spacer(Modifier.height(10.dp))
    val score = a.score
    Card(
        colors = CardDefaults.cardColors(containerColor = if (score >= 0.999f) Brand.GoodBg else if (score >= 0.5f) Color(0xFFFFF0D6) else Brand.BadBg),
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                when {
                    a.graded.isEmpty() -> "Neutral tones only — just keep them light."
                    score >= 0.999f -> "🎯 Tones on target!"
                    score >= 0.5f -> "Almost — check the red one."
                    else -> "Not yet — listen to the slow version and copy the melody."
                },
                style = MaterialTheme.typography.titleMedium, color = Brand.Ink,
            )
            Spacer(Modifier.height(6.dp))
            a.syllables.forEach { s ->
                val label = syls.getOrNull(s.index) ?: ""
                val line = when {
                    s.expected == 5 -> "$label · neutral tone (any light pitch is fine)"
                    s.guessed == 0 -> "$label · couldn't hear this syllable clearly"
                    s.ok -> "✅ $label · ${Pinyin.TONE_NAMES[s.expected]}"
                    else -> "❌ $label · should be ${Pinyin.TONE_NAMES[s.expected]}, sounded ${Pinyin.TONE_NAMES[s.guessed]}"
                }
                Text(line, style = MaterialTheme.typography.bodyMedium, color = Brand.Ink)
            }
            if (Pinyin.hasThirdToneSandhi(target.tones)) {
                Spacer(Modifier.height(4.dp))
                Text("Two 3rd tones: the first one rises (like a 2nd tone).", style = MaterialTheme.typography.labelSmall, color = Brand.Ink)
            }
        }
    }
    Spacer(Modifier.width(1.dp))
}
