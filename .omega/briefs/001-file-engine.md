# Brief 001: file-engine
Status: accepted
Created: 2026-11-26

## Goal
Shell.kt, Fs.kt, Trash.kt and MediaIndex.kt exist and implement contract section A exactly

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py Shell.kt Fs.kt Trash.kt MediaIndex.kt --has 'Fs.kt::fun list(path: String): Listing' --has 'Shell.kt::object Access' --has 'Trash.kt::fun moveToTrash' --has 'MediaIndex.kt::fun searchByName'

## Notes
You own Shell.kt, Fs.kt, Trash.kt, MediaIndex.kt (create them in app/src/main/java/com/karthik/unicorn/). Implement section "A. File engine" of docs/ARCHITECTURE.md with exactly those signatures. No Compose UI in these files. Everything else in the app is built on this, so correctness and never-throw behaviour matter most.

Shell.kt
- Root exec: start `su` with ProcessBuilder, write the command plus newline to its stdin, close stdin, read stdout fully while a second thread drains stderr, waitFor. Shizuku exec: ShizukuBridge.newProcess(arrayOf("sh","-c",cmd)). The Shizuku class is rikka.shizuku.Shizuku (pingBinder(), isPreV11(), checkSelfPermission(), requestPermission(int)); its newProcess(String[], String[], String) is private static in API 13, so call it by reflection with isAccessible = true and cast the result to java.lang.Process.
- suPresent(): look for an su binary in /system/bin, /system/xbin, /sbin, /su/bin, /debug_ramdisk, /data/adb/ksu/bin, /data/adb/ap/bin and on PATH. Never spawn su just to detect it.
- runLocal: ProcessBuilder("sh","-c",cmd) with optional directory, redirectErrorStream false, enforce the timeout (destroy the process), cap captured output at about 1 MB.
- Access: a MutableStateFlow<AccessState>. The Shizuku permission-result listener is registered by MainActivity, which calls Access.refresh(ctx) when it fires. setMode(ROOT) must run testRoot() on a background thread (set busy while it runs), never on the main thread.

Fs.kt
- isRestricted: Build.VERSION.SDK_INT >= 30 and the path matches ^/storage/[^/]+(/\d+)?/Android/(data|obb)(/.*)?$ and is not inside our own package's folder.
- list(path): if restricted and PrivShell.available() use the shell. Otherwise File.listFiles(); when that returns null use the shell if available, else return a Listing with an error message and restricted = true. When restricted and no shell, still return whatever java.io gives but with restricted = true so the UI can explain.
- Shell listing: `cd <quoted> || exit 3; stat -L -c '%F|%s|%Y|%n' -- * .[!.]* ..?* 2>/dev/null; exit 0`, parse each line by splitting on '|' with limit 4 (type text "directory" means folder; %Y is seconds). Items from the shell have viaShell = true. Exit code 3 means the folder could not be opened.
- Use the shell for an operation when the source item has viaShell, or the destination is restricted, or the java.io attempt failed and PrivShell.available(). Shell commands: cp -r, mv, rm -rf, mkdir -p, touch, always with `--` and shq() quoting.
- copy: recursive, 256 KB buffer, keep lastModified, report bytes through cb.onProgress(name, delta), check cb.isActive() between chunks and stop (deleting the partial file) when false. Refuse to copy a folder into itself or its own subfolder (return null). Do not follow symlinked directories (java.nio.file.Files.isSymbolicLink). Conflict rules: KEEP_BOTH picks uniqueName; SKIP returns ""; REPLACE overwrites files and merges folders; KEEP_NEWER replaces only when the source is newer, otherwise returns "".
- move: when source and destination folder are the same return the source path unchanged. Try File.renameTo first, fall back to copy then delete. After a successful move or rename call nothing in Store (the caller does that).
- rename: reject names containing '/' or empty names; null when the target exists.
- search: iterative walk (explicit stack, no recursion limit problems), skip the folder named Trash.DIR_NAME, skip symlinked folders, honour includeHidden, deliver batches of up to 50 hits or every 300 ms.
- volumes: primary = Environment.getExternalStorageDirectory(); others from ctx.getExternalFilesDirs(null) by cutting the path at "/Android/data/"; sizes from StatFs; label "Internal storage" for primary, else StorageManager.getStorageVolume(File)?.getDescription(ctx) or "SD card".
- localCopyForViewing: when the item is not viaShell and File.canRead() return item.path; otherwise copy with the shell into File(ctx.externalCacheDir, "peek") (the shell can write there) and return that path, or null.
- writeText: write to a sibling temp file, then replace the original; fall back to the shell (write to externalCacheDir then `cp`) when java.io cannot write.

Trash.kt
- moveToTrash only ever uses File.renameTo into <volume root>/.UnicornTrash/<millis>_<name> (create the folder and a .nomedia file in it). Never copy across volumes: return null instead. canTrash is false for viaShell/restricted paths, for anything already inside a trash folder, and for paths outside every volume.
- Index: SharedPreferences "trash", key = trash path, value = "<deletedAt>|<originalPath>". restore recreates the parent folder and uses Fs.uniqueName when the original name is taken.

MediaIndex.kt
- Query MediaStore.Files.getContentUri("external") with projection DATA, SIZE, DATE_MODIFIED. IMAGES/VIDEOS/AUDIO: media_type = 1/3/2. DOCS/APKS/ARCHIVES: `_data LIKE ?` over extension lists (pdf doc docx xls xlsx ppt pptx odt ods odp txt rtf epub csv / apk / zip rar 7z tar gz). RECENT: mime_type IS NOT NULL AND _size > 0 ordered by date_modified DESC, first 300 rows, dropping folders. LARGE: _size > 52428800 ordered by _size DESC. Never put LIMIT in the sort order (rejected on API 30+); stop reading the cursor at the limit. DATE_MODIFIED is in seconds. Skip rows with a null path. Catch every exception and return what you have.

## When finished
Run `python3 .claude/omega/check.py 001 --by worker` and report its last line plus the files you changed.
