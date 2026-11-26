package com.karthik.unicorn

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Quotes a string for sh: abc'd -> 'abc'\''d' */
fun shq(s: String): String = "'" + s.replace("'", "'\\''") + "'"

/** Thin, never-throwing wrapper around the Shizuku API. */
object ShizukuBridge {
    private const val PKG = "moe.shizuku.privileged.api"

    fun installed(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(PKG, 0)
        true
    } catch (t: Throwable) { false }

    fun running(): Boolean = try { Shizuku.pingBinder() } catch (t: Throwable) { false }

    fun granted(): Boolean = try {
        running() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) { false }

    fun request(code: Int): Boolean = try {
        if (!running() || Shizuku.isPreV11()) false else { Shizuku.requestPermission(code); true }
    } catch (t: Throwable) { false }

    /** Starts a process with adb-level rights. newProcess is private static in Shizuku API 13, so it is called by reflection. */
    fun newProcess(cmd: Array<String>): java.lang.Process? = try {
        if (!granted()) null else {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            m.invoke(null, cmd, null, null) as? java.lang.Process
        }
    } catch (t: Throwable) { null }

    @Volatile private var reflection: Int = -1

    /** True when the private newProcess can be resolved by reflection (not invoked). Cached; never throws. */
    fun reflectionAvailable(): Boolean {
        val c = reflection
        if (c >= 0) return c == 1
        val ok = try {
            Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            true
        } catch (t: Throwable) { false }
        reflection = if (ok) 1 else 0
        return ok
    }

    /** uid of the Shizuku server (0 root, 2000 adb shell), or -1 when unknown. */
    fun uid(): Int = try { if (granted()) Shizuku.getUid() else -1 } catch (t: Throwable) { -1 }
}

/** The elevated shell: adb-level (Shizuku) or root. */
object PrivShell {
    @Volatile var mode: AccessMode = AccessMode.NONE
    @Volatile var rootOk: Boolean = false

    private const val CAP_LOCAL = 1024 * 1024
    private const val CAP_PRIV = 16 * 1024 * 1024
    private val SU_DIRS = listOf("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk", "/data/adb/ksu/bin", "/data/adb/ap/bin")

    /** True when an su binary exists. Never spawns su. */
    fun suPresent(): Boolean = try {
        val dirs = LinkedHashSet<String>(SU_DIRS)
        (System.getenv("PATH") ?: "").split(':').filter { it.isNotBlank() }.forEach { dirs.add(it) }
        dirs.any { d -> try { File(d, "su").exists() } catch (t: Throwable) { false } }
    } catch (t: Throwable) { false }

    /** True when elevated commands run as root: root mode, or Shizuku/Sui started as root. */
    fun isRoot(): Boolean = try {
        (mode == AccessMode.ROOT && rootOk) || (mode == AccessMode.SHIZUKU && ShizukuBridge.uid() == 0)
    } catch (t: Throwable) { false }

    fun available(): Boolean = when (mode) {
        AccessMode.ROOT -> rootOk
        AccessMode.SHIZUKU -> ShizukuBridge.granted()
        AccessMode.NONE -> false
    }

    /** Blocking. Runs `id` through su (the user may be asked to allow it) and remembers the result. */
    fun testRoot(): Boolean {
        val ok = try {
            val r = runRoot("id", 60_000L)
            r.ok && r.out.contains("uid=0")
        } catch (t: Throwable) { false }
        rootOk = ok
        return ok
    }

    /** Blocking; never throws. ShellResult(-1, "", reason) when no elevated shell is available. */
    fun run(cmd: String): ShellResult = try {
        when (mode) {
            AccessMode.ROOT ->
                if (rootOk) runRoot(cmd, 0L) else ShellResult(-1, "", "Root access is not ready")
            AccessMode.SHIZUKU ->
                if (ShizukuBridge.granted()) runShizuku(cmd) else ShellResult(-1, "", "Shizuku is not running or not allowed")
            AccessMode.NONE -> ShellResult(-1, "", "Elevated access is off")
        }
    } catch (t: Throwable) {
        ShellResult(-1, "", t.message ?: "Shell failed")
    }

    /** Plain `sh -c` as the app. Blocking; never throws. */
    fun runLocal(cmd: String, cwd: String? = null, timeoutMs: Long = 30000): ShellResult = try {
        val pb = ProcessBuilder("sh", "-c", cmd)
        pb.redirectErrorStream(false)
        if (cwd != null) {
            val d = File(cwd)
            if (d.isDirectory) pb.directory(d)
        }
        val p = pb.start()
        try { p.outputStream.close() } catch (t: Throwable) { }
        collect(p, timeoutMs, CAP_LOCAL)
    } catch (t: Throwable) {
        ShellResult(-1, "", t.message ?: "Could not start the shell")
    }

    private fun runRoot(cmd: String, timeoutMs: Long): ShellResult {
        val p = ProcessBuilder("su").redirectErrorStream(false).start()
        try {
            val os = p.outputStream
            os.write((cmd + "\n").toByteArray(Charsets.UTF_8))
            os.flush()
        } catch (t: Throwable) {
        } finally {
            try { p.outputStream.close() } catch (t: Throwable) { }
        }
        return collect(p, timeoutMs, CAP_PRIV)
    }

    private fun runShizuku(cmd: String): ShellResult {
        // The fast helper first, then the old reflective newProcess, then (while the helper is starting) wait for it.
        val sh = arrayOf("sh", "-c", cmd)
        var started: java.lang.Process? = FsClient.newProcess(sh, null)
        if (started == null) started = ShizukuBridge.newProcess(sh)
        if (started == null && FsClient.state.value.status == HelperStatus.STARTING && FsClient.get(3000) != null) {
            started = FsClient.newProcess(sh, null)
        }
        val p: java.lang.Process = started ?: return ShellResult(-1, "", "Shizuku could not start the shell")
        try { p.outputStream.close() } catch (t: Throwable) { }
        return collect(p, 0L, CAP_PRIV)
    }

    /**
     * Reads stdout on this thread while a second thread drains stderr, then waits for the exit code.
     * timeoutMs > 0: a watchdog destroys the process when it runs too long.
     */
    private fun collect(p: java.lang.Process, timeoutMs: Long, cap: Int): ShellResult {
        val errBuf = ByteArrayOutputStream()
        val errThread = Thread {
            try { drain(p.errorStream, errBuf, 64 * 1024) } catch (t: Throwable) { }
        }
        errThread.isDaemon = true
        errThread.start()
        val timedOut = AtomicBoolean(false)
        var watchdog: Thread? = null
        if (timeoutMs > 0) {
            val w = Thread {
                try {
                    if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                        timedOut.set(true)
                        try { p.destroy() } catch (t: Throwable) { }
                        try { if (!p.waitFor(500, TimeUnit.MILLISECONDS)) p.destroyForcibly() } catch (t: Throwable) { }
                    }
                } catch (t: Throwable) { }
            }
            w.isDaemon = true
            w.start()
            watchdog = w
        }
        val outBuf = ByteArrayOutputStream()
        try { drain(p.inputStream, outBuf, cap) } catch (t: Throwable) { }
        val code = try { p.waitFor() } catch (t: Throwable) { -1 }
        try { errThread.join(2000) } catch (t: Throwable) { }
        try { watchdog?.interrupt() } catch (t: Throwable) { }
        val out = String(outBuf.toByteArray(), Charsets.UTF_8)
        val err = synchronized(errBuf) { String(errBuf.toByteArray(), Charsets.UTF_8) }
        return if (timedOut.get()) ShellResult(-1, out, if (err.isBlank()) "Timed out" else err) else ShellResult(code, out, err)
    }

    /** Reads a stream to its end, keeping at most `cap` bytes and discarding the rest. */
    private fun drain(input: InputStream, into: ByteArrayOutputStream, cap: Int) {
        val buf = ByteArray(16 * 1024)
        input.use { s ->
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                synchronized(into) {
                    val room = cap - into.size()
                    if (room > 0) into.write(buf, 0, minOf(n, room))
                }
            }
        }
    }
}

/** Elevated-access state for the UI. */
data class AccessState(
    val mode: AccessMode = AccessMode.NONE, val ready: Boolean = false,
    val shizukuInstalled: Boolean = false, val shizukuRunning: Boolean = false, val shizukuGranted: Boolean = false,
    val suPresent: Boolean = false, val rootOk: Boolean = false, val busy: Boolean = false,
    val helper: HelperStatus = HelperStatus.OFF, val helperError: String = "", val privUid: Int = -1,
    val fastHelperOn: Boolean = true,
)

object Access {
    const val SHIZUKU_REQUEST_CODE = 7001

    private val _state = MutableStateFlow(AccessState())
    val state: StateFlow<AccessState> = _state

    @Volatile private var busy = false
    private val main = Handler(Looper.getMainLooper())

    /** Sets PrivShell.mode from the saved setting and refreshes; with root, tests it in the background. */
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        PrivShell.mode = Store.settings.access
        refresh(app)
        if (PrivShell.mode == AccessMode.ROOT) testRootInBackground(app)
    }

    /** Recomputes the state and binds or unbinds the fast helper to match. Cheap; main thread. */
    fun refresh(ctx: Context) {
        try { FsClient.sync(ctx) } catch (t: Throwable) { }
        publish(ctx)
    }

    /** Recomputes the state only (FsClient calls this; it never calls refresh, which would loop). Main thread. */
    fun publish(ctx: Context) {
        try {
            val running = ShizukuBridge.running()
            val granted = running && ShizukuBridge.granted()
            val hs = try { FsClient.state.value } catch (t: Throwable) { HelperState() }
            val privUid = when {
                PrivShell.mode == AccessMode.SHIZUKU -> ShizukuBridge.uid()
                PrivShell.mode == AccessMode.ROOT && PrivShell.rootOk -> 0
                else -> -1
            }
            val fast = try { Store.settings.fastHelper } catch (t: Throwable) { true }
            _state.value = AccessState(
                mode = PrivShell.mode,
                ready = PrivShell.available(),
                shizukuInstalled = ShizukuBridge.installed(ctx),
                shizukuRunning = running,
                shizukuGranted = granted,
                suPresent = PrivShell.suPresent(),
                rootOk = PrivShell.rootOk,
                busy = busy,
                helper = hs.status,
                helperError = hs.error,
                privUid = privUid,
                fastHelperOn = fast,
            )
        } catch (t: Throwable) { }
    }

    /** Main thread. Saves the mode, asks Shizuku for permission or tests root in the background, then refreshes. */
    fun setMode(ctx: Context, mode: AccessMode) {
        val app = ctx.applicationContext
        try { Store.update { it.copy(access = mode) } } catch (t: Throwable) { }
        PrivShell.mode = mode
        when (mode) {
            AccessMode.SHIZUKU -> if (ShizukuBridge.running() && !ShizukuBridge.granted()) ShizukuBridge.request(SHIZUKU_REQUEST_CODE)
            AccessMode.ROOT -> testRootInBackground(app)
            AccessMode.NONE -> { }
        }
        refresh(app)
    }

    private fun testRootInBackground(app: Context) {
        if (busy) return
        busy = true
        refresh(app)
        try {
            val t = Thread {
                try { PrivShell.testRoot() } catch (e: Throwable) { }
                busy = false
                main.post { refresh(app) }
            }
            t.isDaemon = true
            t.start()
        } catch (e: Throwable) {
            busy = false
            refresh(app)
        }
    }
}
