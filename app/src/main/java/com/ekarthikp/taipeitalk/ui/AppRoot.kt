package com.ekarthikp.taipeitalk.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.MainViewModel
import com.ekarthikp.taipeitalk.R
import com.ekarthikp.taipeitalk.Screen
import com.ekarthikp.taipeitalk.data.Settings
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Composable
fun AppRoot(vm: MainViewModel) {
    val stack by vm.stack.collectAsStateWithLifecycle()
    val course by vm.course.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()
    val needMic by vm.needMic.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.micRequestHandled()
        if (!granted) vm.message("Speaking practice needs the microphone. You can allow it in Android Settings → Apps → Taipei Talk.")
    }
    LaunchedEffect(needMic) {
        if (needMic) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    BackHandler(enabled = stack.size > 1) { vm.back() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            val c = course
            val err = loadError
            when {
                err != null -> CenterMessage("🤕", "Couldn't load the course", err)
                c == null -> Loading()
                else -> when (val top = stack.last()) {
                    Screen.Home -> HomeScreen(vm, c)
                    Screen.Session -> SessionScreen(vm, c)
                    is Screen.Roleplay -> RoleplayScreen(vm, c)
                    Screen.Roleplays -> RoleplayListScreen(vm, c)
                    Screen.ToneLab -> ToneLabScreen(vm, c)
                    Screen.Sounds -> SoundsScreen(vm, c)
                    Screen.Culture -> CultureScreen(vm, c)
                    Screen.Hokkien -> HokkienScreen(vm, c)
                    is Screen.UnitPhrases -> UnitPhrasesScreen(vm, c, top.unitId)
                    is Screen.ShowCard -> ShowCardScreen(vm, c, top.itemId)
                    Screen.Zen -> ZenScreen(vm)
                    Screen.ZenApps -> ZenAppsScreen(vm)
                    Screen.Settings -> SettingsScreen(vm)
                    Screen.Coach -> CoachScreen(vm, c)
                    Screen.Onboarding -> OnboardingScreen(vm, c)
                }
            }
        }
    }
}

@Composable
fun Loading() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Art("🏮", 84.dp)
        Spacer(Modifier.height(16.dp))
        CircularProgressIndicator()
    }
}

@Composable
fun CenterMessage(emoji: String, title: String, body: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Art(emoji, 84.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

object Scenes {
    fun res(scene: String): Int = when (scene) {
        "greet" -> R.drawable.scene_greet
        "me" -> R.drawable.scene_me
        "family" -> R.drawable.scene_family
        "door" -> R.drawable.scene_door
        "money" -> R.drawable.scene_money
        "dinner" -> R.drawable.scene_dinner
        "questions" -> R.drawable.scene_questions
        "boba" -> R.drawable.scene_boba
        "mrt" -> R.drawable.scene_mrt
        "store" -> R.drawable.scene_store
        "chat" -> R.drawable.scene_chat
        "clock" -> R.drawable.scene_clock
        "newyear" -> R.drawable.scene_newyear
        "help" -> R.drawable.scene_help
        else -> R.drawable.scene_skyline
    }
}

data class TripStatus(val emoji: String, val text: String, val daysLeft: Long?, val during: Boolean)

fun tripStatus(s: Settings, today: LocalDate = LocalDate.now()): TripStatus? {
    val start = s.trip ?: return null
    val end = s.tripLast?.takeIf { !it.isBefore(start) } ?: start
    return when {
        today.isBefore(start) -> {
            val d = ChronoUnit.DAYS.between(today, start)
            TripStatus("✈️", if (d == 1L) "Taipei tomorrow!" else "Taipei in $d days", d, false)
        }
        !today.isAfter(end) -> {
            val day = ChronoUnit.DAYS.between(start, today) + 1
            val total = ChronoUnit.DAYS.between(start, end) + 1
            TripStatus("🏝️", "Day $day of $total in Taipei", null, true)
        }
        else -> null
    }
}
