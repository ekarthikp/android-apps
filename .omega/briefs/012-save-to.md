# Brief 012: save-to
Status: accepted
Created: 2026-11-26

## Goal
SaveTo.kt contains SaveToActivity: a share-sheet target that saves files shared from other apps into a folder the user picks

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Fs.kt
- app/src/main/java/com/karthik/unicorn/MainActivity.kt

## Done when
- run: python3 tools/check.py SaveTo.kt --has 'SaveTo.kt::class SaveToActivity : ComponentActivity()'

## Notes
You own SaveTo.kt (create it in app/src/main/java/com/karthik/unicorn/). The user asked for the ES File Explorer "Save to" feature: when they share a file from ANY other app (gallery, browser downloads, WhatsApp, a PDF viewer), "Save to Unicorn" appears in the system share sheet; they pick a folder and the file is saved there. The orchestrator adds the manifest entry (an exported activity `.SaveToActivity` with ACTION_SEND and ACTION_SEND_MULTIPLE filters for */*); you write the activity.

`class SaveToActivity : ComponentActivity()`
- onCreate: Store.init(this); set Fs.ownPackage = packageName; enableEdgeToEdge(); setContent { UnicornTheme(Store.settings.theme, Store.settings.accent) { ... } }.
- Read what was shared, never crashing on a malformed intent: Intent.EXTRA_STREAM as one Uri (ACTION_SEND) or a list (ACTION_SEND_MULTIPLE), using androidx.core.content.IntentCompat.getParcelableExtra / getParcelableArrayListExtra (core-ktx 1.16 has both). With no stream but Intent.EXTRA_TEXT, the text itself is saved as a .txt file named from Intent.EXTRA_SUBJECT or "Shared text <yyyy-MM-dd HHmm>". Nothing usable: say so and offer Close.
- For each Uri find the display name and size with contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), ...) off the main thread; fall back to the last path segment, and add an extension from the MIME type (MimeTypeMap) when the name has none. Strip '/' and control characters from names.
- If Fs.hasStorageAccess(this) is false: explain that the app needs file access first and offer a button that opens MainActivity.

Screen (one Scaffold, UnicornTopBar titled "Save to", back arrow closes):
- A compact header listing what is being saved (first three names, "+ N more", total size).
- A folder picker: the current folder shown as a tappable breadcrumb; the list of sub-folders only (Fs.list off the main thread, natural sort, hidden folders only when Store.settings.showHidden); tap enters; BackHandler goes up one level, and finishes the activity at a volume root. A row of quick chips: Download, Documents, Pictures, each favourite from Store.bookmarks that is a folder, and the folder used last time (remember it in SharedPreferences "saveto"). When there is more than one volume in Fs.volumes(this), a way to switch volume. A "New folder" action (TextInputDialog, Fs.mkdir).
- Start in the last-used folder if it still exists, else Download under Fs.primaryRoot().
- A bottom bar with one clear button: "Save here" (and the folder name). It copies every item into the folder off the main thread: contentResolver.openInputStream(uri) into a ".part" file in the target folder, then rename to Fs.uniqueName(dir, name) (never overwrite an existing file); show ProgressDialog with bytes and Cancel (cancel deletes the partial file); count failures.
- When done: toast("Saved 3 files to Download") (or "Saved 2, 1 failed"), remember the folder, finish(). If everything failed, stay on screen with the reason.
- Everything in try/catch; a revoked URI permission is a normal failure, not a crash.

Use the shared pieces in UiKit.kt (UnicornTopBar, FileIconBox, EmptyState, TextInputDialog, ProgressDialog, toast) and the look of the rest of the app. The project builds with Kotlin 2.4.0. Top-level names must be unique in the package: prefix helpers with SaveTo.

## When finished
Run `python3 .claude/omega/check.py 012 --by worker` and report its last line plus the files you changed.
