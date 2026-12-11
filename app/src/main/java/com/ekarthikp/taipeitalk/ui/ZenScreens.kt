@file:OptIn(ExperimentalMaterial3Api::class)

package com.ekarthikp.taipeitalk.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.Graph
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.Screen
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun ZenScreen(vm: MainViewModel) {
    val zen by vm.zen.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val manager = Graph.zen
    var serviceOn by remember { mutableStateOf(manager.serviceEnabled()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(Unit) {
        serviceOn = manager.serviceEnabled()
        manager.rollover()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val locked = manager.settingsLocked(now)
    val pending = manager.unlockPending(now)
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Zen Mode", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            item {
                val pal = LocalPalette.current
                Card3D(Modifier.fillMaxWidth(), fill = if (zen.enabled && !pal.dark) Brand.GoodBg else null, padding = PaddingValues(18.dp)) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Art("🧘", 56.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (zen.enabled) "Zen Mode is on" else "Zen Mode is off", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    if (zen.enabled) "${zen.balanceMinutes} min of app time left today" else "Lock distracting apps until you study.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (zen.enabled && locked) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    AppIcon(com.ekarthikp.taipeitalk.R.drawable.ic_lock, Brand.GreenLip, 26.dp)
                                    Text("Strict", style = MaterialTheme.typography.labelSmall, color = Brand.GreenLip)
                                }
                            } else {
                                Switch(
                                    checked = zen.enabled,
                                    onCheckedChange = { on -> if (on) manager.setEnabled(true) else manager.setEnabled(false) },
                                )
                            }
                        }
                        if (zen.enabled) {
                            Spacer(Modifier.height(10.dp))
                            Text("Earned today: ${zen.earnedToday} min · Used: ${zen.usedTodaySec / 60} min", style = MaterialTheme.typography.bodySmall)
                            if (zen.lastNote.isNotEmpty()) Text("Last: ${zen.lastNote}", style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(10.dp))
                            PushButton("Earn time now", { vm.startZenReview() }, Modifier.fillMaxWidth(), art = "🎯")
                        }
                    }
                }
            }
            if (!serviceOn) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Card3D(Modifier.fillMaxWidth(), fill = if (LocalPalette.current.dark) null else Brand.SelBg) {
                        Column {
                            Text("One-time setup: allow Zen Mode to see which app is open", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "1. Open app info, then ⋮ (top right) → \"Allow restricted settings\" (Android asks this for apps installed from a file).\n" +
                                    "2. Open accessibility → Installed apps → Taipei Talk Zen Mode → turn it on.\n\n" +
                                    "It only notices which app is in front. It never reads the screen, types or taps.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(10.dp))
                            PushButton("1 · Open app info", {
                                val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                try { ctx.startActivity(i) } catch (_: Exception) {}
                            }, Modifier.fillMaxWidth(), BtnStyle.Secondary, height = 44.dp)
                            Spacer(Modifier.height(8.dp))
                            PushButton("2 · Open accessibility", {
                                try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                            }, Modifier.fillMaxWidth(), BtnStyle.Blue, height = 44.dp)
                        }
                    }
                }
            }
            item {
                SectionTitle("Locked apps", Modifier.padding(0.dp))
                val labels = zen.blocked.map { pkg ->
                    try {
                        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
                    } catch (_: Exception) {
                        pkg
                    }
                }.sorted()
                Text(
                    if (labels.isEmpty()) "None yet. Choose the apps that eat your time." else labels.joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                PushButton(if (locked) "Add more apps" else "Choose apps", { vm.go(Screen.ZenApps) }, Modifier.fillMaxWidth(), BtnStyle.Secondary, art = "📱")
            }
            item {
                SectionTitle("How you earn time", Modifier.padding(0.dp))
                Card3D(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
                    Column {
                        listOf(
                            "Each morning" to "${zen.freeMinutes} free minutes",
                            "Lesson, 95%+ right first time" to "+${(zen.lessonMinutes * 1.2f).roundToInt()} min",
                            "Lesson, 85%+" to "+${zen.lessonMinutes} min",
                            "Lesson, 70–84%" to "+${zen.lessonMinutes / 2} min",
                            "Under 70% (rushing or guessing)" to "−${zen.penaltyMinutes} min",
                            "Reviews and roleplays" to "about ⅔ of a lesson",
                            "Speaking switched off" to "−25%",
                        ).forEach { (a, b) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(a, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text(b, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Unused time resets at midnight, so study a little every day.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                SectionTitle("Rules", Modifier.padding(0.dp))
                if (locked) {
                    Card3D(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Art("🔒", 26.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Strict mode: rules are locked", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                "To loosen the rules or turn Zen off, ask for a change. It unlocks after a 10-minute wait, " +
                                    "then stays open for 15 minutes. The wait stops impulse decisions.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(8.dp))
                            if (pending > 0) {
                                Text("Unlocks in ${pending / 60000}:${"%02d".format((pending / 1000) % 60)}", style = MaterialTheme.typography.titleMedium)
                            } else {
                                PushButton("Request a change", { manager.requestUnlock() }, Modifier.fillMaxWidth(), BtnStyle.Secondary, height = 44.dp, art = "⏳")
                                Text("Opens after a 10-minute wait.", style = MaterialTheme.typography.labelSmall, color = LocalPalette.current.subtle)
                            }
                        }
                    }
                } else {
                    RuleSlider("Free minutes each day", zen.freeMinutes, 0, 30) { manager.setFreeMinutes(it) }
                    RuleSlider("Minutes for a good lesson", zen.lessonMinutes, 5, 40) { manager.setLessonMinutes(it) }
                    RuleSlider("Minutes lost for a sloppy session", zen.penaltyMinutes, 0, 15) { manager.setPenaltyMinutes(it) }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Strict mode", style = MaterialTheme.typography.titleMedium)
                            Text("Changes that loosen Zen need a 10-minute wait.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = zen.strict, onCheckedChange = { manager.setStrict(it) })
                    }
                    if (zen.enabled && zen.strict && zen.unlockAt > 0) {
                        TextButton(onClick = { manager.relock() }) { Text("🔒 Lock the rules again now") }
                    }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    "Emergency passes: ${zen.emergencyLeft} left today (5 minutes each), available from the lock screen. " +
                        "Phone, Maps, Camera and Settings can never be locked.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RuleSlider(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("$value min", style = MaterialTheme.typography.titleMedium, color = Brand.BlueLip)
        }
        Slider(
            value = value.toFloat(), onValueChange = { onChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(), steps = (max - min - 1).coerceAtLeast(0), colors = appSliderColors(),
        )
    }
}

@Composable
fun ZenAppsScreen(vm: MainViewModel) {
    val apps by vm.apps.collectAsStateWithLifecycle()
    val zen by vm.zen.collectAsStateWithLifecycle()
    val manager = Graph.zen
    val locked = manager.settingsLocked()
    LaunchedEffect(Unit) { vm.loadApps() }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Choose apps to lock", { vm.back() })
        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        if (locked) {
            Text(
                "Strict mode is on: you can add apps now, but removing one needs a change request on the Zen screen.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.pkg }) { app ->
                val checked = app.pkg in zen.blocked
                val canToggle = !checked || !locked
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = canToggle) {
                        manager.setBlocked(if (checked) zen.blocked - app.pkg else zen.blocked + app.pkg)
                    }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = app.icon
                    if (icon != null) Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
                    else Art("📱", 40.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.titleMedium)
                        if (app.suggested) Text("Popular time-sink", style = MaterialTheme.typography.labelSmall, color = Brand.Lantern)
                    }
                    Checkbox(checked = checked, onCheckedChange = null, enabled = canToggle)
                }
            }
        }
    }
}
