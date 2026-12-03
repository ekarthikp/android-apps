# Brief 021: engine-tests
Status: accepted
Created: 2026-12-03

## Goal
Robolectric JVM tests cover Model, Fs, Trash, Archives, Vault storage and ClaudeLink apply/undo

## Read
- docs/ARCHITECTURE.md
- docs/stability-plan.md
- app/build.gradle.kts
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Fs.kt
- app/src/main/java/com/karthik/unicorn/Trash.kt
- app/src/main/java/com/karthik/unicorn/Archives.kt
- app/src/main/java/com/karthik/unicorn/Vault.kt
- app/src/main/java/com/karthik/unicorn/VaultCrypto.kt
- app/src/main/java/com/karthik/unicorn/ClaudeLink.kt
- app/src/main/java/com/karthik/unicorn/ClaudePlan.kt
- app/src/main/java/com/karthik/unicorn/Shell.kt

## Done when
- run: python3 tools/check.py --src app/src/test/java/com/karthik/unicorn $(ls app/src/test/java/com/karthik/unicorn/*.kt | xargs -n1 basename) && test $(grep -h '@Test' app/src/test/java/com/karthik/unicorn/*.kt | wc -l) -ge 40

## Notes
Stability plan step 3 (docs/stability-plan.md): JVM tests of the file engine with Robolectric, so data-loss bugs are caught without a phone. You own only new files in app/src/test/java/com/karthik/unicorn/ (package com.karthik.unicorn). Do not edit app sources, Gradle or the manifest: if a test finds a real bug, keep the failing test, mark it with @Ignore("BUG: <one line>") so the suite stays green, and list it in your report. The dependencies are already declared (read app/build.gradle.kts): junit 4.13.2, Robolectric 4.18.1, androidx.test core 1.7.0 and ext-junit 1.3.0, Compose ui-test-junit4 (BOM 2025.08.00). Robolectric runs SDK 35 (app/src/test/resources/robolectric.properties). Tests run on CI only (`gradle :app:testDebugUnitTest` on JDK 21); there is no Android SDK here, so nothing can be compiled for real locally. Look up the Robolectric 4.18 and JUnit 4 APIs you use (RobolectricTestRunner or AndroidJUnit4 runner, ApplicationProvider.getApplicationContext, @Config, ShadowEnvironment for external storage state) instead of guessing; a compile error costs a 20-minute CI round.

Use the Strata graph to find what to test (see .claude/agents/builder.md): `strata show Fs.copy`, `strata callers Fs.move`, `strata impact Trash.restore`, and docs/ARCHITECTURE.md section A for the contracts. The graph shows the most-called engine functions; test those first.

Write focused tests on real temporary folders (TemporaryFolder rule or files under the Robolectric context's cache dir), never on the real filesystem root. Cover at least:
- Model.kt helpers: naturalCompare ordering, sortItems with folders first, extOf/kindOfExt, parentOf/nameOf/joinPath edge cases ("/", trailing slash), splitName, formatSize boundaries.
- Fs: list (sorted contents, hidden files present, missing folder gives an error Listing not an exception), uniqueName ("a.txt" -> "a (1).txt", folders, dotfiles), copy and move with each Conflict rule (KEEP_BOTH, REPLACE, SKIP returns "", KEEP_NEWER both directions), copying a folder into itself refused (null), recursive folder copy keeps contents and lastModified, cancel through OpCallbacks.isActive stops and leaves no partial file, progress callback totals; move within the same volume; delete recursive; rename (taken name refused, case-only rename on the same file allowed, '/' refused); mkdir/createFile; search (case-insensitive, hidden excluded/included, stops at isActive false); checksum MD5/SHA-1/SHA-256 against known values; readText/writeText round trip including CRLF and a write that replaces an existing file; dirStats and totalSize.
- Trash: moveToTrash then entries then restore (original name taken -> renamed), purge, purgeExpired with an old timestamp (set via the index the way Trash stores it), empty; canTrash false for paths already in the trash. Trash needs a volume root: work out from Trash.kt and Fs.volumes how it finds one under Robolectric (Environment.getExternalStorageDirectory is shadowed to a temp dir) and set it up; if it cannot work under Robolectric, say so and test what can be tested.
- Archives: createZip then list then extractAll round trip (nested folders, unicode names), password zip (AES) with right, wrong and missing password (ArchivePasswordException with the right flag), zip-slip entry rejected (build the zip with java.util.zip in the test), duplicate entry names do not produce duplicate ArchiveEntry paths, tar.gz round trip using commons-compress in the test, a corrupt zip throws IOException not a crash.
- Vault (storage, not just VaultCrypto which already has tests): setUp with a PIN, unlock right/wrong, importFiles of a few files and a folder with deleteOriginals true then the originals are gone and openFile/export bring back identical bytes; lock wipes vault_tmp; second PIN opens a separate vault; changePin keeps files readable. Read Vault.kt for the real public functions (`strata show Vault`). Biometric parts are out of scope.
- ClaudeLink.apply and undo on a temp root with a small plan from ClaudePlan (mkdir, move, rename, trash) leaving the tree exactly as before after undo; a plan path escaping the root is rejected.
Aim for 40+ @Test methods, each small and named for the behaviour (`copy_keepNewer_skipsWhenTargetIsNewer`). Import every JUnit/Robolectric name explicitly (no wildcard imports; static imports like `import org.junit.Assert.assertEquals` are fine). Keep shared setup in a small TestFiles.kt helper.

## When finished
Run `python3 .claude/omega/check.py 021 --by worker` and report its last line plus the files you changed.
