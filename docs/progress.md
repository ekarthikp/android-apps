# Progress

## Done

- 2026-11-26 - Orchestrator-and-workers setup installed
- 2026-11-26 - Brief 001: Shell.kt, Fs.kt, Trash.kt and MediaIndex.kt exist and implement contract section A exactly
- 2026-11-26 - Brief 004: Apps.kt and AppsScreen.kt exist and implement contract section D (app manager with per-app data map)
- 2026-11-26 - Brief 003: The encrypted vault (VaultCrypto.kt, Vault.kt, VaultScreen.kt) implements contract section C and its crypto test passes
- 2026-11-26 - Brief 002: Archives.kt and ArchiveScreen.kt exist and implement contract section B exactly
- 2026-11-26 - Brief 005: Cleaner.kt, AnalyzerScreen.kt and CleanerScreen.kt exist and implement contract section E (storage map and cleanup)
- 2026-11-26 - Brief 006: Gemma.kt and AiScreen.kt exist and implement contract section H (on-device Gemma through LiteRT-LM)
- 2026-11-26 - Brief 008: PDF viewer, web/markdown viewer, video player with subtitles and music player implement contract section G and the markdown/subtitle test p…
- 2026-11-26 - Brief 007: Image viewer, text editor, hex editor, office viewer and FileText implement contract section F and the parser test passes
- 2026-11-26 - Brief 009: Properties, batch rename, tags, quick look, terminal, recycle bin screen, settings and the quick settings tile implement contract section J…
- 2026-11-26 - Brief 010: BrowserScreen.kt, BrowserList.kt and BrowserDialogs.kt implement the browser designed in docs/browser-design.md against ExplorerViewModel
- 2026-11-26 - Brief 011: The cleaner can no longer delete every copy of a duplicate group by default, pre-selects only true junk, and never deletes a non-empty fold…
- 2026-11-26 - Brief 012: SaveTo.kt contains SaveToActivity: a share-sheet target that saves files shared from other apps into a folder the user picks
- 2026-11-26 - Run one small task through the brief -> builder -> check loop
- 2026-11-26 - Brief 016: OpService.kt and CrashLog.kt implement the 1.1 contracts (OpBus, NotifyAsk, NotifyAskHost, CrashLog, CrashPrompt)
- 2026-11-26 - Brief 014: Vault PIN derivation uses 600,000 iterations for new and migrated slots, old vaults still open, and the crypto test passes
- 2026-11-26 - Brief 015: ApkBundle.kt installs .apks, .xapk and .apkm bundles through PackageInstaller sessions
- 2026-11-26 - Brief 013: Music plays through a Media3 MediaSessionService and video through ExoPlayer, keeping contract G
- 2026-11-26 - Brief 017: The browser has go-to-path, Up, a fast scroller, per-folder view settings, pinch grid size, and selection and search that stay consistent
- 2026-11-26 - Brief 018: Organise with Claude: export a file map, read a plan back, preview, apply and undo it, with the plan logic tested
- 2026-11-26 - Brief 019: Protected folders are reached through a Shizuku UserService helper with the old shell path as fallback, as specified in docs/elevated-fs-de…
- 2026-12-03 - Brief 020: A tests workflow runs unit tests, screen tests and a monkey crash robot on a CI emulator and publishes results to a test-results branch
- 2026-12-03 - Brief 021: Robolectric JVM tests cover Model, Fs, Trash, Archives, Vault storage and ClaudeLink apply/undo
- 2026-12-03 - Brief 022: Compose screen tests on the CI emulator drive browsing, copy/paste, delete/undo, rename, text viewer selection, editing, viewers, vault and…
- 2026-12-04 - Stability steps 2-4: CI runs 92 Robolectric tests, 10 Compose screen tests and a 3x6000-event monkey robot on an emulator; all green on e8f409a
- 2026-12-05 - Brief 023: Brief A of docs/text-editor-design.md is implemented: TextEngine.kt (pure Kotlin engine exactly as the spec's engine API), Fs.readBytes/Fs.…
- 2026-12-05 - Brief 024: Brief B of docs/text-editor-design.md is implemented: the rewritten TextEditor.kt keeping the contract plus onOpenHex: ((String) -> Unit)? …
- 2026-12-21 - Unicorn 2.0: new look and shell, Theme Studio, search in plain words, reliable copies with history and undo, swipe to tidy, Unicorn Text as its own app, books and Word files, drives detected as they are plugged in, setups that move between phones
- 2026-12-21 - The film for the store page and for posting: upright and wide, 25 s, source in docs/film

## Next

- Karthik: make the GitHub repository private, give a support email (res/values/strings.xml support_email, privacy policy, store page), then follow docs/play-store/steps.md
- Feedback from the real phone on 2.0: glass bar, drives, Shizuku, Gemma, long copies with the app swiped away



## Log

- 2026-11-26 - Set up the project structure, worker agents and helper scripts.
- 2026-11-26 - v1.0 built on CI (commit d2e8512b38f15cfad9f43c9644c7da9a863459e0): 12 briefs accepted, 10 reviewed, contract audit clean. Open: device testing; v2 = network features, background music service, RAR5.
- 2026-11-26 - v1.1 built on CI (commit 15f8872): briefs 013-019 accepted and reviewed, audit-1.1 clean after 6 fixes. Open: device test of the Shizuku helper, Media3 playback, bundle installs and the Claude hand-off.
- 2026-12-04 - Stability plan steps 2-4 done and green; fixed toast off main thread, drawer snap with animations off, vault/editor stuck states in tests
- 2026-12-21 - 2.0.0 (versionCode 7) finished on 548f3ee: 190 unit tests, 37 screen tests, 28,000 robot taps, no crash. Found and fixed on the way: drives unheard after reopening, copies stopped by swiping the app away, bins orphaned by a reinstall. Not yet run on a real phone
- 2026-12-21 - 2.0.1 (versionCode 8) finished on 1fa9fc6: a ticked box fills at once, pages come to rest; 190 unit tests, 39 screen tests, 12,000 robot taps with animations on, 5,000 on the store build, no crash. The film for the store page is done in two shapes (docs/film). Open: repository still public, support address, a real phone
