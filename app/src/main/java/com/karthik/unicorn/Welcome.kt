package com.karthik.unicorn

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The only thing between installing and using the app: Android's switch for seeing files. It says plainly what the
 * access is for before asking (Google Play requires that, and so would anyone). A colour can be picked on the way.
 */
@Composable
fun WelcomeScreen(vm: ExplorerViewModel) {
    RevealHost {
        val look = LocalLook.current
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val reveal = LocalReveal.current
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.onResume() }
        var go: Boolean by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { go = true }
        val grow: Float by animateFloatAsState(if (go) 1f else 0f, Motion.fill(), label = "horn")
        Column(
            Modifier.fillMaxSize().background(look.bg).systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 22.dp),
        ) {
            Spacer(Modifier.height(26.dp))
            Text("Unicorn", style = look.hero)
            Spacer(Modifier.height(14.dp))
            HornGauge(
                listOf(
                    HornPart(0.26f, look.kind(FileKind.VIDEO)), HornPart(0.2f, look.kind(FileKind.IMAGE)),
                    HornPart(0.16f, look.accent), HornPart(0.12f, look.folder), HornPart(0.1f, look.second),
                ),
                height = 58.dp, grow = grow, ridges = 26,
            )
            Spacer(Modifier.height(30.dp))
            Column(Modifier.widthIn(max = 520.dp)) {
                Text("Unicorn needs to see your files", style = look.screenTitle)
                Spacer(Modifier.height(8.dp))
                Text(
                    "It's a file manager, so it reads, moves and deletes files when you ask it to. Android has a switch for that. You turn it on once.",
                    style = look.body.copy(color = look.mute),
                )
                Spacer(Modifier.height(20.dp))
                Promise(Ic.WifiOff, "It can't go online", "The app has no internet permission, so your files can't leave the phone.")
                Promise(Ic.Verified, "No ads, no accounts, no tracking", "You paid for it. That's the whole deal.")
                Promise(Ic.Undo, "Mistakes can be undone", "Deleted files wait in the bin for ${Trash.KEEP_DAYS} days. Moves and renames can be reversed too.")
                Spacer(Modifier.height(22.dp))
                Btn("Turn on file access", Modifier.fillMaxWidth()) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
                        } catch (e: Exception) {
                            try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (e2: Exception) { toast(ctx, "Open Settings and allow all files access for Unicorn Explorer") }
                        }
                    } else {
                        launcher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                    }
                }
                Spacer(Modifier.height(26.dp))
                Text("Pick a colour while you're here", style = look.small)
                Spacer(Modifier.height(10.dp))
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (p in PalettePresets) {
                    val on = look.prefs.palette == p.id
                    Swatch(p.seed, on, p.name) { scope.launch { reveal?.change { LookStore.update { it.copy(palette = p.id) } } } }
                }
            }
        }
    }
}

@Composable
private fun Promise(icon: ImageVector, title: String, body: String) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = look.accent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = look.label)
            Text(body, style = look.small)
        }
    }
}

/** A palette as one round chip: background, folder, accent and second colour. */
@Composable
fun Swatch(seed: PaletteSeed, on: Boolean, name: String, onClick: () -> Unit) {
    val look = LocalLook.current
    val c = remember(seed, look.dark) { ColorEngine.build(seed, look.dark) }
    Box(
        Modifier.size(54.dp).press(CircleShape, shrink = 0.9f, onClick = onClick).background(Color(c.bg))
            .ring(CircleShape, if (on) look.ink else look.line).semantics { contentDescription = name + if (on) ", in use" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.size(34.dp).clip(CircleShape)) {
            Box(Modifier.weight(1f).height(34.dp).background(Color(c.accent)))
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(17.dp).background(Color(c.folder)))
                Box(Modifier.fillMaxWidth().height(17.dp).background(Color(c.second)))
            }
        }
        if (on) Icon(Ic.Check, contentDescription = null, tint = Color(c.onAccent), modifier = Modifier.size(20.dp))
    }
}
