@file:OptIn(ExperimentalMaterial3Api::class)

package com.ekarthikp.taipeitalk.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.Graph
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.R
import com.ekarthikp.taipeitalk.Screen
import com.ekarthikp.taipeitalk.zen.ZenManager
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val REFUSED = "Strict mode: request a change on the Zen screen first (10-minute wait)."

private fun refuse(ctx: android.content.Context) = Toast.makeText(ctx, REFUSED, Toast.LENGTH_LONG).show()

/** Open (green) from the morning until tonight's lock, locked (red) after it, with a marker for now. */
@Composable
private fun TonightBar(wake: Int, base: Int, lock: Int, now: Int, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    val start = 0f
    val end = ZenManager.DAY.toFloat()
    Canvas(modifier.fillMaxWidth().height(22.dp)) {
        val w = size.width
        val h = size.height
        val barH = 14.dp.toPx()
        val top = (h - barH) / 2
        fun x(m: Int) = ((m - start) / (end - start)).coerceIn(0f, 1f) * w
        val r = CornerRadius(barH / 2, barH / 2)
        drawRoundRect(Brand.Red.copy(alpha = 0.85f), Offset(0f, top), Size(w, barH), r)
        drawRoundRect(Brand.Green, Offset(x(wake), top), Size(x(lock) - x(wake), barH), r)
        if (lock > base) drawRect(Brand.Gold, Offset(x(base), top), Size(x(lock) - x(base), barH))
        val nx = x(now)
        drawRoundRect(pal.text, Offset(nx - 2.dp.toPx(), 0f), Size(4.dp.toPx(), h), CornerRadius(2.dp.toPx(), 2.dp.toPx()))
    }
}

@Composable
private fun TimeStepper(label: String, minute: Int, onChange: (Int) -> Unit) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Box(
            Modifier.size(40.dp).clickable { onChange(minute - 30) }, contentAlignment = Alignment.Center,
        ) { Text("−", style = MaterialTheme.typography.titleLarge, color = Brand.BlueLip) }
        Text(
            ZenManager.fmt(minute), style = MaterialTheme.typography.titleMedium, color = pal.text,
            modifier = Modifier.width(88.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Box(
            Modifier.size(40.dp).clickable { onChange(minute + 30) }, contentAlignment = Alignment.Center,
        ) { Text("+", style = MaterialTheme.typography.titleLarge, color = Brand.BlueLip) }
    }
}

@Composable
fun ZenScreen(vm: MainViewModel) {
    val zen by vm.zen.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val manager = Graph.zen
    val pal = LocalPalette.current
    var serviceOn by remember { mutableStateOf(manager.serviceEnabled()) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(Unit) {
        serviceOn = manager.serviceEnabled()
        manager.rollover()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
        }
    }
    val minute = remember(nowMs / 20_000) { ZenManager.nowMinute() }
    val daily = settings.dailyGoal
    val locked = manager.settingsLocked(nowMs)
    val pending = manager.unlockPending(nowMs)
    val lock = zen.lockMinute(daily)
    val cutOff = zen.enabled && zen.lockedAt(minute, daily)
    val night = minute < zen.wakeAt
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Zen Mode", { vm.back() })
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            item {
                val fill = when {
                    pal.dark -> null
                    !zen.enabled -> null
                    cutOff -> Brand.BadBg
                    else -> Brand.GoodBg
                }
                Card3D(Modifier.fillMaxWidth(), fill = fill, padding = PaddingValues(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art(if (!zen.enabled) "🧘" else if (cutOff) (if (night) "🌙" else "🔒") else "🧘", 56.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                when {
                                    !zen.enabled -> "Zen Mode is off"
                                    cutOff && night -> "Night lock until ${ZenManager.fmt(zen.wakeAt)}"
                                    cutOff -> "Apps are cut off"
                                    else -> "Apps open until ${ZenManager.fmt(lock)}"
                                },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                when {
                                    !zen.enabled -> "Your apps lock at ${ZenManager.fmt(zen.lockAt)} unless today's lessons are done. More lessons, more phone time."
                                    cutOff && night -> "Lessons you do now count for this evening."
                                    cutOff && !zen.goalMet(daily) -> "Finish today's lessons to reopen them."
                                    cutOff -> zen.lessonsToReopen(minute, daily).let { n ->
                                        if (n <= 1) "One more careful lesson reopens them." else "About $n more careful lessons reopen them."
                                    }
                                    !zen.goalMet(daily) -> "Finish today's lessons to push the lock later."
                                    else -> "Today's lessons are done. Each careful lesson adds about ${zen.lessonMinutes} min."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (zen.enabled && locked) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                AppIcon(R.drawable.ic_lock, Brand.BlueLip, 24.dp)
                                Text("Strict", style = MaterialTheme.typography.labelSmall, color = Brand.BlueLip)
                            }
                        } else {
                            Switch(checked = zen.enabled, onCheckedChange = { on -> if (!manager.setEnabled(on)) refuse(ctx) })
                        }
                    }
                    if (zen.enabled) {
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (zen.goalMet(daily)) "Today's lessons ✓" else "Today's lessons",
                                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f),
                            )
                            Text("${zen.earnedXp} / $daily careful XP", style = MaterialTheme.typography.labelLarge, color = pal.subtle)
                        }
                        Spacer(Modifier.height(6.dp))
                        ProgressTrack(zen.goalProgress(daily), Modifier.fillMaxWidth(), Brand.Green, 12.dp)
                        Spacer(Modifier.height(14.dp))
                        Text("Today", style = MaterialTheme.typography.labelLarge)
                        TonightBar(zen.wakeAt, zen.lockAt, lock, minute, Modifier.padding(vertical = 4.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Text("12 AM", style = MaterialTheme.typography.labelSmall, color = pal.subtle, modifier = Modifier.weight(1f))
                            Text(
                                if (lock > zen.lockAt) "Lock ${ZenManager.fmt(lock)} (+${lock - zen.lockAt} min)" else "Lock ${ZenManager.fmt(lock)}",
                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                                color = if (lock > zen.lockAt) Brand.GoldLip else Brand.RedLip,
                            )
                            Text("12 AM", style = MaterialTheme.typography.labelSmall, color = pal.subtle, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        }
                        if (zen.lastNote.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("Last: ${zen.lastNote}", style = MaterialTheme.typography.bodySmall, color = pal.subtle)
                        }
                        Spacer(Modifier.height(12.dp))
                        PushButton("Study now", { vm.startZenReview() }, Modifier.fillMaxWidth(), art = "🎯")
                    }
                }
            }
            if (!serviceOn) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Card3D(Modifier.fillMaxWidth(), fill = if (pal.dark) null else Brand.SelBg) {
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
            item {
                SectionTitle("What gets cut off", Modifier.padding(0.dp))
                listOf(
                    Triple(true, "📵", "Everything" to "Every app except calls, texts, maps, camera and the apps you allow"),
                    Triple(false, "🎯", "Only apps I choose" to "Just the apps you pick, like Instagram or YouTube"),
                ).forEach { (value, art, texts) ->
                    Tile(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp), if (zen.everything == value) Choice.SELECTED else Choice.IDLE,
                        { if (!manager.setEverything(value)) refuse(ctx) },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Art(art, 34.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(texts.first, style = MaterialTheme.typography.titleMedium)
                                Text(texts.second, style = MaterialTheme.typography.bodySmall, color = pal.subtle)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val pkgs = if (zen.everything) zen.allowed else zen.blocked
                val labels = pkgs.mapNotNull { pkg ->
                    try {
                        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
                    } catch (_: Exception) {
                        null
                    }
                }.sorted()
                Text(
                    if (zen.everything) {
                        if (labels.isEmpty()) "Always open: only the essentials." else "Also always open: " + labels.joinToString(", ")
                    } else {
                        if (labels.isEmpty()) "No apps chosen yet." else "Cut off: " + labels.joinToString(", ")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                PushButton(
                    if (zen.everything) "Choose apps to keep open" else "Choose apps to cut off", { vm.go(Screen.ZenApps) },
                    Modifier.fillMaxWidth(), BtnStyle.Secondary, art = "📱",
                )
            }
            item {
                SectionTitle("How it works", Modifier.padding(0.dp))
                Card3D(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
                    listOf(
                        "From ${ZenManager.fmt(zen.wakeAt)}" to "phone is free",
                        "Today's lessons not done" to "locks at ${ZenManager.fmt(zen.lockAt)}",
                        "Lessons done ($daily careful XP)" to "every lesson pushes it later",
                        "Careful lesson, 85%+ right first time" to "+${zen.lessonMinutes} min",
                        "95%+ right first time" to "+${(zen.lessonMinutes * 1.2f).roundToInt()} min",
                        "70–84%" to "half",
                        "Under 70% (rushing or guessing)" to "−${zen.penaltyMinutes} min, counts nothing",
                        "Reviews and roleplays" to "about ⅔ to ⅘ of a lesson",
                        "Speaking switched off" to "−25%",
                        "After the lock" to "cut off until ${ZenManager.fmt(zen.wakeAt)}",
                    ).forEach { (a, b) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(a, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(b, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "No free minutes and no emergency passes. Lessons done after the lock still count, so you can study your way back.",
                        style = MaterialTheme.typography.bodySmall, color = pal.subtle,
                    )
                }
            }
            item {
                SectionTitle("Rules", Modifier.padding(0.dp))
                if (locked) {
                    Card3D(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Art("🔒", 26.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Strict mode: you can only make the rules tougher", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "To lock later, earn more per lesson or turn Zen off, ask for a change. It opens after a 10-minute wait " +
                                "and stays open for 15 minutes. The wait stops impulse decisions.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (pending > 0) {
                            Text("Opens in ${pending / 60000}:${"%02d".format((pending / 1000) % 60)}", style = MaterialTheme.typography.titleMedium)
                        } else {
                            PushButton("Request a change", { manager.requestUnlock() }, Modifier.fillMaxWidth(), BtnStyle.Secondary, height = 44.dp, art = "⏳")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                TimeStepper("Lock time", zen.lockAt) { if (!manager.setLockAt(it)) refuse(ctx) }
                TimeStepper("Morning unlock", zen.wakeAt) { if (!manager.setWakeAt(it)) refuse(ctx) }
                RuleSlider("Minutes per careful lesson", zen.lessonMinutes, 5, 45) { if (!manager.setLessonMinutes(it)) refuse(ctx) }
                RuleSlider("Minutes lost when rushing", zen.penaltyMinutes, 0, 30) { if (!manager.setPenaltyMinutes(it)) refuse(ctx) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Strict mode", style = MaterialTheme.typography.titleMedium)
                        Text("Changes that loosen Zen need a 10-minute wait.", style = MaterialTheme.typography.bodySmall, color = pal.subtle)
                    }
                    Switch(checked = zen.strict, onCheckedChange = { if (!manager.setStrict(it)) refuse(ctx) })
                }
                if (zen.enabled && zen.strict && zen.unlockAt > 0 && !locked) {
                    TextButton(onClick = { manager.relock() }) { Text("🔒 Lock the rules again now") }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    "Always open: calls, texts, contacts, maps, camera, clock, calendar, payments, settings and Taipei Talk itself. " +
                        "Android always lets you switch the accessibility service off in Settings; strict mode's wait is there so you don't do it on impulse.",
                    style = MaterialTheme.typography.bodySmall, color = pal.subtle,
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
            value = value.toFloat(), onValueChange = { v -> if (v.roundToInt() != value) onChange(v.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(), steps = (max - min - 1).coerceAtLeast(0), colors = appSliderColors(),
        )
    }
}

@Composable
fun ZenAppsScreen(vm: MainViewModel) {
    val apps by vm.apps.collectAsStateWithLifecycle()
    val zen by vm.zen.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val manager = Graph.zen
    val pal = LocalPalette.current
    val locked = manager.settingsLocked()
    LaunchedEffect(Unit) { vm.loadApps() }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(if (zen.everything) "Apps to keep open" else "Apps to cut off", { vm.back() })
        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        Text(
            if (zen.everything) {
                "Everything else is cut off after the lock. Keep calling and messaging apps open so calls always get through." +
                    if (locked) " Strict mode: you can remove apps now; adding one needs a change request." else ""
            } else {
                "These apps are cut off after the lock." + if (locked) " Strict mode: you can add apps now; removing one needs a change request." else ""
            },
            style = MaterialTheme.typography.bodySmall, color = pal.subtle, modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            val sorted = if (zen.everything) list.sortedWith(compareBy({ it.pkg !in zen.allowed }, { it.label.lowercase() })) else list
            items(sorted, key = { it.pkg }) { app ->
                val checked = if (zen.everything) app.pkg in zen.allowed else app.pkg in zen.blocked
                Row(
                    Modifier.fillMaxWidth().clickable {
                        val ok = if (zen.everything) {
                            manager.setAllowed(if (checked) zen.allowed - app.pkg else zen.allowed + app.pkg)
                        } else {
                            manager.setBlocked(if (checked) zen.blocked - app.pkg else zen.blocked + app.pkg)
                        }
                        if (!ok) refuse(ctx)
                    }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = app.icon
                    if (icon != null) Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
                    else Art("📱", 40.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.titleMedium)
                        if (!zen.everything && app.suggested) Text("Popular time-sink", style = MaterialTheme.typography.labelSmall, color = Brand.Lantern)
                    }
                    Checkbox(checked = checked, onCheckedChange = null)
                }
            }
        }
    }
}
