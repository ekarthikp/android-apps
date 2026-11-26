# Contract and integration audit (checker, 2026-11-26)

Scope: app/src/main/java/com/karthik/unicorn/ (46 files), docs/ARCHITECTURE.md "Module contracts", wiring of
MainActivity/ExplorerViewModel/HomeScreen/Browser*, check.py, pure tests, product-rule grep, manifest.
No files were edited: no mechanical, certain fix was needed.

## Summary

- Contract signatures: every contract signature in sections A-J matches the code exactly (names, parameter names, order, types, return types, defaults). 0 mismatches.
- Documented behaviour: matches, as follows. Fs.copy/move return "" on skip and null on failure. MusicMiniBar returns early when the queue is empty. Vault.lock is synchronized on stateLock with @Volatile fields. Gemma.unload is thread-safe. PrivShell.run/runLocal and ShizukuBridge.* catch Throwable. Fs.move returns src.path when the item is already in destDir; the contract does not cover this, but it is harmless and the caller counts it as done.
- Call sites: every cross-module call matches its implementation. The call `Archives.extractEntry(..., cb)` in ArchiveScreen goes to an extra 5-argument overload; the 4-argument contract version is still there.
- check.py --all: last line `PASS` (46 files). One run in the middle of the audit printed FAIL with 8 "unresolved" hits in Cleaner.kt. The quoted source lines did not match the reported line numbers, and Cleaner.kt was rewritten at 01:38:34. That FAIL came from the other worker's edit in progress. Two later runs: PASS.
- Pure tests: 4/4 pass (VAULT CRYPTO OK, DOC PARSERS OK, MD SUB OK, RENAME PLAN OK).
- Product-rule grep: no real hits (details below).
- Manifest: matches the code. No permission the current code needs is missing.

## Table

| file:line | problem | fixed or needs decision |
|---|---|---|
| MainActivity.kt:132 + Vault.kt:95-104 | Leaving the app runs onStop, which calls Vault.lock(), which deletes cacheDir/vault_tmp. If the user opens a decrypted vault file in another app (ExplorerViewModel.open -> external() for DOC/OTHER/apk etc., or "Open with"), our activity stops and the temp file the other app is reading is deleted. External open from the vault is broken in practice. | needs decision (for example lock only after a delay or on a screen-off broadcast, or keep the temp files until the next unlock) |
| ExplorerViewModel.kt:822 via MainActivity.kt:197 | A decrypted vault text file opens in TextEditor with readOnly = false. Saving writes to the temp copy only, which is wiped on lock. The user's edits are silently lost (rule 5). | needs decision (open vault files read-only, or write back to the vault) |
| Vault.kt:103 | lock() runs tmpDir.deleteRecursively() on the calling thread. It is called from MainActivity.onStop on the main thread: disk IO on main (rule 4). Small, but unbounded if large files were decrypted. | needs decision (move the wipe to a background thread) |
| MusicPlayer.kt (whole) | Background music uses MediaPlayer in a singleton with no foreground service, no media notification and no wake lock (setWakeMode is not called). Playback is likely to stop when the screen is off or the process is cached. Nothing is missing from the manifest for the current code. Adding this would need a Service plus FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PLAYBACK, POST_NOTIFICATIONS and WAKE_LOCK. | needs decision |
| ExplorerViewModel.kt:295 `up(p)` | No caller. The browser has no "Up" button (navigation is by breadcrumbs, BrowserScreen.kt:577, and system back). | needs decision (add an Up action or drop the function) |
| ExplorerViewModel.kt:494 `opRunning` | No caller outside the VM. Deliberate helper. | no action |
| ExplorerViewModel.kt:220,285,318,569 `refreshVolumes`, `enter`, `reloadAll`, `transfer` | No external callers. Each is used inside the VM (enterPath, paste, sendToOtherPane, runOp, popScreen). Deliberate helpers. | no action |
| Cleaner.kt (transient) | check.py FAIL during a concurrent edit (see summary). Re-run gave PASS. Not touched (owned by another worker). | report only |

## Wiring audit

Every Dest has a screen in AppRoot (MainActivity.kt:190-214). Every Dest is reachable:

- Home: start screen; drawer "Home"; browser menu "Go home".
- Browser: home tiles, storage cards, drawer volumes, library, favourites, tags, smart folders.
- Apps: home tile, drawer. Analyzer: home tile, storage card, drawer, browser menu "Storage map of this folder".
- Cleaner: home tile, drawer. Trash: home tile, drawer. Vault: home tile, drawer, the "Open vault" snackbar from moveToVault.
- Settings: home top bar, the home access card, drawer, the restricted-folder banner in BrowserList.kt:521.
- Terminal: drawer, browser menu "Terminal here". Ai: home tile, drawer, Settings onOpenAi, "Ask Gemma about this", model file open.
- Music: opening audio, the mini bar. Image/Video/Pdf/Office/Text/Web/Archive: vm.open by kind.
- Hex: only through More > "Open as hex" (vm.openAs). Web: also "Open as web page" and TextEditor preview.

Every BrowserDialog subtype is created and handled. Every button in the Home, drawer, browser top bar, selection bar, paste bar, FAB, More sheet and dialogs calls a VM function that does real work. No silent no-ops were found.

Unreachable features: none among screens. The only unused public VM function is `up()` (see table).

## Contract check per section

- A (Shell, Fs, Trash, MediaIndex): all signatures identical. Fs.copy/move return "" on skip and null on failure; ExplorerViewModel.kt:600-604 handles the three cases. undoTransfer uses isNullOrEmpty.
- B (Archives, ArchiveScreen): identical. Extra public functions: baseName, extractSubtree, and the 5-argument extractEntry overload.
- C (Vault, VaultScreen): identical. lock() is thread-safe; see the table for its main-thread IO.
- D, E (AppsScreen, AnalyzerScreen, CleanerScreen): identical. Callers in MainActivity.kt:193-195 match.
- F (ImageViewerScreen, TextEditorScreen, HexEditorScreen, OfficeViewerScreen, FileText.extract/canExtract): identical.
- G (PdfViewerScreen, WebViewerScreen, VideoPlayerScreen, MusicState, MusicPlayer.*, MusicMiniBar, MusicPlayerScreen): identical. MusicMiniBar returns when the queue is empty (MusicPlayer.kt:488). WebViewer sets blockNetworkLoads and has shouldInterceptRequest and shouldOverrideUrlLoading.
- H (GemmaStatus, GemmaState, Gemma.*, AiScreen): identical.
- J (PropertiesDialog, BatchRenameDialog, TagPickerDialog, QuickLookSheet, TerminalScreen, TrashScreen, SettingsScreen, QuickTile): identical.

## check.py and tests

- `python3 tools/check.py --all` -> `checked 46 file(s) against 46 project file(s)` / `PASS`. The "other compiler messages" are the usual noise from the missing SDK.
- VaultCryptoTest: VAULT CRYPTO OK. DocParsersTest: DOC PARSERS OK. MarkdownSubtitlesTest: MD SUB OK. RenamePlanTest: RENAME PLAN OK. All exit 0.

## Product-rule grep

Patterns: java.net, HttpURLConnection, Socket(, okhttp, http://, https://, TODO, FIXME, "not implemented", "coming soon", Log.*, INTERNET.

- Kotlin sources: no java.net, HttpURLConnection, Socket(, okhttp, no http(s) URL, and no android.util.Log use at all. The only case-insensitive "todo" hits are `toDouble` (AnalyzerScreen.kt:415, PdfViewer.kt:141, OfficeViewer.kt:432, Cleaner.kt:119-125, ImageViewer.kt:350-361): not problems.
- Text shown to the user that mentions the internet (no web addresses): MainActivity.kt:282, HomeScreen.kt:215, SettingsScreen.kt:276, Gemma.kt:58 (system prompt). Fine.
- XML namespace URLs (http://schemas.android.com/...): AndroidManifest.xml:2-3, res/mipmap-anydpi-v26/ic_launcher.xml:2, res/drawable/ic_tile.xml:2, res/drawable/ic_launcher_foreground.xml:2. These are not loads. Fine.
- AndroidManifest.xml:6: INTERNET with tools:node="remove" (and ACCESS_NETWORK_STATE removed). Correct.

## Manifest

- Classes: .MainActivity (exists), .QuickTile (exists, a TileService, with BIND_QUICK_SETTINGS_TILE and the QS_TILE action), androidx.core.content.FileProvider with authority ${applicationId}.files (Intents.kt:31 uses packageName + ".files", which matches; file_paths has root-path, which covers vault_tmp and the peek cache), and rikka.shizuku.ShizukuProvider.
- Permissions declared and used: USE_BIOMETRIC (Vault BiometricPrompt, guarded to API 28+), QUERY_ALL_PACKAGES (Apps getInstalledPackages, Shizuku installed check), PACKAGE_USAGE_STATS (StorageStatsManager), REQUEST_INSTALL_PACKAGES (apk open), REQUEST_DELETE_PACKAGES (Intents ACTION_DELETE), MANAGE_EXTERNAL_STORAGE, and READ/WRITE_EXTERNAL_STORAGE with maxSdk for API 26-29.
- Nothing missing for the current code: no foreground service, notifications, wake lock or READ_MEDIA_* are used. MediaStore queries run under all-files access. A background-music service would need new permissions (see table).
- Resources: @string/app_name, @string/tile_label, @drawable/ic_tile, @mipmap/ic_launcher and @xml/file_paths all exist.
