# Unicorn Explorer: stability plan

December 2026. Based on a Strata knowledge-graph audit of the code (version 1.1.1, commit 5b6d18a) and current Android testing practice.

## What the graph shows today

The app is 66 Kotlin files, 1,147 functions and about 22,000 lines inside functions, with 5,008 call edges.

**Test reach.** The six existing tests reach 121 functions, about 8% of the code (1,937 of 22,041 lines in tested functions). They cover the pure logic well:

| Covered well | Not covered at all (0%) |
|---|---|
| Markdown 100%, RenamePlan 100%, FsWire 100%, DocParsers 98%, VaultCrypto 96%, ClaudePlan 81%, Subtitles 75% | Fs, Trash, Archives, Vault storage, Shell, FsClient, FsService, ExplorerViewModel, ClaudeLink, every screen |

Everything that touches real files, and every screen, has never been run by a test. The 1.1 crash was in a screen.

**Crash classes checked through the graph:**

| Crash class | Result |
|---|---|
| Text selection across a scrolling list (the 1.1 crash) | Three places in 1.1 (`TextEditor.kt:403`, `TerminalScreen.kt:216`, `OfficeViewer.kt:290`). Fixed in 1.1.1. Rule R1 now blocks it; on the 1.1 code it flags all three. |
| Disk or shell work on the main thread (freezes, "app not responding") | 290 blocking-capable methods checked. Clean except small items: turning fingerprint off deletes a file and a key on the UI thread (`VaultScreen.kt:631`); `enableFingerprint` (`VaultScreen.kt:626`) and the clipboard read (`ClaudeLinkScreen.kt:702`) to confirm. |
| Lists that repeat an item key (instant crash) | All path-keyed lists remove repeats before showing them (for example `AiScreen.kt:251`, `Archives.buildEntries`, `Cleaner.groupSimilar`). |
| Methods Android calls directly (lifecycle, services, receivers) | 33 found; every risky call inside them is guarded. |
| Network code | None. INTERNET and ACCESS_NETWORK_STATE are removed in the manifest. |

**Where a bug spreads furthest** (most callers): `nameOf` 62, `formatSize` 48, `toast` 42, `joinPath` 38, `PrivShell.available` 36, `PrivShell.run` 34, `Fs.primaryRoot` 31, `Fs.isRestricted` 25, `Fs.itemOf` 24, `Fs.readText` 22, `ExplorerViewModel.runOp` 20. These deserve tests first.

**Hardest code to reason about** (longest functions): `VideoPlayerScreen` 460 lines, `VaultOpen` 366, `TextEditorScreen` 363, `ClaudeApplyPane` 335, `BundleInstallScreen` 314.

## Why the crash got through

Every check so far is static: the compiler, the local check, reviewers reading code, the contract audit. Nothing ever runs the app. The 1.1 crash only happens when a finger drags a selection while the list scrolls, so only running the app finds that kind of bug.

## The plan, in order

1. **Graph rules before every build (done).** `tools/stability_rules.py` checks five rules through Strata: no selection around a lazy list (fail), no blocking calls from UI code (warn), path-keyed lists that could repeat a path (warn), unguarded risky calls in Android entry points (warn), no network code (fail). Run `strata refresh && python3 tools/stability_rules.py`. All agents now navigate code with Strata (`callers`, `refs`, `impact`) instead of grep.
2. **Crash-hunting robot on CI (medium).** A GitHub Actions job starts an Android emulator on an Ubuntu runner with KVM (`reactivecircus/android-emulator-runner`), installs the APK, grants all-files access with `adb shell appops set com.karthik.unicorn MANAGE_EXTERNAL_STORAGE allow`, fills storage with awkward test files (a 50 MB text file, CRLF and Windows-1252 text, zips with repeated names and passwords, RAR, 7z, images, PDFs, music, video, a 10,000-file folder, very long names), then runs `adb shell monkey -p com.karthik.unicorn -v 20000` with a few fixed seeds. The build fails on any `FATAL EXCEPTION` or ANR in logcat, and the app's own crash files are attached. Random taps, long-presses and drags are exactly what found the 1.1 crash by hand.
3. **JVM tests of the file engine with Robolectric (medium).** Run `Fs` copy, move, delete and rename with every conflict rule, `Trash` move, restore and purge, `Archives` extract (including zip-slip and wrong passwords), `Vault` import, open and export, and the view model's undo, on temporary folders. These run in seconds without an emulator and protect against data loss.
4. **Scripted screen tests for the main flows (medium).** Compose UI tests: open a folder, select, copy and paste, delete and undo, open each viewer, select and copy text, edit and save, unlock the vault, apply and undo a Claude plan. They run on the robot's emulator.
5. **A release gate (small).** CI publishes the APK only when the rules, the JVM tests and the robot all pass. Android cannot install an older version over a newer one without uninstalling (which wipes the vault), so stopping a bad build before it reaches the phone matters more than rolling back.
6. **A debug build for the robot (small).** StrictMode (flags disk work on the main thread and leaked files) and LeakCanary, in debug builds only.
7. **Framework updates in their own release (small each).** The Compose BOM is 2025.08.00. Newer Compose fixes framework bugs but also brings new ones, so update it on its own, with a robot run before and after.
8. **Split the five biggest screens** when they are next changed, so each piece can be tested.
9. **More breadcrumbs in the crash log (small).** Record actions (file type opened, operation started, selection begun), not only screen names, so a report shows what the user was doing.

## Limits of this audit

- Strata stores only the first ~8,000 characters of a long function's text. The rules take line ranges from the graph and read the rest from disk.
- Kotlin call edges at confidence 0.85 can point at a same-named local function (seen for `extractAll`, `search`, `apply`, `purge`). The rules skip those, and anything below 0.9 was checked by hand.
- Strata has no complexity metric for Kotlin, so function length stands in for it.
- A missing edge is not proof that something is unused or safe.
