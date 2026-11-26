# Brief 015: split-apk
Status: accepted
Created: 2026-11-26

## Goal
ApkBundle.kt installs .apks, .xapk and .apkm bundles through PackageInstaller sessions

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Fs.kt
- app/src/main/java/com/karthik/unicorn/Shell.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py ApkBundle.kt --has 'ApkBundle.kt::fun BundleInstallScreen(path: String, onBack: () -> Unit, onBrowse: () -> Unit)'

## Notes
Version 1.1. You own a new ApkBundle.kt (in app/src/main/java/com/karthik/unicorn/). Goal: install split app bundles (.apks, .xapk, .apkm) from the file manager. Today they only open as archives. Contract (already in docs/ARCHITECTURE.md, "Version 1.1 rules"): `@Composable fun BundleInstallScreen(path: String, onBack: () -> Unit, onBrowse: () -> Unit)`.

Look up the PackageInstaller session API on developer.android.com before writing (createSession, openWrite, fsync, commit, STATUS_PENDING_USER_ACTION, the mutable PendingIntent requirement on API 31+, setRequireUserAction, installer session parameters such as setInstallReason and setPackageSource on newer APIs).

- Parse the bundle (a zip) without extracting it to disk: list the .apk entries with sizes; read manifest.json (xapk) or info.json / meta files (apks, apkm) for app name, package, version and any OBB expansion files; when there is no metadata, get package and label from the base APK by copying just that entry to the cache and using packageManager.getPackageArchiveInfo. Detect an encrypted or DRM-wrapped .apkm and say plainly that it cannot be installed here.
- Choose splits: always the base; config splits matching the device ABI (Build.SUPPORTED_ABIS), screen density bucket and the user's languages; every feature split. Show the chosen and skipped splits with sizes, with a switch "Install all splits" for when in doubt.
- Install: PackageInstaller.SessionParams(MODE_FULL_INSTALL) with the total size, stream each chosen split straight from the zip into session.openWrite(name, 0, size) off the main thread with progress and cancel (abandon the session on cancel or error), then commit with a PendingIntent to a BroadcastReceiver you register at runtime (Context.registerReceiver with RECEIVER_NOT_EXPORTED on API 33+, an explicit package on the intent, a unique action per session; unregister on dispose). On STATUS_PENDING_USER_ACTION start the confirmation activity from the extra. Report success, or the system's failure message (conflicting signature, older version, not enough space, blocked by the user) in plain words.
- If Android says this app may not install packages yet (packageManager.canRequestPackageInstalls() false on API 26+), explain and open Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES for this package.
- OBB files inside an .xapk: after a successful install copy them to <primary storage>/Android/obb/<package>/ with Fs.copy-style logic through the elevated shell when PrivShell.available(); otherwise finish the install and tell the user the game data could not be placed because Android/obb needs Shizuku or root (name the files so they can retry).
- Screen: UnicornTopBar with the file name; a header card (app icon when obtainable, name, package, version, total size, "update" vs "new install" by checking packageManager.getPackageInfo); the split list; a primary Install button; a secondary "Browse contents" calling onBrowse; progress and result states; after success an "Open" button (Opener.launch) and Done.
- Never crash on a malformed bundle. Everything off the main thread. No new manifest entries should be needed (REQUEST_INSTALL_PACKAGES is already declared); if you find one is, write it to .omega/requests/015.md.

## When finished
Run `python3 .claude/omega/check.py 015 --by worker` and report its last line plus the files you changed.
