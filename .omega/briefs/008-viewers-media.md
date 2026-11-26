# Brief 008: viewers-media
Status: accepted
Created: 2026-11-26

## Goal
PDF viewer, web/markdown viewer, video player with subtitles and music player implement contract section G and the markdown/subtitle test passes

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py PdfViewer.kt WebViewer.kt Markdown.kt VideoPlayer.kt Subtitles.kt MusicPlayer.kt --has 'PdfViewer.kt::fun PdfViewerScreen(' --has 'WebViewer.kt::fun WebViewerScreen(' --has 'VideoPlayer.kt::fun VideoPlayerScreen(' --has 'MusicPlayer.kt::object MusicPlayer' --has 'MusicPlayer.kt::fun MusicMiniBar(' && bash tools/ktrun.sh MarkdownSubtitlesTestKt app/src/main/java/com/karthik/unicorn/Markdown.kt app/src/main/java/com/karthik/unicorn/Subtitles.kt tools/tests/MarkdownSubtitlesTest.kt | grep -q 'MD SUB OK'

## Notes
You own PdfViewer.kt, WebViewer.kt, Markdown.kt, VideoPlayer.kt, Subtitles.kt, MusicPlayer.kt (in app/src/main/java/com/karthik/unicorn/) and tools/tests/MarkdownSubtitlesTest.kt. Implement section "G. Viewers 2" of docs/ARCHITECTURE.md with exactly those signatures. Only framework classes are available for media (no ExoPlayer/media3).

Markdown.kt and Subtitles.kt (pure JVM: no android imports; tested with tools/ktrun.sh)
- Markdown.toHtml(md: String): String handling headings, bold, italics, strikethrough, inline code, fenced code blocks, block quotes, ordered and unordered (nested) lists, task list items, links, images (local paths only), horizontal rules, tables, paragraphs and line breaks. HTML in the source is escaped.
- Subtitles.parse(text: String): List<Cue> for .srt and .vtt (Cue(startMs, endMs, text)), tolerant of BOM, CRLF, missing indexes, and basic tags (<i>, <b>, {\an8}) which are stripped; and a function to find the cue for a position by binary search.
- tools/tests/MarkdownSubtitlesTest.kt: `fun main()` in the default package with real assertions for both; exitProcess(1) on failure; prints "MD SUB OK". Run: bash tools/ktrun.sh MarkdownSubtitlesTestKt app/src/main/java/com/karthik/unicorn/Markdown.kt app/src/main/java/com/karthik/unicorn/Subtitles.kt tools/tests/MarkdownSubtitlesTest.kt

PdfViewerScreen(path, onBack)
- android.graphics.pdf.PdfRenderer over ParcelFileDescriptor.open(file, MODE_READ_ONLY). LazyColumn of pages rendered to bitmaps at screen width (times a zoom factor up to 3x), rendered off the main thread under a Mutex (the renderer allows one open page at a time), with a small LruCache of page bitmaps and placeholders sized by each page's aspect ratio. Pinch or +/- to zoom (horizontal scroll when zoomed). "Page 3 of 20" indicator, go to page, share and Open with. Password-protected or damaged PDFs give a clear message (catch SecurityException / IOException). Close the renderer and descriptor on dispose.

WebViewerScreen(path, onBack)
- android.webkit.WebView inside AndroidView. Settings: javaScriptEnabled = false by default (a top-bar toggle turns it on for this page), blockNetworkLoads = true, allowFileAccess = true, allowContentAccess = false, builtInZoomControls = true, displayZoomControls = false. A WebViewClient whose shouldOverrideUrlLoading refuses anything that is not file:// (toast "This app is offline") and shouldInterceptRequest that answers http/https requests with an empty response.
- .html/.htm/.xhtml: loadUrl("file://" + path). .md/.markdown: Fs.readText then Markdown.toHtml, wrapped in a page with CSS that matches the current theme (LocalExtra.current.dark, accent colour for links), loaded with loadDataWithBaseURL("file://<parent folder>/", ...). Actions: view source (toggle to the raw text, monospace), text size +/-, find in page (findAllAsync / findNext), Open with another app. BackHandler: webView.goBack() when canGoBack, else onBack. Destroy the WebView on dispose.

VideoPlayerScreen(path, onBack)
- android.widget.VideoView in AndroidView on a black background, with Compose controls on top that auto-hide after a few seconds: play/pause, seek slider with current/total time (formatDuration), back/forward 10 s (also double-tap left/right), playback speed (0.5x to 2x via MediaPlayer.playbackParams in OnPreparedListener), fit/fill toggle, rotate (toggle the activity's requestedOrientation between landscape and portrait, restore on dispose), keep the screen on while playing.
- Subtitles: look next to the video for <name>.srt, <name>.vtt, or <name>.<lang>.srt; parse with Subtitles; show the current cue as outlined white text near the bottom; a CC toggle. Poll the position a few times a second while playing.
- Hide the system bars while playing with WindowCompat/WindowInsetsControllerCompat from androidx.core (available) and restore them on dispose. Remember the position across configuration changes (rememberSaveable). Errors (unsupported codec) show a message with an "Open with another app" button.

MusicPlayer.kt
- object MusicPlayer per the contract on top of android.media.MediaPlayer: queue of paths, prepareAsync, next on completion, skip unplayable files, a ticker that updates positionMs about twice a second while playing, title from MediaMetadataRetriever (title - artist) falling back to the file name. Request audio focus (AudioFocusRequest, API 26+) and pause when it is lost. Extra public members allowed: shuffle and repeat modes, playAt(index), and a way to get cover art for the current track.
- MusicMiniBar(onExpand): draws nothing when the queue is empty; otherwise a slim surface with cover or music icon, title, play/pause, next, close (stop), and a thin progress line; tapping it calls onExpand.
- MusicPlayerScreen(onBack): large cover art (embedded picture) or a big music icon, title and artist, seek slider with times, previous / play-pause / next, shuffle and repeat toggles, and the queue as a list (current track highlighted, tap to play). Any folder becomes a playlist because the caller passes every audio file in the folder to play().
- Playback has no foreground service: it runs while the app's process is alive. Do not add services.

## When finished
Run `python3 .claude/omega/check.py 008 --by worker` and report its last line plus the files you changed.
