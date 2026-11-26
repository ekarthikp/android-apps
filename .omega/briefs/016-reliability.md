# Brief 016: reliability
Status: accepted
Created: 2026-11-26

## Goal
OpService.kt and CrashLog.kt implement the 1.1 contracts (OpBus, NotifyAsk, NotifyAskHost, CrashLog, CrashPrompt)

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt
- app/src/main/java/com/karthik/unicorn/MainActivity.kt
- app/src/main/java/com/karthik/unicorn/ExplorerViewModel.kt

## Done when
- run: python3 tools/check.py OpService.kt CrashLog.kt --has 'OpService.kt::object OpBus' --has 'OpService.kt::object NotifyAsk' --has 'OpService.kt::fun NotifyAskHost()' --has 'CrashLog.kt::object CrashLog' --has 'CrashLog.kt::fun CrashPrompt()' && test -s .omega/requests/016.md

## Notes
Version 1.1. You own two new files: OpService.kt and CrashLog.kt (in app/src/main/java/com/karthik/unicorn/). Implement exactly the contracts in docs/ARCHITECTURE.md, section "Version 1.1 rules" (OpBus, NotifyAsk, NotifyAskHost, CrashLog, CrashPrompt). The orchestrator wires them into MainActivity.kt and ExplorerViewModel.kt afterwards; do not edit those files. Write the manifest entries you need to .omega/requests/016.md.

OpService.kt: keep file operations alive and visible
- Today copy/move/delete/zip run in the view model's coroutine scope and show a dialog. If the user leaves the app, Android may freeze or kill the process mid-copy. Fix: while an operation runs, a foreground service keeps the process alive and shows progress.
- `class OpService : Service`, foreground type dataSync (permissions FOREGROUND_SERVICE and FOREGROUND_SERVICE_DATA_SYNC; look up the Android 14, 15 and 16 rules for dataSync services, including the 6-hour limit and Service.onTimeout, and handle onTimeout by leaving the foreground cleanly while the operation itself carries on). It does not run the operation; it only reflects OpBus.state: a low-importance notification channel "File operations", title = OpState.title, text = OpState.detail, a determinate progress bar when total > 0, a Cancel action that calls OpBus.onCancel, tapping it opens MainActivity (FLAG_ACTIVITY_SINGLE_TOP). Update at most twice a second. Stop itself when the state becomes null.
- OpBus.begin(ctx) starts the service with ContextCompat.startForegroundService inside try/catch (ForegroundServiceStartNotAllowedException and friends are swallowed: the operation then simply runs without the service). OpBus.end(ctx) stops it. Both are safe to call from any thread and when the service is not running.
- NotifyAsk + NotifyAskHost: the one place the app asks for POST_NOTIFICATIONS (API 33+). request() flips a flag; NotifyAskHost (a composable placed once in AppRoot) launches the system prompt with rememberLauncherForActivityResult when the flag is set, at most once per app start, and stops asking after the user has refused twice (persist the count in SharedPreferences "notify"). Everything must work when the permission is refused.

CrashLog.kt: a crash report without any network
- CrashLog.install(ctx): Thread.setDefaultUncaughtExceptionHandler that writes filesDir/crashes/<yyyyMMdd-HHmmss>.txt with: app version name and code, Android version and SDK, device model, time, thread name, the full stack trace with causes, and the last breadcrumbs from CrashLog.note(). Then call the previous handler so the system behaves normally. Writing must be synchronous, small and unable to throw (wrap everything). Keep only the newest 5 files. No file names of the user's documents in breadcrumbs unless the caller passes them; the orchestrator will only note screen names.
- CrashPrompt(): on composition, if a crash file newer than the last one shown exists (remember in SharedPreferences "crash"), show a dialog: "Unicorn Explorer closed unexpectedly last time" with View (scrollable monospace text, selectable, with Copy), Share (Opener.share of the text file through the share sheet so the user picks where it goes), and Dismiss. A "Delete report" button inside the viewer. Never shows twice for the same file.

## When finished
Run `python3 .claude/omega/check.py 016 --by worker` and report its last line plus the files you changed.
