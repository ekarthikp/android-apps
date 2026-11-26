@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MusicState(val queue: List<String> = emptyList(), val index: Int = -1, val playing: Boolean = false, val positionMs: Long = 0, val durationMs: Long = 0, val title: String = "")

enum class MusicRepeat(val label: String) { OFF("Repeat off"), ALL("Repeat all"), ONE("Repeat one") }

data class MusicOptions(val shuffle: Boolean = false, val repeat: MusicRepeat = MusicRepeat.ALL)

/** Tags read from a music file. */
data class TrackInfo(val title: String, val artist: String, val album: String)

/**
 * App-wide music playback on android.media.MediaPlayer. No foreground service: it plays while the
 * app's process is alive. All public methods must be called on the main thread.
 */
object MusicPlayer {
    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    private val _options = MutableStateFlow(MusicOptions())
    val options: StateFlow<MusicOptions> = _options.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var app: Context? = null
    private var player: MediaPlayer? = null
    private var prepared = false
    private var generation = 0
    private var failuresInRow = 0
    private var order: List<Int> = emptyList()      // play order (shuffled or not) of queue indexes
    private var focusRequest: AudioFocusRequest? = null
    private var resumeOnFocus = false
    private var noisyRegistered = false
    private val infoCache = HashMap<String, TrackInfo>()

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val ticker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && prepared && _state.value.playing) {
                val pos = try { p.currentPosition.toLong() } catch (t: Throwable) { _state.value.positionMs }
                _state.value = _state.value.copy(positionMs = pos)
                main.postDelayed(this, 500)
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        main.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> { resumeOnFocus = false; pauseInternal() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    resumeOnFocus = _state.value.playing
                    pauseInternal()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> try { player?.setVolume(0.25f, 0.25f) } catch (t: Throwable) { }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    try { player?.setVolume(1f, 1f) } catch (t: Throwable) { }
                    if (resumeOnFocus) { resumeOnFocus = false; resumeInternal() }
                }
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pauseInternal()
        }
    }

    // ------------------------------------------------------------------ public API

    /** Replaces the queue with `paths` and starts playing paths[index]. */
    fun play(ctx: Context, paths: List<String>, index: Int) {
        app = ctx.applicationContext
        if (paths.isEmpty()) { stop(); return }
        val start = index.coerceIn(0, paths.lastIndex)
        _state.value = MusicState(queue = paths, index = start, title = nameOf(paths[start]))
        rebuildOrder(start)
        failuresInRow = 0
        startAt(start)
    }

    /** Plays queue[index] of the current queue. */
    fun playAt(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        failuresInRow = 0
        startAt(index)
    }

    fun toggle() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        if (s.playing) pauseInternal()
        else if (player == null || !prepared) startAt(s.index.coerceAtLeast(0))
        else resumeInternal()
    }

    fun next() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        failuresInRow = 0
        startAt(neighbour(s.index, +1, wrap = true) ?: return)
    }

    fun previous() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        if (s.positionMs > 3000 && prepared) { seekTo(0); return }
        failuresInRow = 0
        startAt(neighbour(s.index, -1, wrap = true) ?: return)
    }

    fun seekTo(ms: Long) {
        val p = player ?: return
        if (!prepared) return
        val d = _state.value.durationMs
        val target = if (d > 0) ms.coerceIn(0, d) else ms.coerceAtLeast(0)
        try { p.seekTo(target.toInt()) } catch (t: Throwable) { }
        _state.value = _state.value.copy(positionMs = target)
    }

    /** Stops and clears the queue. */
    fun stop() {
        generation++
        releasePlayer()
        abandonFocus()
        resumeOnFocus = false
        order = emptyList()
        _state.value = MusicState()
    }

    fun setShuffle(on: Boolean) {
        _options.value = _options.value.copy(shuffle = on)
        rebuildOrder(_state.value.index.coerceAtLeast(0))
    }

    fun cycleRepeat() {
        val r = _options.value.repeat
        val nextMode = when (r) { MusicRepeat.OFF -> MusicRepeat.ALL; MusicRepeat.ALL -> MusicRepeat.ONE; MusicRepeat.ONE -> MusicRepeat.OFF }
        _options.value = _options.value.copy(repeat = nextMode)
    }

    /** Title, artist and album from the file's tags; falls back to the file name. Blocking. */
    fun info(path: String): TrackInfo {
        synchronized(infoCache) { infoCache[path]?.let { return it } }
        var title = ""
        var artist = ""
        var album = ""
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim() ?: ""
            artist = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))?.trim() ?: ""
            album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim() ?: ""
        } catch (t: Throwable) {
        } finally {
            try { r.release() } catch (t: Throwable) { }
        }
        val info = TrackInfo(if (title.isEmpty()) splitName(nameOf(path)).first else title, artist, album)
        synchronized(infoCache) { if (infoCache.size > 500) infoCache.clear(); infoCache[path] = info }
        return info
    }

    /** Embedded cover picture, scaled so its longer side is at most maxPx. Null when there is none. Blocking. */
    fun coverArt(path: String, maxPx: Int = 1024): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            val bytes = r.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxPx || bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (t: Throwable) {
            null
        } finally {
            try { r.release() } catch (t: Throwable) { }
        }
    }

    // ------------------------------------------------------------------ internals

    private fun rebuildOrder(current: Int) {
        val n = _state.value.queue.size
        if (n == 0) { order = emptyList(); return }
        order = if (_options.value.shuffle) {
            val rest = (0 until n).filter { it != current }.shuffled()
            listOf(current) + rest
        } else (0 until n).toList()
    }

    /** The queue index before/after `index` in play order, or null at the end when not wrapping. */
    private fun neighbour(index: Int, step: Int, wrap: Boolean): Int? {
        if (order.size != _state.value.queue.size) rebuildOrder(index.coerceAtLeast(0))
        if (order.isEmpty()) return null
        val pos = order.indexOf(index).coerceAtLeast(0)
        val np = pos + step
        return when {
            np in order.indices -> order[np]
            !wrap -> null
            np < 0 -> order.last()
            else -> order.first()
        }
    }

    private fun startAt(index: Int) {
        val ctx = app
        val q = _state.value.queue
        if (index !in q.indices) return
        val path = q[index]
        val gen = ++generation
        releasePlayer()
        _state.value = _state.value.copy(index = index, playing = false, positionMs = 0, durationMs = 0, title = nameOf(path))
        loadTitle(path, gen)
        val mp = MediaPlayer()
        player = mp
        prepared = false
        try {
            // Keeps playback going when the screen turns off (needs WAKE_LOCK; harmless if refused).
            try { if (ctx != null) mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK) } catch (t: Throwable) { }
            mp.setAudioAttributes(attrs)
            mp.setOnPreparedListener { p ->
                if (gen != generation) return@setOnPreparedListener
                prepared = true
                failuresInRow = 0
                val d = try { p.duration.toLong().coerceAtLeast(0) } catch (t: Throwable) { 0L }
                _state.value = _state.value.copy(durationMs = d)
                if (ctx != null) requestFocus(ctx)
                try { p.start() } catch (t: Throwable) { }
                _state.value = _state.value.copy(playing = true)
                registerNoisy()
                main.removeCallbacks(ticker)
                main.post(ticker)
            }
            mp.setOnCompletionListener {
                if (gen != generation) return@setOnCompletionListener
                onTrackEnded()
            }
            mp.setOnErrorListener { _, _, _ ->
                if (gen == generation) main.post { skipUnplayable() }
                true
            }
            mp.setDataSource(path)
            mp.prepareAsync()
        } catch (t: Throwable) {
            main.post { if (gen == generation) skipUnplayable() }
        }
    }

    private fun loadTitle(path: String, gen: Int) {
        scope.launch {
            val i = withContext(Dispatchers.IO) { info(path) }
            if (gen == generation) {
                val t = if (i.artist.isNotEmpty()) i.title + " - " + i.artist else i.title
                _state.value = _state.value.copy(title = t)
            }
        }
    }

    private fun skipUnplayable() {
        failuresInRow++
        val s = _state.value
        if (s.queue.isEmpty()) return
        if (failuresInRow >= s.queue.size) {
            releasePlayer()
            _state.value = s.copy(playing = false, positionMs = 0)
            app?.let { toast(it, if (s.queue.size == 1) "Can't play this file" else "Can't play these files") }
            return
        }
        val n = neighbour(s.index, +1, wrap = true)
        if (n == null) { releasePlayer(); _state.value = s.copy(playing = false) } else startAt(n)
    }

    private fun onTrackEnded() {
        val s = _state.value
        when {
            _options.value.repeat == MusicRepeat.ONE -> {
                try { player?.seekTo(0); player?.start() } catch (t: Throwable) { }
                _state.value = s.copy(positionMs = 0)
            }
            else -> {
                val n = neighbour(s.index, +1, wrap = _options.value.repeat == MusicRepeat.ALL)
                if (n != null) startAt(n)
                else {
                    // end of the queue: stay on the last track, paused at the start
                    try { player?.seekTo(0) } catch (t: Throwable) { }
                    _state.value = s.copy(playing = false, positionMs = 0)
                    main.removeCallbacks(ticker)
                    unregisterNoisy()
                }
            }
        }
    }

    private fun pauseInternal() {
        val p = player
        if (p != null && prepared) {
            try { if (p.isPlaying) p.pause() } catch (t: Throwable) { }
            val pos = try { p.currentPosition.toLong() } catch (t: Throwable) { _state.value.positionMs }
            _state.value = _state.value.copy(playing = false, positionMs = pos)
        } else {
            _state.value = _state.value.copy(playing = false)
        }
        main.removeCallbacks(ticker)
        unregisterNoisy()
    }

    private fun resumeInternal() {
        val p = player ?: return
        if (!prepared) return
        app?.let { requestFocus(it) }
        try { p.start() } catch (t: Throwable) { return }
        _state.value = _state.value.copy(playing = true)
        registerNoisy()
        main.removeCallbacks(ticker)
        main.post(ticker)
    }

    private fun releasePlayer() {
        main.removeCallbacks(ticker)
        unregisterNoisy()
        val p = player
        player = null
        prepared = false
        if (p != null) {
            try { p.setOnPreparedListener(null); p.setOnCompletionListener(null); p.setOnErrorListener(null) } catch (t: Throwable) { }
            try { p.reset() } catch (t: Throwable) { }
            try { p.release() } catch (t: Throwable) { }
        }
    }

    private fun requestFocus(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener, main)
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        } catch (t: Throwable) { }
    }

    private fun abandonFocus() {
        val req = focusRequest ?: return
        try {
            val am = app?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.abandonAudioFocusRequest(req)
        } catch (t: Throwable) { }
    }

    private fun registerNoisy() {
        val ctx = app ?: return
        if (noisyRegistered) return
        try {
            ContextCompat.registerReceiver(ctx, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyRegistered = true
        } catch (t: Throwable) { }
    }

    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        noisyRegistered = false
        try { app?.unregisterReceiver(noisyReceiver) } catch (t: Throwable) { }
    }
}

// ---------------------------------------------------------------------- UI

@Composable
private fun rememberCover(path: String?, maxPx: Int): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(initialValue = null, path, maxPx) {
        value = null
        value = if (path == null) null else withContext(Dispatchers.IO) { MusicPlayer.coverArt(path, maxPx)?.asImageBitmap() }
    }
    return bmp
}

@Composable
private fun CoverBox(cover: ImageBitmap?, modifier: Modifier, corner: Int, iconFraction: Float) {
    val accent = LocalExtra.current.accent
    Box(
        modifier.clip(RoundedCornerShape(corner.dp)).background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        if (cover != null) {
            Image(bitmap = cover, contentDescription = "Cover art", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Ic.Music, contentDescription = null, tint = accent, modifier = Modifier.fillMaxSize(iconFraction))
        }
    }
}

/** Slim "now playing" bar. Draws nothing when the queue is empty. */
@Composable
fun MusicMiniBar(onExpand: () -> Unit) {
    val s by MusicPlayer.state.collectAsStateWithLifecycle()
    if (s.queue.isEmpty()) return
    val path = s.queue.getOrNull(s.index)
    val cover = rememberCover(path, 160)
    Column(Modifier.fillMaxWidth().clickable { onExpand() }) {
        val f = if (s.durationMs > 0) (s.positionMs.toFloat() / s.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(
            progress = { f },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = LocalExtra.current.accent,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverBox(cover, Modifier.size(40.dp), 8, 0.6f)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    s.title.ifEmpty { if (path != null) nameOf(path) else "" },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    formatDuration(s.positionMs) + " / " + formatDuration(s.durationMs),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { MusicPlayer.toggle() }) {
                Icon(if (s.playing) Ic.Pause else Icons.Default.PlayArrow, contentDescription = if (s.playing) "Pause" else "Play")
            }
            IconButton(onClick = { MusicPlayer.next() }) { Icon(Ic.SkipNext, contentDescription = "Next") }
            IconButton(onClick = { MusicPlayer.stop() }) { Icon(Icons.Default.Close, contentDescription = "Stop") }
        }
    }
}

/** Full player: cover, tags, seek bar, transport controls, shuffle/repeat and the queue. */
@Composable
fun MusicPlayerScreen(onBack: () -> Unit) {
    val s by MusicPlayer.state.collectAsStateWithLifecycle()
    val opts by MusicPlayer.options.collectAsStateWithLifecycle()
    val path = s.queue.getOrNull(s.index)
    val accent = LocalExtra.current.accent
    val info by produceState<TrackInfo?>(initialValue = null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) { MusicPlayer.info(path) }
    }
    val cover = rememberCover(path, 1024)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()

    Scaffold(topBar = { UnicornTopBar("Now playing", onBack, subtitle = if (s.queue.isEmpty()) null else "${s.index + 1} of ${s.queue.size}") }) { pad ->
        if (s.queue.isEmpty() || path == null) {
            Box(Modifier.fillMaxSize().padding(pad)) {
                EmptyState(Ic.Music, "Nothing playing", "Open a song in any folder. Every song in that folder becomes the queue.")
            }
        } else LazyColumn(Modifier.fillMaxSize().padding(pad), state = listState) {
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CoverBox(cover, Modifier.widthIn(max = 340.dp).fillMaxWidth(0.82f).aspectRatio(1f), 24, 0.45f)
                    Spacer(Modifier.height(20.dp))
                    Text(
                        info?.title ?: splitName(nameOf(path)).first,
                        fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onBackground,
                    )
                    val sub = listOfNotNull(info?.artist?.takeIf { it.isNotEmpty() }, info?.album?.takeIf { it.isNotEmpty() }).joinToString("  ·  ")
                    Text(
                        sub.ifEmpty { "Unknown artist" },
                        fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    val max = s.durationMs.coerceAtLeast(1L).toFloat()
                    Slider(
                        value = if (dragging) dragValue else s.positionMs.toFloat().coerceIn(0f, max),
                        onValueChange = { dragging = true; dragValue = it },
                        onValueChangeFinished = { MusicPlayer.seekTo(dragValue.toLong()); dragging = false },
                        valueRange = 0f..max,
                        enabled = s.durationMs > 0,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(formatDuration(if (dragging) dragValue.toLong() else s.positionMs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        Text(formatDuration(s.durationMs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        IconButton(onClick = { MusicPlayer.previous() }, modifier = Modifier.size(56.dp)) {
                            Icon(Ic.SkipPrev, contentDescription = "Previous", modifier = Modifier.size(32.dp))
                        }
                        Spacer(Modifier.width(16.dp))
                        FilledIconButton(
                            onClick = { MusicPlayer.toggle() },
                            modifier = Modifier.size(72.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent),
                        ) {
                            Icon(if (s.playing) Ic.Pause else Icons.Default.PlayArrow, contentDescription = if (s.playing) "Pause" else "Play", modifier = Modifier.size(40.dp))
                        }
                        Spacer(Modifier.width(16.dp))
                        IconButton(onClick = { MusicPlayer.next() }, modifier = Modifier.size(56.dp)) {
                            Icon(Ic.SkipNext, contentDescription = "Next", modifier = Modifier.size(32.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(selected = opts.shuffle, onClick = { MusicPlayer.setShuffle(!opts.shuffle) }, label = { Text("Shuffle") })
                        FilterChip(selected = opts.repeat != MusicRepeat.OFF, onClick = { MusicPlayer.cycleRepeat() }, label = { Text(opts.repeat.label) })
                    }
                }
            }
            item { SectionTitle("Queue  ·  ${s.queue.size} " + if (s.queue.size == 1) "song" else "songs") }
            itemsIndexed(s.queue) { i, p ->
                val current = i == s.index
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (current) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.background)
                        .clickable { MusicPlayer.playAt(i) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterStart) {
                        if (current && s.playing) Icon(Ic.Music, contentDescription = "Playing", tint = accent, modifier = Modifier.size(18.dp))
                        else Text("${i + 1}", fontSize = 13.sp, color = if (current) accent else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        splitName(nameOf(p)).first, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (current) accent else MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
