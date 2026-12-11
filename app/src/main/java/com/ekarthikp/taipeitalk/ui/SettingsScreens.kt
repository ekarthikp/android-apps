@file:OptIn(ExperimentalMaterial3Api::class)

package com.ekarthikp.taipeitalk.ui

import android.Manifest
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.BuildInfo
import com.ekarthikp.taipeitalk.Graph
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.Screen
import com.ekarthikp.taipeitalk.audio.Speaker
import com.ekarthikp.taipeitalk.coach.CoachService
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.data.Settings
import com.ekarthikp.taipeitalk.notify.Reminders
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun updateSettings(f: (Settings) -> Settings) = Graph.settings.update(f)

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private val prettyDate = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.getDefault())

private fun pickDate(ctx: android.content.Context, current: LocalDate?, onPicked: (LocalDate) -> Unit) {
    val d = current ?: LocalDate.now()
    DatePickerDialog(ctx, { _, y, m, day -> onPicked(LocalDate.of(y, m + 1, day)) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
}

@Composable
private fun DateRow(art: String, label: String, date: LocalDate?, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(art, 30.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = p.subtle)
            Text(date?.format(prettyDate) ?: "Tap to set", style = MaterialTheme.typography.titleMedium)
        }
        Text("Change", style = MaterialTheme.typography.labelLarge, color = Brand.BlueLip)
    }
}

/** Arrival and return dates in one card. */
@Composable
fun TripDatesCard(s: Settings, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    Card3D(modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        DateRow("✈️", "Arrive in Taipei", s.trip) { pickDate(ctx, s.trip) { d -> updateSettings { it.copy(tripDate = d.toString()) } } }
        HorizontalDivider(color = LocalPalette.current.cardBorder, thickness = 2.dp)
        DateRow("🏠", "Fly home", s.tripLast) { pickDate(ctx, s.tripLast ?: s.trip) { d -> updateSettings { it.copy(tripEnd = d.toString()) } } }
    }
}

/** Four equal tiles for the daily XP goal. */
@Composable
fun GoalPicker(current: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(20 to "Easy", 30 to "Regular", 50 to "Serious", 80 to "Intense").forEach { (xp, label) ->
            val on = current == xp
            Tile(
                Modifier.weight(1f), if (on) Choice.SELECTED else Choice.IDLE,
                {
                    if (xp < current && Graph.zen.settingsLocked()) {
                        Toast.makeText(ctx, "Zen strict mode: lowering your goal needs a change request on the Zen screen.", Toast.LENGTH_LONG).show()
                    } else {
                        updateSettings { it.copy(dailyGoal = xp) }
                    }
                },
                RoundedCornerShape(14.dp), PaddingValues(horizontal = 4.dp, vertical = 10.dp),
            ) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, style = MaterialTheme.typography.titleSmall, color = if (on) Brand.BlueLip else p.text, maxLines = 1)
                    Text("$xp XP", style = MaterialTheme.typography.labelMedium, color = p.subtle, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val tts by vm.ttsStatus.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val speaker = vm.speaker
    var confirmReset by remember { mutableStateOf(false) }
    var voicesVersion by remember { mutableIntStateOf(0) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Settings", { vm.back() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionTitle("Trip")
            TripDatesCard(s, Modifier.padding(horizontal = 16.dp))
            SectionTitle("Daily goal")
            GoalPicker(s.dailyGoal, Modifier.padding(horizontal = 16.dp))

            SectionTitle("Display")
            SwitchRow("Show pinyin", "Letters with tone marks under each phrase", s.showPinyin) { v -> updateSettings { it.copy(showPinyin = v) } }
            SwitchRow("Show Chinese characters", "Off by default — this course is about speaking", s.showChars) { v -> updateSettings { it.copy(showChars = v) } }
            SwitchRow("Hide text while listening", "Train your ears: the words appear after you answer", s.hideTextWhileListening) { v -> updateSettings { it.copy(hideTextWhileListening = v) } }
            SwitchRow("Play audio automatically", null, s.autoplay) { v -> updateSettings { it.copy(autoplay = v) } }
            SwitchRow("Sound effects", null, s.sounds) { v -> updateSettings { it.copy(sounds = v) } }

            SectionTitle("Voice")
            Text(
                when (tts) {
                    Speaker.Status.READY -> if (speaker.mainlandFallback) "Using a mainland Chinese voice. For Taiwan pronunciation, install Chinese (Taiwan) below." else "Taiwan Mandarin voice ready ✓"
                    Speaker.Status.LOADING -> "Loading voice…"
                    Speaker.Status.MISSING_DATA -> "The Chinese voice isn't downloaded yet. Tap Install voice."
                    Speaker.Status.NO_CHINESE -> "This voice engine has no Chinese. Choose Google below or install \"Speech Services by Google\"."
                    Speaker.Status.NO_ENGINE -> "No text-to-speech engine found. Install \"Speech Services by Google\" from the Play Store."
                },
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Speed", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(70.dp))
                    Slider(value = s.speechRate, onValueChange = { v -> updateSettings { it.copy(speechRate = v) } }, valueRange = 0.6f..1.2f, modifier = Modifier.weight(1f), colors = appSliderColors())
                    Text("${(s.speechRate * 100).toInt()}%", modifier = Modifier.width(52.dp), textAlign = TextAlign.End)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.play("你好，很高興認識你") }) { Text("🔊 Test voice") }
                    OutlinedButton(onClick = { try { ctx.startActivity(speaker.installVoiceIntent()) } catch (_: Exception) { try { ctx.startActivity(speaker.ttsSettingsIntent()) } catch (_: Exception) {} } }) { Text("Install voice") }
                }
                TextButton(onClick = { try { ctx.startActivity(speaker.ttsSettingsIntent()) } catch (_: Exception) {} }) { Text("Open text-to-speech settings") }
                val engines = remember(tts) { speaker.installedEngines() }
                if (engines.size > 1) {
                    Text("Voice engine", style = MaterialTheme.typography.titleSmall)
                    engines.forEach { pkg ->
                        Row(Modifier.fillMaxWidth().clickable {
                            updateSettings { it.copy(ttsEngine = pkg, voiceName = "") }
                            speaker.restart()
                        }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = speaker.engine == pkg, onClick = null)
                            Text(
                                when (pkg) {
                                    "com.google.android.tts" -> "Google (recommended)"
                                    "com.samsung.SMT" -> "Samsung"
                                    else -> pkg
                                },
                            )
                        }
                    }
                }
                val voices = remember(tts, voicesVersion) { speaker.chineseVoices() }
                if (voices.size > 1) {
                    Spacer(Modifier.height(6.dp))
                    Text("Voice", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth().clickable { speaker.setVoice(""); voicesVersion++ }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = s.voiceName.isEmpty(), onClick = null)
                        Text("Default")
                    }
                    voices.forEach { v ->
                        Row(Modifier.fillMaxWidth().clickable { speaker.setVoice(v.name); voicesVersion++; vm.play("你好，謝謝") }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = s.voiceName == v.name, onClick = null)
                            Text("${v.locale.displayCountry.ifEmpty { v.locale.toLanguageTag() }} · ${v.name.substringAfterLast('-', v.name)}")
                        }
                    }
                }
            }

            SectionTitle("Speaking")
            SwitchRow("Speaking exercises", "Uses the microphone and Google speech recognition", s.speakingOn) { v -> updateSettings { it.copy(speakingOn = v) } }
            if (s.speakingPausedUntil > System.currentTimeMillis()) {
                TextButton(onClick = { updateSettings { it.copy(speakingPausedUntil = 0) } }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Speaking is paused for now — resume")
                }
            }
            val services = remember { vm.speechInput.services() }
            if (services.size > 1) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text("Speech recogniser", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth().clickable { updateSettings { it.copy(recognizer = "") } }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = s.recognizer.isEmpty(), onClick = null)
                        Text("Automatic (prefers Google)")
                    }
                    services.forEach { sv ->
                        val key = sv.component.flattenToString()
                        Row(Modifier.fillMaxWidth().clickable { updateSettings { it.copy(recognizer = key) } }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = s.recognizer == key, onClick = null)
                            Text(sv.label)
                        }
                    }
                }
            } else if (services.isEmpty()) {
                Text(
                    "No speech recogniser found. Install or update the Google app to practise speaking.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            TextButton(onClick = { vm.openToneLab() }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("🎚️ Tune tone checking to my voice (Tone Lab)") }

            SectionTitle("Reminders")
            SwitchRow("Daily reminder", "Only if you haven't studied that day", s.reminderOn) { v ->
                updateSettings { it.copy(reminderOn = v) }
                Reminders.schedule(ctx)
                if (v && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (s.reminderOn) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Time", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        updateSettings { it.copy(reminderHour = (it.reminderHour + 23) % 24) }
                        Reminders.schedule(ctx)
                    }) { Text("−1h") }
                    Text(String.format(Locale.US, "%02d:%02d", s.reminderHour, s.reminderMinute), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = {
                        updateSettings { it.copy(reminderHour = (it.reminderHour + 1) % 24) }
                        Reminders.schedule(ctx)
                    }) { Text("+1h") }
                    TextButton(onClick = {
                        updateSettings { it.copy(reminderMinute = (it.reminderMinute + 15) % 60) }
                        Reminders.schedule(ctx)
                    }) { Text("+15m") }
                }
            }

            SectionTitle("Audio coach")
            ChipChoices(
                listOf(0.75f to "Short pauses", 1f to "Normal", 1.4f to "Long pauses"), s.coachPause,
                { v -> updateSettings { it.copy(coachPause = v) } }, Modifier.padding(horizontal = 16.dp),
            )

            SectionTitle("Your data")
            TextButton(onClick = { confirmReset = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Reset all progress") }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(
                "Taipei Talk ${BuildInfo.version(ctx)} · Taiwan Mandarin for speaking and listening.\n" +
                    "Everything stays on your phone. Character readings from the pypinyin project (MIT licence).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset all progress?") },
            text = { Text("XP, streak, learned phrases and achievements will be erased. Settings and Zen Mode stay.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; vm.resetProgress() }) { Text("Reset") } },
            dismissButton = { Button(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun OnboardingScreen(vm: MainViewModel, course: Course) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var micOk by remember { mutableStateOf(vm.micGranted()) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micOk = it }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SceneImage("skyline", Modifier.fillMaxWidth().height(200.dp))
        Column(Modifier.padding(20.dp)) {
            Text("你好！Ready for Taipei?", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Taiwan Mandarin for speaking and understanding — no reading or writing needed. " +
                    "${course.lessons.size} short lessons, ${course.roleplays.size} spoken roleplays, and a whole track for meeting her family.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(16.dp))
            listOf(
                "🖼️" to "Picture cards and real audio for every phrase",
                "🎤" to "Speak out loud — the app checks every syllable",
                "🎵" to "Tone Lab shows your pitch next to the real tone",
                "🎭" to "Roleplays: her parents, the 7-Eleven cashier, taxi drivers",
                "🧘" to "Zen Mode: skip your lessons and the phone locks at 8 PM. More lessons, more phone time",
            ).forEach { (e, t) ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Art(e, 30.dp, Modifier.padding(end = 10.dp))
                    Text(t, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your trip", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                tripStatus(s)?.let { Text(it.text, style = MaterialTheme.typography.labelLarge, color = Brand.Lantern) }
            }
            Spacer(Modifier.height(6.dp))
            TripDatesCard(s)
            Spacer(Modifier.height(14.dp))
            Text("Daily goal", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            GoalPicker(s.dailyGoal)
            Spacer(Modifier.height(4.dp))
            Text("About 3 lessons a day finishes everything before you fly — that's Serious.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Text("Permissions", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (micOk) "✅ Microphone — for speaking practice" else "🎤 Microphone — for speaking practice", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (!micOk) TextButton(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Allow") }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🔔 Notifications — daily reminder", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow") }
                }
            }
            Spacer(Modifier.height(20.dp))
            PushButton("Start lesson 1", { vm.finishOnboarding(true) }, Modifier.fillMaxWidth())
            TextButton(onClick = { vm.finishOnboarding(false) }, modifier = Modifier.fillMaxWidth()) { Text("Look around first") }
            Spacer(Modifier.height(4.dp))
            PushButton("Set up Zen Mode", { vm.finishOnboarding(false); vm.go(Screen.Zen) }, Modifier.fillMaxWidth(), BtnStyle.Secondary, art = "🧘")
        }
    }
}

@Composable
fun CoachScreen(vm: MainViewModel, course: Course) {
    val st by CoachService.state.collectAsStateWithLifecycle()
    val p by vm.progress.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    var source by remember { mutableStateOf("review") }
    var unitId by remember { mutableStateOf(course.units.first().id) }
    var englishFirst by remember { mutableStateOf(true) }
    val today = vm.today()
    val known = p.items.filter { it.value.seen > 0 }.keys
    val ids: List<String> = when (source) {
        "saved" -> p.favorites.toList()
        "unit" -> course.unit(unitId)?.lessons?.flatMap { it.itemIds }.orEmpty()
        "all" -> course.itemList.map { it.id }.filter { it in known }.shuffled()
        else -> (p.dueItems(today) + known.sortedByDescending { p.items[it]?.last ?: 0 }).distinct()
    }.take(15)
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Audio coach", { vm.back() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            if (st.running) {
                val item = st.itemId?.let { course.item(it) }
                Card3D(Modifier.fillMaxWidth(), padding = PaddingValues(20.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${st.index + 1} / ${st.total}", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(8.dp))
                        Art(item?.pic?.ifEmpty { "🎧" } ?: "🎧", 110.dp)
                        if (item != null) {
                            PhraseBlock(item.phrase, item.en, showPinyin = s.showPinyin, showChars = s.showChars, big = true)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(st.phase, style = MaterialTheme.typography.titleMedium, color = Brand.BlueLip)
                    }
                }
                Spacer(Modifier.height(16.dp))
                PushButton("Stop", { vm.stopCoach() }, Modifier.fillMaxWidth(), BtnStyle.Danger)
                Text(
                    "You can turn the screen off — it keeps playing. Stop it from the notification too.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                Text(
                    "Hands-free practice for the MRT, walks or the airport. The coach asks in English, pauses for you to answer out loud, then says it in Chinese twice.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                SectionTitle("What to practise", Modifier.padding(0.dp))
                ChipChoices(
                    listOf("review" to "Due & recent", "unit" to "A unit", "saved" to "Saved", "all" to "Everything learned"),
                    source, { source = it },
                )
                if (source == "unit") {
                    Spacer(Modifier.height(8.dp))
                    course.units.forEach { u ->
                        Row(Modifier.fillMaxWidth().clickable { unitId = u.id }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = unitId == u.id, onClick = null)
                            Text("Unit ${u.index + 1} · ${u.title}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                SectionTitle("Mode", Modifier.padding(0.dp))
                listOf(
                    Triple(true, "🗣️", "Speak it" to "English prompt → you say it → Chinese answer"),
                    Triple(false, "👂", "Understand it" to "Chinese twice → you guess → English meaning"),
                ).forEach { (value, art, texts) ->
                    Tile(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp), if (englishFirst == value) Choice.SELECTED else Choice.IDLE,
                        { englishFirst = value },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Art(art, 34.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(texts.first, style = MaterialTheme.typography.titleMedium)
                                Text(texts.second, style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.subtle)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("${ids.size} phrases ready", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                PushButton("Start", { vm.startCoach(ids, englishFirst) }, Modifier.fillMaxWidth(), enabled = ids.isNotEmpty(), icon = com.ekarthikp.taipeitalk.R.drawable.ic_play)
                if (ids.isEmpty()) {
                    Text(
                        if (source == "saved") "Save phrases with ☆ in the phrasebook first." else "Finish a lesson first, or pick a unit.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
