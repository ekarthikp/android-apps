# Brief 019: elevated-fs
Status: worker-passed
Created: 2026-11-26

## Goal
Protected folders are reached through a Shizuku UserService helper with the old shell path as fallback, as specified in docs/elevated-fs-design.md

## Read
- docs/ARCHITECTURE.md
- docs/elevated-fs-design.md
- .omega/reviews/001.md
- app/src/main/java/com/karthik/unicorn/Shell.kt
- app/src/main/java/com/karthik/unicorn/Fs.kt
- app/src/main/java/com/karthik/unicorn/Trash.kt
- app/src/main/java/com/karthik/unicorn/Cleaner.kt
- app/src/main/java/com/karthik/unicorn/Apps.kt
- app/src/main/java/com/karthik/unicorn/TerminalScreen.kt
- app/src/main/java/com/karthik/unicorn/SettingsScreen.kt
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt

## Done when
- run: python3 tools/check.py Shell.kt Fs.kt FsWire.kt FsService.kt FsClient.kt Cleaner.kt Apps.kt TerminalScreen.kt SettingsScreen.kt Trash.kt --has 'Fs.kt::fun list(path: String): Listing' --has 'Shell.kt::object Access' --has 'FsClient.kt::object FsClient' && ls app/src/main/aidl/com/karthik/unicorn/*.aidl >/dev/null && bash tools/ktrun.sh FsWireTestKt app/src/main/java/com/karthik/unicorn/Model.kt app/src/main/java/com/karthik/unicorn/FsWire.kt tools/tests/FsWireTest.kt | grep -q 'FS WIRE OK'

## Notes
Version 1.1. Implement docs/elevated-fs-design.md exactly: it is a complete spec written by the thinker after reading the Shizuku-API 13.1.5 source. Read it top to bottom first (especially section 0 facts, section 9 traps, and the rule that every old path stays as the fallback). You own, in app/src/main/java/com/karthik/unicorn/: Shell.kt, Fs.kt, Trash.kt (only if the spec says), Cleaner.kt, Apps.kt, TerminalScreen.kt, SettingsScreen.kt (only the strings and the new switch the spec lists), the new FsWire.kt, FsService.kt, FsClient.kt, the AIDL files under app/src/main/aidl/com/karthik/unicorn/, and a pure test tools/tests/FsWireTest.kt for the record format. Do not edit Prefs.kt (AppSettings.fastHelper already exists there, default true), ExplorerViewModel.kt, MainActivity.kt, the Browser files, ApkBundle.kt or the vault files.

Version 1.0 is installed on the user's phone and its Shizuku access works today. The one unforgivable outcome is that browsing Android/data stops working. So: the helper is an accelerator; when it cannot be bound, returns null or throws, the existing shell path runs exactly as before. Do not delete or rewrite the old path; route around it.

About the local check: the Kotlin classes that the build generates from your .aidl files (IUnicornFs, IFsListener, IShellProcess and their Stub classes) do not exist locally, so tools/check.py will call them unresolved. Add one comment line to each Kotlin file that uses them, for example `// check:allow IUnicornFs IFsListener IShellProcess Stub asInterface`, and nothing else to silence it. Be exact with AIDL syntax (package line, `in`/`out` direction on parcelable and array parameters, `oneway` only where the spec says, android.os.ParcelFileDescriptor import in the .aidl) because only CI can compile it; re-read each .aidl against the Android AIDL reference before you finish.

FsWire.kt must be pure Kotlin + java.io so its test runs with tools/ktrun.sh: tools/tests/FsWireTest.kt (`fun main()` in the default package; round-trip of records including odd names: unicode, newlines, very long names, empty folders, page boundaries; exitProcess(1) on failure; prints "FS WIRE OK"). Run: bash tools/ktrun.sh FsWireTestKt app/src/main/java/com/karthik/unicorn/FsWire.kt tools/tests/FsWireTest.kt (add Model.kt to the command if FsWire uses FileItem).

If the spec and the real code disagree (a signature moved, a string differs), follow the real code and note it in your report. If you need anything in Gradle or the manifest beyond what the spec's section 7 says is already done, write it to .omega/requests/019.md.

## When finished
Run `python3 .claude/omega/check.py 019 --by worker` and report its last line plus the files you changed.
