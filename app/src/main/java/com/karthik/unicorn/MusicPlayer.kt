@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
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
 * App-wide music playback. The player lives in PlaybackService (a Media3 MediaSessionService), so
 * music keeps going when the app is in the background or swiped away, with the media notification,
 * lock-screen and headset controls. This object talks to it through a MediaController that connects
 * asynchronously; commands issued before the connection completes are applied once it does.
 * All public methods must be called on the main thread.
 */
object MusicPlayer {
    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    private val _options = MutableStateFlow(MusicOptions())
    val options: StateFlow<MusicOptions> = _options.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var app: Context? = null
    private var controller: MediaController? = null
    private var connectFuture: ListenableFuture<MediaController>? = null
    private val pending = ArrayList<(MediaController) -> Unit>()
    private var itemsLoaded = false           // the session's player holds our queue
    private var generation = 0
    private var failuresInRow = 0
    private var askedNotify = false
    private var titledId: String? = null      // path whose tags were last looked up
    private val infoCache = HashMap<String, TrackInfo>()

    private val ticker = object : Runnable {
        override fun run() {
            val c = controller
            if (c != null && itemsLoaded && _state.value.playing) {
                val pos = try { c.currentPosition.coerceAtLeast(0L) } catch (t: Throwable) { _state.value.positionMs }
                _state.value = _state.value.copy(positionMs = pos)
                main.postDelayed(this, 500)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { sync() }
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) failuresInRow = 0 }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) main.post { onQueueEnded() }
        }
        override fun onPlayerError(error: PlaybackException) { main.post { skipUnplayable() } }
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) { main.post { onLost(controller) } }
    }

    // ------------------------------------------------------------------ public API

    /** Replaces the queue with `paths` and starts playing paths[index]. */
    fun play(ctx: Context, paths: List<String>, index: Int) {
        app = ctx.applicationContext
        val wanted = paths.getOrNull(index)
        val q = paths.filter { playbackUriOf(it) != null }
        if (q.isEmpty()) { stop(); return }
        val start = (if (wanted != null) q.indexOf(wanted) else -1).let { if (it >= 0) it else index.coerceIn(0, q.lastIndex) }
        _state.value = MusicState(queue = q, index = start, playing = true, title = cachedTitle(q[start]))
        failuresInRow = 0
        titledId = null
        askNotifyOnce()
        loadQueue(start, 0L, true)
        loadTitle(q[start])
    }

    /** Plays queue[index] of the current queue. */
    fun playAt(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        failuresInRow = 0
        val c = controller
        if (c == null || !itemsLoaded) {
            _state.value = _state.value.copy(index = index, positionMs = 0, durationMs = 0, playing = true, title = cachedTitle(q[index]))
            loadQueue(index, 0L, true)
            return
        }
        playIndex(c, index)
    }

    fun toggle() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val c = controller
        if (s.playing) {
            _state.value = s.copy(playing = false)
            main.removeCallbacks(ticker)
            withController { it.pause() }
        } else if (c == null || !itemsLoaded || safe(0) { c.mediaItemCount } == 0) {
            _state.value = s.copy(playing = true)
            loadQueue(s.index.coerceAtLeast(0), s.positionMs, true)
        } else {
            try {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(c.currentMediaItemIndex)
                c.play()
            } catch (t: Throwable) { }
        }
    }

    fun next() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        failuresInRow = 0
        val c = controller
        if (c == null || !itemsLoaded) {
            val n = (s.index + 1).let { if (it > s.queue.lastIndex) 0 else it }
            playAt(n)
            return
        }
        val n = neighbourIndex(c, +1) ?: return
        playIndex(c, n)
    }

    fun previous() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val c = controller
        if (c == null || !itemsLoaded) {
            val n = (s.index - 1).let { if (it < 0) s.queue.lastIndex else it }
            failuresInRow = 0
            playAt(n)
            return
        }
        val pos = safe(s.positionMs) { c.currentPosition }
        if (pos > 3000) { seekTo(0); return }
        failuresInRow = 0
        val n = neighbourIndex(c, -1) ?: return
        playIndex(c, n)
    }

    fun seekTo(ms: Long) {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val d = s.durationMs
        val target = if (d > 0) ms.coerceIn(0, d) else ms.coerceAtLeast(0)
        _state.value = s.copy(positionMs = target)
        val c = controller
        if (c != null && itemsLoaded) {
            try { c.seekTo(target) } catch (t: Throwable) { }
        } else if (connectFuture != null && pending.isNotEmpty()) {
            pending.add { it.seekTo(target) }   // applied after the queued load
        }
    }

    /** Stops and clears the queue. The service then has no media and no controller, so it stops. */
    fun stop() {
        generation++
        main.removeCallbacks(ticker)
        pending.clear()
        val f = connectFuture
        connectFuture = null
        if (f != null) try { MediaController.releaseFuture(f) } catch (t: Throwable) { }
        val c = controller
        controller = null
        itemsLoaded = false
        titledId = null
        if (c != null) {
            try { c.removeListener(playerListener) } catch (t: Throwable) { }
            try { c.stop(); c.clearMediaItems() } catch (t: Throwable) { }
            try { c.release() } catch (t: Throwable) { }
        }
        _state.value = MusicState()
    }

    fun setShuffle(on: Boolean) {
        _options.value = _options.value.copy(shuffle = on)
        val c = controller
        if (c != null && itemsLoaded) try { c.shuffleModeEnabled = on } catch (t: Throwable) { }
    }

    fun cycleRepeat() {
        val r = _options.value.repeat
        val nextMode = when (r) { MusicRepeat.OFF -> MusicRepeat.ALL; MusicRepeat.ALL -> MusicRepeat.ONE; MusicRepeat.ONE -> MusicRepeat.OFF }
        _options.value = _options.value.copy(repeat = nextMode)
        val c = controller
        if (c != null && itemsLoaded) try { c.repeatMode = repeatModeOf(nextMode) } catch (t: Throwable) { }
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

    private inline fun <T> safe(fallback: T, block: () -> T): T = try { block() } catch (t: Throwable) { fallback }

    private fun repeatModeOf(r: MusicRepeat): Int = when (r) {
        MusicRepeat.OFF -> Player.REPEAT_MODE_OFF
        MusicRepeat.ALL -> Player.REPEAT_MODE_ALL
        MusicRepeat.ONE -> Player.REPEAT_MODE_ONE
    }

    private fun repeatOf(mode: Int): MusicRepeat = when (mode) {
        Player.REPEAT_MODE_ONE -> MusicRepeat.ONE
        Player.REPEAT_MODE_ALL -> MusicRepeat.ALL
        else -> MusicRepeat.OFF
    }

    /** Asks for the notification permission once, the first time music starts. Playback works either way. */
    private fun askNotifyOnce() {
        if (askedNotify) return
        askedNotify = true
        try { NotifyAsk.request() } catch (t: Throwable) { }
    }

    private fun cachedTitle(path: String): String {
        val i = synchronized(infoCache) { infoCache[path] } ?: return nameOf(path)
        return if (i.artist.isNotEmpty()) i.title + " - " + i.artist else i.title
    }

    private fun mediaItemOf(path: String): MediaItem {
        val i = synchronized(infoCache) { infoCache[path] }
        val meta = MediaMetadata.Builder()
        meta.setTitle(i?.title ?: splitName(nameOf(path)).first)
        if (i != null && i.artist.isNotEmpty()) meta.setArtist(i.artist)
        if (i != null && i.album.isNotEmpty()) meta.setAlbumTitle(i.album)
        val b = MediaItem.Builder().setMediaId(path).setMediaMetadata(meta.build())
        val uri = playbackUriOf(path)
        if (uri != null) b.setUri(uri)
        return b.build()
    }

    /** Runs `block` on the connected controller now, or once the connection completes. */
    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null && safe(false) { c.isConnected }) {
            try { block(c) } catch (t: Throwable) { }
            return
        }
        pending.add(block)
        connect()
    }

    private fun connect() {
        if (connectFuture != null) return
        val ctx = app ?: return
        try {
            val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
            val f = MediaController.Builder(ctx, token).setListener(controllerListener).buildAsync()
            connectFuture = f
            f.addListener({ onConnected(f) }, ContextCompat.getMainExecutor(ctx))
        } catch (t: Throwable) {
            connectFuture = null
            connectFailed()
        }
    }

    private fun onConnected(f: ListenableFuture<MediaController>) {
        if (connectFuture !== f) {
            // stop() was called while connecting
            try { MediaController.releaseFuture(f) } catch (t: Throwable) { }
            return
        }
        connectFuture = null
        val c = try { futureResult(f) } catch (t: Throwable) { null }
        if (c == null) { connectFailed(); return }
        controller = c
        try { c.addListener(playerListener) } catch (t: Throwable) { }
        val ops = pending.toList()
        pending.clear()
        for (op in ops) try { op(c) } catch (t: Throwable) { }
        sync()
    }

    private fun futureResult(f: java.util.concurrent.Future<MediaController>): MediaController = f.get()

    private fun connectFailed() {
        pending.clear()
        _state.value = _state.value.copy(playing = false)
        app?.let { toast(it, "Can't start playback") }
    }

    /** The service went away (for example it was stopped from the notification). Keep the queue so play restarts it. */
    private fun onLost(c: MediaController) {
        if (controller !== c) { try { c.release() } catch (t: Throwable) { }; return }
        controller = null
        itemsLoaded = false
        main.removeCallbacks(ticker)
        try { c.release() } catch (t: Throwable) { }
        _state.value = _state.value.copy(playing = false)
    }

    /** Sends the whole queue to the service and starts at `index`. */
    private fun loadQueue(index: Int, positionMs: Long, play: Boolean) {
        val q = _state.value.queue
        if (index !in q.indices) return
        val items = q.map { mediaItemOf(it) }
        withController { c ->
            c.setMediaItems(items, index, positionMs.coerceAtLeast(0L))
            val o = _options.value
            c.shuffleModeEnabled = o.shuffle
            c.repeatMode = repeatModeOf(o.repeat)
            c.prepare()
            if (play) c.play()
            itemsLoaded = true
        }
    }

    private fun playIndex(c: MediaController, index: Int) {
        try {
            c.seekToDefaultPosition(index)
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        } catch (t: Throwable) { }
    }

    /** The queue index after/before the current one in play order, wrapping at the ends. */
    private fun neighbourIndex(c: MediaController, step: Int): Int? = try {
        val tl = c.currentTimeline
        if (tl.isEmpty) null else {
            val cur = c.currentMediaItemIndex
            val sh = c.shuffleModeEnabled
            val n = if (step > 0) tl.getNextWindowIndex(cur, Player.REPEAT_MODE_OFF, sh) else tl.getPreviousWindowIndex(cur, Player.REPEAT_MODE_OFF, sh)
            if (n != C.INDEX_UNSET) n else if (step > 0) tl.getFirstWindowIndex(sh) else tl.getLastWindowIndex(sh)
        }
    } catch (t: Throwable) {
        null
    }

    /** Mirrors the controller into the StateFlow. Runs on the main thread from Player.Listener. */
    private fun sync() {
        val c = controller ?: return
        if (!itemsLoaded) return
        try {
            val count = c.mediaItemCount
            if (count == 0) {
                // the queue was cleared from outside (for example the notification was dismissed)
                itemsLoaded = false
                main.removeCallbacks(ticker)
                _state.value = _state.value.copy(playing = false)
                return
            }
            val old = _state.value
            val q = old.queue
            val idx = c.currentMediaItemIndex
            val path = c.currentMediaItem?.mediaId
            val index = when {
                path != null && q.getOrNull(idx) == path -> idx
                path != null && q.indexOf(path) >= 0 -> q.indexOf(path)
                else -> idx.coerceIn(0, (q.size - 1).coerceAtLeast(0))
            }
            val ps = c.playbackState
            val playing = c.playWhenReady && ps != Player.STATE_ENDED && ps != Player.STATE_IDLE
            val d = c.duration
            val dur = if (d == C.TIME_UNSET || d < 0) 0L else d
            val pos = c.currentPosition.coerceAtLeast(0L)
            var title = old.title
            val p = q.getOrNull(index)
            if (p != null && (index != old.index || p != titledId)) {
                title = cachedTitle(p)
                loadTitle(p)
            }
            _state.value = old.copy(index = index, playing = playing, positionMs = pos, durationMs = dur, title = title)
            val o = _options.value
            val shuffle = c.shuffleModeEnabled
            val repeat = repeatOf(c.repeatMode)
            if (o.shuffle != shuffle || o.repeat != repeat) _options.value = MusicOptions(shuffle, repeat)
            main.removeCallbacks(ticker)
            if (playing) main.postDelayed(ticker, 500)
        } catch (t: Throwable) { }
    }

    /** Reads the tags of `path` off the main thread, then shows them in the app and in the notification. */
    private fun loadTitle(path: String) {
        titledId = path
        val gen = generation
        scope.launch {
            val i = withContext(Dispatchers.IO) { info(path) }
            if (gen != generation) return@launch
            val s = _state.value
            if (s.queue.getOrNull(s.index) == path) {
                _state.value = s.copy(title = if (i.artist.isNotEmpty()) i.title + " - " + i.artist else i.title)
            }
            val c = controller ?: return@launch
            if (!itemsLoaded) return@launch
            try {
                val cur = c.currentMediaItem ?: return@launch
                if (cur.mediaId != path) return@launch
                val m = cur.mediaMetadata
                val same = m.title?.toString() == i.title && (m.artist?.toString() ?: "") == i.artist && (m.albumTitle?.toString() ?: "") == i.album
                if (!same) c.replaceMediaItem(c.currentMediaItemIndex, mediaItemOf(path))
            } catch (t: Throwable) { }
        }
    }

    /** A track failed to play: move on, and give up once every track in the queue has failed. */
    private fun skipUnplayable() {
        val c = controller ?: return
        val s = _state.value
        if (s.queue.isEmpty() || !itemsLoaded) return
        failuresInRow++
        if (failuresInRow >= s.queue.size) {
            try { c.pause() } catch (t: Throwable) { }
            _state.value = _state.value.copy(playing = false, positionMs = 0)
            main.removeCallbacks(ticker)
            app?.let { toast(it, if (s.queue.size == 1) "Can't play this file" else "Can't play these files") }
            return
        }
        val n = neighbourIndex(c, +1) ?: return
        try {
            c.seekToDefaultPosition(n)
            c.prepare()
            c.play()
        } catch (t: Throwable) { }
    }

    /** End of the queue with repeat off: stay on the last track, paused at its start. */
    private fun onQueueEnded() {
        val c = controller ?: return
        if (!itemsLoaded) return
        try {
            if (c.playbackState != Player.STATE_ENDED) return
            c.pause()
            c.seekToDefaultPosition(c.currentMediaItemIndex)
        } catch (t: Throwable) { }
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
