@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn as UnstableOptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

private const val VIDEO_CODEC_ERROR = "This video can't be played here. Its format or codec is not supported on this device."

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

/** A subtitle file found next to the video. */
private class VideoSidecar(val config: MediaItem.SubtitleConfiguration, val name: String)

/** One selectable embedded or sidecar track for the tracks menu. */
private class VideoTrackChoice(val type: Int, val label: String, val selected: Boolean, val group: TrackGroup, val index: Int)

private fun videoSubtitleMime(ext: String): String? = when (ext) {
    "srt" -> MimeTypes.APPLICATION_SUBRIP
    "vtt" -> MimeTypes.TEXT_VTT
    "ssa", "ass" -> MimeTypes.TEXT_SSA
    else -> null
}

/**
 * Subtitle files next to the video: name.srt / .vtt / .ssa / .ass, then name.<lang>.<ext>.
 * The exact-name file (or else the first one found) is marked default. Blocking.
 */
private fun findVideoSidecars(videoPath: String): List<VideoSidecar> {
    return try {
        if (!videoPath.startsWith("/")) return emptyList()
        val dir = File(parentOf(videoPath))
        val base = splitName(nameOf(videoPath)).first
        val prefix = "$base.".lowercase(Locale.ROOT)
        val names = dir.list() ?: return emptyList()
        val found = names.filter { n ->
            val l = n.lowercase(Locale.ROOT)
            l.startsWith(prefix) && videoSubtitleMime(extOf(l)) != null
        }.sortedWith { a, b ->
            val ea = if (a.length - extOf(a).length - 1 == base.length) 0 else 1
            val eb = if (b.length - extOf(b).length - 1 == base.length) 0 else 1
            if (ea != eb) ea - eb else naturalCompare(a, b)
        }
        found.mapIndexedNotNull { i, n ->
            val f = File(dir, n)
            if (!f.isFile || !f.canRead()) return@mapIndexedNotNull null
            val ext = extOf(n.lowercase(Locale.ROOT))
            val mime = videoSubtitleMime(ext) ?: return@mapIndexedNotNull null
            val uri = playbackUriOf(f.absolutePath) ?: return@mapIndexedNotNull null
            val middle = n.substring(base.length, n.length - ext.length).trim('.')
            val b = MediaItem.SubtitleConfiguration.Builder(uri).setMimeType(mime).setId("sidecar:$n")
            if (Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8})?").matches(middle)) b.setLanguage(middle.replace('_', '-'))
            b.setLabel(if (middle.isEmpty()) n else middle)
            if (i == 0) b.setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            VideoSidecar(b.build(), n)
        }
    } catch (t: Throwable) {
        emptyList()
    }
}

private fun videoTrackLabel(f: Format, type: Int, n: Int): String {
    val parts = ArrayList<String>()
    val label = f.label
    if (!label.isNullOrBlank()) parts.add(label)
    val lang = f.language
    if (!lang.isNullOrBlank() && lang != "und") {
        val shown = try { Locale.forLanguageTag(lang).displayName } catch (t: Throwable) { lang }
        if (shown.isNotBlank() && parts.none { it.equals(shown, ignoreCase = true) }) parts.add(shown)
    }
    if (type == C.TRACK_TYPE_AUDIO && f.channelCount > 0) {
        parts.add(when (f.channelCount) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${f.channelCount} ch" })
    }
    if (parts.isEmpty()) parts.add((if (type == C.TRACK_TYPE_TEXT) "Subtitles " else "Audio ") + n)
    return parts.joinToString(" · ")
}

private fun videoTrackChoices(tracks: Tracks): List<VideoTrackChoice> {
    val out = ArrayList<VideoTrackChoice>()
    var audioN = 0
    var textN = 0
    for (g in tracks.groups) {
        val type = g.type
        if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue
        for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val n = if (type == C.TRACK_TYPE_AUDIO) ++audioN else ++textN
            out.add(VideoTrackChoice(type, videoTrackLabel(g.getTrackFormat(i), type, n), g.isTrackSelected(i), g.mediaTrackGroup, i))
        }
    }
    return out
}

/** True when the file has video tracks and the device can decode none of them. */
private fun videoUnsupported(tracks: Tracks): Boolean {
    var hasVideo = false
    for (g in tracks.groups) {
        if (g.type != C.TRACK_TYPE_VIDEO) continue
        hasVideo = true
        if (g.isSupported) return false
    }
    return hasVideo
}

private fun videoAspect(w: Int, h: Int): Rational? {
    if (w <= 0 || h <= 0) return null
    val r = w.toFloat() / h.toFloat()
    return when {
        r > 2.39f -> Rational(239, 100)
        r < 1f / 2.39f -> Rational(100, 239)
        else -> Rational(w, h)
    }
}

@UnstableOptIn(UnstableApi::class)
private fun buildVideoPlayer(ctx: Context): ExoPlayer? = try {
    val attrs = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()
    ExoPlayer.Builder(ctx)
        .setMediaSourceFactory(playbackMediaSourceFactory(ctx))
        .setAudioAttributes(attrs, true)
        .setHandleAudioBecomingNoisy(true)
        .build()
} catch (t: Throwable) {
    null
}

@UnstableOptIn(UnstableApi::class)
private fun newVideoPlayerView(c: Context, exo: ExoPlayer?): PlayerView {
    val v = PlayerView(c)
    v.useController = false
    v.setShutterBackgroundColor(android.graphics.Color.BLACK)
    v.setKeepContentOnPlayerReset(true)
    val sv = v.subtitleView
    if (sv != null) {
        sv.setUserDefaultStyle()
        sv.setUserDefaultTextSize()
    }
    v.player = exo
    return v
}

@UnstableOptIn(UnstableApi::class)
private fun updateVideoPlayerView(v: PlayerView, fill: Boolean, controlsShown: Boolean) {
    v.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
    v.subtitleView?.setBottomPaddingFraction(if (controlsShown) 0.2f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
}

@Composable
fun VideoPlayerScreen(path: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { activityOf(ctx) }
    val compActivity = activity as? ComponentActivity
    val lifecycleOwner = LocalLifecycleOwner.current

    var savedPos by rememberSaveable(path) { mutableLongStateOf(0L) }
    var wantPlay by rememberSaveable(path) { mutableStateOf(true) }
    var speed by rememberSaveable(path) { mutableFloatStateOf(1f) }
    var fill by rememberSaveable(path) { mutableStateOf(false) }
    var ccOn by rememberSaveable(path) { mutableStateOf(true) }
    var landscape by rememberSaveable(path) { mutableStateOf<Boolean?>(null) }
    val originalOrientation = rememberSaveable(path) { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }

    val exo: ExoPlayer? = remember { buildVideoPlayer(ctx) }
    var prepared by remember { mutableStateOf(false) }
    var duration by remember { mutableLongStateOf(0L) }
    var position by remember { mutableLongStateOf(savedPos) }
    var videoW by remember { mutableIntStateOf(0) }
    var videoH by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(if (exo == null) "Can't open this video." else null) }
    var controls by remember { mutableStateOf(true) }
    var touchTick by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var speedMenu by remember { mutableStateOf(false) }
    var tracksMenu by remember { mutableStateOf(false) }
    var seekHint by remember { mutableStateOf<String?>(null) }
    var sidecars by remember { mutableStateOf<List<VideoSidecar>>(emptyList()) }
    var choices by remember { mutableStateOf<List<VideoTrackChoice>>(emptyList()) }
    var inPip by remember { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    val pipSupported = remember(ctx) {
        Build.VERSION.SDK_INT >= 26 && compActivity != null &&
            (try { ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) } catch (t: Throwable) { false })
    }

    fun applyTextEnabled(on: Boolean) {
        val p = exo ?: return
        try {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on).build()
        } catch (t: Throwable) { }
    }

    fun selectTrack(c: VideoTrackChoice) {
        val p = exo ?: return
        try {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(c.type, false)
                .setOverrideForType(TrackSelectionOverride(c.group, c.index))
                .build()
            if (c.type == C.TRACK_TYPE_TEXT) ccOn = true
        } catch (t: Throwable) { }
    }

    fun play() {
        val p = exo ?: return
        wantPlay = true
        try {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        } catch (t: Throwable) { }
        touchTick++
    }

    fun pause() {
        val p = exo
        wantPlay = false
        if (p != null) {
            try { p.pause(); savedPos = p.currentPosition; position = savedPos } catch (t: Throwable) { }
        }
        controls = true
    }

    fun seekBy(deltaMs: Long) {
        val p = exo ?: return
        if (!prepared) return
        val target = (position + deltaMs).coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)
        try { p.seekTo(target) } catch (t: Throwable) { }
        position = target
        savedPos = target
    }

    fun enterPip() {
        val a = activity ?: return
        if (!pipSupported || Build.VERSION.SDK_INT < 26) return
        try {
            val b = PictureInPictureParams.Builder()
            val r = videoAspect(videoW, videoH)
            if (r != null) b.setAspectRatio(r)
            a.enterPictureInPictureMode(b.build())
        } catch (t: Throwable) {
            // supportsPictureInPicture missing from the manifest, or PiP turned off for this app
        }
    }

    // player events -> compose state
    DisposableEffect(exo) {
        val p = exo
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        prepared = true
                        val d = p?.duration ?: C.TIME_UNSET
                        duration = if (d == C.TIME_UNSET || d < 0) 0L else d
                    }
                    Player.STATE_ENDED -> {
                        wantPlay = false
                        position = duration
                        savedPos = 0
                        controls = true
                        try { p?.pause() } catch (t: Throwable) { }
                    }
                    else -> { }
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // audio focus loss, headphones unplugged, ...
                if (!playWhenReady && wantPlay && p?.playbackState != Player.STATE_ENDED) {
                    wantPlay = false
                    controls = true
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoW = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt().coerceAtLeast(1)
                    videoH = videoSize.height
                }
            }
            override fun onTracksChanged(tracks: Tracks) {
                choices = videoTrackChoices(tracks)
                if (videoUnsupported(tracks)) {
                    error = VIDEO_CODEC_ERROR
                    wantPlay = false
                    prepared = false
                    controls = true
                    try { p?.stop() } catch (t: Throwable) { }
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                val io = e.errorCode in 2000..2999
                error = if (io) "Can't open this video." else VIDEO_CODEC_ERROR
                wantPlay = false
                prepared = false
                controls = true
            }
        }
        try { p?.addListener(listener) } catch (t: Throwable) { }
        onDispose {
            try { p?.removeListener(listener) } catch (t: Throwable) { }
            try { p?.release() } catch (t: Throwable) { }
        }
    }

    // find sidecar subtitles, then load the video
    LaunchedEffect(exo, path) {
        val p = exo ?: return@LaunchedEffect
        val found = withContext(Dispatchers.IO) { findVideoSidecars(path) }
        sidecars = found
        val uri = playbackUriOf(path)
        if (uri == null) { error = "Can't open this video."; return@LaunchedEffect }
        try {
            val item = MediaItem.Builder().setUri(uri).setSubtitleConfigurations(found.map { it.config }).build()
            if (!ccOn) applyTextEnabled(false)
            p.setPlaybackSpeed(speed)
            p.setMediaItem(item, savedPos.coerceAtLeast(0L))
            p.playWhenReady = wantPlay
            p.prepare()
        } catch (t: Throwable) {
            error = "Can't open this video."
        }
    }

    // poll the position a few times a second while playing
    LaunchedEffect(wantPlay, prepared, exo) {
        val p = exo ?: return@LaunchedEffect
        while (wantPlay && prepared) {
            try {
                val pos = p.currentPosition
                if (!dragging) position = pos
                savedPos = pos
            } catch (t: Throwable) { }
            delay(200)
        }
    }

    // auto-hide the controls while playing
    LaunchedEffect(controls, wantPlay, touchTick, dragging, speedMenu, tracksMenu) {
        if (controls && wantPlay && !dragging && !speedMenu && !tracksMenu && error == null) {
            delay(3500)
            controls = false
        }
    }

    LaunchedEffect(seekHint) {
        if (seekHint != null) { delay(700); seekHint = null }
    }

    LaunchedEffect(speed) { try { exo?.setPlaybackSpeed(speed) } catch (t: Throwable) { } }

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

    // Picture-in-picture: auto-enter on API 31+, onUserLeaveHint below that; track the mode to hide the controls
    val canAutoPip = wantPlay && prepared && error == null && pipSupported
    val canAutoPipNow by rememberUpdatedState(canAutoPip)
    LaunchedEffect(canAutoPip, videoW, videoH) {
        val a = activity ?: return@LaunchedEffect
        if (!pipSupported || Build.VERSION.SDK_INT < 31) return@LaunchedEffect
        try {
            val b = PictureInPictureParams.Builder().setAutoEnterEnabled(canAutoPip)
            val r = videoAspect(videoW, videoH)
            if (r != null) b.setAspectRatio(r)
            a.setPictureInPictureParams(b.build())
        } catch (t: Throwable) { }
    }
    DisposableEffect(compActivity) {
        val a = compActivity
        val pipListener = Consumer<PictureInPictureModeChangedInfo> { info ->
            inPip = info.isInPictureInPictureMode
            if (inPip) { controls = false; speedMenu = false; tracksMenu = false }
        }
        val leaveHint = Runnable { if (Build.VERSION.SDK_INT < 31 && canAutoPipNow) enterPip() }
        if (a != null) {
            try { a.addOnPictureInPictureModeChangedListener(pipListener) } catch (t: Throwable) { }
            try { a.addOnUserLeaveHintListener(leaveHint) } catch (t: Throwable) { }
        }
        onDispose {
            if (a != null) {
                try { a.removeOnPictureInPictureModeChangedListener(pipListener) } catch (t: Throwable) { }
                try { a.removeOnUserLeaveHintListener(leaveHint) } catch (t: Throwable) { }
                if (Build.VERSION.SDK_INT >= 31 && pipSupported) {
                    try { a.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) } catch (t: Throwable) { }
                }
            }
        }
    }

    // pause when the app goes to the background (but keep playing in picture-in-picture)
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            val bg = when (event) {
                Lifecycle.Event.ON_PAUSE -> activity?.isInPictureInPictureMode != true
                Lifecycle.Event.ON_STOP -> true
                else -> false
            }
            val p = exo
            if (bg && p != null && wantPlay) {
                try { savedPos = p.currentPosition; p.pause() } catch (t: Throwable) { }
                wantPlay = false
                controls = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    DisposableEffect(Unit) {
        onDispose {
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

    val showControls = controls && !inPip

    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds(), contentAlignment = Alignment.Center) {
        if (error == null && exo != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c -> newVideoPlayerView(c, exo) },
                update = { v -> updateVideoPlayerView(v, fill, showControls) },
                onRelease = { v -> v.player = null },
            )
        }

        // tap to show/hide controls, double-tap the sides to skip 10 s
        if (!inPip) {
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
        }

        seekHint?.let { h ->
            if (!inPip) {
                Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Text(h, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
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

        val hasText = choices.any { it.type == C.TRACK_TYPE_TEXT }
        val audioCount = choices.count { it.type == C.TRACK_TYPE_AUDIO }

        if ((showControls || err != null) && !inPip) {
            // top bar
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).systemBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White) }
                Text(nameOf(path), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, modifier = Modifier.weight(1f))
                if (err == null) {
                    if (hasText) {
                        TextButton(onClick = { ccOn = !ccOn; applyTextEnabled(ccOn); touchTick++ }) {
                            Text("CC", color = if (ccOn) LocalExtra.current.accent else Color.White.copy(alpha = 0.6f), fontWeight = FontWeight.Bold)
                        }
                    }
                    if (hasText || audioCount > 1) {
                        Box {
                            TextButton(onClick = { tracksMenu = true }) { Text("Tracks", color = Color.White) }
                            DropdownMenu(expanded = tracksMenu, onDismissRequest = { tracksMenu = false }) {
                                if (hasText) {
                                    Text("Subtitles", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                                    DropdownMenuItem(
                                        text = { Text("Off" + if (!ccOn) "  ✓" else "") },
                                        onClick = { ccOn = false; applyTextEnabled(false); tracksMenu = false },
                                    )
                                    for (c in choices.filter { it.type == C.TRACK_TYPE_TEXT }) {
                                        DropdownMenuItem(
                                            text = { Text(c.label + if (ccOn && c.selected) "  ✓" else "") },
                                            onClick = { selectTrack(c); tracksMenu = false },
                                        )
                                    }
                                }
                                if (audioCount > 1) {
                                    if (hasText) HorizontalDivider()
                                    Text("Audio", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                                    for (c in choices.filter { it.type == C.TRACK_TYPE_AUDIO }) {
                                        DropdownMenuItem(
                                            text = { Text(c.label + if (c.selected) "  ✓" else "") },
                                            onClick = { selectTrack(c); tracksMenu = false },
                                        )
                                    }
                                }
                            }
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
                    if (pipSupported) {
                        TextButton(onClick = { enterPip() }, enabled = prepared) { Text("PiP", color = Color.White) }
                    }
                }
            }
        }

        if (showControls && err == null) {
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
                        try { exo?.seekTo(target) } catch (t: Throwable) { }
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
                    val subName = choices.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.selected }?.label ?: sidecars.firstOrNull()?.name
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
