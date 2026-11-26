package com.karthik.unicorn

// check:allow IUnicornFs IFsListener IShellProcess Stub asInterface IUnicornFs.Stub

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import androidx.annotation.Keep
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The fast helper: a Shizuku UserService that runs in its own process (com.karthik.unicorn:fs) with the
 * Shizuku server's identity (shell uid 2000, or root). It has NO Application: it must never touch Store, Fs,
 * Access, PrivShell, CrashLog, Prefs, Gemma, any Context API or Compose. Only FsWire, java.io, Os, threads.
 * Every method returns an error value instead of throwing across the binder (destroy exits the process).
 */
class UnicornFsService() : IUnicornFs.Stub() {

    @Volatile private var allowedUid: Int = -1

    @Keep
    constructor(context: Context) : this() {
        allowedUid = try { context.applicationInfo.uid } catch (t: Throwable) { -1 }
    }

    private class FsSession(
        val dir: String,
        val names: Array<String>?,
        val q: String,
        val includeHidden: Boolean,
        val skip: String,
        val maxDepth: Int,
    ) {
        var idx = 0
        @Volatile var lastUsed: Long = System.currentTimeMillis()
        // walk state
        val stack = ArrayDeque<Pair<String, Int>>()
        var curDir: String = ""
        var curNames: Array<String>? = null
        var curIdx = 0
        var curDepth = 0
        var pending: FsWire.Rec? = null
        val isWalk: Boolean get() = names == null
    }

    /** Throttled progress (oneway) and cancel polling for one operation. */
    private class FsOp(val l: IFsListener?) {
        private var lastPoll = 0L
        private var lastSend = 0L
        private var cancelled = false
        private var name = ""
        private var pendingBytes = 0L

        fun active(): Boolean {
            if (cancelled) return false
            if (l == null) return true
            val now = System.currentTimeMillis()
            if (now - lastPoll < 150) return true
            lastPoll = now
            cancelled = try { !l.isActive() } catch (t: Throwable) { true }
            return !cancelled
        }

        fun progress(n: String, delta: Long) {
            name = n
            pendingBytes += delta
            if (System.currentTimeMillis() - lastSend >= 150) flush()
        }

        fun flush() {
            if (pendingBytes == 0L) return
            val d = pendingBytes
            pendingBytes = 0L
            lastSend = System.currentTimeMillis()
            try { l?.onProgress(name, d) } catch (t: Throwable) { }
        }
    }

    private val sessions = ConcurrentHashMap<Int, FsSession>()
    private val children: MutableSet<Process> = java.util.Collections.synchronizedSet(HashSet<Process>())
    private val handles = AtomicInteger(0)
    private val lastErr = ThreadLocal<Int>()

    private val protectedRoots = listOf(
        Regex("^/storage/[^/]+$"),
        Regex("^/storage/emulated/\\d+$"),
        Regex("^/sdcard$"),
        Regex("^/storage/self/primary$"),
        Regex("^/storage/[^/]+/Android$"),
        Regex("^/storage/emulated/\\d+/Android$"),
        Regex("^/storage/[^/]+/Android/(data|obb)$"),
        Regex("^/storage/emulated/\\d+/Android/(data|obb)$"),
        Regex("^/(sdcard|storage/self/primary)/Android(/(data|obb))?$"),
    )
    private val systemDirs = listOf("/system", "/vendor", "/product", "/apex", "/proc", "/sys", "/dev", "/odm", "/bin", "/etc")

    // ---------------------------------------------------------------- caller check

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val c = Binder.getCallingUid()
        val me = try { Os.getuid() } catch (t: Throwable) { -2 }
        val a = allowedUid
        if (!(a < 0 || c == a || c == me || c == 0)) return false
        return super.onTransact(code, data, reply, flags)
    }

    // ---------------------------------------------------------------- guards and records

    private fun clean(p: String?): String? {
        if (p == null || p.isEmpty() || p.length > 4096 || p.indexOf('\u0000') >= 0 || !p.startsWith("/")) return null
        val segs = p.split('/').filter { it.isNotEmpty() }
        if (segs.any { it == ".." }) return null
        return if (segs.isEmpty()) "/" else "/" + segs.joinToString("/")
    }

    private fun protectedTarget(p: String): Boolean {
        if (p == "/") return true
        if (p.count { it == '/' } < 2) return true
        if (protectedRoots.any { it.matches(p) }) return true
        return systemDirs.any { p == it || p.startsWith("$it/") }
    }

    private fun join(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else "$dir/$name"

    private fun parent(p: String): String {
        val i = p.lastIndexOf('/')
        return if (i <= 0) "/" else p.substring(0, i)
    }

    private fun lstatOrNull(p: String): StructStat? = try { Os.lstat(p) } catch (t: Throwable) { null }

    private fun typeFlags(mode: Int): Int = when {
        OsConstants.S_ISDIR(mode) -> FsWire.F_DIR
        OsConstants.S_ISREG(mode) -> 0
        else -> FsWire.F_OTHER
    }

    private fun rec(path: String, name: String): FsWire.Rec? = try {
        val l = Os.lstat(path)
        if (OsConstants.S_ISLNK(l.st_mode)) {
            val t: StructStat? = try { Os.stat(path) } catch (e: Throwable) { null }
            if (t == null) FsWire.Rec(FsWire.F_LINK, 0L, l.st_mtime * 1000L, name)
            else {
                val f = typeFlags(t.st_mode)
                FsWire.Rec(FsWire.F_LINK or f, if (f == FsWire.F_DIR) 0L else t.st_size, t.st_mtime * 1000L, name)
            }
        } else {
            val f = typeFlags(l.st_mode)
            FsWire.Rec(f, if (f == FsWire.F_DIR) 0L else l.st_size, l.st_mtime * 1000L, name)
        }
    } catch (t: Throwable) { null }

    private fun errnoOf(t: Throwable): Int = when (t) {
        is ErrnoException -> t.errno
        is FileNotFoundException -> {
            val m = t.message ?: ""
            when {
                m.contains("ENOENT") -> FsWire.E_NOENT
                m.contains("EACCES") -> FsWire.E_ACCES
                m.contains("EISDIR") -> FsWire.E_ISDIR
                m.contains("EPERM") -> FsWire.E_PERM
                m.contains("ENOTDIR") -> FsWire.E_NOTDIR
                else -> FsWire.E_IO
            }
        }
        else -> FsWire.E_IO
    }

    // ---------------------------------------------------------------- basics

    override fun destroy() {
        try {
            val list = synchronized(children) { ArrayList(children) }
            for (p in list) try { p.destroyForcibly() } catch (t: Throwable) { }
            sessions.clear()
        } catch (t: Throwable) { }
        System.exit(0)
    }

    override fun protocol(): Int = FsWire.PROTOCOL

    override fun uid(): Int = try { Os.getuid() } catch (t: Throwable) { -1 }

    override fun stat(path: String?): ByteArray = try {
        val p = clean(path)
        val r = if (p == null) null else rec(p, p)
        val w = FsWire.Writer(16 * 1024)
        if (r != null) w.add(r)
        w.finish(true)
    } catch (t: Throwable) { FsWire.Writer(64).finish(true) }

    override fun exists(path: String?): Int {
        return try {
            val p = clean(path) ?: return -FsWire.E_INVAL
            Os.lstat(p)
            1
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.ENOENT) 0 else -e.errno
        } catch (t: Throwable) { -FsWire.E_IO }
    }

    // ---------------------------------------------------------------- paged sessions

    private fun prune() {
        val now = System.currentTimeMillis()
        for ((k, s) in sessions.entries.toList()) if (now - s.lastUsed > 60_000) sessions.remove(k)
        while (sessions.size > 32) {
            val oldest = sessions.entries.minByOrNull { it.value.lastUsed } ?: break
            sessions.remove(oldest.key)
        }
    }

    private fun newHandle(): Int {
        while (true) {
            val h = handles.incrementAndGet() and 0x7fffffff
            if (h > 0 && !sessions.containsKey(h)) return h
        }
    }

    /** Checks that p is a readable directory. Returns null when fine, else -errno. */
    private fun dirCheck(p: String): Int? {
        val st = try { Os.stat(p) } catch (e: ErrnoException) { return -e.errno } catch (t: Throwable) { return -FsWire.E_IO }
        if (!OsConstants.S_ISDIR(st.st_mode)) return -FsWire.E_NOTDIR
        return null
    }

    override fun listOpen(path: String?): Int {
        return try {
            val p = clean(path) ?: return -FsWire.E_INVAL
            dirCheck(p)?.let { return it }
            val names = File(p).list() ?: return -FsWire.E_ACCES
            prune()
            val h = newHandle()
            sessions[h] = FsSession(p, names, "", true, "", 0)
            h
        } catch (t: Throwable) { -FsWire.E_IO }
    }

    override fun walkOpen(root: String?, queryLower: String?, includeHidden: Boolean, skipDirName: String?, maxDepth: Int): Int {
        return try {
            val p = clean(root) ?: return -FsWire.E_INVAL
            val q = queryLower ?: return -FsWire.E_INVAL
            dirCheck(p)?.let { return it }
            prune()
            val h = newHandle()
            val s = FsSession(p, null, q, includeHidden, skipDirName ?: "", maxDepth)
            s.stack.push(p to 0)
            sessions[h] = s
            h
        } catch (t: Throwable) { -FsWire.E_IO }
    }

    override fun next(handle: Int, maxBytes: Int): ByteArray {
        return try {
            val s = sessions[handle] ?: return FsWire.Writer(64).finish(true)
            synchronized(s) {
                s.lastUsed = System.currentTimeMillis()
                val w = FsWire.Writer(maxBytes.coerceIn(4 * 1024, 256 * 1024))
                val end = if (s.isWalk) walkStep(s, w) else listStep(s, w)
                if (end) sessions.remove(handle)
                s.lastUsed = System.currentTimeMillis()
                w.finish(end)
            }
        } catch (t: Throwable) {
            sessions.remove(handle)
            FsWire.Writer(64).finish(true)
        }
    }

    /** Fills w from a listing. True when every name was sent. */
    private fun listStep(s: FsSession, w: FsWire.Writer): Boolean {
        val names = s.names ?: return true
        while (s.idx < names.size) {
            val n = names[s.idx]
            val r = rec(join(s.dir, n), n)
            if (r == null) { s.idx++; continue }   // vanished while listing
            if (!w.add(r)) return false
            s.idx++
        }
        return true
    }

    /** Walks until the batch is full, 250 ms pass, or the tree is done (true). */
    private fun walkStep(s: FsSession, w: FsWire.Writer): Boolean {
        val started = System.currentTimeMillis()
        s.pending?.let { r ->
            if (!w.add(r)) return false
            s.pending = null
        }
        while (true) {
            val names = s.curNames
            if (names != null && s.curIdx < names.size) {
                val n = names[s.curIdx++]
                if (!s.includeHidden && n.startsWith(".")) continue
                if (n == s.skip) continue
                val full = join(s.curDir, n)
                val r = rec(full, full) ?: continue
                val isDir = (r.flags and FsWire.F_DIR) != 0
                val isLink = (r.flags and FsWire.F_LINK) != 0
                if (isDir && !isLink && s.curDepth + 1 < s.maxDepth) s.stack.push(full to s.curDepth + 1)
                if (n.lowercase().contains(s.q)) {
                    if (!w.add(r)) { s.pending = r; return false }
                }
            } else {
                s.curNames = null
                if (s.stack.isEmpty()) return true
                val (d, depth) = s.stack.pop()
                s.curDir = d
                s.curDepth = depth
                s.curIdx = 0
                s.curNames = try { File(d).list() } catch (t: Throwable) { null }
            }
            if (System.currentTimeMillis() - started >= 250) return false
        }
    }

    override fun close(handle: Int) {
        try { sessions.remove(handle) } catch (t: Throwable) { }
    }

    // ---------------------------------------------------------------- sizes

    override fun sizeOf(path: String?, listener: IFsListener?): LongArray {
        return try {
            val p = clean(path) ?: return longArrayOf(0, 0, 0, 0)
            val op = FsOp(listener)
            var bytes = 0L
            var files = 0L
            var folders = 0L
            val stack = ArrayDeque<String>()
            stack.push(p)
            var finished = true
            while (stack.isNotEmpty()) {
                if (!op.active()) { finished = false; break }
                val d = stack.pop()
                val names = try { File(d).list() } catch (t: Throwable) { null } ?: continue
                for (n in names) {
                    val c = join(d, n)
                    val st = lstatOrNull(c) ?: continue
                    when {
                        OsConstants.S_ISLNK(st.st_mode) -> files++
                        OsConstants.S_ISDIR(st.st_mode) -> { folders++; stack.push(c) }
                        else -> { files++; bytes += st.st_size }
                    }
                }
            }
            longArrayOf(bytes, files, folders, if (finished) 1L else 0L)
        } catch (t: Throwable) { longArrayOf(0, 0, 0, 0) }
    }

    // ---------------------------------------------------------------- mutations

    override fun mkdirs(path: String?): Int {
        return try {
            val p = clean(path) ?: return FsWire.E_INVAL
            if (protectedTarget(p)) return FsWire.E_PERM
            val f = File(p)
            if (f.isDirectory) return FsWire.OK
            if (f.mkdirs() || f.isDirectory) FsWire.OK
            else if (File(parent(p)).canWrite()) FsWire.E_IO else FsWire.E_ACCES
        } catch (t: Throwable) { FsWire.E_IO }
    }

    override fun createFile(path: String?): Int {
        return try {
            val p = clean(path) ?: return FsWire.E_INVAL
            if (protectedTarget(p)) return FsWire.E_PERM
            if (lstatOrNull(p) != null) return FsWire.E_EXIST
            if (File(p).createNewFile()) FsWire.OK else FsWire.E_IO
        } catch (t: Throwable) { errnoOf(t) }
    }

    override fun rename(from: String?, to: String?, replace: Boolean): Int {
        return try {
            val a = clean(from) ?: return FsWire.E_INVAL
            val b = clean(to) ?: return FsWire.E_INVAL
            if (protectedTarget(a) || protectedTarget(b)) return FsWire.E_PERM
            if (!replace && lstatOrNull(b) != null) return FsWire.E_EXIST
            Os.rename(a, b)
            FsWire.OK
        } catch (t: Throwable) { errnoOf(t) }
    }

    override fun delete(path: String?, listener: IFsListener?): Int {
        return try {
            val p = clean(path) ?: return FsWire.E_INVAL
            if (protectedTarget(p)) return FsWire.E_PERM
            val op = FsOp(listener)
            val r = deleteTree(p, op)
            op.flush()
            r
        } catch (t: Throwable) { FsWire.E_IO }
    }

    /** Recursive delete that never follows links. OK when already gone. */
    private fun deleteTree(p: String, op: FsOp): Int {
        val st = try { Os.lstat(p) } catch (e: ErrnoException) {
            return if (e.errno == OsConstants.ENOENT) FsWire.OK else e.errno
        }
        if (!OsConstants.S_ISDIR(st.st_mode)) return removeOne(p, st, op)
        var first = FsWire.OK
        // post-order: (dir, listed)
        val stack = ArrayDeque<Pair<String, Boolean>>()
        stack.push(p to false)
        while (stack.isNotEmpty()) {
            if (!op.active()) return FsWire.E_CANCELED
            val (d, listed) = stack.pop()
            if (!listed) {
                stack.push(d to true)
                val names: Array<String> = try { File(d).list() } catch (t: Throwable) { null } ?: emptyArray()
                if (names.isEmpty() && !File(d).canRead() && first == FsWire.OK) first = FsWire.E_ACCES
                for (n in names) {
                    if (!op.active()) return FsWire.E_CANCELED
                    val c = join(d, n)
                    val cs = lstatOrNull(c) ?: continue
                    if (OsConstants.S_ISDIR(cs.st_mode)) stack.push(c to false)
                    else {
                        val r = removeOne(c, cs, op)
                        if (r != FsWire.OK && first == FsWire.OK) first = r
                    }
                }
            } else {
                try { Os.remove(d) } catch (e: ErrnoException) {
                    if (e.errno != OsConstants.ENOENT && first == FsWire.OK) first = e.errno
                }
            }
        }
        return first
    }

    private fun removeOne(p: String, st: StructStat, op: FsOp): Int = try {
        Os.remove(p)
        if (OsConstants.S_ISREG(st.st_mode) && st.st_size > 0) op.progress(nameOfPath(p), st.st_size)
        FsWire.OK
    } catch (e: ErrnoException) {
        if (e.errno == OsConstants.ENOENT) FsWire.OK else e.errno
    } catch (t: Throwable) { FsWire.E_IO }

    private fun nameOfPath(p: String): String = p.substring(p.lastIndexOf('/') + 1)

    override fun copy(src: String?, dst: String?, replace: Boolean, listener: IFsListener?): Int {
        return try {
            val s = clean(src) ?: return FsWire.E_INVAL
            val d = clean(dst) ?: return FsWire.E_INVAL
            if (protectedTarget(d)) return FsWire.E_PERM
            if (d == s || d.startsWith("$s/")) return FsWire.E_INVAL
            val op = FsOp(listener)
            val r = copyTree(s, d, replace, op)
            op.flush()
            r
        } catch (t: Throwable) { FsWire.E_IO }
    }

    private fun copyTree(src: String, dst: String, replace: Boolean, op: FsOp): Int {
        if (!op.active()) return FsWire.E_CANCELED
        val ls = try { Os.lstat(src) } catch (e: ErrnoException) { return e.errno }
        var st = ls
        if (OsConstants.S_ISLNK(ls.st_mode)) {
            st = try { Os.stat(src) } catch (e: ErrnoException) { return e.errno }
            if (OsConstants.S_ISDIR(st.st_mode)) return FsWire.OK   // never copy through a link to a folder
        }
        val srcDir = OsConstants.S_ISDIR(st.st_mode)
        val ds = try { Os.lstat(dst) } catch (e: ErrnoException) {
            if (e.errno != OsConstants.ENOENT) return e.errno
            null
        }
        if (ds != null) {
            val dstDir = OsConstants.S_ISDIR(ds.st_mode)
            if (dstDir != srcDir) {
                if (!replace) return FsWire.E_EXIST
                val r = deleteTree(dst, FsOp(null))
                if (r != FsWire.OK) return r
            } else if (!srcDir && !replace) {
                return FsWire.E_EXIST
            }
        }
        if (srcDir) {
            val df = File(dst)
            if (!df.isDirectory && !df.mkdirs() && !df.isDirectory) return FsWire.E_IO
            val names = try { File(src).list() } catch (t: Throwable) { null } ?: return FsWire.E_ACCES
            var first = FsWire.OK
            for (n in names) {
                if (!op.active()) return FsWire.E_CANCELED
                val r = copyTree(join(src, n), join(dst, n), replace, op)
                if (r == FsWire.E_CANCELED) return r
                if (r != FsWire.OK && first == FsWire.OK) first = r
            }
            try { df.setLastModified(st.st_mtime * 1000L) } catch (t: Throwable) { }
            return first
        }
        return copyFile(src, dst, st.st_mtime * 1000L, op)
    }

    /** Copies one file through dstParent/.<name>.unicorn-part, synced, then renamed over dst. */
    private fun copyFile(src: String, dst: String, mtimeMs: Long, op: FsOp): Int {
        val name = nameOfPath(dst)
        val part = join(parent(dst), ".$name.unicorn-part")
        var done = false
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        if (!op.active()) return FsWire.E_CANCELED
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        op.progress(nameOfPath(src), n.toLong())
                    }
                    out.fd.sync()
                }
            }
            op.flush()
            if (!op.active()) return FsWire.E_CANCELED
            try { File(part).setLastModified(mtimeMs) } catch (t: Throwable) { }
            Os.rename(part, dst)
            done = true
            return FsWire.OK
        } catch (t: Throwable) {
            return errnoOf(t)
        } finally {
            if (!done) try { File(part).delete() } catch (t: Throwable) { }
        }
    }

    override fun setModified(path: String?, mtimeMs: Long): Int {
        return try {
            val p = clean(path) ?: return FsWire.E_INVAL
            if (File(p).setLastModified(mtimeMs)) FsWire.OK else FsWire.E_IO
        } catch (t: Throwable) { FsWire.E_IO }
    }

    // ---------------------------------------------------------------- content

    override fun openFile(path: String?, mode: Int, pipe: Boolean): ParcelFileDescriptor? {
        lastErr.set(0)
        return try {
            val p = clean(path)
            if (p == null) { lastErr.set(FsWire.E_INVAL); return null }
            when (mode) {
                FsWire.MODE_READ ->
                    if (!pipe) ParcelFileDescriptor.open(File(p), ParcelFileDescriptor.MODE_READ_ONLY)
                    else pipeFile(p)
                FsWire.MODE_WRITE -> {
                    if (pipe || protectedTarget(p)) {
                        lastErr.set(if (pipe) FsWire.E_INVAL else FsWire.E_PERM)
                        null
                    } else ParcelFileDescriptor.open(
                        File(p),
                        ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
                    )
                }
                else -> { lastErr.set(FsWire.E_INVAL); null }
            }
        } catch (t: Throwable) {
            lastErr.set(errnoOf(t))
            null
        }
    }

    /** Read end of a pipe that a daemon thread fills from the file. Opens the file first so errors are reported. */
    private fun pipeFile(p: String): ParcelFileDescriptor {
        val input = FileInputStream(p)
        val pipe = try { ParcelFileDescriptor.createPipe() } catch (t: Throwable) {
            try { input.close() } catch (e: Throwable) { }
            throw t
        }
        val t = Thread {
            val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            try {
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            } catch (e: Throwable) {
                // reader closed (EPIPE) or read error: stop quietly
            } finally {
                try { input.close() } catch (e: Throwable) { }
                try { out.close() } catch (e: Throwable) { }
            }
        }
        t.isDaemon = true
        t.start()
        return pipe[0]
    }

    override fun lastError(): Int = lastErr.get() ?: 0

    // ---------------------------------------------------------------- shell

    override fun exec(cmd: Array<String>?, cwd: String?, token: IBinder?): IShellProcess? {
        return try {
            if (cmd == null || cmd.isEmpty()) return null
            val pb = ProcessBuilder(cmd.toList())
            pb.redirectErrorStream(false)
            if (cwd != null) {
                val d = File(cwd)
                if (d.isDirectory) pb.directory(d)
            }
            val p = pb.start()
            children.add(p)
            val onAppDeath = IBinder.DeathRecipient { try { p.destroyForcibly() } catch (t: Throwable) { } }
            val linked = try { token?.linkToDeath(onAppDeath, 0); token != null } catch (t: Throwable) { false }
            val reaper = Thread {
                try { p.waitFor() } catch (t: Throwable) { }
                children.remove(p)
                // drop the link so the app's token, the proxy and this Process are not kept for the app's lifetime
                if (linked) try { token?.unlinkToDeath(onAppDeath, 0) } catch (t: Throwable) { }
            }
            reaper.isDaemon = true
            reaper.start()
            ShellHolder(p)
        } catch (t: Throwable) { null }
    }

    /** One child process seen through binder. Each stream is handed out once. */
    private inner class ShellHolder(private val p: Process) : IShellProcess.Stub() {
        private var gaveIn = false
        private var gaveOut = false
        private var gaveErr = false

        override fun getOutputStream(): ParcelFileDescriptor? = synchronized(this) {
            if (gaveOut) null else try { gaveOut = true; pipeTo(p.outputStream) } catch (t: Throwable) { null }
        }

        override fun getInputStream(): ParcelFileDescriptor? = synchronized(this) {
            if (gaveIn) null else try { gaveIn = true; pipeFrom(p.inputStream) } catch (t: Throwable) { null }
        }

        override fun getErrorStream(): ParcelFileDescriptor? = synchronized(this) {
            if (gaveErr) null else try { gaveErr = true; pipeFrom(p.errorStream) } catch (t: Throwable) { null }
        }

        override fun waitFor(): Int = try {
            val c = p.waitFor()
            children.remove(p)
            c
        } catch (t: Throwable) { -1 }

        override fun exitValue(): Int = try { p.exitValue() } catch (t: Throwable) { -1 }

        override fun alive(): Boolean = try { p.isAlive } catch (t: Throwable) { false }

        override fun destroy() {
            try { p.destroy() } catch (t: Throwable) { }
        }
    }

    /** Read end of a pipe fed from `input` (the child's stdout or stderr). */
    private fun pipeFrom(input: InputStream): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        val t = Thread {
            val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            try {
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    out.flush()
                }
            } catch (e: Throwable) {
            } finally {
                try { out.close() } catch (e: Throwable) { }
                try { input.close() } catch (e: Throwable) { }
            }
        }
        t.isDaemon = true
        t.start()
        return pipe[0]
    }

    /** Write end of a pipe whose contents go to `output` (the child's stdin). */
    private fun pipeTo(output: OutputStream): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        val t = Thread {
            val input = ParcelFileDescriptor.AutoCloseInputStream(pipe[0])
            try {
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    output.flush()
                }
            } catch (e: Throwable) {
            } finally {
                try { input.close() } catch (e: Throwable) { }
                try { output.close() } catch (e: Throwable) { }
            }
        }
        t.isDaemon = true
        t.start()
        return pipe[1]
    }
}
