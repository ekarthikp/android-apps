package com.ekarthikp.taipeitalk.zen

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.Graph
import com.ekarthikp.taipeitalk.MainActivity
import com.ekarthikp.taipeitalk.ui.AppTheme
import com.ekarthikp.taipeitalk.ui.Art
import com.ekarthikp.taipeitalk.ui.Brand
import com.ekarthikp.taipeitalk.ui.BtnStyle
import com.ekarthikp.taipeitalk.ui.Card3D
import com.ekarthikp.taipeitalk.ui.LocalPalette
import com.ekarthikp.taipeitalk.ui.ProgressTrack
import com.ekarthikp.taipeitalk.ui.PushButton
import kotlinx.coroutines.delay

/** Shown over an app while the evening cut-off is active. */
class BlockActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        setContent { AppTheme { BlockScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun appLabel(): String {
        val pkg = intent?.getStringExtra(EXTRA_PKG) ?: return "This app"
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            "This app"
        }
    }

    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(home) } catch (_: Exception) {}
        finish()
    }

    private fun study() {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_ACTION, MainActivity.ACTION_ZEN_REVIEW)
        startActivity(i)
        finish()
    }

    @Composable
    private fun BlockScreen() {
        val zen by Graph.zen.state.collectAsStateWithLifecycle()
        val daily = Graph.zen.daily()
        var minute by remember { mutableIntStateOf(ZenManager.nowMinute()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(15_000)
                minute = ZenManager.nowMinute()
                if (!Graph.zen.lockedNow()) finish()
            }
        }
        val label = appLabel()
        val pal = LocalPalette.current
        val night = minute < zen.wakeAt
        val lock = zen.lockMinute(daily)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Art(if (night) "🌙" else "🔒", 120.dp)
                Spacer(Modifier.height(12.dp))
                Text("$label is cut off", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (night) "Night lock until ${ZenManager.fmt(zen.wakeAt)}. Lessons you do now count for this evening. 晚安!"
                    else "Zen locked your apps at ${ZenManager.fmt(lock)}. Lessons push the lock later.",
                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = pal.subtle,
                )
                Spacer(Modifier.height(20.dp))
                Card3D(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art(if (zen.goalMet(daily)) "✅" else "📚", 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (zen.goalMet(daily)) "Today's lessons are done" else "Today's lessons: ${zen.earnedXp} / $daily careful XP",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    ProgressTrack(zen.goalProgress(daily), Modifier.fillMaxWidth(), Brand.Green, 12.dp)
                    Spacer(Modifier.height(10.dp))
                    if (!night) {
                        val more = zen.lessonsToReopen(minute, daily)
                        Text(
                            when {
                                !zen.goalMet(daily) -> "Finish today's lessons first. After that, each careful lesson adds about ${zen.lessonMinutes} minutes."
                                more <= 1 -> "One more careful lesson reopens your apps for a while."
                                else -> "About $more more careful lessons reopen your apps."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                PushButton("Study now", { study() }, Modifier.fillMaxWidth(), art = "🎯")
                Spacer(Modifier.height(10.dp))
                PushButton("Go to home screen", { goHome() }, Modifier.fillMaxWidth(), BtnStyle.Secondary)
                Spacer(Modifier.height(14.dp))
                Text(
                    "Calls, messages, maps and the camera still work.",
                    style = MaterialTheme.typography.bodySmall, color = pal.subtle, textAlign = TextAlign.Center,
                )
            }
        }
    }

    companion object {
        const val EXTRA_PKG = "pkg"
    }
}
