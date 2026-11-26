package com.karthik.unicorn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn as UnstableOptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File

/**
 * Uri for a local item: an absolute path, a file:// uri or a content:// uri. Null for anything
 * else (http and every other scheme), so nothing here can ever be streamed from the network.
 */
fun playbackUriOf(path: String): Uri? = try {
    when {
        path.startsWith("/") -> Uri.fromFile(File(path))
        path.startsWith("file://") || path.startsWith("content://") -> Uri.parse(path)
        else -> null
    }
} catch (t: Throwable) {
    null
}

/**
 * Media source factory for local playback only. The base data source (used by DefaultDataSource for
 * any scheme it does not handle itself, which includes http) is a FileDataSource, so no HTTP data
 * source is ever created and an http uri simply fails to open.
 */
@UnstableOptIn(UnstableApi::class)
fun playbackMediaSourceFactory(ctx: Context): DefaultMediaSourceFactory =
    DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, FileDataSource.Factory()))

/**
 * Background music playback: one ExoPlayer and one MediaSession. Media3 posts the media
 * notification, keeps the service in the foreground while playing, and handles lock-screen,
 * Bluetooth and headset controls. MusicPlayer talks to it through a MediaController.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    @UnstableOptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        var built: ExoPlayer? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()
            val player = ExoPlayer.Builder(this)
                .setMediaSourceFactory(playbackMediaSourceFactory(this))
                .setAudioAttributes(attrs, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .build()
            built = player
            val open = Intent(this, MainActivity::class.java)
            open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session = MediaSession.Builder(this, player)
                .setCallback(PlaybackSessionCallback())
                .setSessionActivity(pi)
                // artwork uris load through local data sources only (the default loader has an HTTP base)
                .setBitmapLoader(
                    DataSourceBitmapLoader.Builder(this)
                        .setDataSourceFactory(DefaultDataSource.Factory(this, FileDataSource.Factory()))
                        .setMaximumOutputDimension(MediaSession.getBitmapDimensionLimit(this) * 2 - 1)
                        .build(),
                )
                .build()
        } catch (t: Throwable) {
            session = null
            try { built?.release() } catch (t2: Throwable) { }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiped away from recents: keep playing if music is playing, otherwise stop the service. */
    @UnstableOptIn(UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        val playing = p != null && p.playWhenReady && p.mediaItemCount > 0 &&
            p.playbackState != Player.STATE_ENDED &&
            p.playbackState != Player.STATE_IDLE
        if (!playing) {
            try { this.pauseAllPlayersAndStopSelf() } catch (t: Throwable) { try { this.stopSelf() } catch (t2: Throwable) { } }
        }
    }

    override fun onDestroy() {
        val s = session
        session = null
        if (s != null) {
            try { s.player.release() } catch (t: Throwable) { }
            try { s.release() } catch (t: Throwable) { }
        }
        super.onDestroy()
    }
}

/**
 * Media items arriving from a controller are rebuilt from their mediaId (the file path or content
 * uri), because a MediaItem's local configuration is not trusted across the session boundary.
 * Anything that is not a local file or content uri is dropped.
 */
private class PlaybackSessionCallback : MediaSession.Callback {
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        val out = ArrayList<MediaItem>()
        for (m in mediaItems) {
            val uri = playbackUriOf(m.mediaId) ?: continue
            // fresh item: no DRM, subtitle or ad configuration from the controller (DRM would build an HTTP source)
            out.add(MediaItem.Builder().setMediaId(m.mediaId).setUri(uri).setMediaMetadata(m.mediaMetadata).build())
        }
        return Futures.immediateFuture(out.toMutableList())
    }
}
