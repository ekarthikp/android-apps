# Brief 017: browser-polish
Status: accepted
Created: 2026-11-26

## Goal
The browser has go-to-path, Up, a fast scroller, per-folder view settings, pinch grid size, and selection and search that stay consistent

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- docs/browser-design.md
- .omega/reviews/010.md
- app/src/main/java/com/karthik/unicorn/BrowserScreen.kt
- app/src/main/java/com/karthik/unicorn/BrowserList.kt
- app/src/main/java/com/karthik/unicorn/BrowserDialogs.kt
- app/src/main/java/com/karthik/unicorn/ExplorerViewModel.kt
- app/src/main/java/com/karthik/unicorn/Fs.kt

## Done when
- run: python3 tools/check.py BrowserScreen.kt BrowserList.kt BrowserDialogs.kt ExplorerViewModel.kt Prefs.kt --has 'BrowserScreen.kt::fun BrowserScreen(vm: ExplorerViewModel, openDrawer: () -> Unit)' --has 'Prefs.kt::gridSize'

## Notes
Version 1.1. You own BrowserScreen.kt, BrowserList.kt, BrowserDialogs.kt and, for this brief only, you may make small additive edits to ExplorerViewModel.kt and Prefs.kt (no other worker is touching them; do not rename or remove anything in them, and do not edit MainActivity.kt). The user has the app on his phone and says it looks OK; this is polish he will feel every day. Read docs/browser-design.md and .omega/reviews/010.md first.

1. Go to a path: tapping the last breadcrumb (the current folder), and an overflow item "Go to path", open a text field prefilled with the full path; Go enters that folder (vm.enter) if it exists (checked off the main thread with Fs.itemOf, which also covers elevated folders) and says so if not. Also accept a pasted file path by opening its parent and selecting the file.
2. Up: a small up-arrow button at the left of the breadcrumb row calling vm.up(pane) (hidden at "/" and for non-folder locations).
3. Fast scroller: for lists and grids with more than about 60 items, a draggable thumb on the right edge that appears while scrolling, with a bubble showing the first letter (name sort), the month (date sort) or the size bucket. Dragging must be smooth on 5,000 items (scroll by index, no per-frame allocation) and must not fight the swipe actions or the list's own scrolling.
4. Per-folder view: remember list/grid and sort order per folder when the user changes them inside that folder. Store compactly in Prefs.kt (a new Store map folder path -> a short code, capped at 300 entries, oldest dropped, persisted in the existing SharedPreferences under a new key so old installs keep working). Pane.visible in ExplorerViewModel.kt must sort with the folder's own setting when one exists, else the global one. The sort dialog gets a checkbox "Only this folder" (default on when the folder already has its own setting) and a "Reset to default" action.
5. Pinch to resize the grid: three thumbnail sizes, pinch in/out in grid mode steps between them, remembered in a new AppSettings field gridSize (default the middle size, persisted, added without disturbing existing fields).
6. Selection that cannot lie (reviewer note): when the visible list changes so that selected paths are no longer visible (hidden files switched off, filter changed), prune them in the view model so the bars and actions always agree.
7. Search results stay fresh (reviewer note): move the "re-run open searches after an operation" behaviour into the view model (inside reloadAll or the operation's completion) and remove the screen-level workaround, keeping the results' scroll position where possible.
8. Pull to refresh on the list, only if you can confirm the Material 3 1.3 API (PullToRefreshBox) exactly; if in doubt leave it out, Refresh is already in the menu.

Keep every existing behaviour and the scroll-restore rules in the design spec. Top-level names stay unique (prefix Browser). Give `by remember` values explicit types where the local check needs them.

## When finished
Run `python3 .claude/omega/check.py 017 --by worker` and report its last line plus the files you changed.
