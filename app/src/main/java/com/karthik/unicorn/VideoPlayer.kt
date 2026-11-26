@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.MediaPlayer
import android.view.WindowManager
import android.widget.VideoView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// check:allow maxWidth maxHeight

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

private fun activityOf(ctx: Context): Activity? {
    var c: Context? = ctx
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun speedLabel(s: Float): String =
    if (s == s.toInt().toFloat()) "${s.toInt()}x" else String.format(Locale.US, "%sx", s.toString().trimEnd('0'))

/** Subtitle files next to the video: name.srt, name.vtt, then name.<lang>.srt / .vtt. Blocking. */
private fun findSubtitleFile(videoPath: String): String? {
    return try {
        val dir = File(parentOf(videoPath))
        val base = splitName(nameOf(videoPath)).first
        for (ext in listOf("srt", "vtt", "SRT", "VTT")) {
            val f = File(dir, "$base.$ext")
            if (f.isFile && f.canRead()) return f.absolutePath
        }
        val prefix = "$base.".lowercase(Locale.ROOT)
        val names = dir.list() ?: return null
        names.filter { n ->
            val l = n.lowercase(Locale.ROOT)
            l.startsWith(prefix) && (l.endsWith(".srt") || l.endsWith(".vtt"))
        }.sortedWith { a, b -> naturalCompare(a, b) }.firstOrNull()?.let { File(dir, it).absolutePath }
    } catch (t: Throwable) {
        null
    }
}

private fun loadSubtitles(videoPath: String): Pair<String, List<Cue>>? {
    val p = findSubtitleFile(videoPath) ?: return null
    val text = Fs.readText(p, 8 * 1024 * 1024) ?: return null
    val cues = try { Subtitles.parse(text) } catch (t: Throwable) { emptyList() }
    return if (cues.isEmpty()) null else nameOf(p) to cues
}

@Composable
fun VideoPlayerScreen(path: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { activityOf(ctx) }
    val lifecycleOwner = LocalLifecycleOwner.current

    var savedPos by rememberSaveable(path) { mutableLongStateOf(0L) }
    var wantPlay by rememberSaveable(path) { mutableStateOf(true) }
    var speed by rememberSaveable(path) { mutableFloatStateOf(1f) }
    var fill by rememberSaveable(path) { mutableStateOf(false) }
    var ccOn by rememberSaveable(path) { mutableStateOf(true) }
    var landscape by rememberSaveable(path) { mutableStateOf<Boolean?>(null) }
    val originalOrientation = rememberSaveable(path) { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }

    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var duration by remember { mutableLongStateOf(0L) }
    var position by remember { mutableLongStateOf(savedPos) }
    var videoW by remember { mutableIntStateOf(0) }
    var videoH by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var touchTick by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var speedMenu by remember { mutableStateOf(false) }
    var seekHint by remember { mutableStateOf<String?>(null) }

    val subs by produceState<Pair<String, List<Cue>>?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) { loadSubtitles(path) }
    }

    fun applySpeed() {
        val mp = player ?: return
        if (!prepared || !wantPlay) return   // setting playback params on a paused player starts it
        try { mp.playbackParams = mp.playbackParams.setSpeed(speed) } catch (t: Throwable) { }
    }

    fun play() {
        val v = videoView ?: return
        wantPlay = true
        try { v.start() } catch (t: Throwable) { }
        applySpeed()
        touchTick++
    }

    fun pause() {
        val v = videoView
        wantPlay = false
        if (v != null) {
            try { v.pause(); savedPos = v.currentPosition.toLong(); position = savedPos } catch (t: Throwable) { }
        }
        controls = true
    }

    fun seekBy(deltaMs: Long) {
        val v = videoView ?: return
        if (!prepared) return
        val target = (position + deltaMs).coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)
        try { v.seekTo(target.toInt()) } catch (t: Throwable) { }
        position = target
        savedPos = target
    }

    // poll the position a few times a second while playing
    LaunchedEffect(wantPlay, prepared, videoView) {
        val v = videoView ?: return@LaunchedEffect
        while (wantPlay && prepared) {
            try {
                val p = v.currentPosition.toLong()
                if (!dragging) position = p
                savedPos = p
            } catch (t: Throwable) { }
            delay(200)
        }
    }

    // auto-hide the controls while playing
    LaunchedEffect(controls, wantPlay, touchTick, dragging, speedMenu) {
        if (controls && wantPlay && !dragging && !speedMenu && error == null) {
            delay(3500)
            controls = false
        }
    }

    LaunchedEffect(seekHint) {
        if (seekHint != null) { delay(700); seekHint = null }
    }

    LaunchedEffect(speed) { applySpeed() }

    // system bars hidden and screen kept on while playing
    LaunchedEffect(wantPlay, error) {
        val window = activity?.window ?: return@LaunchedEffect
        try {
            val ic = WindowCompat.getInsetsController(window, window.decorView)
            if (wantPlay && error == null) {
                ic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ic.hide(WindowInsetsCompat.Type.systemBars())
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                ic.show(WindowInsetsCompat.Type.systemBars())
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        } catch (t: Throwable) { }
    }

    LaunchedEffect(landscape) {
        val l = landscape ?: return@LaunchedEffect
        try {
            activity?.requestedOrientation = if (l) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } catch (t: Throwable) { }
    }

    // pause when the app goes to the background
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                val v = videoView
                if (v != null && wantPlay) {
                    try { savedPos = v.currentPosition.toLong(); v.pause() } catch (t: Throwable) { }
                    wantPlay = false
                    controls = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    DisposableEffect(Unit) {
        onDispose {
            try { videoView?.stopPlayback() } catch (t: Throwable) { }
            val a = activity
            if (a != null && !a.isChangingConfigurations) {
                try {
                    val window = a.window
                    WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    if (landscape != null) a.requestedOrientation = originalOrientation
                } catch (t: Throwable) { }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clipToBounds(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val boxW = with(density) { maxWidth.toPx() }
        val boxH = with(density) { maxHeight.toPx() }
        val sizeMod = if (videoW > 0 && videoH > 0 && boxW > 0 && boxH > 0) {
            val scale = if (fill) maxOf(boxW / videoW, boxH / videoH) else minOf(boxW / videoW, boxH / videoH)
            with(density) { Modifier.requiredSize((videoW * scale).toDp(), (videoH * scale).toDp()) }
        } else Modifier.fillMaxSize()

        if (error == null) {
            AndroidView(
                modifier = sizeMod,
                factory = { c ->
                    val v = VideoView(c)
                    v.setOnPreparedListener { mp ->
                        player = mp
                        prepared = true
                        duration = try { mp.duration.toLong().coerceAtLeast(0) } catch (t: Throwable) { 0L }
                        videoW = mp.videoWidth
                        videoH = mp.videoHeight
                        mp.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) { videoW = w; videoH = h } }
                        if (savedPos > 0) try { v.seekTo(savedPos.toInt()) } catch (t: Throwable) { }
                        if (wantPlay) {
                            try { v.start() } catch (t: Throwable) { }
                            applySpeed()
                        }
                    }
                    v.setOnCompletionListener {
                        wantPlay = false
                        position = duration
                        savedPos = 0
                        controls = true
                    }
                    v.setOnErrorListener { _, _, _ ->
                        error = "This video can't be played here. Its format or codec is not supported on this device."
                        wantPlay = false
                        prepared = false
                        controls = true
                        true
                    }
                    try { v.setVideoPath(path) } catch (t: Throwable) { error = "Can't open this video." }
                    videoView = v
                    v
                },
            )
        }

        // subtitles
        val cues = subs?.second
        if (ccOn && cues != null && error == null) {
            val line = Subtitles.textAt(cues, position)
            if (line.isNotEmpty()) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().systemBarsPadding()
                        .padding(start = 24.dp, end = 24.dp, bottom = if (controls) 120.dp else 32.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val style = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    Text(line, style = style.copy(color = Color.Black, drawStyle = Stroke(width = 6f, join = StrokeJoin.Round)))
                    Text(line, style = style.copy(color = Color.White))
                }
            }
        }

        // tap to show/hide controls, double-tap the sides to skip 10 s
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(
                    onTap = { controls = !controls; touchTick++ },
                    onDoubleTap = { o ->
                        if (o.x < size.width / 2f) { seekBy(-10_000); seekHint = "− 10 s" } else { seekBy(10_000); seekHint = "+ 10 s" }
                        touchTick++
                    },
                )
            },
        )

        seekHint?.let { h ->
            Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text(h, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (!prepared && error == null) CircularProgressIndicator(color = Color.White)

        val err = error
        if (err != null) {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Ic.Video, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text(err, color = Color.White, textAlign = TextAlign.Center, fontSize = 15.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { if (!Opener.openWith(ctx, path, "video/*")) toast(ctx, "No app can open this file") }) {
                    Text("Open with another app")
                }
            }
        }

        if (controls || err != null) {
            // top bar
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).systemBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White) }
                Text(nameOf(path), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, modifier = Modifier.weight(1f))
                if (err == null) {
                    if (subs != null) {
                        TextButton(onClick = { ccOn = !ccOn; touchTick++ }) {
                            Text("CC", color = if (ccOn) LocalExtra.current.accent else Color.White.copy(alpha = 0.6f), fontWeight = FontWeight.Bold)
                        }
                    }
                    Box {
                        TextButton(onClick = { speedMenu = true }) { Text(speedLabel(speed), color = Color.White) }
                        DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                            for (s in SPEEDS) {
                                DropdownMenuItem(text = { Text(speedLabel(s) + if (s == speed) "  ✓" else "") }, onClick = { speed = s; speedMenu = false })
                            }
                        }
                    }
                    TextButton(onClick = { fill = !fill; touchTick++ }) { Text(if (fill) "Fill" else "Fit", color = Color.White) }
                    TextButton(onClick = {
                        val now = landscape ?: (ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
                        landscape = !now
                        touchTick++
                    }) { Text("Rotate", color = Color.White) }
                }
            }
        }

        if (controls && err == null) {
            // centre transport
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                TextButton(onClick = { seekBy(-10_000); touchTick++ }, enabled = prepared) { Text("− 10", color = Color.White, fontSize = 18.sp) }
                IconButton(
                    onClick = { if (wantPlay) pause() else play() },
                    enabled = prepared,
                    modifier = Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                ) {
                    Icon(if (wantPlay) Ic.Pause else Icons.Default.PlayArrow, contentDescription = if (wantPlay) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(44.dp))
                }
                TextButton(onClick = { seekBy(10_000); touchTick++ }, enabled = prepared) { Text("+ 10", color = Color.White, fontSize = 18.sp) }
            }

            // seek bar
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).systemBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                val max = duration.coerceAtLeast(1L).toFloat()
                Slider(
                    value = if (dragging) dragValue else position.toFloat().coerceIn(0f, max),
                    onValueChange = { dragging = true; dragValue = it },
                    onValueChangeFinished = {
                        val target = dragValue.toLong()
                        try { videoView?.seekTo(target.toInt()) } catch (t: Throwable) { }
                        position = target
                        savedPos = target
                        dragging = false
                    },
                    valueRange = 0f..max,
                    enabled = prepared && duration > 0,
                    colors = SliderDefaults.colors(thumbColor = LocalExtra.current.accent, activeTrackColor = LocalExtra.current.accent, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(formatDuration(if (dragging) dragValue.toLong() else position), color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    val subName = subs?.first
                    if (subName != null && ccOn) {
                        Text(subName, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(2f), textAlign = TextAlign.Center)
                        Spacer(Modifier.weight(1f))
                    }
                    Text(formatDuration(duration), color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}
