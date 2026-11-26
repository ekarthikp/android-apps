# Audit of version 1.1 before release (2026-11-26)

Base: 1.0 = 7aa23ec. Scope: `git diff 7aa23ec` (commit 6ce9fca) plus uncommitted changes in ClaudeLink.kt,
ClaudeLinkScreen.kt, ClaudePlan.kt, FsService.kt, tools/tests/ClaudePlanTest.kt.
No source files were edited (reviewers are working in some of them); every finding is reported.

Counts: 6 needs decision, 0 fixed, everything else checked OK (listed below).

## Findings

| file:line | problem | fixed or needs decision |
|---|---|---|
| MainActivity.kt:99 | `python3 tools/check.py --all` ends in FAIL: "unresolved 'applicationContext'" in `try { CrashLog.install(applicationContext) } ...`. It is an implicit-receiver member of ComponentActivity, so it compiles on CI (and the application context is valid before super.onCreate), but the required local check fails. One-line fix: `CrashLog.install(this)` (install already calls `ctx.applicationContext`) or `// check:allow applicationContext`. | needs decision (source edit not allowed in this task) |
| ApkBundle.kt:849, ApkBundle.kt:903, MainActivity.kt:219-222, Archives.kt fmtOf | "Browse contents" on BundleInstallScreen opens `Dest.Archive(path)` for an .apks/.xapk/.apkm file, but `Archives.fmtOf` maps only `.zip`/`.jar` to ZIP; every bundle extension gives `Fmt.NONE` -> "Unsupported archive type". The button does not do what its label says (product rule 2). Fix: add `.apks`, `.xapk`, `.apkm` to the ZIP branch of `fmtOf` (Archives.kt, owner B), or hide the button. | needs decision |
| HomeScreen.kt:118 | 1.1 replaced the Home tile "Large files" (`vm.browse(Loc.Cat(Category.LARGE))`) with "Ask Claude". Nothing else opens `Loc.Cat(Category.LARGE)` any more (drawer has no entry; only the Cleaner's "over 100 MB" finder remains), so a 1.0 feature is no longer reachable. Not recorded in docs/decisions.md. Claude is already reachable from the drawer and the browser menu. | needs decision |
| SaveTo.kt:97 | CrashLog.install runs only in MainActivity. SaveToActivity is started on its own from other apps' share sheets (separate task, `taskAffinity=""`), so a crash there before MainActivity has run is never written. install is idempotent; one line at the top of SaveToActivity.onCreate would cover it. | needs decision |
| ClaudeLinkScreen.kt:195, :412, :658, :840 (plan apply / undo); ApkBundle install | Long file operations (applying a Claude plan, undo) run in the screen's coroutine scope with their own ProgressDialog, not through `ExplorerViewModel.runOp`, so OpBus/OpService is never started. If the user leaves the app mid-plan the process can be killed with the plan half applied (the undo journal is written as it goes, so it is recoverable, but there is no progress notification). | needs decision (route through OpBus, or accept for 1.1) |
| ClaudeLinkScreen.kt:109 | A plan shared in through PlanInbox that is longer than `ClaudePlan.MAX_INPUT_CHARS` opens the plan tab with an empty text and no message. The paste path (line 680) shows "The copied text is too long to be a plan." | needs decision (add the same toast) |

## 1. Contracts (docs/ARCHITECTURE.md, all sections A-J and "Version 1.1 rules")

Method: a script extracted every `fun` signature from the contract blocks and compared parameter list
(names, order, types) and return type with every `fun <name>(` in the source; properties, data classes and
objects were checked by grep. Call sites of all 1.1 pieces were read.

| item | result |
|---|---|
| All `fun` signatures in sections A-J | match exactly (no mismatches reported) |
| OpBus (state: MutableStateFlow<OpState?>, @Volatile onCancel, begin(ctx), end(ctx)) | OpService.kt:42-74, match; callers ExplorerViewModel.kt:584-620 only |
| NotifyAsk.needed(ctx) / request() | OpService.kt:256, :265, match; callers ExplorerViewModel.kt:587, MusicPlayer.kt:338 |
| NotifyAskHost() | OpService.kt:272; composed once, MainActivity.kt:245 |
| CrashLog.install(ctx) / note(text) | CrashLog.kt:56, :76; callers MainActivity.kt:99, :178 (screen names only) |
| CrashPrompt() | CrashLog.kt:143; composed once, MainActivity.kt:244 |
| BundleInstallScreen(path, onBack, onBrowse: () -> Unit) | ApkBundle.kt:597; caller MainActivity.kt:219 matches |
| PlanInbox.pending: MutableStateFlow<String?> | ClaudeLink.kt:17; writers SaveTo.kt:561, readers MainActivity.kt:180, ClaudeLinkScreen.kt:104 |
| ClaudeLinkScreen(startPath, onBack, onBrowse: (String) -> Unit) | ClaudeLinkScreen.kt:98; caller MainActivity.kt:223 matches |
| Contract G: MusicState, MusicPlayer (state, play, toggle, next, previous, seekTo, stop), MusicMiniBar, MusicPlayerScreen | MusicPlayer.kt:85, :103, :582, :620, unchanged |
| AccessState | Shell.kt:214, contract fields intact; 4 fields added (allowed) |

## 2. Wiring

| check | result |
|---|---|
| Every Dest has a screen | all 21 Dest classes (incl. Bundle, Claude) handled in the `when` at MainActivity.kt:200-229 |
| Every Dest reachable | Home/Apps/Analyzer/Cleaner/Vault/Ai/Claude/Trash/Terminal/Settings from drawer and Home; Claude also from BrowserScreen; Music from the mini bar and opening audio; viewers, Archive and Bundle from ExplorerViewModel.open |
| .apks/.xapk/.apkm reach BundleInstallScreen | Model.kt:117 maps them to FileKind.APK; ExplorerViewModel.kt:921 sends non-.apk to Dest.Bundle. OK (but see "Browse contents" finding) |
| Shared plan reaches ClaudeLinkScreen | SaveTo.kt:409-414 detects a plan, :561 sets PlanInbox.pending and starts MainActivity; MainActivity.kt:180-183 goes to Dest.Claude; ClaudeLinkScreen.kt:104-112 takes and clears it. Waits safely behind the permission screen |
| CrashLog.install first in onCreate | MainActivity.kt:99, before super.onCreate. OK (check.py false positive above) |
| OpBus on every runOp path | ExplorerViewModel.kt:578-631: begin before the body; normal end, CancellationException, any Throwable and viewModelScope cancel all fall through to `OpBus.state.value = null; OpBus.end(ctx)` at :620 (no suspension between catch and end). OpService also stops itself when state goes null, when begin had no follow-up within 3 s, on onTimeout, and when end arrives before onStartCommand. No path leaves the service running |
| NotifyAskHost, CrashPrompt composed once | yes, MainActivity.kt:244-245, outside `key(d)` |

## 3. Manifest

| check | result |
|---|---|
| Classes exist | MainActivity (MainActivity.kt:94), SaveToActivity (SaveTo.kt:94), QuickTile (QuickTile.kt:13), OpService (OpService.kt:82), PlaybackService (PlaybackService.kt:52); FileProvider and ShizukuProvider from libraries |
| FGS types | OpService `dataSync` + FOREGROUND_SERVICE_DATA_SYNC; PlaybackService `mediaPlayback` + FOREGROUND_SERVICE_MEDIA_PLAYBACK; FOREGROUND_SERVICE present; startForeground passes FOREGROUND_SERVICE_TYPE_DATA_SYNC on API 29+ |
| Missing entries | none: bundle install uses a runtime receiver with RECEIVER_NOT_EXPORTED (ApkBundle.kt:713) and an explicit-package PendingIntent; the fast helper is a Shizuku UserService (no manifest entry); QUERY_ALL_PACKAGES covers package visibility so no `<queries>` needed; FileProvider `root-path` covers filesDir/crashes for crash sharing |
| INTERNET / ACCESS_NETWORK_STATE | still `tools:node="remove"` |
| Info | ApkBundle.kt:431 sets USER_ACTION_NOT_REQUIRED without UPDATE_PACKAGES_WITHOUT_USER_ACTION; Android ignores it and asks the user, which is fine |

Permissions and their users (none unused):

| permission | used by |
|---|---|
| READ_EXTERNAL_STORAGE (max 32), WRITE_EXTERNAL_STORAGE (max 29) | MainActivity PermissionScreen request below API 30; Fs.hasStorageAccess |
| MANAGE_EXTERNAL_STORAGE | Fs.hasStorageAccess (isExternalStorageManager), MainActivity settings intent |
| QUERY_ALL_PACKAGES | Apps.kt getInstalledPackages; ApkBundle installed-version lookup |
| REQUEST_INSTALL_PACKAGES | Intents (APK open), ApkBundle PackageInstaller sessions |
| REQUEST_DELETE_PACKAGES | Intents.uninstall |
| PACKAGE_USAGE_STATS | Apps.kt UsageStats |
| USE_BIOMETRIC | Vault.kt BiometricPrompt |
| WAKE_LOCK | PlaybackService.kt:68 setWakeMode(C.WAKE_MODE_LOCAL) |
| FOREGROUND_SERVICE, _DATA_SYNC, _MEDIA_PLAYBACK | OpService, PlaybackService |
| POST_NOTIFICATIONS | NotifyAsk / NotifyAskHost |

## 4. Data compatibility with 1.0

| stored thing | result |
|---|---|
| "unicorn" settings | all 1.0 keys read with the same names, types and defaults; new keys `fastHelper` (Boolean, default true), `gridSize` (Int, default 1, coerced 0..2) have defaults; AccessMode/ThemeMode enums unchanged |
| bookmarks, tags, saved searches ("searches") | parse code unchanged |
| folderViews | new key; absent in 1.0 data -> empty map; bad lines skipped |
| trash index ("trash") | Trash.kt unchanged since 1.0 |
| vault files | file format (UNVF v1, blobs v1) unchanged; meta v1 (150k) still unwraps, v2 adds fallback; migration via meta.bak; isSetUp accepts a leftover meta.bak; VaultCryptoTest covers old-format unwrap, migration, wrong PIN, corrupted meta (VAULT CRYPTO OK); "vault_guard" unchanged |
| music prefs | none exist in 1.0 or 1.1 |
| "notify", "crash", "claude_link" prefs, filesDir/crashes | new in 1.1, nothing to migrate |
| "saveto" | unchanged ("last") |
| Claude undo journal (filesDir/claude-undo.json) | new in 1.1, has a version field `v`=1, unknown versions ignored |

## 5. Product rules grep (app/src/main and tools/tests)

| file:line | hit | verdict |
|---|---|---|
| (whole tree) | java.net, HttpURLConnection, Socket(, okhttp, URL(, TODO, FIXME, "coming soon", "not implemented", Log.d/Log.v | no hits |
| Markdown.kt:347 | `startsWith("http:")/("https:")` in isRemote | OK: detects remote links in order to block them |
| WebViewer.kt:272, :322 | blockNetworkLoads = true, shouldInterceptRequest | OK: network blocked |
| AiScreen.kt:219 | "On Hugging Face, open <repo>" | OK: tells the user where to download the model (allowed, listed) |
| CrashLog.kt:118 | printStackTrace(PrintWriter(sw)) | OK: into the local crash file, not logcat |
| tools/tests/*.kt | println, "https://example.com" | OK: test output and test inputs, not shipped |
| app code println / file-path logging | none |

## 6. Checks and tests (last line of each)

| command | last line |
|---|---|
| python3 tools/check.py --all | FAIL (1 problem: MainActivity.kt:99 applicationContext, see findings) |
| ktrun VaultCryptoTestKt (brief 014) | VAULT CRYPTO OK |
| ktrun DocParsersTestKt (brief 007) | DOC PARSERS OK |
| ktrun MarkdownSubtitlesTestKt (brief 008) | MD SUB OK |
| ktrun RenamePlanTestKt (brief 009) | RENAME PLAN OK |
| ktrun ClaudePlanTestKt (brief 018) | CLAUDE PLAN OK |
| ktrun FsWireTestKt (brief 019) | FS WIRE OK |
| "Done when" commands of briefs 013, 015, 016, 017, 018, 019 | PASS (all six) |

## 7. Version and signing

| check | result |
|---|---|
| versionCode / versionName | 2 / "1.1" (app/build.gradle.kts:17-18) |
| applicationId | "com.karthik.unicorn", unchanged |
| signing config | unchanged block, storeFile signing/app.jks, used by debug and release |
| signing/app.jks | `git diff --stat 7aa23ec -- signing/` empty; no uncommitted change |
