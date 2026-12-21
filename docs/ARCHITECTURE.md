# Unicorn Explorer: architecture and contracts

Read this whole file before writing code. It is the contract between people working in parallel.
If you implement a module, its public API must match the signatures here **exactly** (names,
parameter names, order, types), because other files are being written against them at the same time.
You may add private helpers and extra public members, never remove or rename the ones listed.

## What this app is

An offline Android file manager in the spirit of ES File Explorer: Kotlin + Jetpack Compose,
Material 3, one Gradle module, one package `com.karthik.unicorn`, every source file in
`app/src/main/java/com/karthik/unicorn/`. minSdk 26, target/compile SDK 36.

Hard product rules:

1. **No network, ever.** The manifest removes the INTERNET permission. Never open a socket, never
   add a library that phones home, never load a remote URL. WebViews block network loads.
2. **No stubs.** Every button does what its label says. No TODO, no fake data, no "coming soon".
3. **Never crash.** File and device calls fail in strange ways. Wrap IO in try/catch (catch
   `Throwable` around native or reflective calls) and show the user a short, plain message.
4. **Never block the main thread.** Disk, shell, decoding, hashing and model work run in
   `withContext(Dispatchers.IO)` (or `Default`), started from `rememberCoroutineScope()`,
   `LaunchedEffect`, or `produceState`.
5. **Never lose user data.** Deletes go through `Trash` when it is enabled and possible. Writes to
   an existing file go to a temp file first, then replace. Ask before anything destructive.

## What 2.0 changed (21 December 2026)

The look and the shell of the app are new; `Fs`, `Trash`, `Vault`, `Shell`, `Cleaner` and `TextEngine` keep the contracts below.
Design rules are in `docs/design.md`. Where things live now:

| File | Job |
|---|---|
| `ColorEngine.kt`, `Palettes.kt`, `Look.kt`, `Theme.kt` | Four picked colours in, a readable theme out. `LookStore` keeps palettes, folder styles and every look setting |
| `Horn.kt`, `Motion.kt`, `Icons.kt`, `UiKit.kt` | The horn (gauge, progress, seek bar), motion and touch, the icon set, shared rows, buttons and sheets |
| `MainActivity.kt`, `Dock.kt`, `HomeScreen.kt`, `ToolsScreen.kt` | The frame, the bar at the bottom (go, act on a selection, drop), Home and Tools |
| `BrowserScreen/List/Dialogs.kt` | Folders, search and the photo wall. `viewOf(loc)` says how a place is shown |
| `Drives.kt` | Which drives are plugged in, and why one cannot be read |
| `Ops.kt`, `History.kt`, `Recents.kt` | Running jobs with pause and resume (`Jobs` outlives the window, so a copy goes on when the app is swiped away); the last 300 things done, with undo; what was opened and where it was left |
| `SmartQuery.kt`, `InsideSearch.kt`, `MediaIndex.kt` | Search in plain words, words inside files, the phone's own media index |
| `Pad.kt`, `NoteText/Ink/Spans.kt`, `TextExtras.kt` | Unicorn Text: its shelf, notes that look finished while they are written, read aloud, print |
| `DocRich.kt`, `DocView.kt`, `OfficeViewer.kt` | Word, OpenDocument, RTF and EPUB as headings, lists, tables and pictures |
| `Archives.kt` | One walker per format; RAR 5, disc images, cab, lzh, zst, deb and rpm go through libarchive (native) |
| `OpenFile.kt`, `SaveTo.kt` | "Open with" and "Save to" from other apps |
| `Setup.kt`, `SetupText.kt` | Colours, tags, places and folder looks in one `.unicorn` text file: saved in Settings, offered on the home screen of a fresh install |
| `BinNotes.kt` | The list inside each bin that says where its files came from |
| `tools/shots`, `tools/play`, `docs/play-store` | Pictures of every screen, the store pictures made from them, and the store page |

## Build facts (do not change)

- Kotlin 2.4.0 (required by litertlm-android), AGP 8.13.2, Compose BOM 2025.08.00 (Compose UI 1.9, Material 3 1.3.x).
- Dependencies available: compose ui, material3, material-icons-**core**, activity-compose 1.10.1,
  core-ktx 1.16.0, lifecycle-runtime-compose and lifecycle-viewmodel-compose 2.9.2,
  kotlinx-coroutines (transitive), Shizuku api+provider 13.1.5, zip4j 2.11.5,
  commons-compress 1.28.0 (+ xz 1.10), junrar 7.5.5, libarchive-android 1.1.6, litertlm-android 0.18.0,
  androidx.media3 1.11.1 (exoplayer, session, ui).
- **Do not add dependencies or touch Gradle files, the manifest or resources.** If you truly need
  a manifest entry or dependency, say so in your report; the orchestrator adds it.
- Not available, do not use: navigation-compose, accompanist, coil/glide, material (M2),
  material-icons-extended, androidx.biometric, appcompat, fragments, Room, WorkManager,
  kotlinx-serialization, Hilt.
- Do not run `tools/ci_build.sh`, and do not `git commit` or `git push`. The orchestrator builds.

## The local check (and its limits)

`python3 tools/check.py File.kt ...` is the check for your brief. The Android SDK is not installed
here, so nothing can fully compile your code locally. The check catches syntax errors, names used
without an import, wrong calls to this project's own functions, and redeclarations. It cannot see
mistakes in how you call Android or Compose APIs. **So after the check passes, re-read every file
you wrote once more, looking only for compile errors against the Android/Compose API** (wrong
parameter names, missing `@OptIn`, nullable platform values, a Composable called from a
non-Composable lambda). The real build runs later on CI, and each failed round costs ten minutes.

Rules the check enforces:

- First code line is `package com.karthik.unicorn`.
- **Import every external name explicitly. No wildcard imports** of android/androidx/library
  packages (`import androidx.compose.material3.*` fails the check). Wildcards are fine for
  `java.*`, `kotlin.*`, `kotlinx.coroutines.*`.
- A member of an implicit receiver from Android/Compose looks like a missing import to the tool.
  Prefer explicit receivers for Android types (`val p = Paint(); p.color = c`, not
  `Paint().apply { color = c }`). For Compose scope members that the tool flags, add one comment
  line to the file: `// check:allow drawText nativeCanvas`. Only for genuine receiver members.

- The tool cannot work out the type of `var x by remember { mutableStateOf(...) }` or of a lambda
  parameter of a Compose function. When it complains about a member of such a value, write the type:
  `var count: Int by remember { mutableStateOf(0) }`, `items(list, key = { f: FileItem -> f.path })`.
- Top-level names must be unique in the package, including `private` ones that clash with another
  file's public name. Prefix helpers with your module (`ArchiveBreadcrumb`, not `Breadcrumb`).

Pure Kotlin/JVM logic (no `android.*` imports) can be compiled and run for real:
`bash tools/ktrun.sh MainKt path/A.kt path/TestMain.kt` (put throwaway test mains in `/tmp`).
Use it to test crypto, parsers and algorithms. Do it whenever your module has such logic.

## Kotlin and Compose rules that avoid failed builds

- Start every UI file with
  `@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)`
  (import the three annotation classes) before the package line. Opting in is harmless when not needed.
- Screens: `Scaffold(topBar = { UnicornTopBar(title, onBack) }) { pad -> ... Modifier.padding(pad) ... }`.
  The app draws edge to edge; always apply the Scaffold padding. Bottom bars add
  `Modifier.navigationBarsPadding()`. Full-screen media viewers use a black background and
  `Modifier.systemBarsPadding()` on their controls.
- Handle the system back button with `BackHandler { ... }` (androidx.activity.compose) only when
  the screen has its own inner state to unwind (a sub-folder, a dialog step). Otherwise the app
  root already calls your `onBack`.
- Icons: only these exist in material-icons-core. `Icons.Default.`: AccountBox, AccountCircle,
  Add, AddCircle, ArrowDropDown, Build, Call, Check, CheckCircle, Clear, Close, Create, DateRange,
  Delete, Done, Edit, Email, Face, Favorite, FavoriteBorder, Home, Info, KeyboardArrowDown,
  KeyboardArrowUp, LocationOn, Lock, MailOutline, Menu, MoreVert, Notifications, Person, Phone,
  Place, PlayArrow, Refresh, Search, Settings, Share, ShoppingCart, Star, ThumbUp, Warning.
  `Icons.AutoMirrored.Filled.`: ArrowBack, ArrowForward, ExitToApp, KeyboardArrowLeft,
  KeyboardArrowRight, List, Send. Everything else comes from `Ic` in `Icons.kt` (Folder, File, Doc,
  Image, Video, Music, Android, Archive, Copy, Cut, Paste, SdCard, Phone, Download, Grid, ListView,
  Sort, Eye, EyeOff, Chart, History, Apps, SelectAll, Shield, Storage, Save, Pause, SkipNext,
  SkipPrev, Tab, Tag, Terminal, Sparkle, Broom, Fingerprint, Swap, Columns, Hex, NewFolder,
  FolderOpen). Any other icon name does not compile. If you need another glyph, use text or a
  small Canvas drawing.
- Material 3 names: `HorizontalDivider` (not Divider), `LinearProgressIndicator(progress = { f })`,
  `ModalBottomSheet(onDismissRequest = { }) { ... }`, `DropdownMenuItem(text = { Text("x") }, onClick = { })`,
  `FilterChip(selected = b, onClick = { }, label = { Text("x") })`,
  `AlertDialog(onDismissRequest, confirmButton, dismissButton, title, text)`.
- `Modifier.weight()` exists only inside `Row`/`Column` content. `Modifier.align()` only inside `Box`/`Row`/`Column`.
- State: `var x by remember { mutableStateOf(...) }` needs imports `getValue` and `setValue` from
  `androidx.compose.runtime`. Flows: `collectAsStateWithLifecycle()` from `androidx.lifecycle.compose`.
- `android.os.Process` and `java.lang.Process` clash: import only the one the file uses.
- On SDK 36 `PackageInfo.applicationInfo` is nullable. `Context.getExternalFilesDirs()` entries can be null.
- Deprecated Android APIs are fine (warnings only) when they are the simplest correct choice for
  API 26 to 36; guard newer APIs with `Build.VERSION.SDK_INT`.
- User-visible text is plain Kotlin strings (no `R.string`). Plain, short, sentence case.
- Look: use `MaterialTheme.colorScheme` colours (never hard-coded greys), `LocalExtra.current.accent`
  for emphasis, cards as `Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh))`,
  16.dp screen padding, lists with `FileRow`. It should look like one app.

## Foundation (already written; read these files, do not edit them)

- `Model.kt`: `FileItem`, `FileKind`, `SortBy`, `Category`, `Volume`, `Listing`, `DirStats`,
  `Conflict`, `OpCallbacks`, `OpState`, `TrashEntry`, `ArchiveEntry`, `ShellResult`, and helpers
  `extOf`, `kindOfExt`, `kindOfName`, `parentOf`, `nameOf`, `joinPath`, `splitName`, `formatSize`,
  `formatDate`, `formatDay`, `formatDuration`, `naturalCompare`, `sortItems`.
- `Prefs.kt`: `AppSettings`, `ThemeMode`, `AccessMode`, `SavedSearch`, and the `Store` singleton
  (`Store.settings`, `Store.update { it.copy(...) }`, bookmarks, tags, saved searches). Compose state:
  reading `Store.settings.showHidden` in a composable recomposes on change. Write from the main thread.
- `Theme.kt`: `UnicornTheme`, `LocalExtra` (`dark`, `bar`, `onBar`, `accent`), `Accents`, `TagColors`,
  `TagNames`, `kindColor(kind)`.
- `Icons.kt`: `Ic.*`, `kindIcon(kind)`.
- `UiKit.kt`: `toast(ctx, msg)`, `barColors()`, `UnicornTopBar`, `FileIconBox`, `FileThumb`, `FileRow`,
  `SectionTitle`, `EmptyState`, `ConfirmDialog`, `TextInputDialog`, `PasswordDialog`, `ProgressDialog`,
  and `Thumbs` (`decodeSampled(path, minPx)`, `exifRotation(path)`).
- `Intents.kt`: `Opener.mimeOf`, `uriFor`, `openExternal`, `openWith`, `share(ctx, paths, stripLocation)`,
  `appInfo`, `uninstall`, `launch`.

## Module contracts

Owner letters match the briefs. "Blocking" means: call it off the main thread.

### A. File engine: `Shell.kt`, `Fs.kt`, `Trash.kt`, `MediaIndex.kt`

```kotlin
// ---- Shell.kt ----
fun shq(s: String): String                     // quote for sh: abc'd -> 'abc'\''d'

object ShizukuBridge {
    fun installed(ctx: Context): Boolean        // package "moe.shizuku.privileged.api" is installed
    fun running(): Boolean                      // Shizuku.pingBinder(); never throws
    fun granted(): Boolean                      // running, not pre-v11, permission granted; never throws
    fun request(code: Int): Boolean             // Shizuku.requestPermission(code); false when not running
    fun newProcess(cmd: Array<String>): java.lang.Process?
    // newProcess: reflection on the private static rikka.shizuku.Shizuku.newProcess(String[], String[], String)
}

object PrivShell {                              // the elevated shell: adb-level (Shizuku) or root
    var mode: AccessMode                        // @Volatile
    var rootOk: Boolean                         // @Volatile; result of the last testRoot()
    fun suPresent(): Boolean                    // an su binary exists (no prompt)
    fun available(): Boolean                    // ROOT -> rootOk; SHIZUKU -> ShizukuBridge.granted(); NONE -> false
    fun testRoot(): Boolean                     // blocking; runs `id` through su, sets rootOk
    fun run(cmd: String): ShellResult           // blocking; ShellResult(-1, "", reason) when unavailable; never throws
    fun runLocal(cmd: String, cwd: String? = null, timeoutMs: Long = 30000): ShellResult  // plain `sh -c` as the app; blocking
}

/** Elevated-access state for the UI. */
data class AccessState(
    val mode: AccessMode = AccessMode.NONE, val ready: Boolean = false,
    val shizukuInstalled: Boolean = false, val shizukuRunning: Boolean = false, val shizukuGranted: Boolean = false,
    val suPresent: Boolean = false, val rootOk: Boolean = false, val busy: Boolean = false,
)
object Access {
    val state: StateFlow<AccessState>
    fun init(ctx: Context)                      // sets PrivShell.mode from Store.settings.access, refreshes; if ROOT, tests root in the background
    fun refresh(ctx: Context)                   // recompute state; cheap; main thread
    fun setMode(ctx: Context, mode: AccessMode) // main thread: Store.update, PrivShell.mode, ask Shizuku permission (code 7001) or test root in background, then refresh
}

// ---- Fs.kt ----
object Fs {
    var ownPackage: String                      // set at startup; "" until then
    fun hasStorageAccess(ctx: Context): Boolean // API 30+: Environment.isExternalStorageManager(); below: WRITE_EXTERNAL_STORAGE granted
    fun primaryRoot(): String                   // Environment.getExternalStorageDirectory().absolutePath
    fun volumes(ctx: Context): List<Volume>     // primary first, then SD cards / USB drives
    fun volumeRootOf(ctx: Context, path: String): String?
    fun isRestricted(path: String): Boolean     // API 30+ and inside <volume>/Android/data or /Android/obb (not our own package dir)
    fun list(path: String): Listing             // blocking; java.io first, elevated shell when restricted/unreadable and available
    fun toItem(f: File): FileItem
    fun itemOf(path: String): FileItem?         // blocking; one path; shell fallback
    fun exists(path: String): Boolean           // blocking; shell fallback
    fun totalSize(items: List<FileItem>, isActive: () -> Boolean): Long   // blocking; recursive bytes
    fun dirStats(path: String, isActive: () -> Boolean): DirStats        // blocking
    fun uniqueName(dir: String, name: String): String   // returns a free NAME in dir: "a.txt" -> "a (1).txt"
    fun copy(src: FileItem, destDir: String, conflict: Conflict, cb: OpCallbacks): String?
    fun move(src: FileItem, destDir: String, conflict: Conflict, cb: OpCallbacks): String?
    // copy/move: blocking. Return the new path, "" when skipped by the conflict rule, null on failure.
    fun delete(item: FileItem, cb: OpCallbacks): Boolean          // blocking; permanent; recursive
    fun rename(item: FileItem, newName: String): String?          // blocking; new path, null on failure or name taken
    fun mkdir(parent: String, name: String): String?              // blocking; new path or null
    fun createFile(parent: String, name: String): String?         // blocking; empty file; new path or null
    fun search(root: String, query: String, includeHidden: Boolean, isActive: () -> Boolean, onBatch: (List<FileItem>) -> Unit)
    // search: blocking recursive walk, case-insensitive name contains; delivers batches; stops at 5000 hits
    fun checksum(path: String, algorithm: String, isActive: () -> Boolean): String?   // "MD5" | "SHA-1" | "SHA-256"; lowercase hex
    fun localCopyForViewing(ctx: Context, item: FileItem): String?  // item.path when readable, else copies through the shell into ctx.externalCacheDir/peek/
    fun readText(path: String, maxBytes: Int): String?            // blocking; UTF-8
    fun writeText(path: String, text: String): Boolean            // blocking; temp file then replace
}

// ---- Trash.kt ----   recycle bin: <volume root>/.UnicornTrash, index in SharedPreferences "trash" and in .UnicornTrash/.where
object Trash {
    const val DIR_NAME = ".UnicornTrash"
    const val KEEP_DAYS = 30
    fun canTrash(ctx: Context, path: String): Boolean
    fun moveToTrash(ctx: Context, path: String): TrashEntry?   // blocking; null when it could not be moved
    fun entries(ctx: Context): List<TrashEntry>                // newest first; drops entries whose file is gone, picks up files this install never saw
    fun restore(ctx: Context, e: TrashEntry): String?          // blocking; restored path (renamed if the original name is taken)
    fun purge(ctx: Context, e: TrashEntry): Boolean            // blocking; permanent
    fun purgeExpired(ctx: Context): Int                        // blocking; deletes entries older than KEEP_DAYS
    fun empty(ctx: Context): Int                               // blocking
}

// ---- MediaIndex.kt ----   MediaStore-backed queries (instant, all volumes, no hidden files)
object MediaIndex {
    fun query(ctx: Context, cat: Category, limit: Int = 5000): List<FileItem>   // blocking; RECENT newest first, LARGE biggest first
    fun searchByName(ctx: Context, query: String, limit: Int = 500): List<FileItem>   // blocking
}
```

### B. Archives: `Archives.kt`, `ArchiveScreen.kt`

```kotlin
class ArchivePasswordException(val wrongPassword: Boolean) : Exception()   // wrongPassword=false: a password is needed

object Archives {
    fun isArchive(name: String): Boolean        // zip jar 7z rar tar gz tgz bz2 tbz2 xz txz
    fun isEncrypted(path: String): Boolean      // blocking; best effort
    fun list(path: String, password: CharArray?): List<ArchiveEntry>          // blocking; throws ArchivePasswordException, IOException
    fun extractAll(path: String, destDir: String, password: CharArray?, cb: OpCallbacks): Int   // blocking; number of files written; throws as list
    fun extractEntry(path: String, entryPath: String, destFile: String, password: CharArray?): Boolean   // blocking
    fun createZip(sources: List<String>, targetZip: String, password: CharArray?, cb: OpCallbacks): Boolean   // blocking; AES-256 when password != null
}

/** Browse inside an archive without extracting. onOpenExtracted: a single entry was extracted to a temp file and should be opened. */
@Composable fun ArchiveScreen(path: String, onBack: () -> Unit, onOpenExtracted: (String) -> Unit, onExtractedTo: (String) -> Unit)
```

### C. Vault: `VaultCrypto.kt` (pure JVM, tested with ktrun), `Vault.kt`, `VaultScreen.kt`

```kotlin
object Vault {
    fun isSetUp(ctx: Context): Boolean
    val isUnlocked: Boolean
    fun lock()                                  // forget keys, wipe decrypted temp files; safe to call any time, any thread
    fun importFiles(ctx: Context, paths: List<String>, deleteOriginals: Boolean, cb: OpCallbacks): Int   // blocking; requires unlocked; returns files stored
}
@Composable fun VaultScreen(onBack: () -> Unit, onOpenFile: (String) -> Unit)   // onOpenFile gets a decrypted temp path
```

### D. Apps: `Apps.kt`, `AppsScreen.kt`

```kotlin
@Composable fun AppsScreen(onBack: () -> Unit, onBrowse: (String) -> Unit)   // onBrowse opens a folder in the file browser
```

### E. Storage: `Cleaner.kt`, `AnalyzerScreen.kt`, `CleanerScreen.kt`

```kotlin
@Composable fun AnalyzerScreen(startPath: String, onBack: () -> Unit, onBrowse: (String) -> Unit)
@Composable fun CleanerScreen(onBack: () -> Unit, onBrowse: (String) -> Unit, onOpen: (FileItem) -> Unit)
```

### F. Viewers 1: `ImageViewer.kt`, `TextEditor.kt`, `HexEditor.kt`, `Docs.kt`, `OfficeViewer.kt`

```kotlin
@Composable fun ImageViewerScreen(paths: List<String>, startIndex: Int, onBack: () -> Unit)
@Composable fun TextEditorScreen(path: String, readOnly: Boolean, onBack: () -> Unit, onPreview: (String) -> Unit)   // onPreview: open this .md/.html path in the web viewer
@Composable fun HexEditorScreen(path: String, onBack: () -> Unit)
@Composable fun OfficeViewerScreen(path: String, onBack: () -> Unit)

object FileText {
    /** Plain text of a document for previews, search and AI: txt/code, docx, odt, pptx, xlsx, csv, html (tags stripped), pdf on API 35+. Blocking. Null when unsupported or unreadable. */
    fun extract(path: String, maxChars: Int): String?
    fun canExtract(name: String): Boolean
}
```

### G. Viewers 2: `PdfViewer.kt`, `WebViewer.kt`, `VideoPlayer.kt`, `MusicPlayer.kt`

```kotlin
@Composable fun PdfViewerScreen(path: String, onBack: () -> Unit)
@Composable fun WebViewerScreen(path: String, onBack: () -> Unit)      // .html/.htm rendered; .md converted to HTML first; network blocked
@Composable fun VideoPlayerScreen(path: String, onBack: () -> Unit)    // loads a same-name .srt as subtitles

data class MusicState(val queue: List<String> = emptyList(), val index: Int = -1, val playing: Boolean = false, val positionMs: Long = 0, val durationMs: Long = 0, val title: String = "")
object MusicPlayer {
    val state: StateFlow<MusicState>
    fun play(ctx: Context, paths: List<String>, index: Int)   // main thread; replaces the queue
    fun toggle()
    fun next()
    fun previous()
    fun seekTo(ms: Long)
    fun stop()                                  // stops and clears the queue
}
@Composable fun MusicMiniBar(onExpand: () -> Unit)   // draws nothing when the queue is empty
@Composable fun MusicPlayerScreen(onBack: () -> Unit)
```

### H. Gemma: `Gemma.kt`, `AiScreen.kt`

```kotlin
enum class GemmaStatus { NO_MODEL, IDLE, LOADING, READY, GENERATING, ERROR }
data class GemmaState(val status: GemmaStatus = GemmaStatus.NO_MODEL, val modelPath: String = "", val message: String = "")
object Gemma {
    val state: StateFlow<GemmaState>
    fun init(ctx: Context)                      // reads Store.settings.aiModelPath; cheap
    fun isModelFile(name: String): Boolean      // .litertlm
    fun setModel(ctx: Context, path: String)    // main thread; Store.update(aiModelPath), unloads any loaded engine
    fun unload()                                // frees native memory; any thread
}
/** Chat with the on-device model. filePath != null: the screen opens focused on that file (summarise, suggest a name, ask about it). */
@Composable fun AiScreen(filePath: String?, onBack: () -> Unit, onRenamed: (oldPath: String, newPath: String) -> Unit)
```

### J. Tools: `Tools.kt`, `TerminalScreen.kt`, `TrashScreen.kt`, `SettingsScreen.kt`, `QuickTile.kt`

```kotlin
@Composable fun PropertiesDialog(items: List<FileItem>, onDismiss: () -> Unit)          // sizes, counts, dates, permissions, checksums
@Composable fun BatchRenameDialog(items: List<FileItem>, onDismiss: () -> Unit, onApply: (List<Pair<FileItem, String>>) -> Unit)   // pairs of item to new NAME
@Composable fun TagPickerDialog(paths: List<String>, onDismiss: () -> Unit)             // writes Store.setTag
@Composable fun QuickLookSheet(item: FileItem, onDismiss: () -> Unit, onOpen: () -> Unit)   // instant preview: image / text head / media info / details
@Composable fun TerminalScreen(startDir: String, onBack: () -> Unit)
@Composable fun TrashScreen(onBack: () -> Unit)
@Composable fun SettingsScreen(onBack: () -> Unit, onOpenAi: () -> Unit)
class QuickTile : android.service.quicksettings.TileService   // tapping the tile opens MainActivity
```

### Orchestrator-owned: `ExplorerViewModel.kt`, `MainActivity.kt`, `HomeScreen.kt`, `BrowserScreen.kt` (brief I)

Navigation, tabs, dual pane, clipboard, operations with progress and undo, search, opening the
right viewer for a file. Other modules never call into these; they receive callbacks.

## Version 1.1 rules (added after 1.0 shipped)

- **People now have this app installed with real data.** Every stored format (settings, tags, trash index,
  vault files, saved searches) must keep loading. Change a format only with a version field and a migration.
- Workers still do not edit Gradle files, the manifest or `res/`. If your work needs a dependency, a
  manifest entry, a permission or a resource, write the exact lines to `.omega/requests/<brief id>.md`
  (one block per file, ready to paste) and say so in your report. The orchestrator applies them.
- The real compiler is CI (Kotlin 2.4.0). The local check is still required and still limited.
- New shared pieces in 1.1 (contracts other files rely on):

```kotlin
// OpService.kt (brief "reliability")
object OpBus {                                   // progress of the running file operation, for the notification
    val state: MutableStateFlow<OpState?>        // the view model mirrors its op state here
    var onCancel: (() -> Unit)?                  // @Volatile; set by the view model
    fun begin(ctx: Context)                      // starts the foreground service; never throws
    fun end(ctx: Context)                        // stops it; never throws
}
object NotifyAsk {
    fun needed(ctx: Context): Boolean            // API 33+, POST_NOTIFICATIONS not granted, not refused twice
    fun request()                                // any thread; NotifyAskHost shows the system prompt once
}
@Composable fun NotifyAskHost()                  // placed once in AppRoot by the orchestrator
object CrashLog {
    fun install(ctx: Context)                    // sets the uncaught-exception handler; call first thing in onCreate
    fun note(text: String)                       // breadcrumb ring buffer (last 40), any thread, cheap
}
@Composable fun CrashPrompt()                    // placed once in AppRoot; offers view / share / delete of the last crash

// ApkBundle.kt (brief "split-apk")
@Composable fun BundleInstallScreen(path: String, onBack: () -> Unit, onBrowse: () -> Unit)   // onBrowse: open it as an archive instead

// ClaudeLink.kt (brief "claude-link")
object PlanInbox { val pending: MutableStateFlow<String?> }   // a plan text waiting to be opened (set by the share target)
@Composable fun ClaudeLinkScreen(startPath: String, onBack: () -> Unit, onBrowse: (String) -> Unit)

// MusicPlayer.kt keeps contract G exactly (MusicPlayer object, MusicState, MusicMiniBar, MusicPlayerScreen).
```
