# Brief 010: browser
Status: accepted
Created: 2026-11-26

## Goal
BrowserScreen.kt, BrowserList.kt and BrowserDialogs.kt implement the browser designed in docs/browser-design.md against ExplorerViewModel

## Read
- docs/ARCHITECTURE.md
- docs/browser-design.md
- app/src/main/java/com/karthik/unicorn/ExplorerViewModel.kt
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/MainActivity.kt
- app/src/main/java/com/karthik/unicorn/HomeScreen.kt

## Done when
- run: python3 tools/check.py BrowserScreen.kt BrowserList.kt BrowserDialogs.kt --has 'BrowserScreen.kt::fun BrowserScreen(vm: ExplorerViewModel, openDrawer: () -> Unit)'

## Notes
You own BrowserScreen.kt, BrowserList.kt and BrowserDialogs.kt (create them in app/src/main/java/com/karthik/unicorn/; follow the file split in the spec). Build the main file browser exactly as designed in docs/browser-design.md, which was written against the real view model. Read the spec first and treat it as the plan; where the spec and ExplorerViewModel.kt disagree, the view model wins (do not edit the view model, MainActivity.kt or HomeScreen.kt; report any gap instead).

Entry point, called from MainActivity.kt: `@Composable fun BrowserScreen(vm: ExplorerViewModel, openDrawer: () -> Unit)`.

Facts about the host (MainActivity.kt AppRoot): it already shows snackbars for vm.messages (including Undo), the progress dialog for vm.op, the name-clash dialog and vm.confirmPrompt, and it handles system back by calling vm.back() (which clears selection, closes search, goes up the pane's back stack, then leaves the screen). So do not add a BackHandler for those; add one only for your own overlays if they are not dialogs or sheets.

Dialogs and sheets you call but do not write (Tools.kt, contract J in docs/ARCHITECTURE.md): PropertiesDialog, BatchRenameDialog, TagPickerDialog, QuickLookSheet. Shared pieces in UiKit.kt: FileRow, FileThumb, FileIconBox, EmptyState, ConfirmDialog, TextInputDialog, PasswordDialog, barColors.

Quality bar: this is the screen the user sees most. Every action in the spec works; nothing is a stub. Scrolling a folder of 5000 items stays smooth (keys, no per-row allocations of heavy state, no IO in composition). Give `by remember` variables explicit types where tools/check.py needs them, and keep top-level names unique (prefix with Browser).

## When finished
Run `python3 .claude/omega/check.py 010 --by worker` and report its last line plus the files you changed.
