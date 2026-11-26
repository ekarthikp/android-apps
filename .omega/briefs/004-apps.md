# Brief 004: apps
Status: accepted
Created: 2026-11-26

## Goal
Apps.kt and AppsScreen.kt exist and implement contract section D (app manager with per-app data map)

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py Apps.kt AppsScreen.kt --has 'AppsScreen.kt::fun AppsScreen('

## Notes
You own Apps.kt and AppsScreen.kt (create them in app/src/main/java/com/karthik/unicorn/). Implement section "D. Apps" of docs/ARCHITECTURE.md. The user's words: "let me look for app data" and "I want to find which all data is there". So this is an app manager whose centre of gravity is showing, per app, every place it keeps data and how much.

Another worker is writing Fs, PrivShell, Access and Trash at the same time; code against the signatures in ARCHITECTURE.md section A (the file may not exist yet when you start; the check resolves it once it does).

Apps.kt (logic, no UI)
- Load installed apps with packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS) off the main thread: package, label, version name, system flag, enabled, APK path + split APK paths and their total size, dataDir, first install and last update time, target SDK, requested permissions with granted flags (requestedPermissionsFlags and PackageInfo.REQUESTED_PERMISSION_GRANTED).
- App icons: load lazily per row off the main thread, cache in an LruCache.
- Sizes: with usage access (AppOpsManager check for OPSTR_GET_USAGE_STATS) use StorageStatsManager.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, android.os.Process.myUserHandle()) for app / data / cache bytes. Without it, show APK size only and offer a button that opens Settings.ACTION_USAGE_ACCESS_SETTINGS.
- Data map for one app: the list of locations with existence and size: APK folder (parent of sourceDir), internal data (dataDir, readable only with root: say so), device-protected data (deviceProtectedDataDir), external data <primary>/Android/data/<pkg>, OBB <primary>/Android/obb/<pkg>, media <primary>/Android/media/<pkg>, and the same three on each extra volume from Fs.volumes(ctx). Sizes: for readable folders Fs.dirStats; for restricted ones `du -sk <quoted>` through PrivShell.run when PrivShell.available(); otherwise mark "needs Shizuku or root".
- APK backup: copy base APK to <primary>/UnicornExplorer/AppBackups/<Label>_<version>.apk; when the app has split APKs copy all of them into a folder of that name. Sanitise the label for use in a file name.

AppsScreen (onBack, onBrowse)
- Top: search field (filters as you type), filter chips User / System / All, a sort menu (name, size, data size, last updated, installed).
- Two tabs: "Apps" (the list: icon, label, package, size) and "Data" (the same apps ranked by data + cache size with proportional bars and a total at the top: this is the "which data is there" view; needs usage access, explain when missing).
- Tapping an app opens a full-height ModalBottomSheet: header (icon, label, package, version), a size breakdown (app, data, cache), the data map (each location: name, path, size or reason, and a Browse button that calls onBrowse(path)), the permissions it holds grouped as granted / not granted (short readable names: strip "android.permission."), and actions: Open, App info, Uninstall, Back up APK, Share APK (Opener in Intents.kt).
- A banner at the top when elevated access is off: "Turn on Shizuku or root in Settings to open Android/data and see every app's files." (read Access.state).
- Loading and empty states; everything off the main thread; never crash on a package that vanishes mid-load.

## When finished
Run `python3 .claude/omega/check.py 004 --by worker` and report its last line plus the files you changed.
