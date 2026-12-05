package com.karthik.unicorn

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.ArrayDeque

/** File operations. java.io first; the elevated shell (Shizuku/root) when Android hides a path. Never throws. */
object Fs {
    @Volatile var ownPackage: String = ""

    private const val BUF = 256 * 1024
    private const val MAX_HITS = 5000
    private val RESTRICTED = Regex("^/storage/[^/]+(/\\d+)?/Android/(data|obb)(/.*)?$")

    // ---------------------------------------------------------------- storage

    fun hasStorageAccess(ctx: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) { false }

    fun primaryRoot(): String = try {
        Environment.getExternalStorageDirectory().absolutePath
    } catch (t: Throwable) { "/storage/emulated/0" }

    /** Volume roots without sizes: primary first. */
    private fun roots(ctx: Context): List<String> {
        val out = ArrayList<String>()
        val primary = primaryRoot()
        out.add(primary)
        val dirs: Array<out File?> = try { ctx.getExternalFilesDirs(null) } catch (t: Throwable) { emptyArray<File?>() }
        for (d in dirs) {
            if (d == null) continue
            val p = d.absolutePath
            val i = p.indexOf("/Android/data/")
            if (i <= 0) continue
            val root = p.substring(0, i)
            if (root !in out) out.add(root)
        }
        return out
    }

    fun volumes(ctx: Context): List<Volume> {
        val out = ArrayList<Volume>()
        try {
            val primary = primaryRoot()
            val sm: StorageManager? = try { ctx.getSystemService(StorageManager::class.java) } catch (t: Throwable) { null }
            for (root in roots(ctx)) {
                var total = 0L
                var free = 0L
                try {
                    val st = StatFs(root)
                    total = st.totalBytes
                    free = st.availableBytes
                } catch (t: Throwable) { }
                if (root == primary) {
                    out.add(Volume(root, "Internal storage", false, total, free))
                } else {
                    val sv = try { sm?.getStorageVolume(File(root)) } catch (t: Throwable) { null }
                    val label = try { sv?.getDescription(ctx) } catch (t: Throwable) { null }
                    val removable = try { sv?.isRemovable ?: true } catch (t: Throwable) { true }
                    out.add(Volume(root, if (label.isNullOrBlank()) "SD card" else label, removable, total, free))
                }
            }
        } catch (t: Throwable) { }
        return out
    }

    fun volumeRootOf(ctx: Context, path: String): String? = try {
        roots(ctx).sortedByDescending { it.length }.firstOrNull { path == it || path.startsWith("$it/") }
    } catch (t: Throwable) { null }

    fun isRestricted(path: String): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val m = RESTRICTED.matchEntire(path.trimEnd('/')) ?: return false
        val own = ownPackage
        if (own.isEmpty()) return true
        val rest = m.groupValues[3].trimStart('/')
        val first = rest.substringBefore('/')
        return first != own
    }

    // ---------------------------------------------------------------- listing

    fun list(path: String): Listing = try {
        val restricted = isRestricted(path)
        if (restricted && PrivShell.available()) {
            privList(path)
        } else {
            val arr = try { File(path).listFiles() } catch (t: Throwable) { null }
            if (arr == null) {
                if (PrivShell.available()) privList(path)
                else Listing(path, emptyList(), errorFor(path, restricted), restricted = true)
            } else {
                Listing(path, arr.map { toItem(it) }, restricted = restricted)
            }
        }
    } catch (t: Throwable) {
        Listing(path, emptyList(), "This folder could not be opened.")
    }

    private fun errorFor(path: String, restricted: Boolean): String = when {
        restricted -> "Android hides this folder. Turn on Shizuku or root in Settings to open it."
        !File(path).exists() -> "This folder could not be found."
        else -> "This folder could not be opened. Turn on Shizuku or root in Settings to try with more access."
    }

    /** Needs elevated access to touch this path. */
    private fun elevated(path: String, viaShell: Boolean): Boolean = viaShell || isRestricted(path)

    /** Our own /data/data/<pkg> or /data/user(_de)/N/<pkg>: the helper (uid 2000) cannot read it, java.io can. */
    private fun ownPrivate(path: String): Boolean {
        val own = ownPackage
        return own.isNotEmpty() && (path.startsWith("/data/data/$own/") ||
            Regex("^/data/user(_de)?/\\d+/${Regex.escape(own)}/").containsMatchIn(path))
    }

    /** Fast helper first; the old shell listing when the helper is not usable. */
    private fun privList(path: String): Listing = FsClient.list(path) ?: shellList(path)

    private fun privStats(path: String, isActive: () -> Boolean): DirStats? = FsClient.sizeOf(path, isActive) ?: shellStats(path)

    /** Bytes only: the helper, else the single `du -s -k` that 1.0 ran (not the three-command shellStats). */
    private fun privBytes(path: String, isActive: () -> Boolean): Long? {
        FsClient.sizeOf(path, isActive)?.let { return it.bytes }
        val r = PrivShell.run("du -s -k -- ${shq(path)} 2>/dev/null")
        val k = r.out.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
        return if (k != null) k * 1024L else null
    }

    private fun shellList(path: String): Listing {
        val r = PrivShell.run("cd ${shq(path)} || exit 3; stat -L -c '%F|%s|%Y|%n' -- * .[!.]* ..?* 2>/dev/null; exit 0")
        if (r.code == 3) return Listing(path, emptyList(), "This folder could not be opened.", viaShell = true)
        if (!r.ok) return Listing(path, emptyList(), r.err.trim().ifBlank { "The shell could not list this folder." }, viaShell = true)
        val items = ArrayList<FileItem>()
        for (line in r.out.split('\n')) {
            val it = parseStat(line, path, null) ?: continue
            items.add(it)
        }
        return Listing(path, items, viaShell = true)
    }

    /** Parses one `%F|%s|%Y|%n` line. fixedPath: use this path instead of joining dir and %n. */
    private fun parseStat(line: String, dir: String, fixedPath: String?): FileItem? {
        val p = line.trimEnd('\r').split("|", limit = 4)
        if (p.size < 4) return null
        val name = p[3]
        if (fixedPath == null && (name.isEmpty() || name == "." || name == "..")) return null
        val isDir = p[0] == "directory"
        val size = p[1].trim().toLongOrNull() ?: 0L
        val mtime = (p[2].trim().toLongOrNull() ?: 0L) * 1000L
        val path = fixedPath ?: joinPath(dir, name)
        return FileItem(path, nameOf(path), isDir, if (isDir) 0L else size, mtime, viaShell = true)
    }

    fun toItem(f: File): FileItem {
        val dir = try { f.isDirectory } catch (t: Throwable) { false }
        val len = if (dir) 0L else try { f.length() } catch (t: Throwable) { 0L }
        val mod = try { f.lastModified() } catch (t: Throwable) { 0L }
        return FileItem(f.absolutePath, f.name, dir, len, mod)
    }

    fun itemOf(path: String): FileItem? = try {
        val f = File(path)
        if (f.exists()) toItem(f)
        else if (PrivShell.available()) {
            val looked = FsClient.stat(path)
            if (looked != null) looked.item
            else {
                val r = PrivShell.run("stat -L -c '%F|%s|%Y|%n' -- ${shq(path)} 2>/dev/null")
                if (r.ok) r.out.split('\n').firstNotNullOfOrNull { parseStat(it, parentOf(path), path) } else null
            }
        } else null
    } catch (t: Throwable) { null }

    /** True when the shell should be asked about paths in this folder (java.io cannot see inside it). */
    private fun shellSees(dir: String): Boolean = try {
        PrivShell.available() && (isRestricted(dir) || File(dir).listFiles() == null)
    } catch (t: Throwable) { false }

    fun exists(path: String): Boolean = try {
        if (File(path).exists()) true
        else if (shellSees(parentOf(path))) FsClient.exists(path) ?: PrivShell.run("[ -e ${shq(path)} ] || [ -L ${shq(path)} ]").ok
        else false
    } catch (t: Throwable) { false }

    private fun isSymlink(f: File): Boolean = try { Files.isSymbolicLink(f.toPath()) } catch (t: Throwable) { false }

    // ---------------------------------------------------------------- sizes

    fun totalSize(items: List<FileItem>, isActive: () -> Boolean): Long {
        var sum = 0L
        val avail = PrivShell.available()
        for (item in items) {
            if (!isActive()) break
            try {
                if (!item.isDir) { sum += item.size; continue }
                val f = File(item.path)
                if ((avail && elevated(item.path, item.viaShell)) || item.viaShell || f.listFiles() == null) {
                    if (avail) privBytes(item.path, isActive)?.let { sum += it }
                    continue
                }
                walk(f, isActive, { c -> if (!c.isDirectory) sum += c.length() }) { d ->
                    privBytes(d, isActive)?.let { sum += it }
                }
            } catch (t: Throwable) { }
        }
        return sum
    }

    fun dirStats(path: String, isActive: () -> Boolean): DirStats = try {
        val root = File(path)
        val avail = PrivShell.available()
        if (avail && (isRestricted(path) || root.listFiles() == null)) {
            privStats(path, isActive) ?: DirStats(0, 0, 0)
        } else {
            var bytes = 0L
            var files = 0
            var folders = 0
            walk(root, isActive, { c ->
                if (c.isDirectory) folders++ else { files++; bytes += c.length() }
            }) { d ->
                folders++
                val st = privStats(d, isActive)
                if (st != null) { bytes += st.bytes; files += st.files; folders += st.folders }
            }
            DirStats(bytes, files, folders)
        }
    } catch (t: Throwable) { DirStats(0, 0, 0) }

    /** The old `find | wc; find | wc; du` measurement. Null when the shell failed and printed nothing. */
    private fun shellStats(path: String): DirStats? {
        val q = shq(path)
        val r = PrivShell.run(
            "find $q -mindepth 1 -type d 2>/dev/null | wc -l; find $q -mindepth 1 ! -type d 2>/dev/null | wc -l; du -s -k -- $q 2>/dev/null"
        )
        if (!r.ok && r.out.isBlank()) return null
        val lines = r.out.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val folders = lines.getOrNull(0)?.toIntOrNull() ?: 0
        val files = lines.getOrNull(1)?.toIntOrNull() ?: 0
        val kb = lines.getOrNull(2)?.split(Regex("\\s+"))?.firstOrNull()?.toLongOrNull() ?: 0L
        return DirStats(kb * 1024L, files, folders)
    }

    /**
     * Iterative walk below `root` (root itself is not visited). Does not descend into symlinked folders.
     * With elevated access on, restricted child folders (Android/data, Android/obb) are not visited or entered:
     * they go to onRestricted instead, so the caller can measure them through the helper or the shell.
     */
    private fun walk(root: File, isActive: () -> Boolean, visit: (File) -> Unit, onRestricted: (String) -> Unit) {
        val elev = PrivShell.available()
        val stack = ArrayDeque<File>()
        stack.push(root)
        while (stack.isNotEmpty()) {
            if (!isActive()) return
            val dir = stack.pop()
            val kids = try { dir.listFiles() } catch (t: Throwable) { null } ?: continue
            for (c in kids) {
                try {
                    if (elev && c.isDirectory && !isSymlink(c) && isRestricted(c.absolutePath)) {
                        onRestricted(c.absolutePath)
                        continue
                    }
                    visit(c)
                    if (c.isDirectory && !isSymlink(c)) stack.push(c)
                } catch (t: Throwable) { }
            }
        }
    }

    // ---------------------------------------------------------------- names

    fun uniqueName(dir: String, name: String): String {
        try {
            val useShell = shellSees(dir)
            fun taken(n: String): Boolean {
                val p = joinPath(dir, n)
                if (File(p).exists()) return true
                return useShell && (FsClient.exists(p) ?: PrivShell.run("[ -e ${shq(p)} ] || [ -L ${shq(p)} ]").ok)
            }
            if (!taken(name)) return name
            val isDir = try { File(joinPath(dir, name)).isDirectory } catch (t: Throwable) { false }
            val (base, ext) = if (isDir) name to "" else splitName(name)
            for (i in 1..9999) {
                val c = "$base ($i)$ext"
                if (!taken(c)) return c
            }
            return "$base (${System.currentTimeMillis()})$ext"
        } catch (t: Throwable) {
            return name
        }
    }

    private fun validName(name: String): Boolean =
        name.isNotEmpty() && name.isNotBlank() && !name.contains('/') && name != "." && name != ".." && !name.contains('\u0000')

    // ---------------------------------------------------------------- copy / move

    /** Where `src` should land in `destDir` under the conflict rule. "" = skip, null = refuse. Second = replace existing. */
    private fun resolveTarget(src: FileItem, destDir: String, conflict: Conflict): Pair<String, Boolean>? {
        val target = joinPath(destDir, src.name)
        if (!exists(target)) return target to false
        val samePath = target == src.path.trimEnd('/')
        return when (conflict) {
            Conflict.SKIP -> "" to false
            Conflict.KEEP_BOTH -> joinPath(destDir, uniqueName(destDir, src.name)) to false
            Conflict.REPLACE ->
                if (samePath) joinPath(destDir, uniqueName(destDir, src.name)) to false else target to true
            Conflict.KEEP_NEWER -> {
                if (samePath) return "" to false
                val existing = itemOf(target)
                if (existing != null && src.modified <= existing.modified) "" to false else target to true
            }
        }
    }

    private fun insideItself(src: FileItem, destDir: String): Boolean {
        if (!src.isDir) return false
        val s = src.path.trimEnd('/')
        val d = destDir.trimEnd('/')
        return d == s || d.startsWith("$s/")
    }

    fun copy(src: FileItem, destDir: String, conflict: Conflict, cb: OpCallbacks): String? = try {
        val dest = destDir.trimEnd('/').ifEmpty { "/" }
        if (insideItself(src, dest)) null
        else {
            val res = resolveTarget(src, dest, conflict)
            when {
                res == null -> null
                res.first.isEmpty() -> ""
                else -> if (copyTo(src, res.first, res.second, cb)) res.first else null
            }
        }
    } catch (t: Throwable) { null }

    /** Copies src to exactly `target`. replace: overwrite files, merge folders. */
    private fun copyTo(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean {
        val useShell = src.viaShell || isRestricted(src.path) || isRestricted(parentOf(target))
        if (useShell) return PrivShell.available() && privCopy(src, target, replace, cb)
        val ok = try {
            val s = File(src.path)
            val t = File(target)
            if (replace && t.exists() && t.isDirectory != s.isDirectory) deleteJava(t, OpCallbacks())
            javaCopy(s, t, cb)
        } catch (e: Throwable) { false }
        if (ok) return true
        if (!cb.isActive()) return false
        return PrivShell.available() && privCopy(src, target, replace, cb)
    }

    /**
     * Elevated copy: our private storage -> pushCopy; else the helper; the shell only when the helper is not usable.
     * A helper copy that ran and failed is NOT repeated through the shell (a partial cp -r would nest the copy).
     */
    private fun privCopy(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean {
        if (ownPrivate(src.path)) return pushCopy(src, target, replace, cb)
        return when (FsClient.copy(src.path, target, replace, cb)) {
            null -> shellCopy(src, target, replace, cb)
            FsWire.OK -> true
            else -> false
        }
    }

    /** Source in our private storage (the helper cannot read it), target restricted: we read, the helper writes. */
    private fun pushCopy(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean {
        if (!cb.isActive()) return false
        val f = File(src.path)
        if (f.isDirectory) {
            if (isSymlink(f)) return true
            val mk = FsClient.mkdirs(target) ?: return false
            if (mk != FsWire.OK) return false
            val kids = f.listFiles() ?: return false
            var ok = true
            for (c in kids) {
                if (!cb.isActive()) return false
                if (!pushCopy(toItem(c), joinPath(target, c.name), replace, cb)) {
                    if (!cb.isActive()) return false
                    ok = false
                }
            }
            FsClient.setModified(target, f.lastModified())
            return ok
        }
        if (!replace && FsClient.exists(target) == true) return false
        val part = joinPath(parentOf(target), ".${nameOf(target)}.unicorn-part")
        val pfd = FsClient.openWrite(part) ?: return false
        var done = false
        try {
            var cancelled = false
            FileInputStream(f).use { input ->
                FileOutputStream(pfd.fileDescriptor).use { out ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        if (!cb.isActive()) { cancelled = true; break }
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        cb.onProgress(src.name, n.toLong())
                    }
                    out.fd.sync()
                }
            }
            try { pfd.close() } catch (t: Throwable) { }
            if (cancelled || !cb.isActive()) return false
            FsClient.setModified(part, f.lastModified())
            if (FsClient.rename(part, target, replace) != FsWire.OK) return false
            done = true
            return true
        } catch (t: Throwable) {
            return false
        } finally {
            try { pfd.close() } catch (t: Throwable) { }
            if (!done) FsClient.delete(part, OpCallbacks())
        }
    }

    private fun javaCopy(src: File, dst: File, cb: OpCallbacks): Boolean {
        if (!cb.isActive()) return false
        if (src.isDirectory) {
            if (!dst.isDirectory && !dst.mkdirs()) return false
            val kids = src.listFiles() ?: return false
            var ok = true
            for (c in kids) {
                if (!cb.isActive()) return false
                if (c.isDirectory && isSymlink(c)) continue
                if (!javaCopy(c, File(dst, c.name), cb)) {
                    if (!cb.isActive()) return false
                    ok = false
                }
            }
            try { dst.setLastModified(src.lastModified()) } catch (t: Throwable) { }
            return ok
        }
        return copyFile(src, dst, cb)
    }

    /** Copies one file through a sibling temp file, then puts it in place. Deletes the partial file on cancel or error. */
    private fun copyFile(src: File, dst: File, cb: OpCallbacks): Boolean {
        val parent = dst.parentFile ?: return false
        val tmp = File(parent, ".${dst.name}.unicorn-part")
        var done = false
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        if (!cb.isActive()) return false
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        cb.onProgress(src.name, n.toLong())
                    }
                    out.fd.sync()
                }
            }
            if (!cb.isActive()) return false
            try { tmp.setLastModified(src.lastModified()) } catch (t: Throwable) { }
            if (dst.isDirectory) return false
            if (!tmp.renameTo(dst)) {
                if (dst.exists() && !dst.delete()) return false
                if (!tmp.renameTo(dst)) return false
            }
            done = true
            return true
        } catch (t: Throwable) {
            return false
        } finally {
            if (!done) try { tmp.delete() } catch (t: Throwable) { }
        }
    }

    private fun shellCopy(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean {
        val s = shq(src.path)
        val t = shq(target)
        val targetDir = parentOf(target)
        val sameName = nameOf(target) == src.name
        val existing = if (replace) itemOf(target) else null
        val sb = StringBuilder()
        if (existing != null && existing.isDir != src.isDir) sb.append("rm -rf -- $t || exit 1; ")
        if (src.isDir && existing != null && existing.isDir && sameName) {
            // copying into the parent folder merges into the existing folder of the same name
            sb.append("cp -r -- $s ${shq(joinPath(targetDir, ""))}")
        } else if (src.isDir) {
            sb.append("cp -r -- $s $t")
        } else {
            sb.append("cp -- $s $t")
        }
        sb.append(" && { touch -c -r $s $t 2>/dev/null; true; }")
        val r = PrivShell.run(sb.toString())
        if (r.ok && !src.isDir) cb.onProgress(src.name, src.size)
        return r.ok
    }

    fun move(src: FileItem, destDir: String, conflict: Conflict, cb: OpCallbacks): String? = try {
        val dest = destDir.trimEnd('/').ifEmpty { "/" }
        when {
            parentOf(src.path) == dest -> src.path
            insideItself(src, dest) -> null
            else -> {
                val res = resolveTarget(src, dest, conflict)
                when {
                    res == null -> null
                    res.first.isEmpty() -> ""
                    else -> if (moveTo(src, res.first, res.second, cb)) res.first else null
                }
            }
        }
    } catch (t: Throwable) { null }

    private fun moveTo(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean {
        val useShell = src.viaShell || isRestricted(parentOf(target))
        if (!useShell) {
            try {
                val s = File(src.path)
                val t = File(target)
                val mergeDirs = replace && s.isDirectory && t.isDirectory
                if (replace && t.exists() && t.isDirectory != s.isDirectory) deleteJava(t, OpCallbacks())
                if (!mergeDirs && s.renameTo(t)) {
                    cb.onProgress(src.name, src.size)
                    return true
                }
                if (javaCopy(s, t, cb)) {
                    if (!cb.isActive()) return false
                    return deleteJava(s, OpCallbacks()) || !s.exists()
                }
                if (!cb.isActive()) return false
            } catch (e: Throwable) { }
            if (!PrivShell.available()) return false
        }
        if (!PrivShell.available()) return false
        return helperMove(src, target, replace, cb) ?: shellMove(src, target, replace, cb)
    }

    /** Elevated move through the helper. Null = the helper was not usable before anything changed: use the shell. */
    private fun helperMove(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean? {
        if (FsClient.get(FsClient.waitMs()) == null) return null
        val existing = if (replace) itemOf(target) else null
        if (existing != null && existing.isDir != src.isDir) {
            val d = FsClient.delete(target, OpCallbacks()) ?: return null
            if (d != FsWire.OK) return false
        }
        if (replace && existing != null && existing.isDir && src.isDir) return helperCopyThenDelete(src, target, true, cb)
        val r = FsClient.rename(src.path, target, replace) ?: return null
        return when (r) {
            FsWire.OK -> { cb.onProgress(src.name, src.size); true }
            FsWire.E_XDEV -> helperCopyThenDelete(src, target, replace, cb)
            else -> false
        }
    }

    private fun helperCopyThenDelete(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean? {
        val c = FsClient.copy(src.path, target, replace, cb) ?: return null
        if (c != FsWire.OK) return false
        if (!cb.isActive()) return false
        return privDelete(src.path, OpCallbacks())
    }

    private fun shellMove(src: FileItem, target: String, replace: Boolean, cb: OpCallbacks): Boolean {
        val s = shq(src.path)
        val t = shq(target)
        val existing = if (replace) itemOf(target) else null
        val cmd = when {
            existing != null && existing.isDir != src.isDir -> "rm -rf -- $t && mv -f -- $s $t"
            existing != null && existing.isDir && src.isDir ->
                "cp -r -- $s ${shq(joinPath(parentOf(target), ""))} && rm -rf -- $s"
            existing != null -> "mv -f -- $s $t"
            else -> "mv -- $s $t"
        }
        val r = PrivShell.run(cmd)
        if (r.ok) cb.onProgress(src.name, src.size)
        return r.ok
    }

    // ---------------------------------------------------------------- delete / create

    fun delete(item: FileItem, cb: OpCallbacks): Boolean = try {
        if (item.viaShell || isRestricted(item.path)) {
            PrivShell.available() && privDelete(item.path, cb)
        } else {
            val f = File(item.path)
            val ok = deleteJava(f, cb)
            when {
                ok -> true
                !cb.isActive() -> false
                PrivShell.available() -> privDelete(item.path, cb)
                else -> false
            }
        }
    } catch (t: Throwable) { false }

    /** Helper delete; `rm -rf` when the helper is not usable or died during the call (delete is idempotent). */
    private fun privDelete(path: String, cb: OpCallbacks): Boolean {
        return when (FsClient.delete(path, cb)) {
            FsWire.OK -> true
            FsWire.E_CANCELED -> false
            null -> PrivShell.run("rm -rf -- ${shq(path)}").ok
            FsWire.E_IO -> if (!FsClient.ready() && cb.isActive()) PrivShell.run("rm -rf -- ${shq(path)}").ok else false
            else -> false
        }
    }

    /** Recursive delete. Symlinks are removed, never followed. */
    private fun deleteJava(f: File, cb: OpCallbacks): Boolean {
        if (!cb.isActive()) return false
        if (f.isDirectory && !isSymlink(f)) {
            val kids = f.listFiles()
            if (kids != null) for (c in kids) {
                if (!deleteJava(c, cb) && !cb.isActive()) return false
            }
        }
        val size = if (f.isFile) f.length() else 0L
        val ok = f.delete() || !(f.exists() || isSymlink(f))
        if (ok && size > 0) cb.onProgress(f.name, size)
        return ok
    }

    /** True when `b` exists and is a different file from `a` (not just the same file under another spelling). */
    private fun isOtherFile(a: String, b: String): Boolean = try {
        val fb = File(b)
        if (!fb.exists()) false
        else !java.nio.file.Files.isSameFile(File(a).toPath(), fb.toPath())
    } catch (t: Throwable) { false }

    fun rename(item: FileItem, newName: String): String? = try {
        if (!validName(newName)) null
        else if (newName == item.name) item.path
        else {
            val target = joinPath(item.parent, newName)
            val caseOnly = newName.equals(item.name, ignoreCase = true)
            if (!caseOnly && exists(target)) null
            // A change of letter case only: fine on Android's shared storage (the name already "exists" because it
            // is this file), but on a case-sensitive card a different file may hold that name and must not be replaced.
            else if (caseOnly && isOtherFile(item.path, target)) null
            else {
                val useShell = item.viaShell || isRestricted(item.path)
                var ok = false
                if (!useShell) {
                    val s = File(item.path)
                    ok = if (caseOnly) {
                        val tmp = File(item.parent, ".${item.name}.unicorn-rename")
                        s.renameTo(tmp) && (tmp.renameTo(File(target)) || run { tmp.renameTo(s); false })
                    } else s.renameTo(File(target))
                }
                if (!ok && PrivShell.available()) {
                    ok = helperRename(item, target, caseOnly) ?: if (caseOnly) {
                        val tmp = shq(joinPath(item.parent, ".${item.name}.unicorn-rename"))
                        PrivShell.run("mv -- ${shq(item.path)} $tmp && mv -- $tmp ${shq(target)}").ok
                    } else PrivShell.run("mv -- ${shq(item.path)} ${shq(target)}").ok
                }
                if (ok) target else null
            }
        }
    } catch (t: Throwable) { null }

    /** Null = the helper is not usable (nothing was changed). Case-only renames always go through a temp name. */
    private fun helperRename(item: FileItem, target: String, caseOnly: Boolean): Boolean? {
        if (!caseOnly) {
            val r = FsClient.rename(item.path, target, false) ?: return null
            return r == FsWire.OK
        }
        val tmp = joinPath(item.parent, ".${item.name}.unicorn-rename")
        val a = FsClient.rename(item.path, tmp, false) ?: return null
        if (a != FsWire.OK) return false
        if (FsClient.rename(tmp, target, false) == FsWire.OK) return true
        FsClient.rename(tmp, item.path, false)
        return false
    }

    fun mkdir(parent: String, name: String): String? = try {
        if (!validName(name)) null
        else {
            val target = joinPath(parent, name)
            if (exists(target)) null
            else {
                val ok = (!isRestricted(target) && File(target).mkdir()) ||
                    (PrivShell.available() && (FsClient.mkdirs(target)?.let { it == FsWire.OK } ?: PrivShell.run("mkdir -p -- ${shq(target)}").ok))
                if (ok) target else null
            }
        }
    } catch (t: Throwable) { null }

    fun createFile(parent: String, name: String): String? = try {
        if (!validName(name)) null
        else {
            val target = joinPath(parent, name)
            if (exists(target)) null
            else {
                val javaOk = !isRestricted(target) && try { File(target).createNewFile() } catch (t: Throwable) { false }
                val ok = javaOk || (PrivShell.available() &&
                    (FsClient.createFile(target)?.let { it == FsWire.OK } ?: PrivShell.run("touch -- ${shq(target)}").ok))
                if (ok) target else null
            }
        }
    } catch (t: Throwable) { null }

    // ---------------------------------------------------------------- search

    fun search(root: String, query: String, includeHidden: Boolean, isActive: () -> Boolean, onBatch: (List<FileItem>) -> Unit) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return
        val batch = ArrayList<FileItem>()
        var hits = 0
        var last = System.currentTimeMillis()
        fun flush() {
            if (batch.isEmpty()) return
            val out = ArrayList(batch)
            batch.clear()
            last = System.currentTimeMillis()
            try { onBatch(out) } catch (t: Throwable) { }
        }
        fun addHit(k: FileItem): Boolean {
            batch.add(k)
            hits++
            if (batch.size >= 50 || System.currentTimeMillis() - last >= 300) flush()
            return hits < MAX_HITS
        }
        val elev = PrivShell.available()
        // stack entries: path, needs elevated access, depth
        val stack = ArrayDeque<Triple<String, Boolean, Int>>()
        stack.push(Triple(root, false, 0))
        try {
            while (stack.isNotEmpty() && hits < MAX_HITS) {
                if (!isActive()) break
                val (dir, viaShell, depth) = stack.pop()
                val arr = if (viaShell) null else try { File(dir).listFiles() } catch (t: Throwable) { null }
                if ((viaShell || (elev && isRestricted(dir)) || arr == null) && elev && depth < 40) {
                    // the whole subtree in one go (helper walk, else one find); children are not pushed
                    elevatedSearch(dir, q, includeHidden, 40 - depth, isActive) { k -> addHit(k) }
                    continue
                }
                if (arr == null) continue
                for (f in arr) {
                    val k = toItem(f)
                    if (k.isDir && k.name == Trash.DIR_NAME) continue
                    if (!includeHidden && k.isHidden) continue
                    if (k.name.lowercase().contains(q)) {
                        batch.add(k)
                        hits++
                        if (hits >= MAX_HITS) break
                    }
                    if (k.isDir && !isSymlink(f)) {
                        if (elev && isRestricted(k.path)) stack.push(Triple(k.path, true, depth + 1))
                        else stack.push(Triple(k.path, false, depth + 1))
                    }
                }
                if (batch.size >= 50 || (batch.isNotEmpty() && System.currentTimeMillis() - last >= 300)) flush()
            }
        } catch (t: Throwable) { }
        flush()
    }

    /** Searches a whole subtree that java.io cannot see. add returns false to stop (hit cap). */
    private fun elevatedSearch(dir: String, q: String, includeHidden: Boolean, maxDepth: Int, isActive: () -> Boolean, add: (FileItem) -> Boolean) {
        val r = FsClient.walk(dir, q, includeHidden, maxDepth, isActive) { items ->
            var more = true
            for (k in items) {
                if (!add(k)) { more = false; break }
            }
            more
        }
        if (r != null) return
        val hidden = if (includeHidden) "" else " -o -name '.*'"
        val cmd = "find ${shq(dir)} -mindepth 1 \\( -name ${shq(Trash.DIR_NAME)}$hidden \\) -prune -o " +
            "-iname ${shq("*" + globEscape(q) + "*")} -exec stat -L -c '%F|%s|%Y|%n' {} + 2>/dev/null"
        val res = PrivShell.run(cmd)
        for (line in res.out.split('\n')) {
            if (!isActive()) break
            val full = line.trimEnd('\r').split("|", limit = 4).getOrNull(3) ?: continue
            if (full.isEmpty()) continue
            val k = parseStat(line, dir, full) ?: continue
            if (!add(k)) break
        }
    }

    /** Backslash before the glob characters * ? [ ] and backslash itself. */
    private fun globEscape(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            if (c == '*' || c == '?' || c == '[' || c == ']' || c == '\\') sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- content

    fun checksum(path: String, algorithm: String, isActive: () -> Boolean): String? = try {
        val f = File(path)
        if (f.isFile && f.canRead()) {
            val md = MessageDigest.getInstance(algorithm)
            var cancelled = false
            FileInputStream(f).use { input ->
                val buf = ByteArray(BUF)
                while (true) {
                    if (!isActive()) { cancelled = true; break }
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            if (cancelled) null else md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } else if (PrivShell.available()) {
            helperChecksum(path, algorithm, isActive) ?: if (isActive()) shellChecksum(path, algorithm) else null
        } else null
    } catch (t: Throwable) { null }

    /** Digest of a stream from the helper, computed here. Null when the helper cannot read it or the stream came up short. */
    private fun helperChecksum(path: String, algorithm: String, isActive: () -> Boolean): String? {
        val md = try { MessageDigest.getInstance(algorithm) } catch (t: Throwable) { return null }
        val expected = FsClient.stat(path)?.item?.size
        val input = FsClient.openRead(path) ?: return null
        var total = 0L
        try {
            input.use { s ->
                val buf = ByteArray(BUF)
                while (true) {
                    if (!isActive()) return null
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                    total += n
                }
            }
        } catch (t: Throwable) { return null }
        if (expected != null && expected != total) return null
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun shellChecksum(path: String, algorithm: String): String? = try {
        run {
            val tool = when (algorithm.uppercase()) {
                "MD5" -> "md5sum"
                "SHA-1", "SHA1" -> "sha1sum"
                "SHA-256", "SHA256" -> "sha256sum"
                else -> null
            }
            if (tool == null) null else {
                val r = PrivShell.run("$tool -- ${shq(path)}")
                val h = r.out.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
                if (r.ok && h != null && h.isNotEmpty() && h.all { it in '0'..'9' || it in 'a'..'f' }) h else null
            }
        }
    } catch (t: Throwable) { null }

    fun localCopyForViewing(ctx: Context, item: FileItem): String? = try {
        if (!item.viaShell && File(item.path).canRead()) item.path
        else if (!PrivShell.available() || item.isDir) null
        else {
            val base = ctx.externalCacheDir
            if (base == null) null else {
                val peek = File(base, "peek")
                peek.mkdirs()
                val dest = File(peek, item.name)
                try { if (dest.exists()) dest.delete() } catch (t: Throwable) { }
                if (helperPeek(item, peek, dest)) dest.absolutePath
                else {
                    val d = shq(dest.absolutePath)
                    val r = PrivShell.run("cp -- ${shq(item.path)} $d && { chmod 666 $d 2>/dev/null; true; }")
                    if (r.ok && dest.exists()) dest.absolutePath else null
                }
            }
        }
    } catch (t: Throwable) { null }

    /** Copies through a helper stream into an app-owned peek file (the app can delete or overwrite it later). */
    private fun helperPeek(item: FileItem, peek: File, dest: File): Boolean {
        val input = FsClient.openRead(item.path) ?: return false
        val part = File(peek, ".${item.name}.part")
        var ok = false
        try {
            var total = 0L
            input.use { s ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                }
            }
            // a pipe that stopped early looks like a complete file: compare with the listed size
            if (item.size > 0 && total != item.size) return false
            ok = part.renameTo(dest)
            return ok
        } catch (t: Throwable) {
            return false
        } finally {
            if (!ok) try { part.delete() } catch (t: Throwable) { }
        }
    }

    fun readText(path: String, maxBytes: Int): String? = try {
        val f = File(path)
        val cap = maxBytes.coerceAtLeast(0)
        if (f.canRead() && f.isFile) {
            FileInputStream(f).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (out.size() < cap) {
                    val n = input.read(buf, 0, minOf(buf.size, cap - out.size()))
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
        } else if (PrivShell.available()) {
            val input = FsClient.openRead(path)
            val viaHelper: String? = if (input == null) null else {
                val bytes = input.use { s ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (out.size() < cap) {
                        val n = s.read(buf, 0, minOf(buf.size, cap - out.size()))
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                // A pipe that stopped early (helper died, read error) looks like a short file; saving that text
                // in the editor would cut the file. Accept only when the length matches what stat says.
                val expected = FsClient.stat(path)?.item?.size
                if (expected != null && bytes.size.toLong() == minOf(expected, cap.toLong())) String(bytes, Charsets.UTF_8) else null
            }
            viaHelper ?: run {
                val r = PrivShell.run("head -c $cap -- ${shq(path)}")
                if (r.ok) r.out else null
            }
        } else null
    } catch (t: Throwable) { null }

    /**
     * Blocking. The whole file as bytes, or null when it is missing, unreadable or larger than maxBytes
     * (callers need whole files, never prefixes). java.io first; then the helper (length checked against stat);
     * then the shell copies it into our own external cache. Never `head -c`: shell output is text.
     */
    fun readBytes(path: String, maxBytes: Int): ByteArray? = try {
        val f = File(path)
        val cap = maxBytes.coerceAtLeast(0)
        if (f.canRead() && f.isFile) {
            if (f.length() > cap) null
            else FileInputStream(f).use { input -> readCapped(input, cap) }
        } else if (PrivShell.available()) {
            helperReadBytes(path, cap) ?: shellReadBytes(path, cap)
        } else null
    } catch (t: Throwable) { null }

    /** Reads at most cap + 1 bytes; null when there were more than cap. */
    private fun readCapped(input: java.io.InputStream, cap: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        val limit = cap.toLong() + 1
        while (out.size() < limit) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), limit - out.size()).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return if (out.size() > cap) null else out.toByteArray()
    }

    private fun helperReadBytes(path: String, cap: Int): ByteArray? {
        val input = FsClient.openRead(path) ?: return null
        val bytes = input.use { s -> readCapped(s, cap) } ?: return null
        // A pipe that stopped early looks like a short file: accept only when the length matches what stat says.
        val expected = FsClient.stat(path)?.item?.size
        return if (expected != null && bytes.size.toLong() == expected) bytes else null
    }

    private fun shellReadBytes(path: String, cap: Int): ByteArray? {
        val cacheDir = ownExternalCache() ?: return null
        cacheDir.mkdirs()
        val tmp = File(cacheDir, "read-" + System.currentTimeMillis() + ".tmp")
        return try {
            val t = shq(tmp.absolutePath)
            val s = shq(path)
            val r = PrivShell.run("cp -- $s $t && { chmod 0644 $t 2>/dev/null; stat -L -c %s -- $s; }")
            if (!r.ok || !tmp.isFile) null
            else {
                val expected = r.out.trim().lines().lastOrNull()?.trim()?.toLongOrNull()
                val len = tmp.length()
                if (len > cap || (expected != null && expected != len)) null
                else FileInputStream(tmp).use { input -> readCapped(input, cap) }
            }
        } finally {
            try { tmp.delete() } catch (t: Throwable) { }
        }
    }

    fun writeText(path: String, text: String): Boolean = writeBytes(path, text.toByteArray(Charsets.UTF_8))

    /** Blocking. Replaces the file with exactly these bytes: temp + fsync + rename, else the helper, else the shell. */
    fun writeBytes(path: String, bytes: ByteArray): Boolean {
        val f = File(path)
        if (!f.isDirectory && !isRestricted(path)) {
            val parent = f.parentFile
            if (parent != null) {
                val tmp = File(parent, ".${f.name}.unicorn-tmp")
                try {
                    FileOutputStream(tmp).use { out ->
                        out.write(bytes)
                        out.fd.sync()
                    }
                    if (tmp.renameTo(f)) return true
                } catch (t: Throwable) {
                } finally {
                    try { if (tmp.exists()) tmp.delete() } catch (t: Throwable) { }
                }
            }
        }
        // The fast helper: a direct fd to a sibling temp file, synced, then renamed over the file.
        if (!f.isDirectory && PrivShell.available() && helperWrite(path, bytes)) return true
        // Fallback: write into our own external cache (always writable), then let the shell copy it over.
        return try {
            if (!PrivShell.available() || f.isDirectory) false else {
                val cacheDir = ownExternalCache() ?: return false
                cacheDir.mkdirs()
                val tmp = File(cacheDir, "write-" + System.currentTimeMillis() + ".tmp")
                try {
                    FileOutputStream(tmp).use { out ->
                        out.write(bytes)
                        out.fd.sync()
                    }
                    PrivShell.run("cp -- ${shq(tmp.absolutePath)} ${shq(path)}").ok
                } finally {
                    try { tmp.delete() } catch (t: Throwable) { }
                }
            }
        } catch (t: Throwable) { false }
    }

    private fun helperWrite(path: String, bytes: ByteArray): Boolean {
        val tmp = joinPath(parentOf(path), ".${nameOf(path)}.unicorn-tmp")
        val pfd = FsClient.openWrite(tmp) ?: return false
        var ok = false
        try {
            FileOutputStream(pfd.fileDescriptor).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            try { pfd.close() } catch (t: Throwable) { }
            ok = FsClient.rename(tmp, path, true) == FsWire.OK
            return ok
        } catch (t: Throwable) {
            return false
        } finally {
            try { pfd.close() } catch (t: Throwable) { }
            if (!ok) FsClient.delete(tmp, OpCallbacks())
        }
    }

    /** ctx.externalCacheDir on the primary volume, derived from ownPackage (writeBytes has no Context). */
    private fun ownExternalCache(): File? {
        val pkg = ownPackage
        if (pkg.isEmpty()) return null
        return File(primaryRoot(), "Android/data/$pkg/cache")
    }
}
