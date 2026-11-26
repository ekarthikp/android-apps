# Brief 013: media3
Status: accepted
Created: 2026-11-26

## Goal
Music plays through a Media3 MediaSessionService and video through ExoPlayer, keeping contract G

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/MusicPlayer.kt
- app/src/main/java/com/karthik/unicorn/VideoPlayer.kt
- app/src/main/java/com/karthik/unicorn/MainActivity.kt
- app/src/main/java/com/karthik/unicorn/ExplorerViewModel.kt

## Done when
- run: python3 tools/check.py MusicPlayer.kt PlaybackService.kt VideoPlayer.kt --has 'PlaybackService.kt::MediaSessionService' --has 'MusicPlayer.kt::object MusicPlayer' --has 'MusicPlayer.kt::fun MusicMiniBar(' --has 'VideoPlayer.kt::fun VideoPlayerScreen(' && test -s .omega/requests/013.md

## Notes
Version 1.1. You own MusicPlayer.kt, VideoPlayer.kt and a new PlaybackService.kt (all in app/src/main/java/com/karthik/unicorn/). Goal: playback done properly with AndroidX Media3, replacing the bare android.media.MediaPlayer and VideoView. Why: today music dies when the app is swiped away, and Android 17 blocks background audio from any app that has no media foreground service.

First look up the current stable androidx.media3 version and API on developer.android.com (media3 release notes, "Background playback with a MediaSessionService", ExoPlayer guides). Use the stable line, not alpha/beta. Write the dependencies and manifest entries you need to .omega/requests/013.md (exact Gradle lines; the <service> element with android:foregroundServiceType="mediaPlayback" and its MediaSessionService intent-filter; the permissions FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PLAYBACK, POST_NOTIFICATIONS; android:supportsPictureInPicture for MainActivity if you use PiP). Do not edit Gradle or the manifest yourself.

Hard rule: this app has no INTERNET or ACCESS_NETWORK_STATE permission and the manifest strips both. Play only file:// and content:// items; never build an HTTP data source; make sure nothing you call needs the network-state permission to avoid a SecurityException (ExoPlayer's network type observer catches it; confirm).

Music
- PlaybackService : MediaSessionService holding one ExoPlayer and one MediaSession (audio attributes for music with handleAudioFocus = true, setHandleAudioBecomingNoisy(true), wake mode local). Media3 then provides the notification, lock-screen and headset controls. onTaskRemoved: keep playing if playing, otherwise stop the service. Release everything in onDestroy.
- object MusicPlayer keeps contract G in docs/ARCHITECTURE.md EXACTLY (state: StateFlow<MusicState>, play(ctx, paths, index), toggle, next, previous, seekTo, stop) plus the extra members that exist today and are used by the screens (shuffle/repeat, playAt, track info, cover art): read the current MusicPlayer.kt first and keep every public name that MainActivity.kt, ExplorerViewModel.kt or your own screens call. Internally it talks to the service through a MediaController (connect asynchronously; commands issued before the connection completes are applied when it does). The StateFlow is fed from Player.Listener callbacks plus a position ticker while playing. stop() clears the queue and lets the service stop.
- Call NotifyAsk.request() (contract in the "Version 1.1 rules" section) the first time playback starts, so the user is asked for the notification permission once; playback must work whether or not it is granted.
- MusicMiniBar and MusicPlayerScreen keep their signatures and behaviour.

Video
- VideoPlayerScreen(path, onBack) keeps its signature. Use ExoPlayer with androidx.media3.ui.PlayerView inside AndroidView (useController = false) and keep the existing Compose controls (play/pause, seek bar, +/- 10 s and double-tap, speed, fit/fill, rotate, auto-hide, keep screen on, hidden system bars, position kept across configuration change).
- Subtitles: add same-name sidecar files (.srt, .vtt, .ssa/.ass, also name.<lang>.srt) through MediaItem.SubtitleConfiguration and let PlayerView's SubtitleView render them; also list embedded subtitle and audio tracks in a small menu (off / each track) using the player's track selection parameters. The CC toggle switches text tracks on and off.
- Picture-in-picture: a PiP button, and auto-enter when the user leaves while playing (API 26+ enterPictureInPictureMode with PictureInPictureParams; hide the controls in PiP). Only if you can do it safely from a Composable hosted in MainActivity (a ComponentActivity); otherwise leave PiP out and say so.
- Unsupported codec or broken file: the existing message with "Open with another app".
- Release the player on dispose and pause in the background (unless in PiP).

Subtitles.kt and its test stay as they are (the info sheet or other code may still use the parser); do not delete them.

## When finished
Run `python3 .claude/omega/check.py 013 --by worker` and report its last line plus the files you changed.
