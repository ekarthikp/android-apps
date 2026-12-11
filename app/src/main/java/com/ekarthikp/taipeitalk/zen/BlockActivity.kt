package com.ekarthikp.taipeitalk.zen

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ekarthikp.taipeitalk.Graph
import com.ekarthikp.taipeitalk.MainActivity
import com.ekarthikp.taipeitalk.ui.AppTheme

/** Shown over a locked app when there is no Zen time left. */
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
        val label = appLabel()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                com.ekarthikp.taipeitalk.ui.Art("🧘", 140.dp)
                Spacer(Modifier.height(12.dp))
                Text("$label is resting", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    "You have no Zen time left today. Study a little and earn it back — careful answers earn the most.",
                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Earned today: ${zen.earnedToday} min", fontWeight = FontWeight.SemiBold)
                        Text("Used today: ${zen.usedTodaySec / 60} min")
                        if (zen.lastNote.isNotEmpty()) Text(zen.lastNote, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(20.dp))
                com.ekarthikp.taipeitalk.ui.PushButton("Earn time now · 3 min", { study() }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                com.ekarthikp.taipeitalk.ui.PushButton("Go to home screen", { goHome() }, Modifier.fillMaxWidth(), com.ekarthikp.taipeitalk.ui.BtnStyle.Secondary)
                Spacer(Modifier.height(10.dp))
                TextButton(
                    onClick = {
                        if (Graph.zen.emergency()) finish()
                    },
                    enabled = zen.emergencyLeft > 0,
                ) {
                    Text(if (zen.emergencyLeft > 0) "Emergency: 5 minutes (${zen.emergencyLeft} left today)" else "No emergency passes left today")
                }
            }
        }
    }

    companion object {
        const val EXTRA_PKG = "pkg"
    }
}
