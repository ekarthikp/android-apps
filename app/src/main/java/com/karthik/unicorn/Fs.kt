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
            shellList(path)
        } else {
            val arr = try { File(path).listFiles() } catch (t: Throwable) { null }
            if (arr == null) {
                if (PrivShell.available()) shellList(path)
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
            val r = PrivShell.run("stat -L -c '%F|%s|%Y|%n' -- ${shq(path)} 2>/dev/null")
            if (r.ok) r.out.split('\n').firstNotNullOfOrNull { parseStat(it, parentOf(path), path) } else null
        } else null
    } catch (t: Throwable) { null }

    /** True when the shell should be asked about paths in this folder (java.io cannot see inside it). */
    private fun shellSees(dir: String): Boolean = try {
        PrivShell.available() && (isRestricted(dir) || File(dir).listFiles() == null)
    } catch (t: Throwable) { false }

    fun exists(path: String): Boolean = try {
        if (File(path).exists()) true
        else if (shellSees(parentOf(path))) PrivShell.run("[ -e ${shq(path)} ] || [ -L ${shq(path)} ]").ok
        else false
    } catch (t: Throwable) { false }

    private fun isSymlink(f: File): Boolean = try { Files.isSymbolicLink(f.toPath()) } catch (t: Throwable) { false }

    // ---------------------------------------------------------------- sizes

    fun totalSize(items: List<FileItem>, isActive: () -> Boolean): Long {
        var sum = 0L
        for (item in items) {
            if (!isActive()) break
            try {
                if (!item.isDir) { sum += item.size; continue }
                val f = File(item.path)
                if (item.viaShell || f.listFiles() == null) {
                    if (PrivShell.available()) {
                        val r = PrivShell.run("du -s -k -- ${shq(item.path)} 2>/dev/null")
                        val k = r.out.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
                        if (k != null) sum += k * 1024L
                    }
                    continue
                }
                walk(f, isActive) { c -> if (!c.isDirectory) sum += c.length() }
            } catch (t: Throwable) { }
        }
        return sum
    }

    fun dirStats(path: String, isActive: () -> Boolean): DirStats = try {
        val root = File(path)
        if (root.listFiles() == null && PrivShell.available()) {
            val q = shq(path)
            val r = PrivShell.run(
                "find $q -mindepth 1 -type d 2>/dev/null | wc -l; find $q -mindepth 1 ! -type d 2>/dev/null | wc -l; du -s -k -- $q 2>/dev/null"
            )
            val lines = r.out.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            val folders = lines.getOrNull(0)?.toIntOrNull() ?: 0
            val files = lines.getOrNull(1)?.toIntOrNull() ?: 0
            val kb = lines.getOrNull(2)?.split(Regex("\\s+"))?.firstOrNull()?.toLongOrNull() ?: 0L
            DirStats(kb * 1024L, files, folders)
        } else {
            var bytes = 0L
            var files = 0
            var folders = 0
            walk(root, isActive) { c ->
                if (c.isDirectory) folders++ else { files++; bytes += c.length() }
            }
            DirStats(bytes, files, folders)
        }
    } catch (t: Throwable) { DirStats(0, 0, 0) }

    /** Iterative walk below `root` (root itself is not visited). Does not descend into symlinked folders. */
    private fun walk(root: File, isActive: () -> Boolean, visit: (File) -> Unit) {
        val stack = ArrayDeque<File>()
        stack.push(root)
        while (stack.isNotEmpty()) {
            if (!isActive()) return
            val dir = stack.pop()
            val kids = try { dir.listFiles() } catch (t: Throwable) { null } ?: continue
            for (c in kids) {
                try {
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
                return useShell && PrivShell.run("[ -e ${shq(p)} ] || [ -L ${shq(p)} ]").ok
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
        val useShell = src.viaShell || isRestricted(parentOf(target))
        if (useShell) return PrivShell.available() && shellCopy(src, target, replace, cb)
        val ok = try {
            val s = File(src.path)
            val t = File(target)
            if (replace && t.exists() && t.isDirectory != s.isDirectory) deleteJava(t, OpCallbacks())
            javaCopy(s, t, cb)
        } catch (e: Throwable) { false }
        if (ok) return true
        if (!cb.isActive()) return false
        return PrivShell.available() && shellCopy(src, target, replace, cb)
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
        return shellMove(src, target, replace, cb)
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
            PrivShell.available() && PrivShell.run("rm -rf -- ${shq(item.path)}").ok
        } else {
            val f = File(item.path)
            val ok = deleteJava(f, cb)
            when {
                ok -> true
                !cb.isActive() -> false
                PrivShell.available() -> PrivShell.run("rm -rf -- ${shq(item.path)}").ok
                else -> false
            }
        }
    } catch (t: Throwable) { false }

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

    fun rename(item: FileItem, newName: String): String? = try {
        if (!validName(newName)) null
        else if (newName == item.name) item.path
        else {
            val target = joinPath(item.parent, newName)
            val caseOnly = newName.equals(item.name, ignoreCase = true)
            if (!caseOnly && exists(target)) null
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
                    ok = if (caseOnly) {
                        val tmp = shq(joinPath(item.parent, ".${item.name}.unicorn-rename"))
                        PrivShell.run("mv -- ${shq(item.path)} $tmp && mv -- $tmp ${shq(target)}").ok
                    } else PrivShell.run("mv -- ${shq(item.path)} ${shq(target)}").ok
                }
                if (ok) target else null
            }
        }
    } catch (t: Throwable) { null }

    fun mkdir(parent: String, name: String): String? = try {
        if (!validName(name)) null
        else {
            val target = joinPath(parent, name)
            if (exists(target)) null
            else {
                val ok = (!isRestricted(target) && File(target).mkdir()) ||
                    (PrivShell.available() && PrivShell.run("mkdir -p -- ${shq(target)}").ok)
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
                val ok = javaOk || (PrivShell.available() && PrivShell.run("touch -- ${shq(target)}").ok)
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
        // stack entries: path, listed through the shell, depth
        val stack = ArrayDeque<Triple<String, Boolean, Int>>()
        stack.push(Triple(root, false, 0))
        try {
            while (stack.isNotEmpty() && hits < MAX_HITS) {
                if (!isActive()) break
                val (dir, viaShell, depth) = stack.pop()
                val kids: List<FileItem> = if (!viaShell) {
                    val arr = try { File(dir).listFiles() } catch (t: Throwable) { null }
                    when {
                        arr != null -> arr.map { toItem(it) }
                        PrivShell.available() && depth < 40 -> shellList(dir).items
                        else -> emptyList()
                    }
                } else if (depth < 40) shellList(dir).items else emptyList()
                for (k in kids) {
                    if (k.isDir && k.name == Trash.DIR_NAME) continue
                    if (!includeHidden && k.isHidden) continue
                    if (k.name.lowercase().contains(q)) {
                        batch.add(k)
                        hits++
                        if (hits >= MAX_HITS) break
                    }
                    if (k.isDir) {
                        if (k.viaShell) stack.push(Triple(k.path, true, depth + 1))
                        else if (!isSymlink(File(k.path))) stack.push(Triple(k.path, false, depth + 1))
                    }
                }
                if (batch.size >= 50 || (batch.isNotEmpty() && System.currentTimeMillis() - last >= 300)) flush()
            }
        } catch (t: Throwable) { }
        flush()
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
        } else null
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
                val d = shq(dest.absolutePath)
                val r = PrivShell.run("cp -- ${shq(item.path)} $d && { chmod 666 $d 2>/dev/null; true; }")
                if (r.ok && dest.exists()) dest.absolutePath else null
            }
        }
    } catch (t: Throwable) { null }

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
            val r = PrivShell.run("head -c $cap -- ${shq(path)}")
            if (r.ok) r.out else null
        } else null
    } catch (t: Throwable) { null }

    fun writeText(path: String, text: String): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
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

    /** ctx.externalCacheDir on the primary volume, derived from ownPackage (writeText has no Context). */
    private fun ownExternalCache(): File? {
        val pkg = ownPackage
        if (pkg.isEmpty()) return null
        return File(primaryRoot(), "Android/data/$pkg/cache")
    }
}
