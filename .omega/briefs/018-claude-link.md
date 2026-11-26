# Brief 018: claude-link
Status: accepted
Created: 2026-11-26

## Goal
Organise with Claude: export a file map, read a plan back, preview, apply and undo it, with the plan logic tested

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Fs.kt
- app/src/main/java/com/karthik/unicorn/Trash.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt
- app/src/main/java/com/karthik/unicorn/Docs.kt
- app/src/main/java/com/karthik/unicorn/SaveTo.kt

## Done when
- run: python3 tools/check.py ClaudeLink.kt ClaudePlan.kt ClaudeLinkScreen.kt SaveTo.kt --has 'ClaudeLink.kt::object PlanInbox' --has 'ClaudeLinkScreen.kt::fun ClaudeLinkScreen(startPath: String, onBack: () -> Unit, onBrowse: (String) -> Unit)' && bash tools/ktrun.sh ClaudePlanTestKt app/src/main/java/com/karthik/unicorn/ClaudePlan.kt tools/tests/ClaudePlanTest.kt | grep -q 'CLAUDE PLAN OK'

## Notes
Version 1.1. You own new files ClaudeLink.kt, ClaudePlan.kt (pure JVM, no android imports) and ClaudeLinkScreen.kt (in app/src/main/java/com/karthik/unicorn/), tools/tests/ClaudePlanTest.kt, and you may make one small edit to SaveTo.kt (described below). Contract (docs/ARCHITECTURE.md, "Version 1.1 rules"): `object PlanInbox { val pending: MutableStateFlow<String?> }` and `@Composable fun ClaudeLinkScreen(startPath: String, onBack: () -> Unit, onBrowse: (String) -> Unit)`. The orchestrator adds the navigation (home tile, drawer, Dest) afterwards; do not edit MainActivity.kt, ExplorerViewModel.kt or the Browser files.

The user's words: "Create a way Claude can connect and see what is there inside my files and help me arrange using this app." This app has no internet permission and must stay that way, so the connection is a hand-off through the share sheet and the clipboard, fully under the user's control:
  A. Unicorn writes a "file map" of a folder and shares it; the user sends it to the Claude app (or any assistant).
  B. Claude replies with a plan in a strict format.
  C. The user copies the reply; Unicorn reads it from the clipboard (or receives it as shared text), shows every change, and applies what the user approves, with Undo.

A. Export (ClaudeLink.kt)
- Options on screen: the folder (starts at startPath, with a "Change folder" that lists sub-folders, and quick picks Download / Documents / DCIM / Pictures / whole storage), depth (1, 2, 3, all), include hidden files (off), include sizes and dates (on), include a text preview of documents (off by default; when on, the first 300 characters of text-like files through FileText.extract(path, 300), clearly labelled "This sends parts of your files' contents"), and an optional note from the user ("What do you want?", e.g. "sort my downloads by type and year").
- Build the map off the main thread with progress and cancel: one line per item, compact and unambiguous, relative to the root: type marker, relative path, size, modified date (yyyy-MM-dd). Skip Android/, the recycle bin folder (Trash.DIR_NAME) and symlinks. Cap at 6,000 lines: beyond the cap, deeper folders are summarised as "folder/ (1,234 files, 5.6 GB, mostly jpg)" so the map stays useful. Show the user the count and the size of the text before sharing.
- The shared file is one Markdown file (cache dir, shared with Opener.share): a short heading; instructions addressed to the assistant (what this is, the user's note, and the exact reply format with a small example); then the map in a code block. The instructions must say: reply with ONE fenced code block labelled unicorn-plan containing JSON only; use only paths that appear in the map (relative to the root); never invent files; prefer moves and new folders over deleting; put anything uncertain in "questions" instead of acting.
- Also offer "Copy to clipboard" for people who prefer to paste, and say plainly on screen: "Nothing leaves your phone until you share it."

B. The plan format (ClaudePlan.kt, pure, tested)
- JSON: {"unicorn_plan": 1, "root": "<absolute root as given in the map>", "summary": "...", "actions": [ ... ], "questions": ["..."]}. Actions: {"op":"mkdir","path":"rel"}, {"op":"move","from":"rel","to":"rel folder or rel new path"}, {"op":"rename","path":"rel","name":"new name"}, {"op":"tag","path":"rel","tag":"red|orange|yellow|green|blue|purple|grey|none"}, {"op":"trash","path":"rel"}.
- Write a small tolerant JSON reader of your own in pure Kotlin (objects, arrays, strings with escapes and \uXXXX, numbers, true/false/null) so it can be tested with tools/ktrun.sh; no org.json. A function that pulls the plan out of a whole chat reply: find the fenced block labelled unicorn-plan, else any fenced block or bare text that parses and has "unicorn_plan"; tolerate smart quotes around the block, trailing commas, and prose before and after.
- Validate into a list of checked actions, each OK or rejected with a plain reason: every path is relative, normalised, and stays inside the root (reject "..", absolute paths, anything resolving outside, anything under Android/ or the recycle bin); names contain no '/' and are not empty; an action count cap (2,000); unknown ops rejected; a move whose destination is inside its own source rejected; duplicate destinations flagged. Order: mkdirs first, then moves/renames (so a chain like a->b, b->c cannot collide; detect cycles and reject them), tags, trash last.
- tools/tests/ClaudePlanTest.kt: `fun main()` in the default package with real assertions for the reader (escapes, nesting, trailing comma, bad input), extraction from a messy reply, path-escape attempts ("../x", "/etc", "a/../../b", "Android/data/x"), ordering, cycles and the cap. exitProcess(1) on failure; prints "CLAUDE PLAN OK". Run: bash tools/ktrun.sh ClaudePlanTestKt app/src/main/java/com/karthik/unicorn/ClaudePlan.kt tools/tests/ClaudePlanTest.kt

C. Review and apply (ClaudeLinkScreen.kt)
- Two tabs or steps on one screen: "1 Send a file map" and "2 Apply a plan". Step 2 has "Paste from clipboard" (reads the clipboard only when the button is tapped) and a text box for manual paste. On entry, if PlanInbox.pending holds text, take it (set it back to null) and open step 2 with it.
- Preview: the plan's summary and questions on top; then the actions grouped (New folders, Moves, Renames, Tags, To recycle bin), each row with a tick box (rejected rows greyed with their reason, not tickable), from -> to shown as relative paths, and a per-row existence check done off the main thread against the real files (Fs.exists; "no longer exists", "something is already there"). Counts per group; select all / none per group. If the plan's root is not the folder exported last, show the root and ask the user to confirm it.
- Apply: runs the ticked actions off the main thread with ProgressDialog and cancel, using Fs.mkdir / Fs.move / Fs.rename (Conflict.KEEP_BOTH so nothing is ever overwritten), Store.setTag and Store.pathChanged on the main thread, and Trash.moveToTrash for "trash" (never a permanent delete; if an item cannot go to the recycle bin, skip it and say so). Stop on cancel; report done / skipped / failed with the reasons.
- Undo: keep the journal of what was actually done (in memory and in a small file in filesDir so it survives a restart) and offer "Undo this plan" on the result screen and at the top of the screen next time: moves and renames are reversed in reverse order, created folders removed only if empty, tags restored, trashed items restored with Trash.restore.
- A row "Open folder" -> onBrowse(root) so the user can look at the result.

SaveTo.kt (one small addition): when the shared content is plain text and ClaudePlan's extractor finds a plan in it, show a prominent button "Open this plan in Unicorn" above the normal save UI. It sets PlanInbox.pending to the text, starts MainActivity (FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP) and finishes. Saving it as a text file must still be possible.

Plain words on screen, no jargon ("file map", "plan"). The user is not technical about JSON: never show raw JSON unless he taps "Show details".

## When finished
Run `python3 .claude/omega/check.py 018 --by worker` and report its last line plus the files you changed.
