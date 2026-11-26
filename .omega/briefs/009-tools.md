# Brief 009: tools
Status: accepted
Created: 2026-11-26

## Goal
Properties, batch rename, tags, quick look, terminal, recycle bin screen, settings and the quick settings tile implement contract section J and the rename test passes

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py Tools.kt RenamePlan.kt TerminalScreen.kt TrashScreen.kt SettingsScreen.kt QuickTile.kt --has 'Tools.kt::fun PropertiesDialog(' --has 'Tools.kt::fun BatchRenameDialog(' --has 'Tools.kt::fun QuickLookSheet(' --has 'SettingsScreen.kt::fun SettingsScreen(' --has 'QuickTile.kt::class QuickTile' && bash tools/ktrun.sh RenamePlanTestKt app/src/main/java/com/karthik/unicorn/RenamePlan.kt tools/tests/RenamePlanTest.kt | grep -q 'RENAME PLAN OK'

## Notes
You own Tools.kt, RenamePlan.kt, TerminalScreen.kt, TrashScreen.kt, SettingsScreen.kt, QuickTile.kt (in app/src/main/java/com/karthik/unicorn/) and tools/tests/RenamePlanTest.kt. Implement section "J. Tools" of docs/ARCHITECTURE.md with exactly those signatures. Fs, PrivShell, Access, Trash (section A) and Gemma (section H) are written by others; code against the contract.

RenamePlan.kt (pure JVM, no android imports; tested with tools/ktrun.sh)
- Given the current names (with an isDir flag and modified time) and a rule, produce the new names and the problems: Pattern with tokens {name} {ext} {n} {n:3} (zero-padded counter with start and step) {date} (yyyy-MM-dd from the modified time) {parent}; Find and replace (plain or regex, optional ignore case); Change case (lower, UPPER, Title, Sentence) applied to the base name only; Add prefix / suffix (suffix goes before the extension). Extensions are kept unless the pattern itself contains {ext} or a dot-extension. Flag duplicates within the result, clashes with other existing names in the folder, empty names and names containing '/'.
- tools/tests/RenamePlanTest.kt: `fun main()` in the default package with real assertions; exitProcess(1) on failure; prints "RENAME PLAN OK". Run: bash tools/ktrun.sh RenamePlanTestKt app/src/main/java/com/karthik/unicorn/RenamePlan.kt tools/tests/RenamePlanTest.kt

Tools.kt
- PropertiesDialog(items, onDismiss). One item: name, full path (tap to copy), type, size (folders: Fs.dirStats in the background with a "calculating" state, then "x files, y folders"), modified date, readable / writable / hidden; images: pixel dimensions; audio/video: duration and resolution (MediaMetadataRetriever); APK: package and version. A checksum section: buttons MD5, SHA-1, SHA-256 computed on demand with Fs.checksum (spinner, cancel when dismissed), copy result, and a field to paste an expected hash that shows match / no match. This is the "confirm a download isn't corrupted" feature. Several items: count and total size.
- BatchRenameDialog(items, onDismiss, onApply): mode picker and inputs for the rules above, a live preview list "old -> new" with problems in the error colour, Apply enabled only when there are no problems; onApply gets (item, newName) pairs for names that actually change.
- TagPickerDialog(paths, onDismiss): seven colour dots (TagColors / TagNames) plus "No tag"; applies Store.setTag to every path.
- QuickLookSheet(item, onDismiss, onOpen): a ModalBottomSheet preview without opening the file: images large (Thumbs.decodeSampled), text and code the first 4000 characters in monospace (Fs.readText), audio/video a thumbnail (FileThumb) with duration and resolution, APK icon with package and version, folders their item count and size (computed in the background), anything else its details. Buttons: Open (onOpen), Share.

TerminalScreen(startDir, onBack)
- A simple command runner: scrollback (monospace, selectable, auto-scroll, capped at a few thousand lines), a prompt showing the current folder, an input line with a Run key (ImeAction.Send) and command history (up/down buttons). Each command runs through PrivShell.runLocal(cmd, cwd), or PrivShell.run when the "Elevated" chip is on (shown only when Access.state says ready; prefix with cd <quoted cwd> &&). Handle `cd` (resolve relative paths, check the folder exists, with the elevated shell when needed), `clear` and `exit` (onBack) yourself. stderr in the error colour, non-zero exit codes shown. A "Copy all" action. Runs off the main thread with a 30 s limit.

TrashScreen(onBack)
- Calls Trash.purgeExpired on entry, then lists Trash.entries: name, original folder, size, and days left before automatic deletion (Trash.KEEP_DAYS). Per item: restore, delete forever (confirm). Multi-select with the same two actions. "Empty bin" with a confirmation that states the count and total size. Empty state with a short explanation of the 30 days.

SettingsScreen(onBack, onOpenAi)
- Appearance: theme (System / Light / Dark / Black chips), accent colour dots (Accents / AccentNames).
- Browsing: show hidden files, thumbnails, folders first, swipe actions (right to share, left to delete), two panes on wide screens. All through Store.update.
- Safety: use the recycle bin (explain: deleted files stay 30 days).
- Access to app data: explain in three plain sentences that Android hides Android/data, Android/obb and each app's private folder from every file manager, and that Shizuku (no root needed) or root lets this app show them. Options Off / Shizuku / Root bound to Access.setMode, with live status from Access.state (collectAsStateWithLifecycle): Shizuku installed? running? permission granted? su found? root granted? Short how-to for Shizuku (install the Shizuku app, start it with wireless debugging, come back and pick Shizuku) and a button that opens it (Opener.launch(ctx, "moe.shizuku.privileged.api")) when installed.
- On-device AI: a row showing the Gemma status (Gemma.state) that calls onOpenAi.
- Privacy: this app has no internet permission, no ads and no analytics; list the permissions it does hold and what each is for (all files access; see installed apps; install and uninstall packages for the app manager; usage access for app sizes; biometrics for the vault).
- About: version name from packageManager.

QuickTile.kt
- class QuickTile : TileService. onClick opens MainActivity: on API 34+ startActivityAndCollapse(PendingIntent) (FLAG_IMMUTABLE), below that the Intent overload with FLAG_ACTIVITY_NEW_TASK (suppress the deprecation). onStartListening sets the tile state to inactive with the label "Unicorn Explorer". Refer to the activity as MainActivity::class.java (it exists in this package, written by the orchestrator).

## When finished
Run `python3 .claude/omega/check.py 009 --by worker` and report its last line plus the files you changed.
