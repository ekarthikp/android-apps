# Brief 005: storage
Status: accepted
Created: 2026-11-26

## Goal
Cleaner.kt, AnalyzerScreen.kt and CleanerScreen.kt exist and implement contract section E (storage map and cleanup)

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py Cleaner.kt AnalyzerScreen.kt CleanerScreen.kt --has 'AnalyzerScreen.kt::fun AnalyzerScreen(' --has 'CleanerScreen.kt::fun CleanerScreen('

## Notes
You own Cleaner.kt, AnalyzerScreen.kt, CleanerScreen.kt (create them in app/src/main/java/com/karthik/unicorn/). Implement section "E. Storage" of docs/ARCHITECTURE.md.

Another worker is writing Fs, PrivShell, Trash and MediaIndex at the same time; code against the signatures in ARCHITECTURE.md section A.

Cleaner.kt (logic, no UI; pure parts testable with tools/ktrun.sh)
- Storage scan: walk a root once (skip symlinked folders and Trash.DIR_NAME), producing a map folder path -> total bytes, bytes per FileKind, file count, and the 200 largest files (bounded min-heap). Report progress (files seen, current folder) and honour cancellation. When PrivShell.available(), add sizes for <root>/Android/data and <root>/Android/obb from `du -k -d 1 <quoted>` (lines "<kb>\t<path>") and roll them up into the parents.
- Duplicates: group files by size (ignore files under 64 KB and anything in Android/), then by SHA-256 of the first 64 KB, then by full SHA-256. Result: groups of identical files with the reclaimable bytes.
- Similar photos: for each image (from MediaIndex.query(ctx, Category.IMAGES)) compute a 64-bit difference hash (decode with Thumbs.decodeSampled(path, 32), scale to 9x8, greyscale, compare neighbours), then group photos whose hashes differ by at most 6 bits. Keep the hashing function pure (takes an IntArray of 72 grey values) so it can be tested with ktrun. Cap at 4000 photos, newest first.
- Junk: empty folders; temp and log files (*.tmp, *.temp, *.log, *.bak, *.old, *.crdownload, thumbs.db, .DS_Store) outside Android/; the .thumbnails folders under DCIM and Pictures; old downloads (files in Download not modified for 90 days); installer APKs in Download whose package is already installed at the same or newer version (packageManager.getPackageArchiveInfo vs getPackageInfo).
- Deleting from the cleaner: Trash.moveToTrash when Store.settings.useTrash and Trash.canTrash, otherwise Fs.delete.

AnalyzerScreen (startPath, onBack, onBrowse): the storage map
- Scans startPath on entry with a progress line and a cancel action.
- Header card: used vs free for the volume (ring drawn on Canvas) and a row of the biggest file kinds with their colours (kindColor) and sizes.
- A treemap of the current folder's children drawn on Canvas (squarified layout, coloured by kind, folder names drawn where they fit, tap a rectangle to drill into that folder) with a toggle to a plain list (rows with proportional bars, biggest first). Breadcrumb for the current folder; BackHandler goes up a level, then onBack.
- A "Largest files" tab listing the 200 biggest files; tapping one calls onBrowse(parent folder).
- Each folder row/rectangle has an "Open in browser" action -> onBrowse(path).

CleanerScreen (onBack, onBrowse, onOpen)
- Runs the finders on entry (each as its own card with a spinner, then a result): Junk files, Duplicates, Similar photos, Large files (over 100 MB), Old downloads, Installed APKs. Each card shows count and reclaimable size and opens a detail list.
- Detail lists: checkboxes, select all / none, FileRow with thumbnails; duplicates and similar photos are shown in groups with all but the oldest pre-selected; a bottom bar "Delete N (size)" with a ConfirmDialog saying where they go (Recycle bin for 30 days, or permanently). Tap a row -> onOpen(item); a row action "Show in folder" -> onBrowse(parent).
- After deleting, update the lists and show how much was freed.

## When finished
Run `python3 .claude/omega/check.py 005 --by worker` and report its last line plus the files you changed.
