# Brief 022: screen-tests
Status: accepted
Created: 2026-12-03

## Goal
Compose screen tests on the CI emulator drive browsing, copy/paste, delete/undo, rename, text viewer selection, editing, viewers, vault and a Claude plan

## Read
- docs/ARCHITECTURE.md
- docs/stability-plan.md
- app/build.gradle.kts
- app/src/main/java/com/karthik/unicorn/MainActivity.kt
- app/src/main/java/com/karthik/unicorn/ExplorerViewModel.kt
- app/src/main/java/com/karthik/unicorn/HomeScreen.kt
- app/src/main/java/com/karthik/unicorn/BrowserScreen.kt
- app/src/main/java/com/karthik/unicorn/BrowserList.kt
- app/src/main/java/com/karthik/unicorn/BrowserDialogs.kt
- app/src/main/java/com/karthik/unicorn/TextEditor.kt
- app/src/main/java/com/karthik/unicorn/TrashScreen.kt
- app/src/main/java/com/karthik/unicorn/VaultScreen.kt
- app/src/main/java/com/karthik/unicorn/ClaudeLinkScreen.kt
- app/src/main/java/com/karthik/unicorn/ClaudePlan.kt

## Done when
- run: python3 tools/check.py --src app/src/androidTest/java/com/karthik/unicorn $(ls app/src/androidTest/java/com/karthik/unicorn/*.kt | xargs -n1 basename) && test $(grep -h '@Test' app/src/androidTest/java/com/karthik/unicorn/*.kt | wc -l) -ge 10

## Notes
Stability plan step 4 (docs/stability-plan.md): scripted screen tests that drive the real app on the CI emulator, so crashes like the 1.1 text-selection crash are caught before the user sees them. You own only new files in app/src/androidTest/java/com/karthik/unicorn/ (package com.karthik.unicorn). Do not edit app sources, Gradle or the manifest; if the screens lack a way to find an element (no text or contentDescription), use what exists (visible text, contentDescription strings in the source) and list the testTags you would want in your report. If a test exposes a real bug, keep it, mark it @Ignore("BUG: <one line>") and report it.

Setup already done (read app/build.gradle.kts): androidTest dependencies (Compose ui-test-junit4 via BOM 2025.08.00, androidx.test core/runner/rules 1.7.0, ext-junit 1.3.0), testInstrumentationRunner androidx.test.runner.AndroidJUnitRunner, debugImplementation ui-test-manifest, animations disabled. The CI script installs the app and the test APK on an API 35 x86_64 emulator, grants MANAGE_EXTERNAL_STORAGE with appops and POST_NOTIFICATIONS, then runs `am instrument`. Nothing can be compiled here (no Android SDK); look up the Compose testing APIs you use on developer.android.com (createAndroidComposeRule<MainActivity>(), onNodeWithText, onNodeWithContentDescription, performClick, performTouchInput { longClick(); swipeUp(); down/moveBy/up }, waitUntil with a timeout, onRoot, useUnmergedTree) instead of guessing; a compile error costs a 20-minute CI round.

Read MainActivity.kt (AppRoot, Dest), ExplorerViewModel.kt, HomeScreen.kt, BrowserScreen.kt/BrowserList.kt/BrowserDialogs.kt, TextEditor.kt, TrashScreen.kt, VaultScreen.kt, ClaudeLinkScreen.kt for the real labels. Use the Strata graph to find them quickly (`strata search "Select text"`, `strata refs contentDescription`, see .claude/agents/builder.md).

Test design:
- A small helper (UiTestFiles.kt) that, before each test, makes sure storage access is granted (run `appops set --uid com.karthik.unicorn MANAGE_EXTERNAL_STORAGE allow` through InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand and close the returned ParcelFileDescriptor), creates a fresh folder /sdcard/UiTest/<test name>/ with the files that test needs, and removes it afterwards. Clear the app's SharedPreferences "unicorn" (the instrumentation target context) before each test so tests do not depend on each other, and lock the vault.
- Tests launch MainActivity with createAndroidComposeRule and navigate by tapping, like a person. Wait with waitUntil for asynchronous lists (folder listings load on a background thread).

Write at least these tests (each its own @Test, named for the flow):
1. Home screen shows "Internal storage" and the Library/Tools tiles; opening the drawer works.
2. Browse to the test folder (use "Go to path" from the browser's overflow menu, or the path dialog the browser has), see the seeded files listed, hidden file appears only after turning on "Show hidden files".
3. Select a file by long-press, Copy, open a second folder, Paste; the file exists in both folders on disk.
4. Delete a file (it goes to the recycle bin), tap Undo in the snackbar; the file is back on disk. Then delete again and restore it from the Recycle bin screen.
5. Rename a file through the dialog; the new name exists on disk.
6. Text viewer: open a 2,000-line text file, scroll, long-press a line and drag across several lines while the list scrolls (the 1.1 crash gesture: down on a line, move down past the bottom edge in steps, up); the app must still be running and showing the file. Then open "Select text" from the menu and do the same drag; open "Copy all".
7. Text editor: open a small text file, tap Edit, type text, Save; the file on disk has the new text.
8. Open each viewer from the browser without a crash: image (.png), PDF, zip (archive browser lists its entries), Markdown (.md), .docx; back returns to the browser each time.
9. Vault: set up a PIN (enter 1357 twice on the PIN pad), lock, unlock with the PIN, wrong PIN shows an error.
10. Organise with Claude: open the screen for the test folder, go to "Apply a plan", paste a small plan (put a valid plan text on the clipboard first through ClipboardManager on the main thread; read ClaudePlan.kt for the exact format), apply it, check the move happened on disk, Undo, check it is back.
Keep each test independent and under about 60 seconds. Import every name explicitly (no wildcard imports; static imports are fine).

## When finished
Run `python3 .claude/omega/check.py 022 --by worker` and report its last line plus the files you changed.
