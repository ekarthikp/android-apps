# Elevated file access 1.1: Shizuku UserService ("fast helper")

Status: spec for one builder pass. Replaces nothing that works today: the shell path (reflective
`Shizuku.newProcess`, and `su`) stays as the fallback, byte for byte.

Words used below:
- **helper** = our UserService process `com.karthik.unicorn:fs`, started by Shizuku/Sui.
- **shell path** = today's `PrivShell.run(...)` text commands (reflective newProcess or `su`).
- **elevated** = `PrivShell.available()` is true (unchanged meaning).

---

## 0. Facts verified, and where

Sources: `RikkaApps/Shizuku-API` cloned. Maven 13.1.5 = commit `01e0887` (manifest `api_version_patch = 5`,
2023-09-21); `api/` is byte-identical to the 13.1.5 bump `fc653fa`. `RikkaApps/Shizuku` (app) master `b844bc4`
(2025-06-18) for the process starter.

| Fact | Where verified |
|---|---|
| `bindUserService(UserServiceArgs, ServiceConnection)`, `unbindUserService(args, conn, remove: Boolean)`, `peekUserService(args, conn): Int` (-1 not running, else version) | `api/.../Shizuku.java` @01e0887 L730, L783, L749 |
| `UserServiceArgs(ComponentName)`, `.daemon(Boolean)` (default **true**), `.tag(String)`, `.version(Int)` (default 1), `.debuggable(Boolean)`, `.processNameSuffix(String)`; `use32BitAppProcess` is private | same, L579-690 |
| **`processNameSuffix` is mandatory**: `forAdd()` does `Objects.requireNonNull(processName, "process name suffix must not be null")` | same, `forAdd()` |
| Service key = `package + ":" + (tag ?: className)`. Different `version` -> old record removed (its destroy is sent) and a new process started | `server-shared/.../UserServiceManager.java` `addUserService`, `createUserServiceRecordIfNeededLocked` |
| Server gives the process 30 s to start (`setStartingTimeout(30 s)`), then drops the record | same |
| Non-daemon: when the app's connection binder dies and no callbacks remain, record removed -> destroy sent | `UserServiceRecord.ConnectionList.onCallbackDied` |
| Destroy = transaction `16777115` (`USER_SERVICE_TRANSACTION_destroy`), sent `FLAG_ONEWAY` with the interface token; declare `void destroy() = 16777114;` in AIDL (AIDL adds 1). Server does NOT kill the process: our destroy must `System.exit(0)` | `UserServiceRecord.destroy()`, `shared/.../ShizukuApiConstants.java`, README "Stop the User Service", demo `IUserService.aidl` |
| Process is created by the server running `sh` with `(CLASSPATH='<Shizuku apk>' /system/bin/app_process /system/bin --nice-name='<pkg>:<suffix>' moe.shizuku.starter.ServiceStarter --token=.. --package=.. --class=.. --uid=..)&` | Shizuku app `ShizukuUserServiceManager.getUserServiceStartCmd`, `starter/.../ServiceStarter.java` `USER_SERVICE_CMD_FORMAT` |
| So the helper has the **same uid, groups and SELinux domain as the Shizuku server**, i.e. exactly the identity today's `newProcess` shell has (2000/`u:r:shell:s0` for adb; 0 for root/Sui, domain depends on su) | the server `Runtime.exec("sh")` in `UserServiceManager.startUserService`; README "Differences of the privilege"; `Shizuku.getSELinuxContext` javadoc |
| Our class is loaded with `createPackageContextAsUser(pkg, CONTEXT_INCLUDE_CODE or CONTEXT_IGNORE_SECURITY)` class loader: **all our APK classes (Kotlin stdlib included) are usable; our Application never runs** | `server-shared/.../UserService.java` `create()` |
| Constructor: tries `(Context)` first (server v13+), else no-arg. Demo keeps both | same; demo `service/UserService.java`; README |
| Process main: `Looper.prepareMainLooper()`, construct service, send binder, `Looper.loop()`. Process `System.exit(0)` when the Shizuku server binder dies | `ServiceStarter.main`, `sendBinder` linkToDeath |
| Client: `onServiceConnected/onServiceDisconnected` are **posted to the main looper**. After death the `ShizukuServiceConnection` clears its connections and removes itself: a new `bindUserService` call is needed | `api/.../ShizukuServiceConnection.java` |
| `Shizuku.getUid()` (0 root, 2000 adb) and `getVersion()` are cached after the first call; throw `IllegalStateException` before the binder arrives | `Shizuku.java` L505-535 |
| newProcess: still private in 13.1.5, javadoc "planned to be removed from Shizuku API 14"; changelog 13.1.1 "Prepare to remove `Shizuku#newProcess`, developers should have to use `UserService` instead". The current server still implements it (`server-shared/.../Service.java` L307) | README changelog; `Shizuku.java` L488-491 |
| ParcelFileDescriptor is a built-in AIDL type (no import) | `aidl/.../IRemoteProcess.aidl` |
| Pipe fds created in the shell-domain server and passed to apps work: that is how `ShizukuRemoteProcess` (today's path) reads stdout | `server-shared/.../RemoteProcessHolder.java`, `ParcelFileDescriptorUtil.java` |

Not verified (device facts; covered by the test plan in section 7):
- A **regular-file** fd opened by the helper on `/storage/.../Android/data/...` (label `fuse`) can be passed to the app
  (SELinux `fd use` on domain `shell`; pipes from that domain already work, so it very likely does). With root/Sui the
  domain may be `magisk`; there the fd may be refused. Design copes: reads fall back to a pipe, writes to the shell path.
- 1 MB binder limit: Android documents the per-process transaction buffer as 1 MB shared by all in-flight calls.
  Design never sends more than 256 KB in one parcel.

---

## 1. Files

New (builder writes):
- `app/src/main/aidl/com/karthik/unicorn/IUnicornFs.aidl`
- `app/src/main/aidl/com/karthik/unicorn/IFsListener.aidl`
- `app/src/main/aidl/com/karthik/unicorn/IShellProcess.aidl`
- `app/src/main/java/com/karthik/unicorn/FsWire.kt` (record format + codes; used by BOTH processes)
- `app/src/main/java/com/karthik/unicorn/FsService.kt` (class `UnicornFsService`; runs only in the helper)
- `app/src/main/java/com/karthik/unicorn/FsClient.kt` (object `FsClient`; app side)

Changed: `Shell.kt`, `Fs.kt`, `Apps.kt` (strings + root flag), `SettingsScreen.kt` (strings + 3 lines),
`Prefs.kt` (one field, see 5.4). `Cleaner.kt`, `Trash.kt`, `TerminalScreen.kt`: no edits (they gain the helper
through `PrivShell.run`).

---

## 2. AIDL

Explicit transaction codes on every method so later additions never shift codes.

### 2.1 `IUnicornFs.aidl`
```aidl
package com.karthik.unicorn;

import com.karthik.unicorn.IFsListener;
import com.karthik.unicorn.IShellProcess;

interface IUnicornFs {
    void destroy() = 16777114;                 // Shizuku's destroy (wire code 16777115). Kills children, System.exit(0).

    int protocol() = 1;                        // returns FsWire.PROTOCOL compiled into the HELPER's code
    int uid() = 2;                             // android.system.Os.getuid(): 2000 shell, 0 root

    // ---- metadata
    byte[] stat(String path) = 10;             // FsWire batch with 0 or 1 record (record name = full path). Never null.
    int exists(String path) = 11;              // 1 exists (lstat ok, broken links count), 0 ENOENT, <0 = -errno (e.g. -13)

    // ---- paged sessions (list and walk share listNext/close)
    int listOpen(String path) = 20;            // >0 session handle; <=0 = -errno: -2 ENOENT, -13 EACCES, -20 ENOTDIR, -22 EINVAL
    int walkOpen(String root, String queryLower, boolean includeHidden, String skipDirName, int maxDepth) = 21;
    byte[] next(int handle, int maxBytes) = 22;// FsWire batch. byte[0] == 1 means "end after these records". Never null.
    void close(int handle) = 23;               // idempotent

    // ---- sizes
    long[] sizeOf(String path, IFsListener listener) = 30;   // {bytes, files, folders, complete(1|0)}; recursive; no symlink descent

    // ---- mutations: return 0 or a positive errno (FsWire.E_*)
    int mkdirs(String path) = 40;
    int createFile(String path) = 41;          // E_EXIST when present
    int rename(String from, String to, boolean replace) = 42;   // Os.rename; replace=false -> E_EXIST if `to` lstat-exists; E_XDEV across mounts
    int delete(String path, IFsListener listener) = 43;        // recursive, never follows symlinks
    int copy(String src, String dst, boolean replace, IFsListener listener) = 44;
    int setModified(String path, long mtimeMs) = 45;

    // ---- content
    ParcelFileDescriptor openFile(String path, int mode, boolean pipe) = 50;
    // mode FsWire.MODE_READ (0) or MODE_WRITE (1 = create + truncate). pipe=true only with MODE_READ:
    // returns the read end of a pipe the helper fills from the file. Returns null on error (lastError() says why).
    int lastError() = 51;                      // errno of this binder thread's last failed openFile (ThreadLocal), 0 if none

    // ---- shell (PrivShell.run and the terminal)
    IShellProcess exec(in String[] cmd, String cwd, IBinder token) = 60;   // null when it cannot start
}
```

### 2.2 `IFsListener.aidl`
```aidl
package com.karthik.unicorn;

interface IFsListener {
    oneway void onProgress(String name, long bytesDelta) = 1;   // helper sums and sends at most every 150 ms, plus at each file end
    boolean isActive() = 2;                                      // helper polls at most every 150 ms; RemoteException = cancelled
}
```
Decision: **progress = oneway callback; cancel = helper polls `isActive()`**. No op ids, no client watcher thread.
If our app dies, `isActive()` throws `DeadObjectException` and the helper stops.

### 2.3 `IShellProcess.aidl` (same shape as Shizuku's `IRemoteProcess`, which is proven on this device)
```aidl
package com.karthik.unicorn;

interface IShellProcess {
    ParcelFileDescriptor getOutputStream() = 1;   // write end of a pipe into the child's stdin
    ParcelFileDescriptor getInputStream() = 2;    // read end of the child's stdout
    ParcelFileDescriptor getErrorStream() = 3;    // read end of the child's stderr
    int waitFor() = 4;
    int exitValue() = 5;                          // -1 while running (never throws across binder)
    boolean alive() = 6;
    void destroy() = 7;
}
```

### 2.4 Listing decision: paged sessions, not a pipe
Chosen: `listOpen` / `walkOpen` -> handle, then `next(handle, maxBytes)` until the end flag, then `close`.
Why: every parcel is bounded by construction (helper clamps `maxBytes` to 4 KB..256 KB; client asks 128 KB),
back-pressure is natural, cancel = stop calling + `close`, no pump thread, no SIGPIPE question, one format for list and walk.

---

## 3. `FsWire.kt` (shared, pure Kotlin + java.io; the helper uses only `Writer`/`Rec`, the app also `read`/`toItem`)

```kotlin
object FsWire {
    const val PROTOCOL = 1                  // bump on ANY change to the three .aidl files or the record format
    const val MODE_READ = 0
    const val MODE_WRITE = 1
    const val F_DIR = 1; const val F_LINK = 2; const val F_OTHER = 4      // flags byte bits
    const val OK = 0; const val E_PERM = 1; const val E_NOENT = 2; const val E_IO = 5; const val E_ACCES = 13
    const val E_EXIST = 17; const val E_XDEV = 18; const val E_NOTDIR = 20; const val E_ISDIR = 21
    const val E_INVAL = 22; const val E_CANCELED = 125

    data class Rec(val flags: Int, val size: Long, val mtimeMs: Long, val name: String)

    class Writer(maxBytes: Int) { fun add(r: Rec): Boolean /*false when full*/; fun finish(end: Boolean): ByteArray }
    fun read(batch: ByteArray): Pair<List<Rec>, Boolean /*end*/>
    fun toItem(r: Rec, dir: String?): FileItem   // dir != null: path = joinPath(dir, r.name); else r.name is a full path. viaShell = true
}
```
Batch layout (DataOutputStream, big-endian): `u8 end(0|1)`, then records: `u8 flags, i64 size, i64 mtimeMs, UTF name`
(`writeUTF`, so a name/path must encode to < 65535 bytes; paths are < 4096). `Writer.add` refuses a record when
`size + 4 + 17 + utf8Len > maxBytes` and the batch already has one record (a batch always carries at least one record
or the end flag). `toItem`: `isDir = flags and F_DIR != 0`, size forced to 0 for dirs (as `parseStat` does).

---

## 4. Helper: `class UnicornFsService` in `FsService.kt`

```kotlin
class UnicornFsService() : IUnicornFs.Stub() {
    @Keep constructor(context: android.content.Context) : this() { allowedUid = try { context.applicationInfo.uid } catch (t: Throwable) { -1 } }
    ...
}
```
- Constructors do nothing else (server start timeout; never throw). No static init that touches app singletons.
- **Must not touch**: `Store`, `Fs`, `Access`, `PrivShell`, `CrashLog`, `Prefs`, `Gemma`, any `Context` API, Compose.
  Only `FsWire`, `java.io`, `java.nio.file.Files`, `android.system.Os`, `android.os.ParcelFileDescriptor`, threads.
- **Caller check** in `override fun onTransact(code, data, reply, flags)`: let `c = Binder.getCallingUid()`.
  Allow when `allowedUid < 0` (no-arg constructor path) or `c == allowedUid` or `c == Os.getuid()` (the Shizuku server
  sends destroy) or `c == 0`. Otherwise return `false`. Then `super.onTransact(...)`.
- Threading: calls arrive on binder threads (pool of up to 15). Each method is plain blocking code. Shared state:
  `sessions: ConcurrentHashMap<Int, Session>`, `children: MutableSet<Process>` (synchronized), `AtomicInteger` handle counter.
- Every override parameter is `String?` / `IFsListener?` (Java platform types); validate first. Every method body is
  wrapped in `try { } catch (t: Throwable) { <error value> }`. Never let an exception cross the binder except from
  `destroy` (it exits).

### 4.1 Path guard (every method)
`fun clean(p: String?): String?` returns null (-> `E_INVAL`) when: null, empty, length > 4096, contains `'\u0000'`,
not starting with `/`, or any segment equals `..`. Otherwise collapse `//` and drop a trailing `/` (but keep `/`).

`fun protectedTarget(p: String): Boolean` (mutations only: delete, rename both sides, copy dst, mkdirs, createFile,
openFile MODE_WRITE): true for `/` and for depth < 2 (`/x`), for any volume root `^/storage/[^/]+$`,
`^/storage/emulated/\d+$`, `/sdcard`, `/storage/self/primary`, `^/storage/[^/]+/Android$`,
`^/storage/emulated/\d+/Android$`, `.../Android/data`, `.../Android/obb` themselves, and anything under
`/system /vendor /product /apex /proc /sys /dev /odm /bin /etc`. Return `E_PERM`.

### 4.2 Records
`fun rec(f: File, name: String): FsWire.Rec?`: `Os.lstat(path)`; if `S_ISLNK` -> try `Os.stat` (follow) for type,
size, mtime and set `F_LINK`; broken link -> `F_LINK`, size 0, mtime of the link. `F_DIR` when `S_ISDIR`, `F_OTHER`
when neither dir nor regular. `mtimeMs = st_mtime * 1000` (seconds, same precision as today's `stat %Y`).

### 4.3 Methods
- `protocol()` -> `FsWire.PROTOCOL`. `uid()` -> `Os.getuid()`.
- `stat(p)` -> batch with one record whose name is the cleaned path, or an empty end batch on ENOENT/EACCES.
- `exists(p)` -> `Os.lstat` ok -> 1; `ErrnoException` ENOENT -> 0; other -> `-errno`.
- `listOpen(p)`: `Os.stat(p)` (errno -> `-errno`), not a dir -> -20, `File(p).list()` null -> -13. Store
  `Session(dir = p, names = array, idx = 0, lastUsed = now)`. Before creating: drop sessions idle > 60 s; if more than
  32 open, close the oldest. Returns the new handle (> 0).
- `walkOpen(root, q, includeHidden, skip, maxDepth)`: same checks on root; session holds an `ArrayDeque<Pair<String,Int>>`
  of (dir, depth). Visiting a dir: `File(dir).list()` (null -> skip quietly); for each name: if `!includeHidden &&
  name.startsWith('.')` skip entirely; if `name == skip` skip entirely; `r = rec(...)`; if `name.lowercase().contains(q)`
  add `Rec` with **full path** as name; if dir and not link and `depth + 1 < maxDepth` push.
- `next(h, maxBytes)`: unknown handle -> end batch. List session: add records from `idx` until full. Walk session:
  keep visiting until the batch is full, or 250 ms elapsed, or the stack is empty (end=1). A walk batch may hold zero
  records with end=0 ("still working"): the client simply calls again. Update `lastUsed`. On end, remove the session.
- `close(h)`: remove.
- `sizeOf(p, l)`: iterative stack walk under `p` (root not counted), lstat each entry, never descend links; files add
  `st_size`; dirs count. Poll `l.isActive()` at most every 150 ms (catch -> stop). Return
  `longArrayOf(bytes, files, folders, if (finished) 1 else 0)`. Bad path -> `longArrayOf(0,0,0,0)`.
- `mkdirs(p)`: exists as dir -> OK; `File(p).mkdirs()` or E_IO / E_ACCES (check `File(parent).canWrite()` only for the code).
- `createFile(p)`: lstat ok -> E_EXIST; `File(p).createNewFile()` -> OK else E_IO.
- `rename(a, b, replace)`: `replace == false` and `Os.lstat(b)` ok -> E_EXIST. `Os.rename(a, b)`; `ErrnoException`
  -> its errno (EXDEV stays 18).
- `delete(p, l)`: lstat; link or non-dir -> `Os.remove`. Dir -> iterative post-order (stack of (dir, listed)), never
  following links; report each deleted regular file's size via progress; poll `isActive`; cancelled -> E_CANCELED.
  ENOENT at the start -> OK (already gone).
- `copy(src, dst, replace, l)`: recursive `copyTree`:
  - src link to a dir: skip (OK) - same rule as `javaCopy`. src link to a file: copy the target's bytes.
  - dst exists with the other type: `replace` -> delete dst first; else E_EXIST.
  - dst exists, same type, file, `!replace` -> E_EXIST. Dir + dir -> merge (children follow the same rules with the
    same `replace`).
  - Dir: `mkdirs`, copy children, then `setLastModified(src mtime)`. Result OK only if every child OK.
  - File: write `dstParent/.<name>.unicorn-part` with a 256 KB buffer, `out.fd.sync()`, set mtime, then
    `Os.rename(part, dst)` (atomic replace of a file). Delete the part on any failure or cancel.
  - Progress: bytes per chunk, summed, oneway every 150 ms and at file end; cancel poll every 150 ms.
  - Returns OK / E_CANCELED / errno of the first failure (continue other children after a child failure, like `javaCopy`).
- `setModified(p, ms)`: `File(p).setLastModified(ms)` -> OK / E_IO.
- `openFile(p, mode, pipe)`: set ThreadLocal error 0.
  - READ, pipe=false: `ParcelFileDescriptor.open(File(p), MODE_READ_ONLY)`.
  - READ, pipe=true: `createPipe()`; daemon thread copies `FileInputStream(p)` into
    `ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])` with a 64 KB buffer; `IOException` (reader closed: EPIPE)
    ends the thread quietly; always close both streams. Return `pipe[0]`.
  - WRITE: guard; `ParcelFileDescriptor.open(File(p), MODE_WRITE_ONLY or MODE_CREATE or MODE_TRUNCATE)`. `pipe=true`
    with WRITE -> null + E_INVAL (a pipe write cannot report when the file is complete).
  - Failure: map `FileNotFoundException` message (`ENOENT`/`EACCES`/`EISDIR` text) to the code, else E_IO; store it; return null.
- `lastError()` -> the ThreadLocal value.
- `exec(cmd, cwd, token)`: `ProcessBuilder(cmd.toList())`, `directory(File(cwd))` when cwd is a dir,
  `redirectErrorStream(false)`. Wrap in `ShellProcessHolder(process) : IShellProcess.Stub()` that creates the three
  pipes once each, lazily, with pump threads (copy of Shizuku's `ParcelFileDescriptorUtil.pipeFrom/pipeTo`, 16 KB
  buffer, flush per write). Add the process to `children`; remove when `waitFor` returns. `token.linkToDeath { destroy child }`.
  `exitValue()` returns -1 instead of throwing while alive.
- `destroy()`: for each child `destroyForcibly()`; close all sessions; `System.exit(0)`.

---

## 5. Client: `object FsClient` in `FsClient.kt`

### 5.1 State
```kotlin
enum class HelperStatus { OFF, STARTING, CONNECTED, FAILED }
data class HelperState(val status: HelperStatus = HelperStatus.OFF, val uid: Int = -1, val error: String = "")

object FsClient {
    val state: StateFlow<HelperState>
    fun sync(ctx: Context)                       // MAIN thread only; called by Access.refresh
    fun ready(): Boolean                         // any thread, cheap: CONNECTED && binder.isBinderAlive
    fun get(waitMs: Long): IUnicornFs?           // off-main; waits only while STARTING; returns null on main thread unless already connected
    // typed helpers below (blocking, never throw)
}
```
Private fields: `@Volatile svc: IUnicornFs?`, `@Volatile binder: IBinder?`, `appCtx`, `main = Handler(Looper.getMainLooper())`,
`lock = Object()` for waiting (`notifyAll` on every status change), `bindStartedAt`, `failCount`, `lastFailAt`,
`directFdOk = true` (reset on every new connection), `args: Shizuku.UserServiceArgs?` (built once in `sync`).

Args:
```kotlin
Shizuku.UserServiceArgs(ComponentName(ctx.packageName, UnicornFsService::class.java.name))
    .tag("unicorn-fs")
    .processNameSuffix("fs")              // REQUIRED, else NullPointerException inside bindUserService
    .daemon(false)                        // helper dies with our app process: no orphans
    .debuggable(false)
    .version(helperVersion(ctx))
```
`helperVersion(ctx) = (PackageInfoCompat.getLongVersionCode(pm.getPackageInfo(pkg, 0)) * 100 + FsWire.PROTOCOL).toInt()`
(core-ktx `androidx.core.content.pm.PackageInfoCompat`). A new app version or protocol replaces a stale helper.

### 5.2 Lifecycle (all on main)
`sync(ctx)`:
1. First call: `Shizuku.addBinderDeadListener { onShizukuDead() }` (try/catch Throwable), remember `appCtx`.
2. `want = PrivShell.mode == AccessMode.SHIZUKU && Store.settings.fastHelper && ShizukuBridge.granted() && versionOk()`
   where `versionOk()` = `try { Shizuku.getVersion() >= 11 } catch (t: Throwable) { false }`.
3. `!want`: if status != OFF -> `unbind()`; set OFF; return.
4. `want` and CONNECTED and binder alive -> return. STARTING and started < 15 s ago -> return.
5. FAILED and `now - lastFailAt < 30 s` -> return (no retry storm). Otherwise `bind()`.

`bind()`: set STARTING, `bindStartedAt = now`, `Shizuku.bindUserService(args, conn)` in try/catch Throwable
(catch -> `fail("Shizuku refused to start the helper")`). Post a 15 s timeout: still STARTING -> `fail("The helper did not start")`.

`conn.onServiceConnected(name, b)` (main): if `b == null || !b.pingBinder()` -> fail. Otherwise start a short
background `Thread` that: `s = IUnicornFs.Stub.asInterface(b)`, `p = s.protocol()`, `u = s.uid()`. If
`p != FsWire.PROTOCOL` -> post to main: `Shizuku.unbindUserService(args, null, true)` then `bind()` once (track with
`protocolRetry`); second mismatch -> fail("Old helper still running"). Else post to main: `svc = s; binder = b;
failCount = 0; directFdOk = true; state = CONNECTED(uid = u)`; `b.linkToDeath(::onHelperDied, 0)`; `Access.publish(appCtx)`.

`conn.onServiceDisconnected` and `onHelperDied` (post to main): clear `svc/binder`; if `want` (recompute) ->
`failCount++`; if `failCount <= 3` rebind after `1 s, 3 s, 10 s` (`main.postDelayed`) with status STARTING; else
`fail("The helper keeps stopping")`. `onShizukuDead()`: clear, status OFF, cancel pending rebinds (the next
`OnBinderReceived` -> `vm.accessChanged()` -> `Access.refresh` -> `sync` rebinds).

`unbind()`: `try { Shizuku.unbindUserService(args, conn, true) } catch (t: Throwable) {}`; clear; status OFF.
`fail(msg)`: clear, status FAILED, error msg, `lastFailAt = now`, `Access.publish(appCtx)`.

Every status change: `synchronized(lock) { lock.notifyAll() }` and `Access.publish(appCtx)` (posted, never `refresh`).

`get(waitMs)`: if `ready()` return `svc`. If on main thread, or status != STARTING, or `waitMs <= 0` -> null.
Else wait on `lock` in a loop until CONNECTED, not STARTING, or the deadline -> return `svc` if ready else null.

### 5.3 Typed helpers (blocking, off-main, never throw)
Convention: **null = "helper not usable, take the old path"**. A non-null failure means the helper was used and
said no (do not repeat the operation through the shell, except where noted).
```kotlin
fun waitMs(): Long = if (ShizukuBridge.reflectionAvailable()) 0L else 3000L   // don't add latency while the old path still works

fun list(path: String): Listing?
fun stat(path: String): Lookup?            // data class Lookup(val item: FileItem?)   item null = does not exist / unreadable
fun exists(path: String): Boolean?
fun sizeOf(path: String, isActive: () -> Boolean): DirStats?
fun mkdirs(path: String): Int?             // FsWire code
fun createFile(path: String): Int?
fun rename(from: String, to: String, replace: Boolean): Int?
fun delete(path: String, cb: OpCallbacks): Int?
fun copy(src: String, dst: String, replace: Boolean, cb: OpCallbacks): Int?
fun setModified(path: String, ms: Long): Int?
fun openRead(path: String): InputStream?   // AutoCloseInputStream; direct fd, else pipe
fun openWrite(path: String): ParcelFileDescriptor?   // direct only; null -> caller uses the shell path
fun walk(root: String, q: String, includeHidden: Boolean, maxDepth: Int, isActive: () -> Boolean, onItems: (List<FileItem>) -> Boolean): Boolean?
     // onItems returns false to stop (hit cap). Returns null when the walk could not start through the helper.
fun newProcess(cmd: Array<String>, cwd: String?): java.lang.Process?   // RemoteShellProcess adapter, or null
```
Shared rules for every helper method:
- `val s = get(waitMs()) ?: return null`.
- Wrap the binder call: `catch (e: RemoteException)` (includes `DeadObjectException`): if `binder?.isBinderAlive != true`
  -> post `onHelperDied`. Return null if the call is read-only (list, stat, exists, sizeOf, walk-before-first-batch,
  openRead); return `FsWire.E_IO` for mutations.
- `list`: `h = s.listOpen(path)`; `h <= 0` -> `Listing(path, empty, message(-h), viaShell = true)` with messages:
  2 "This folder could not be found.", 13 "Even with Shizuku, Android does not allow opening this folder.",
  20 "This is not a folder.", other "This folder could not be opened.". Else loop `s.next(h, 128 * 1024)` decoding with
  `FsWire.read` + `toItem(r, path)` until end; `finally s.close(h)` (in try). Result `Listing(path, items, viaShell = true, restricted = Fs.isRestricted(path))`.
- Listener object for `sizeOf/delete/copy`: `object : IFsListener.Stub() { onProgress -> cb.onProgress(name, delta); isActive -> try { cb.isActive() } catch (t: Throwable) { false } }`.
- `openRead`: if `directFdOk`: `pfd = s.openFile(path, MODE_READ, false)`. A `RemoteException` while `binder` is
  still alive = the fd was refused in transit -> set `directFdOk = false` and fall through. Then
  `pfd = s.openFile(path, MODE_READ, true)`. A null pfd (real error such as ENOENT/EACCES) also returns null: the
  caller then tries the shell path, which fails the same way. That is acceptable because reads are idempotent.
- `openWrite`: only `pfd = s.openFile(path, MODE_WRITE, false)`; any failure -> null.
- `walk`: `h = s.walkOpen(...)`; `h <= 0` -> return `null` if -22, else `true` (nothing to search there). Loop
  `next` while `isActive()`; map records `toItem(r, null)`; call `onItems` when non-empty; stop when it returns false.
  `finally close(h)`.
- `newProcess`: `p = s.exec(cmd, cwd, Binder())` (keep the token `Binder` referenced by the adapter) -> null if null.
  `class RemoteShellProcess(remote: IShellProcess, token: IBinder) : java.lang.Process()`: `getInputStream/
  getErrorStream` = `ParcelFileDescriptor.AutoCloseInputStream(remote.getX())`, `getOutputStream` =
  `AutoCloseOutputStream(remote.getOutputStream())` (create each once, cache), `waitFor()` = `remote.waitFor()`
  (RemoteException -> -1), `exitValue()` = `remote.exitValue()`; if it returns -1 and `remote.alive()` throw
  `IllegalThreadStateException` (Process contract; `waitFor(timeout, unit)` default polls it), `destroy()` =
  `remote.destroy()` in try. `PrivShell.collect` then works unchanged.

---

## 6. How the app changes

### 6.1 `Shell.kt`
- `ShizukuBridge.reflectionAvailable(): Boolean` - cached (`@Volatile var` tri-state) result of resolving the private
  `newProcess` method with `getDeclaredMethod` (no invoke). Never throws.
- `ShizukuBridge.uid(): Int` = `try { if (granted()) Shizuku.getUid() else -1 } catch (t: Throwable) { -1 }`.
- `PrivShell.runShizuku(cmd)`:
  ```
  val p = FsClient.newProcess(arrayOf("sh", "-c", cmd), null)
      ?: ShizukuBridge.newProcess(arrayOf("sh", "-c", cmd))
      ?: (if (FsClient.state.value.status == HelperStatus.STARTING) FsClient.get(3000)?.let { FsClient.newProcess(arrayOf("sh","-c",cmd), null) } else null)
      ?: return ShellResult(-1, "", "Shizuku could not start the shell")
  ```
  rest unchanged (`collect(p, 0L, CAP_PRIV)`). `runRoot` unchanged: root without Shizuku keeps `su`.
- `PrivShell.isRoot(): Boolean` = `(mode == ROOT && rootOk) || (mode == SHIZUKU && ShizukuBridge.uid() == 0)`.
- `AccessState`: append (defaults, at the END so positional constructions still compile):
  `val helper: HelperStatus = HelperStatus.OFF, val helperError: String = "", val privUid: Int = -1, val fastHelperOn: Boolean = true`.
  `privUid`: SHIZUKU -> `ShizukuBridge.uid()`; ROOT and rootOk -> 0; else -1.
- `Access.refresh(ctx)` = `FsClient.sync(ctx)` (try/catch) then `publish(ctx)`. New `fun publish(ctx: Context)` = the
  old body of `refresh` plus the new fields from `FsClient.state.value`. `setMode` unchanged (it ends in `refresh`).
  `Access.init` unchanged (ends in refresh -> sync binds when mode is SHIZUKU and granted).
- `PrivShell.available()` is unchanged: the helper only speeds things up; it never decides whether access exists.

### 6.2 `Fs.kt`: method by method
New private helpers in `Fs`:
```kotlin
private fun elevated(path: String, viaShell: Boolean): Boolean =      // needs elevated access to touch this path
    viaShell || isRestricted(path)
private fun ownPrivate(path: String): Boolean =                         // our /data/user/0/<pkg> or /data/data/<pkg>: helper (uid 2000) cannot read it
    ownPackage.isNotEmpty() && (path.startsWith("/data/data/$ownPackage/") || Regex("^/data/user(_de)?/\\d+/${Regex.escape(ownPackage)}/").containsMatchIn(path))
private fun privList(path: String): Listing = FsClient.list(path) ?: shellList(path)
private fun privStats(path: String, isActive: () -> Boolean): DirStats? = FsClient.sizeOf(path, isActive) ?: shellStats(path)
```
`shellStats` = the current `find|wc; find|wc; du` block moved into its own function (returns null when `!r.ok` and output empty).

| Method | java.io | helper | old shell path |
|---|---|---|---|
| `list` | same rule as today | `privList` replaces both `shellList` calls | inside `privList` when helper null |
| `itemOf` | `File.exists()` -> `toItem` | else if available: `FsClient.stat(path)?.let { return it.item }` | then today's `stat -L` |
| `exists` | as today | inside `shellSees(parent)`: `FsClient.exists(path) ?: <today's [ -e ]>` | fallback |
| `uniqueName` | as today | `taken()` uses `FsClient.exists(p) ?: shell` when `useShell` | fallback |
| `totalSize` | java walk, but **do not descend into restricted dirs**: collect them (see below) | for an item with `elevated(item.path, item.viaShell) || listFiles()==null`, and for every collected restricted dir: `privStats(dir)?.bytes` | `du -s -k` inside `shellStats` |
| `dirStats` | same: java walk, collecting restricted dirs; add their `privStats` | root itself elevated/unreadable -> `privStats(path)` | fallback |
| `copy`/`copyTo` | as today when not elevated | `useShell = src.viaShell || isRestricted(src.path) || isRestricted(parentOf(target))`. If useShell: `ownPrivate(src.path)` -> `pushCopy(...)`; else `FsClient.copy(src.path, target, replace, cb)`: OK -> true; null -> `shellCopy`; other -> false (**no shell retry**). The "java failed, try elevated" branch (line 313) uses the same order | `shellCopy` only when helper null |
| `move`/`moveTo` | as today | elevated branch: if existing type differs and replace -> `FsClient.delete(target)`; if `replace && both dirs` -> `copy(replace=true)` then `delete(src)`; else `rename(src, target, replace)`; E_XDEV -> `copy` then `delete(src)` (only if copy OK). Report `cb.onProgress(src.name, src.size)` after a rename | `shellMove` only when helper null |
| `delete` | as today | elevated: `FsClient.delete(item.path, cb)`: OK -> true; E_CANCELED -> false; null **or E_IO after helper death** -> today's `rm -rf` (delete is idempotent) | fallback |
| `rename` | as today | `!ok && available`: case-only = `rename(path, tmp, false)` then `rename(tmp, target, false)` (undo first on failure); else `rename(path, target, false)`. null -> today's `mv` | fallback |
| `mkdir` | as today | `FsClient.mkdirs(target) == OK`; null -> `mkdir -p` | fallback |
| `createFile` | as today | `FsClient.createFile(target) == OK`; null -> `touch` | fallback |
| `search` | as today for normal dirs | see below | see below |
| `checksum` | as today | not readable by java and available: `FsClient.openRead(path)` -> digest in the app with the same loop (cancellable) | `md5sum/sha*sum` when openRead null |
| `localCopyForViewing` | as today | `FsClient.openRead(item.path)` -> app writes `peek/.<name>.part`, then renames to `peek/<name>` (app-owned file: fixes review risk "can the app delete the peek copy") | `cp` + `chmod 666` when openRead null |
| `readText` | as today | `FsClient.openRead(path)` -> read up to `cap` bytes, UTF-8 (no binder size limit: it is a stream) | `head -c` when null |
| `writeText` | as today | not java-writable and available: `tmp = parent/.<name>.unicorn-tmp`; `pfd = FsClient.openWrite(tmp)`; `FileOutputStream(pfd.fileDescriptor).use { write; fd.sync() }`; `pfd.close()`; then `FsClient.rename(tmp, path, replace = true) == OK`; on any failure `FsClient.delete(tmp)` and fall to the shell path | today's cache-file + `cp` when openWrite null |

Restricted-subdir collection (fixes reviewer note 3 for sizes): replace `walk(root, isActive, visit)` with
`walk(root, isActive, visit, onRestricted: (String) -> Unit)`. For each child dir: if `isRestricted(c.path) &&
PrivShell.available()` -> `onRestricted(c.absolutePath)` and do not push it; else as today. `totalSize`/`dirStats` add
`privStats(dir, isActive)` for each (bytes; and files/folders + 1 for the dir itself in `dirStats`). When elevated
access is off, behaviour is exactly today's.

`pushCopy(src: FileItem, target: String, replace: Boolean, cb)` (source in our private storage, target restricted):
files only through `FsClient.openWrite(partPath)` + java read loop + `fd.sync()` + `FsClient.rename(part, target, replace)`
+ `setModified`; folders recurse with `FsClient.mkdirs`. Any null from FsClient -> return false (no shell path can
read our private dir either). This case is rare (vault/archive temp); keep it small.

`search` (fixes reviewer note 3 for search):
```
pop (dir, viaShell, depth)
if (viaShell || isRestricted(dir) || File(dir).listFiles() == null) && PrivShell.available() && depth < 40:
    elevatedSearch(dir, q, includeHidden, 40 - depth)       // whole subtree in one go; do not push children
    continue
else java listing as today; for each child dir: if isRestricted(child) push (child, true, depth+1) instead of the java push
```
`elevatedSearch`: `FsClient.walk(dir, q, includeHidden, maxDepth, isActive) { items -> add to batch, hits++, flush
rules as today; hits < MAX_HITS }`. When it returns null -> one shell command per subtree:
```
find <shq(dir)> -mindepth 1 \( -name <shq(Trash.DIR_NAME)> [-o -name '.*' when !includeHidden] \) -prune -o -iname <shq("*" + globEscape(q) + "*")> -exec stat -L -c '%F|%s|%Y|%n' {} + 2>/dev/null
```
`globEscape` puts a backslash before `* ? [ ] \`. Parse lines with `parseStat(line, dir, fixedPath = line's %n)`
(the `%n` here is the full path). Keep at most `MAX_HITS - hits`.
Note: walk/find get `queryLower` = `q` (already lowercased) and match on `name.lowercase()`; `find -iname` is
ASCII-case-insensitive only - acceptable for the fallback.

### 6.3 `Cleaner.kt`, `Trash.kt`, `TerminalScreen.kt`
No code change. `Cleaner.scan`'s `du -k -d 1` and `Apps.measure`'s `du -sk` keep their exact text output and now run
inside the helper's `exec` when it is connected (same speed class; du is native). Do not switch them to `sizeOf`:
du counts allocated blocks and `mergeDu` mixes it with the walk; changing units is out of scope. Terminal `PrivShell.run`
gets the helper the same way; `id` there shows the helper's identity.

### 6.4 `Apps.kt`
- `val root = shell && safe(false) { PrivShell.isRoot() }` (Sui and root-started Shizuku now count as root).
- Strings (exact):
  - `NEEDS_ACCESS = "Needs Shizuku or root"` -> keep.
  - `NEEDS_ROOT = "Readable only with root"` -> keep for "no elevated access at all".
  - New `NEEDS_ROOT_NOT_SHELL = "Needs root. Shizuku without root runs as the shell user, which cannot read other apps' private folders."`
    Used in `measure` when `rootOnly && shell && !root` (today this case falls to "Readable only with root").

### 6.5 `SettingsScreen.kt` (section "Access to app data")
Exact string changes:
- `"With Shizuku (no root needed) or with root, this app can show and manage those folders too."` ->
  `"With Shizuku (no root needed) or with root, this app can show and manage Android/data and Android/obb."`
- Add right after it: `Para("Each app's private folder (/data/data) needs root. Shizuku started with wireless debugging runs as the shell user, and Android never lets the shell user read other apps' private folders.")`

  (The brief said "on Android 12+". The Shizuku README states the shell user cannot access `/data/user/0/<package>`
  with no version limit, so the sentence has no version.)
- After `StatusLine("Shizuku permission granted", ...)` add, only when `access.mode == AccessMode.SHIZUKU`:
  - `StatusLine("Fast file helper running", access.helper == HelperStatus.CONNECTED)`
  - `Para(when (access.privUid) { 0 -> "Shizuku runs as root (uid 0)."; 2000 -> "Shizuku runs as the shell user (uid 2000)."; else -> "" })` (skip when empty)
  - when `access.helper == HelperStatus.FAILED`: `Para("The fast helper did not start (" + access.helperError + "). The app uses the slower shell instead; everything still works.")`
  - `SettingRow switch "Use the fast file helper"` bound to `Store.settings.fastHelper`; on change
    `Store.update { it.copy(fastHelper = v) }` then `Access.refresh(ctx)` (sync unbinds or binds).
- The status headline `"Active: protected folders are visible"` stays.

### 6.6 `Prefs.kt` (orchestrator applies; additive, old settings load unchanged)
`AppSettings.fastHelper: Boolean = true`, stored as key `"fastHelper"`, loaded with `sp.getBoolean("fastHelper", true)`.
Missing key on upgrade from 1.0 -> true. This switch is also the user's escape hatch if the helper misbehaves.

---

## 7. Build facts for the orchestrator

- Done: `buildFeatures { aidl = true }`, folder `app/src/main/aidl/com/karthik/unicorn/`.
- **No manifest entry**: a UserService is not an Android `<service>`. Keep the existing `ShizukuProvider`.
- **No new dependency**: `dev.rikka.shizuku:api:13.1.5` has `bindUserService`; `PackageInfoCompat` is in core-ktx 1.16.
- `isMinifyEnabled = false` today, so no keep rules are needed. If minify is ever turned on, add
  `-keep class com.karthik.unicorn.UnicornFsService { public <init>(...); }` (demo `proguard-rules.pro` does the same)
  and the tag already keeps the service key stable.
- `@Keep` on the Context constructor needs `androidx.annotation.Keep` (transitive via core-ktx) - optional with minify off.
- AIDL generates Java; Kotlin overrides must use nullable parameter types (`String?`, `IFsListener?`, `Array<String>?`,
  `IBinder?`) to avoid NPE from Kotlin's null checks on malformed input.
- Local `tools/check.py` cannot see AIDL-generated classes; expect "type unknown" notes on `IUnicornFs*`. CI is the real compiler.

---

## 8. Test plan (Galaxy S23 Ultra, about 5 minutes)

Before: Shizuku running via wireless debugging, 1.0 installed with data. Install 1.1 over it.
1. Settings > Access to app data: mode still "Shizuku", "Active", "Fast file helper running" ticked,
   "Shizuku runs as the shell user (uid 2000)". (Proves settings survived and the helper bound.)
2. Terminal, elevated: `id` -> `uid=2000(shell)`. `ps -A | grep unicorn` -> exactly one `com.karthik.unicorn:fs`.
3. Open `Android/data`: the list appears at once. Open a game's `Android/obb/<pkg>` folder: sizes and dates shown.
4. Copy a 1 GB+ video from DCIM into `Android/data/<any app>/files`: progress bar moves smoothly (not a jump at the end).
   Start again and cancel at ~30 %: turn on hidden files - no `.unicorn-part` left behind. Delete the copy.
5. In that folder: New file `t.txt`, open, type, save, close, reopen: text kept. Open a photo there: viewer shows it.
6. Search from Internal storage for `t.txt`: the hit inside `Android/data` appears. Properties on `Android/data`:
   size is many MB/GB, not just this app's folder.
7. Settings: switch "Use the fast file helper" off. Repeat step 3 and open `t.txt` (old shell path still works).
   Terminal `ps -A | grep unicorn:fs` -> nothing. Switch it back on -> "running" ticks within ~2 s.
8. In the Shizuku app tap Stop. Back in Unicorn: Settings says "Not active yet", Android/data shows the hint, no crash.
   Start Shizuku again, return: helper running again (step 1 lines).
9. Swipe the app away from Recents, reopen, terminal `ps -A | grep unicorn:fs`: still exactly one.

---

## 9. Traps for the builder

1. `processNameSuffix(...)` is mandatory; without it `bindUserService` throws NPE.
2. `onServiceConnected` runs on the **main** thread: never call helper methods there (use the short thread in 5.2),
   and **never wait for the connection on the main thread** - the connection is delivered through the main looper, so
   that wait deadlocks. `FsClient.get` returns null on main.
3. Call `bindUserService`/`unbindUserService` only on main (Shizuku's connection map is a plain static map).
4. After the helper dies, the old `ShizukuServiceConnection` is discarded: you must call `bindUserService` again.
5. `destroy` must kill child processes (exec) and close sessions, then `System.exit(0)`. AIDL code is `16777114`.
6. The helper has no Application: touching `Store`, `Fs`, `Access`, `PrivShell`, `CrashLog` or any Context API there
   crashes the helper (often silently: the server just times out after 30 s). Only `FsWire` + java.io + `Os`.
7. Never return an unbounded `byte[]`, `String`, `List` or `Bundle`. Batches <= 256 KB; file content only via PFD.
8. `RemoteException` is not always death: check `binder.isBinderAlive`. A refused fd in a reply is a live-binder
   `RemoteException` -> switch to the pipe read.
9. A mutation that ran through the helper and failed must **not** be re-run through the shell (a partial `cp -r` into
   an existing folder nests the copy). Only `delete` may retry through the shell. Fall back only when the helper was
   not usable at the start (helper method returned null).
10. `Os.rename` silently replaces an existing file: honour `replace=false` with an `lstat` first. On case-insensitive
    `/storage` FUSE that `lstat` matches the same file for a case-only rename - always go through the temp name.
11. Never follow symlinks when recursing (delete, copy, size, walk). Use `Os.lstat` + `S_ISLNK`.
12. Writes use a direct fd only. A pipe cannot tell when the helper finished writing, so a rename after it would race.
13. `PFD` write + sync: `FileOutputStream(pfd.fileDescriptor).use { it.write(...); it.fd.sync() }` then `pfd.close()`.
    Do not wrap the same pfd in an `AutoCloseOutputStream` as well (double close).
14. Keep `viaShell = true` on every item the helper lists: copy/move/delete routing depends on it.
15. Bump `FsWire.PROTOCOL` with every AIDL or record change; `version()` includes it, and the client checks `protocol()`.
16. Wrap every `Shizuku.*` call in `try/catch (t: Throwable)`: they throw `IllegalStateException` before the binder arrives.
17. `Access.publish` from FsClient, never `Access.refresh` (refresh calls `sync`, which would loop).
18. Add the new `AccessState` fields at the end with defaults; `Store`/`AppSettings` gets `fastHelper` with default true.
19. Escape `* ? [ ] \` in the `find -iname` fallback pattern, then `shq` it.
20. `exitValue()` across binder returns -1 while running; the adapter must turn that into
    `IllegalThreadStateException` (Java `Process.waitFor(timeout)` relies on it).
