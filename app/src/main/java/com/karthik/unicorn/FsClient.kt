package com.karthik.unicorn

// check:allow IUnicornFs IFsListener IShellProcess Stub asInterface

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import rikka.shizuku.Shizuku
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

enum class HelperStatus { OFF, STARTING, CONNECTED, FAILED }

data class HelperState(val status: HelperStatus = HelperStatus.OFF, val uid: Int = -1, val error: String = "")

/** Result of FsClient.stat: item null = does not exist or cannot be read. */
data class Lookup(val item: FileItem?)

/**
 * App side of the fast helper (UnicornFsService, a Shizuku UserService).
 * The helper only speeds things up: every typed helper returns null when the helper is not usable,
 * and the caller then takes the old shell path. Never throws.
 */
object FsClient {
    private val _state = MutableStateFlow(HelperState())
    val state: StateFlow<HelperState> = _state

    @Volatile private var svc: IUnicornFs? = null
    @Volatile private var binder: IBinder? = null
    @Volatile private var appCtx: Context? = null
    @Volatile private var directFdOk = true
    private val main = Handler(Looper.getMainLooper())
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var bindStartedAt = 0L
    private var failCount = 0
    private var lastFailAt = 0L
    private var protocolRetry = false
    private var args: Shizuku.UserServiceArgs? = null
    private var deadListenerAdded = false
    private var rebind: Runnable? = null

    private const val TAG = "unicorn-fs"
    private const val START_TIMEOUT_MS = 15_000L
    private const val RETRY_AFTER_FAIL_MS = 30_000L
    private const val PAGE = 128 * 1024
    private val REBIND_DELAYS = longArrayOf(1_000L, 3_000L, 10_000L)

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            onConnected(service)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            main.post { onHelperDied() }
        }
    }

    private val deathRecipient = IBinder.DeathRecipient { main.post { onHelperDied() } }

    private val deadListener = Shizuku.OnBinderDeadListener { main.post { onShizukuDead() } }

    // ---------------------------------------------------------------- lifecycle (main thread)

    private fun now(): Long = System.currentTimeMillis()

    private fun onMain(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun versionOk(): Boolean = try { Shizuku.getVersion() >= 11 } catch (t: Throwable) { false }

    private fun wanted(): Boolean = try {
        args != null && PrivShell.mode == AccessMode.SHIZUKU && Store.settings.fastHelper &&
            ShizukuBridge.granted() && versionOk()
    } catch (t: Throwable) { false }

    private fun helperVersion(ctx: Context): Int {
        val code = try {
            PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))
        } catch (t: Throwable) { 1L }
        return (code * 100 + FsWire.PROTOCOL).toInt()
    }

    private fun buildArgs(ctx: Context): Shizuku.UserServiceArgs? = try {
        Shizuku.UserServiceArgs(ComponentName(ctx.packageName, UnicornFsService::class.java.name))
            .tag(TAG)
            .processNameSuffix("fs")   // required: bindUserService throws without it
            .daemon(false)             // the helper dies with our app process
            .debuggable(false)
            .version(helperVersion(ctx))
    } catch (t: Throwable) { null }

    /** Main thread only. Binds or unbinds the helper to match the settings and Shizuku's state. Called by Access.refresh. */
    fun sync(ctx: Context) {
        try {
            if (appCtx == null) appCtx = ctx.applicationContext
            if (!deadListenerAdded) {
                try { Shizuku.addBinderDeadListener(deadListener); deadListenerAdded = true } catch (t: Throwable) { }
            }
            if (args == null) args = buildArgs(ctx.applicationContext)
            val st = _state.value.status
            if (!wanted()) {
                cancelRebind()
                if (st != HelperStatus.OFF) unbind()
                return
            }
            if (st == HelperStatus.CONNECTED && isAlive()) return
            if (st == HelperStatus.STARTING && now() - bindStartedAt < START_TIMEOUT_MS) return
            if (st == HelperStatus.FAILED && now() - lastFailAt < RETRY_AFTER_FAIL_MS) return
            bind()
        } catch (t: Throwable) { }
    }

    private fun isAlive(): Boolean = try { binder?.isBinderAlive == true } catch (t: Throwable) { false }

    /** Any thread, cheap. */
    fun ready(): Boolean = _state.value.status == HelperStatus.CONNECTED && svc != null && isAlive()

    /** Off the main thread. Waits (up to waitMs) only while the helper is starting. Null on the main thread unless connected. */
    fun get(waitMs: Long): IUnicornFs? {
        if (ready()) return svc
        if (onMain() || _state.value.status != HelperStatus.STARTING || waitMs <= 0) return null
        val deadline = now() + waitMs
        lock.lock()
        try {
            while (!ready() && _state.value.status == HelperStatus.STARTING) {
                val left = deadline - now()
                if (left <= 0) break
                try { changed.await(left, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { break }
            }
        } catch (t: Throwable) {
        } finally {
            lock.unlock()
        }
        return if (ready()) svc else null
    }

    private fun setState(s: HelperState) {
        _state.value = s
        lock.lock()
        try { changed.signalAll() } catch (t: Throwable) { } finally { lock.unlock() }
        val c = appCtx ?: return
        main.post { try { Access.publish(c) } catch (t: Throwable) { } }
    }

    private fun cancelRebind() {
        val r = rebind ?: return
        rebind = null
        try { main.removeCallbacks(r) } catch (t: Throwable) { }
    }

    private fun clear() {
        val b = binder
        svc = null
        binder = null
        if (b != null) try { b.unlinkToDeath(deathRecipient, 0) } catch (t: Throwable) { }
    }

    private fun bind() {
        val a = args
        if (a == null) { fail("The helper could not be set up"); return }
        cancelRebind()
        clear()
        val started = now()
        bindStartedAt = started
        setState(HelperState(HelperStatus.STARTING))
        try {
            Shizuku.bindUserService(a, conn)
        } catch (t: Throwable) {
            fail("Shizuku refused to start the helper")
            return
        }
        main.postDelayed({
            if (_state.value.status == HelperStatus.STARTING && bindStartedAt == started) fail("The helper did not start")
        }, START_TIMEOUT_MS)
    }

    /** Main thread (Shizuku posts it there). Never calls the helper here: a short thread does the handshake. */
    private fun onConnected(b: IBinder?) {
        // pingBinder is a binder transaction: do it on the handshake thread, not on main
        if (b == null) { fail("The helper did not answer"); return }
        try {
            val t = Thread {
                try {
                    if (!b.pingBinder()) throw RemoteException("helper does not answer")
                    val s = IUnicornFs.Stub.asInterface(b)
                    val p = s.protocol()
                    val u = s.uid()
                    main.post { finishConnect(b, s, p, u) }
                } catch (e: Throwable) {
                    main.post { fail("The helper did not answer") }
                }
            }
            t.isDaemon = true
            t.start()
        } catch (t: Throwable) { fail("The helper did not answer") }
    }

    private fun finishConnect(b: IBinder, s: IUnicornFs, p: Int, u: Int) {
        try {
            if (p != FsWire.PROTOCOL) {
                if (!protocolRetry) {
                    protocolRetry = true
                    val a = args
                    if (a != null) try { Shizuku.unbindUserService(a, conn, true) } catch (t: Throwable) { }
                    bind()
                } else {
                    fail("Old helper still running")
                }
                return
            }
            if (!wanted()) { unbind(); return }
            svc = s
            binder = b
            failCount = 0
            protocolRetry = false
            directFdOk = true
            try { b.linkToDeath(deathRecipient, 0) } catch (t: Throwable) { }
            setState(HelperState(HelperStatus.CONNECTED, uid = u))
        } catch (t: Throwable) { fail("The helper did not answer") }
    }

    /** Main thread. The helper process or its connection died. */
    private fun onHelperDied() {
        try {
            val st = _state.value.status
            if (binder == null && st != HelperStatus.CONNECTED) return   // already handled, or never connected
            clear()
            if (st == HelperStatus.OFF) return
            if (!wanted()) { unbind(); return }
            failCount++
            if (failCount <= REBIND_DELAYS.size) {
                bindStartedAt = now()
                setState(HelperState(HelperStatus.STARTING))
                cancelRebind()
                val r = Runnable {
                    rebind = null
                    if (wanted()) bind() else unbind()
                }
                rebind = r
                main.postDelayed(r, REBIND_DELAYS[failCount - 1])
            } else {
                fail("The helper keeps stopping")
            }
        } catch (t: Throwable) { }
    }

    /** Main thread. The Shizuku server died: everything is gone; OnBinderReceived will lead back to sync. */
    private fun onShizukuDead() {
        cancelRebind()
        clear()
        failCount = 0
        if (_state.value.status != HelperStatus.OFF) setState(HelperState(HelperStatus.OFF))
    }

    private fun unbind() {
        cancelRebind()
        val a = args
        if (a != null) try { Shizuku.unbindUserService(a, conn, true) } catch (t: Throwable) { }
        clear()
        setState(HelperState(HelperStatus.OFF))
    }

    private fun fail(msg: String) {
        cancelRebind()
        clear()
        lastFailAt = now()
        setState(HelperState(HelperStatus.FAILED, error = msg))
    }

    /** A binder call failed. RemoteException is not always death: only a dead binder counts. */
    private fun onRemote() {
        if (!isAlive()) main.post { onHelperDied() }
    }

    // ---------------------------------------------------------------- typed helpers (blocking, off-main, never throw)
    // null = the helper is not usable: take the old path. Non-null = the helper ran and this is its answer.

    /** Do not add latency while the old shell path still works. */
    fun waitMs(): Long = if (ShizukuBridge.reflectionAvailable()) 0L else 3000L

    private fun listener(cb: OpCallbacks): IFsListener = object : IFsListener.Stub() {
        override fun onProgress(name: String?, bytesDelta: Long) {
            try { cb.onProgress(name ?: "", bytesDelta) } catch (t: Throwable) { }
        }

        override fun isActive(): Boolean = try { cb.isActive() } catch (t: Throwable) { false }
    }

    private fun listMessage(errno: Int): String = when (errno) {
        2 -> "This folder could not be found."
        13 -> "Even with Shizuku, Android does not allow opening this folder."
        20 -> "This is not a folder."
        else -> "This folder could not be opened."
    }

    fun list(path: String): Listing? {
        val s = get(waitMs()) ?: return null
        return try {
            val h: Int = s.listOpen(path)
            if (h <= 0 && (h == -FsWire.E_NOENT || h == -FsWire.E_NOTDIR)) {
                Listing(path, emptyList(), listMessage(-h), viaShell = true)
            } else if (h <= 0) {
                null   // EACCES, EINVAL, ...: reading is harmless to repeat, so let the old shell listing try
            } else {
                val items = ArrayList<FileItem>()
                try {
                    while (true) {
                        val (recs, end) = FsWire.read(s.next(h, PAGE))
                        for (r in recs) items.add(FsWire.toItem(r, path))
                        if (end) break
                    }
                } finally {
                    try { s.close(h) } catch (t: Throwable) { }
                }
                // restricted stays false like the shell listing: the UI shows the "Android hides this folder" banner for true
                Listing(path, items, viaShell = true)
            }
        } catch (e: RemoteException) {
            onRemote(); null
        } catch (t: Throwable) { null }
    }

    fun stat(path: String): Lookup? {
        val s = get(waitMs()) ?: return null
        return try {
            val (recs, _) = FsWire.read(s.stat(path))
            val r = recs.firstOrNull()
            when {
                r != null -> Lookup(FsWire.toItem(r, null))
                s.exists(path) == 0 -> Lookup(null)   // really absent
                else -> null                          // EACCES or similar: let the shell stat try
            }
        } catch (e: RemoteException) {
            onRemote(); null
        } catch (t: Throwable) { null }
    }

    fun exists(path: String): Boolean? {
        val s = get(waitMs()) ?: return null
        return try {
            val r = s.exists(path)
            when {
                r == 1 -> true
                r == 0 -> false
                else -> null   // EACCES and the like: let the shell answer
            }
        } catch (e: RemoteException) {
            onRemote(); null
        } catch (t: Throwable) { null }
    }

    fun sizeOf(path: String, isActive: () -> Boolean): DirStats? {
        val s = get(waitMs()) ?: return null
        return try {
            val a: LongArray? = s.sizeOf(path, listener(OpCallbacks(isActive = isActive)))
            if (a == null || a.size < 3) null else DirStats(a[0], a[1].toInt(), a[2].toInt())
        } catch (e: RemoteException) {
            onRemote(); null
        } catch (t: Throwable) { null }
    }

    /** Runs a mutation. null = helper not usable; E_IO when the binder call failed. */
    private inline fun mutate(block: (IUnicornFs) -> Int): Int? {
        val s = get(waitMs()) ?: return null
        return try {
            block(s)
        } catch (e: RemoteException) {
            onRemote(); FsWire.E_IO
        } catch (t: Throwable) { FsWire.E_IO }
    }

    fun mkdirs(path: String): Int? = mutate { it.mkdirs(path) }

    fun createFile(path: String): Int? = mutate { it.createFile(path) }

    fun rename(from: String, to: String, replace: Boolean): Int? = mutate { it.rename(from, to, replace) }

    fun delete(path: String, cb: OpCallbacks): Int? = mutate { it.delete(path, listener(cb)) }

    fun copy(src: String, dst: String, replace: Boolean, cb: OpCallbacks): Int? = mutate { it.copy(src, dst, replace, listener(cb)) }

    fun setModified(path: String, ms: Long): Int? = mutate { it.setModified(path, ms) }

    /** A stream over the file: a direct fd when Android lets it through, else a pipe the helper fills. */
    fun openRead(path: String): InputStream? {
        val s = get(waitMs()) ?: return null
        if (directFdOk) {
            try {
                val pfd = s.openFile(path, FsWire.MODE_READ, false) ?: return null
                return ParcelFileDescriptor.AutoCloseInputStream(pfd)
            } catch (e: RemoteException) {
                if (!isAlive()) { onRemote(); return null }
                directFdOk = false   // the fd was refused in transit: use pipes from now on
            } catch (t: Throwable) {
                return null
            }
        }
        return try {
            val pfd = s.openFile(path, FsWire.MODE_READ, true) ?: return null
            ParcelFileDescriptor.AutoCloseInputStream(pfd)
        } catch (e: RemoteException) {
            onRemote(); null
        } catch (t: Throwable) { null }
    }

    /** A direct writable fd (create + truncate), or null: the caller then uses the shell path. */
    fun openWrite(path: String): ParcelFileDescriptor? {
        val s = get(waitMs()) ?: return null
        return try {
            s.openFile(path, FsWire.MODE_WRITE, false)
        } catch (e: RemoteException) {
            onRemote(); null
        } catch (t: Throwable) { null }
    }

    /**
     * Recursive name search below root (full paths). onItems returns false to stop.
     * Null when the walk could not start through the helper (the caller uses find instead).
     */
    fun walk(
        root: String, q: String, includeHidden: Boolean, maxDepth: Int,
        isActive: () -> Boolean, onItems: (List<FileItem>) -> Boolean,
    ): Boolean? {
        val s = get(waitMs()) ?: return null
        val h: Int = try {
            s.walkOpen(root, q, includeHidden, Trash.DIR_NAME, maxDepth)
        } catch (e: RemoteException) {
            onRemote(); return null
        } catch (t: Throwable) { return null }
        // nothing there: done; any other refusal (EACCES, EINVAL): let find try (read-only)
        if (h <= 0) return if (h == -FsWire.E_NOENT || h == -FsWire.E_NOTDIR) true else null
        try {
            while (isActive()) {
                val (recs, end) = FsWire.read(s.next(h, PAGE))
                if (recs.isNotEmpty()) {
                    val items = recs.map { r -> FsWire.toItem(r, null) }
                    if (!onItems(items)) break
                }
                if (end) break
            }
        } catch (e: RemoteException) {
            onRemote()
        } catch (t: Throwable) {
        } finally {
            try { s.close(h) } catch (t: Throwable) { }
        }
        return true
    }

    /** A process started by the helper, or null. PrivShell.collect works on it unchanged. */
    fun newProcess(cmd: Array<String>, cwd: String?): java.lang.Process? {
        val s = get(waitMs()) ?: return null
        return try {
            val token = Binder()
            val p = s.exec(cmd, cwd, token) ?: return null
            FsRemoteProcess(p, token)
        } catch (e: RemoteException) {
            onRemote(); null
        } catch (t: Throwable) { null }
    }
}

/** java.lang.Process over IShellProcess. Keeps the token Binder referenced: the helper kills the child when it dies. */
private class FsRemoteProcess(private val remote: IShellProcess, private val token: IBinder) : java.lang.Process() {
    private var input: InputStream? = null
    private var error: InputStream? = null
    private var output: OutputStream? = null

    private fun emptyIn(): InputStream = ByteArrayInputStream(ByteArray(0))

    private fun nullOut(): OutputStream = object : OutputStream() {
        override fun write(b: Int) { }
    }

    @Synchronized
    override fun getInputStream(): InputStream {
        input?.let { return it }
        val s: InputStream = try {
            val pfd: ParcelFileDescriptor? = remote.getInputStream()
            if (pfd != null) ParcelFileDescriptor.AutoCloseInputStream(pfd) else emptyIn()
        } catch (t: Throwable) { emptyIn() }
        input = s
        return s
    }

    @Synchronized
    override fun getErrorStream(): InputStream {
        error?.let { return it }
        val s: InputStream = try {
            val pfd: ParcelFileDescriptor? = remote.getErrorStream()
            if (pfd != null) ParcelFileDescriptor.AutoCloseInputStream(pfd) else emptyIn()
        } catch (t: Throwable) { emptyIn() }
        error = s
        return s
    }

    @Synchronized
    override fun getOutputStream(): OutputStream {
        output?.let { return it }
        val s: OutputStream = try {
            val pfd: ParcelFileDescriptor? = remote.getOutputStream()
            if (pfd != null) ParcelFileDescriptor.AutoCloseOutputStream(pfd) else nullOut()
        } catch (t: Throwable) { nullOut() }
        output = s
        return s
    }

    override fun waitFor(): Int = try { remote.waitFor() } catch (t: Throwable) { -1 }

    override fun exitValue(): Int {
        val v = try { remote.exitValue() } catch (t: Throwable) { return -1 }
        if (v == -1) {
            val alive = try { remote.alive() } catch (t: Throwable) { false }
            if (alive) throw IllegalThreadStateException("process has not exited")
        }
        return v
    }

    override fun destroy() {
        try { remote.destroy() } catch (t: Throwable) { }
    }

    override fun toString(): String = "FsRemoteProcess(" + token.hashCode() + ")"
}
