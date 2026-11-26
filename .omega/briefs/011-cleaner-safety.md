# Brief 011: cleaner-safety
Status: accepted
Created: 2026-11-26

## Goal
The cleaner can no longer delete every copy of a duplicate group by default, pre-selects only true junk, and never deletes a non-empty folder

## Read
- docs/ARCHITECTURE.md
- .omega/reviews/005.md
- app/src/main/java/com/karthik/unicorn/Cleaner.kt
- app/src/main/java/com/karthik/unicorn/CleanerScreen.kt
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt

## Done when
- run: python3 tools/check.py Cleaner.kt CleanerScreen.kt --has 'CleanerScreen.kt::fun CleanerScreen('

## Notes
You own Cleaner.kt and CleanerScreen.kt (already written; this is a safety fix pass, keep everything else as it is). A reviewer found ways the cleaner can delete more than the user meant. Read .omega/reviews/005.md first. Make these four changes:

1. Duplicates and Similar photos: the user must never be able to delete every copy in a group by accident. "Select all" selects everything except the one kept copy (the oldest) in each group. If the user then ticks the last remaining copy by hand, allow it, but the confirm dialog must add a clear line: "N groups will lose every copy." Selecting none still works.
2. Junk: nothing that could be the user's own file is pre-selected. Pre-select only temp/cache junk (*.tmp, *.temp, *.crdownload, thumbs.db, .DS_Store, .thumbnails folders). Leave *.bak, *.old, *.log and empty folders unselected by default. Never list a standard top-level folder (Music, Movies, Pictures, Documents, Download, DCIM, Alarms, Notifications, Podcasts, Ringtones, Audiobooks, Recordings, Android) as an empty folder.
3. Empty folders are deleted only if still empty at delete time: re-check right before deleting; if it now has anything in it, skip it and count it as skipped. Never delete an "empty folder" recursively.
4. The result message tells the truth: files moved to the recycle bin are "moved to the recycle bin (space is freed when it empties, in up to 30 days)"; only permanent deletions count as "freed".

Keep the public signatures from docs/ARCHITECTURE.md section E. If Cleaner.kt has pure logic for the junk rules, extend the ktrun test you find natural (a throwaway test main in /tmp is fine) and run it.

## When finished
Run `python3 .claude/omega/check.py 011 --by worker` and report its last line plus the files you changed.
