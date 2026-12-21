package com.karthik.unicorn

import com.github.junrar.Archive
import com.github.junrar.exception.InitDeciphererFailedException
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsupportedRarV5Exception
import com.github.junrar.rarfile.FileHeader as RarHeader
import me.zhanghai.android.libarchive.Archive as Lib
import me.zhanghai.android.libarchive.ArchiveEntry as LibEntry
import me.zhanghai.android.libarchive.ArchiveException as LibException
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import net.lingala.zip4j.progress.ProgressMonitor
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Locale

/** Thrown when an archive needs a password. wrongPassword=false: a password is needed; true: the one given is wrong. */
class ArchivePasswordException(val wrongPassword: Boolean) : Exception()

/**
 * Reading and writing archives: zip/jar (zip4j), 7z (commons-compress), tar and its compressed
 * variants, plain gz/bz2/xz (one entry), rar 4 (junrar), and rar 5, disc images, cab, lzh, zst, deb, rpm and
 * the like (libarchive, native). All functions are blocking.
 */
object Archives {
    private val EXTS = setOf("zip", "jar", "7z", "rar", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz")
    /** One file squeezed on its own, or a tar inside. */
    private val SQUEEZED = setOf("zst", "lz4", "lzma", "lz", "z")
    private val SUFFIXES = listOf(
        ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tar.lz4", ".tar.lzma", ".tar.lz", ".tar.z", ".tgz", ".tbz2", ".txz", ".tzst", ".tlz", ".tar",
        ".zip", ".jar", ".7z", ".rar", ".gz", ".bz2", ".xz", ".zst", ".lz4", ".lzma", ".lz", ".z",
    )
    private const val BUF = 64 * 1024

    private enum class Fmt { ZIP, SEVEN_Z, RAR, TAR, TGZ, TBZ2, TXZ, GZ, BZ2, XZ, OTHER, NONE }

    /** One raw entry as a format reports it, after path normalisation. skip = link, unsafe path or special file. */
    private class Raw(
        val path: String,
        val isDir: Boolean,
        val size: Long,
        val modified: Long,
        val skip: Boolean,
        val encrypted: Boolean,
    ) {
        val name: String get() = path.substringAfterLast('/')
    }

    /** Stops a running extraction (cancel). */
    private class Stop : IOException("Cancelled")

    /** Stops a password probe after the first decrypted byte. */
    private class Enough : IOException("Enough")

    fun isArchive(name: String): Boolean = extOf(name) in EXTS || extOf(name) in MORE_ARCHIVES

    /** "photos.tar.gz" -> "photos". Never empty. */
    fun baseName(name: String): String {
        val low = name.lowercase(Locale.ROOT)
        for (s in SUFFIXES) {
            if (low.endsWith(s) && name.length > s.length) return name.substring(0, name.length - s.length)
        }
        val b = splitName(name).first
        return if (b.isEmpty()) "archive" else b
    }

    private fun fmtOf(name: String): Fmt {
        val low = name.lowercase(Locale.ROOT)
        return when {
            low.endsWith(".tar.gz") || low.endsWith(".tgz") -> Fmt.TGZ
            low.endsWith(".tar.bz2") || low.endsWith(".tbz2") -> Fmt.TBZ2
            low.endsWith(".tar.xz") || low.endsWith(".txz") -> Fmt.TXZ
            low.endsWith(".tar") -> Fmt.TAR
            low.endsWith(".gz") -> Fmt.GZ
            low.endsWith(".bz2") -> Fmt.BZ2
            low.endsWith(".xz") -> Fmt.XZ
            low.endsWith(".zip") || low.endsWith(".jar") || low.endsWith(".apk") ||
                low.endsWith(".apks") || low.endsWith(".xapk") || low.endsWith(".apkm") -> Fmt.ZIP
            low.endsWith(".7z") -> Fmt.SEVEN_Z
            low.endsWith(".rar") -> Fmt.RAR
            extOf(low) in MORE_ARCHIVES -> Fmt.OTHER
            else -> Fmt.NONE
        }
    }

    /** '/' separators, no leading/trailing slash, no "." segments. Null when the path tries to climb out (".."). */
    private fun norm(raw: String?): String? {
        if (raw == null) return null
        val parts = raw.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun raw(name: String?, isDir: Boolean, size: Long, modified: Long, link: Boolean, encrypted: Boolean): Raw {
        val p = norm(name)
        return Raw(p ?: "", isDir, size, modified, link || p == null || p.isEmpty(), encrypted)
    }

    // ---------------------------------------------------------------- public API

    fun isEncrypted(path: String): Boolean = try {
        val f = File(path)
        when (fmtOf(f.name)) {
            Fmt.ZIP -> ZipFile(f).use { it.isEncrypted }
            Fmt.SEVEN_Z -> sevenNeedsPassword(f)
            Fmt.RAR -> {
                if (isRar5(f)) false else if (rarHeadersEncrypted(f)) true else {
                    val a = Archive(f)
                    try { a.isPasswordProtected } finally { try { a.close() } catch (t: Throwable) { } }
                }
            }
            else -> false
        }
    } catch (t: Throwable) { false }

    /**
     * Every entry, with missing parent folders added so each folder appears exactly once.
     * Throws ArchivePasswordException when a password is needed or wrong, IOException otherwise.
     */
    fun list(path: String, password: CharArray?): List<ArchiveEntry> {
        val f = File(path)
        if (!f.isFile) throw IOException("Archive not found")
        val raws = ArrayList<Raw>()
        var probed = false
        try {
            walk(f, password) { r, write ->
                raws.add(r)
                if (!probed && r.encrypted && !r.isDir && !r.skip && r.size != 0L) {
                    probed = true
                    if (password == null) throw ArchivePasswordException(false)
                    try { write(ProbeOut()) } catch (e: Enough) { }
                }
                true
            }
        } catch (e: ArchivePasswordException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (t: Throwable) {
            throw IOException(t.message ?: "Could not read this archive", t)
        }
        return buildEntries(raws)
    }

    /** Extracts everything into destDir. Returns the number of files written. Throws like list. */
    fun extractAll(path: String, destDir: String, password: CharArray?, cb: OpCallbacks): Int {
        val root = prepareDir(destDir)
        return extractCore(File(path), password, cb, false) { r -> safeTarget(root, r.path) }
    }

    /**
     * Extracts one entry (a file, or a folder with everything inside it) into destDir, keeping
     * its own name: "docs/a" becomes destDir/a/... Returns the number of files written. Throws like list.
     */
    fun extractSubtree(path: String, entryPath: String, destDir: String, password: CharArray?, cb: OpCallbacks): Int {
        val root = prepareDir(destDir)
        val prefix = norm(entryPath) ?: throw IOException("Invalid entry")
        if (prefix.isEmpty()) return extractAll(path, destDir, password, cb)
        val top = prefix.substringAfterLast('/')
        return extractCore(File(path), password, cb, false) { r ->
            when {
                r.path == prefix -> safeTarget(root, top)
                r.path.startsWith("$prefix/") -> safeTarget(root, top + r.path.substring(prefix.length))
                else -> null
            }
        }
    }

    /**
     * Extracts a single file entry to destFile. False when it was not found or could not be read.
     * Throws ArchivePasswordException when the entry needs a password (or the given one is wrong).
     */
    fun extractEntry(path: String, entryPath: String, destFile: String, password: CharArray?): Boolean =
        extractEntry(path, entryPath, destFile, password, OpCallbacks())

    /** extractEntry with progress and cancel. */
    fun extractEntry(path: String, entryPath: String, destFile: String, password: CharArray?, cb: OpCallbacks): Boolean {
        val want = norm(entryPath) ?: return false
        val out = File(destFile)
        return try {
            out.parentFile?.mkdirs()
            extractCore(File(path), password, cb, true) { r -> if (!r.isDir && r.path == want) out else null } > 0 && cb.isActive()
        } catch (e: ArchivePasswordException) {
            throw e
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Creates targetZip from files and folders. AES-256 encrypted when password != null.
     * Writes to a temp file next to the target first; the target is only replaced on success.
     */
    fun createZip(sources: List<String>, targetZip: String, password: CharArray?, cb: OpCallbacks): Boolean {
        val target = File(targetZip)
        val dir = target.absoluteFile.parentFile ?: return false
        val tmp = File(dir, "." + target.name + ".part" + System.currentTimeMillis())
        var ok = false
        try {
            if (!dir.isDirectory && !dir.mkdirs()) return false
            val params = ZipParameters()
            params.compressionMethod = CompressionMethod.DEFLATE
            if (password != null && password.isNotEmpty()) {
                params.isEncryptFiles = true
                params.encryptionMethod = EncryptionMethod.AES
                params.aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
            }
            val zf = ZipFile(tmp, if (password != null && password.isNotEmpty()) password else null)
            try {
                zf.setRunInThread(true)
                val pm = zf.progressMonitor
                for (s in sources) {
                    if (!cb.isActive()) break
                    val src = File(s)
                    if (isLink(src)) continue
                    when {
                        src.isDirectory -> zf.addFolder(src, params)
                        src.isFile -> zf.addFile(src, params)
                        else -> continue
                    }
                    waitFor(pm, cb)
                    if (pm.result == ProgressMonitor.Result.CANCELLED || !cb.isActive()) break
                    if (pm.result == ProgressMonitor.Result.ERROR) {
                        val ex = pm.exception
                        throw if (ex != null) ex else IOException("Could not add " + src.name)
                    }
                }
            } finally {
                try { zf.close() } catch (t: Throwable) { }
            }
            if (!cb.isActive() || !tmp.isFile) return false
            if (target.exists() && !target.delete()) return false
            ok = tmp.renameTo(target)
            if (!ok) {
                tmp.copyTo(target, overwrite = true)
                ok = true
            }
            return ok
        } catch (t: Throwable) {
            return false
        } finally {
            if (tmp.exists()) tmp.delete()
            if (!ok && !cb.isActive() && target.exists() && target.length() == 0L) target.delete()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun isLink(f: File): Boolean = try { Files.isSymbolicLink(f.toPath()) } catch (t: Throwable) { false }

    /** Waits for an async zip4j task, feeding progress and honouring cancel. */
    private fun waitFor(pm: ProgressMonitor, cb: OpCallbacks) {
        var last = 0L
        var lastName = ""
        while (pm.state == ProgressMonitor.State.BUSY) {
            if (!cb.isActive()) pm.setCancelAllTasks(true)
            val done = pm.workCompleted
            val fn: String? = pm.fileName
            if (fn != null) lastName = nameOf(fn)
            if (done > last) { cb.onProgress(lastName, done - last); last = done }
            try { Thread.sleep(80) } catch (e: InterruptedException) { pm.setCancelAllTasks(true) }
        }
        val done = pm.workCompleted
        if (done > last) cb.onProgress(lastName, done - last)
    }

    private fun prepareDir(destDir: String): File {
        val d = File(destDir)
        if (!d.isDirectory && !d.mkdirs()) throw IOException("Cannot create folder " + d.name)
        return d.canonicalFile
    }

    /** The output file for rel inside root, or null when it would land outside root (zip slip). */
    private fun safeTarget(root: File, rel: String): File? {
        if (rel.isEmpty()) return null
        val c = try { File(root, rel).canonicalFile } catch (e: IOException) { return null }
        return if (c.path.startsWith(root.path + File.separator)) c else null
    }

    private fun buildEntries(raws: List<Raw>): List<ArchiveEntry> {
        val map = LinkedHashMap<String, ArchiveEntry>()
        for (r in raws) {
            if (r.skip) continue
            var idx = r.path.indexOf('/')
            while (idx > 0) {
                val p = r.path.substring(0, idx)
                if (!map.containsKey(p)) map[p] = ArchiveEntry(p, p.substringAfterLast('/'), true, 0, 0)
                idx = r.path.indexOf('/', idx + 1)
            }
            val existing = map[r.path]
            if (existing == null) {
                map[r.path] = ArchiveEntry(r.path, r.name, r.isDir, if (r.isDir) 0 else r.size, r.modified)
            } else if (existing.isDir && r.isDir && existing.modified == 0L) {
                map[r.path] = ArchiveEntry(r.path, r.name, true, 0, r.modified)
            }
        }
        return map.values.toList()
    }

    /** Output stream that counts bytes into cb and stops when cb is no longer active. */
    private class ProgressOut(private val out: OutputStream, private val name: String, private val cb: OpCallbacks) : OutputStream() {
        private var pending = 0L
        private fun ensureActive() { if (!cb.isActive()) throw Stop() }
        private fun add(n: Long) {
            pending += n
            if (pending >= 256 * 1024) { cb.onProgress(name, pending); pending = 0 }
        }
        override fun write(b: Int) { ensureActive(); out.write(b); add(1) }
        override fun write(b: ByteArray, off: Int, len: Int) { ensureActive(); out.write(b, off, len); add(len.toLong()) }
        override fun flush() { out.flush() }
        override fun close() { out.close() }
        fun finish() {
            out.flush()
            if (pending > 0) cb.onProgress(name, pending)
            pending = 0
        }
    }

    /** Swallows output and stops after the first byte (used to test a password). */
    private class ProbeOut : OutputStream() {
        override fun write(b: Int) { throw Enough() }
        override fun write(b: ByteArray, off: Int, len: Int) { if (len > 0) throw Enough() }
    }

    /** Runs a walk and writes the entries `target` maps to a file. Returns files written. */
    private fun extractCore(f: File, password: CharArray?, cb: OpCallbacks, stopAfterFirst: Boolean, target: (Raw) -> File?): Int {
        if (!f.isFile) throw IOException("Archive not found")
        var count = 0
        try {
            walk(f, password) { r, write ->
                if (!cb.isActive()) return@walk false
                if (r.skip) return@walk true
                val out = target(r) ?: return@walk true
                if (r.isDir) {
                    out.mkdirs()
                    if (r.modified > 0) out.setLastModified(r.modified)
                    return@walk true
                }
                out.parentFile?.mkdirs()
                if (out.isDirectory) return@walk true
                var done = false
                try {
                    FileOutputStream(out).use { fos ->
                        val po = ProgressOut(BufferedOutputStream(fos, BUF), r.name, cb)
                        write(po)
                        po.finish()
                    }
                    done = true
                } finally {
                    if (!done) out.delete()
                }
                if (r.modified > 0) out.setLastModified(r.modified)
                count++
                !stopAfterFirst
            }
        } catch (t: Throwable) {
            if (!cb.isActive() || t is Stop) return count
            if (t is ArchivePasswordException || t is IOException) throw t
            throw IOException(t.message ?: "Could not read this archive", t)
        }
        return count
    }

    /** Calls onEntry for every entry in archive order. write(out) copies the entry's bytes; valid only during the call. Return false to stop. */
    private fun walk(f: File, password: CharArray?, onEntry: (Raw, (OutputStream) -> Unit) -> Boolean) {
        when (fmtOf(f.name)) {
            Fmt.ZIP -> walkZip(f, password, onEntry)
            Fmt.SEVEN_Z -> walk7z(f, password, onEntry)
            Fmt.RAR -> if (isRar5(f)) walkNative(f, onEntry) else walkRar(f, password, onEntry)
            Fmt.OTHER -> walkNative(f, onEntry)
            Fmt.TAR -> walkStream(f, Fmt.TAR, true, onEntry)
            Fmt.TGZ -> walkStream(f, Fmt.GZ, true, onEntry)
            Fmt.TBZ2 -> walkStream(f, Fmt.BZ2, true, onEntry)
            Fmt.TXZ -> walkStream(f, Fmt.XZ, true, onEntry)
            Fmt.GZ, Fmt.BZ2, Fmt.XZ -> walkStream(f, fmtOf(f.name), false, onEntry)
            Fmt.NONE -> throw IOException("Unsupported archive type")
        }
    }

    // ---- zip / jar (zip4j)

    private fun zipIsLink(h: FileHeader): Boolean = try {
        val a = h.externalFileAttributes
        if (a == null || a.size < 4 || (h.versionMadeBy shr 8) != 3) false
        else {
            val mode = ((a[3].toInt() and 0xff) shl 8) or (a[2].toInt() and 0xff)
            (mode and 0xF000) == 0xA000
        }
    } catch (t: Throwable) { false }

    private fun mapZip(e: Throwable, password: CharArray?, encrypted: Boolean): Throwable {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth < 8) {
            if (c is Stop || c is Enough) return c
            if (c is ZipException) {
                if (c.type == ZipException.Type.WRONG_PASSWORD) return ArchivePasswordException(password != null)
                if (c.type == ZipException.Type.CHECKSUM_MISMATCH && encrypted && password != null) return ArchivePasswordException(true)
            }
            c = c.cause
            depth++
        }
        return if (e is IOException) e else IOException(e.message ?: "Could not read this zip file", e)
    }

    private fun walkZip(f: File, password: CharArray?, onEntry: (Raw, (OutputStream) -> Unit) -> Boolean) {
        if (!f.isFile) throw IOException("The file is missing")
        if (f.length() == 0L) throw IOException("The file is empty")
        val zf = ZipFile(f, password)
        zf.use {
            // zip4j lists no entries (and throws nothing) for a file that is not a zip at all,
            // so a damaged archive would open as an empty one. Say it is damaged instead.
            val valid = try { zf.isValidZipFile } catch (t: Throwable) { false }
            if (!valid) throw IOException("This archive is damaged or is not a zip file")
            val headers = try { zf.fileHeaders } catch (e: ZipException) {
                throw IOException("Not a valid zip file", e)
            }
            for (h in headers) {
                val r = raw(h.fileName, h.isDirectory, h.uncompressedSize, h.lastModifiedTimeEpoch, zipIsLink(h), h.isEncrypted)
                val go = onEntry(r) { os ->
                    if (h.isEncrypted && password == null) throw ArchivePasswordException(false)
                    try {
                        zf.getInputStream(h).use { ins -> ins.copyTo(os, BUF) }
                    } catch (e: Stop) {
                        throw e
                    } catch (e: Enough) {
                        throw e
                    } catch (e: IOException) {
                        throw mapZip(e, password, h.isEncrypted)
                    }
                }
                if (!go) break
            }
        }
    }

    // ---- 7z (commons-compress)

    private fun isAes(e: SevenZArchiveEntry): Boolean = try {
        val m = e.contentMethods
        m != null && m.any { it.method == SevenZMethod.AES256SHA256 }
    } catch (t: Throwable) { false }

    private fun sevenIsLink(e: SevenZArchiveEntry): Boolean = try {
        if (!e.hasWindowsAttributes) false
        else {
            val a = e.windowsAttributes
            ((a and 0x8000) != 0 && ((a ushr 16) and 0xF000) == 0xA000) || (a and 0x400) != 0
        }
    } catch (t: Throwable) { false }

    private fun open7z(f: File, password: CharArray?): SevenZFile {
        try {
            val b = SevenZFile.builder().setFile(f)
            if (password != null) b.setPassword(password)
            return b.get()
        } catch (e: PasswordRequiredException) {
            throw ArchivePasswordException(password != null)
        } catch (e: IOException) {
            throw map7z(e, f, password)
        } catch (e: RuntimeException) {
            throw map7z(e, f, password)
        }
    }

    /** True when the 7z needs a password: encrypted headers or any AES-encrypted entry. */
    private fun sevenNeedsPassword(f: File): Boolean {
        val sz = try {
            SevenZFile.builder().setFile(f).get()
        } catch (e: PasswordRequiredException) {
            return true
        } catch (t: Throwable) {
            return false
        }
        return try { sz.use { s -> s.entries.any { isAes(it) } } } catch (t: Throwable) { false }
    }

    private fun map7z(e: Throwable, f: File, password: CharArray?): Throwable {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth < 8) {
            if (c is Stop || c is Enough || c is ArchivePasswordException) return c
            if (c is PasswordRequiredException) return ArchivePasswordException(password != null)
            c = c.cause
            depth++
        }
        if (password != null && sevenNeedsPassword(f)) return ArchivePasswordException(true)
        return if (e is IOException) e else IOException(e.message ?: "Could not read this 7z file", e)
    }

    private fun walk7z(f: File, password: CharArray?, onEntry: (Raw, (OutputStream) -> Unit) -> Boolean) {
        val sz = open7z(f, password)
        sz.use {
            val buf = ByteArray(BUF)
            while (true) {
                val e: SevenZArchiveEntry = try { sz.nextEntry } catch (t: Exception) { throw map7z(t, f, password) } ?: break
                if (e.isAntiItem) continue
                val mod = try { if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0L } catch (t: Throwable) { 0L }
                val name = e.name ?: baseName(f.name)
                val r = raw(name, e.isDirectory, e.size, mod, sevenIsLink(e), isAes(e))
                val go = onEntry(r) { os ->
                    while (true) {
                        val n = try { sz.read(buf, 0, buf.size) } catch (t: Exception) { throw map7z(t, f, password) }
                        if (n < 0) break
                        if (n > 0) os.write(buf, 0, n)
                    }
                }
                if (!go) break
            }
        }
    }

    // ---- rar 5, disc images, cab, lzh, zst, deb and others (libarchive)

    /** RAR changed completely with version 5; the first eight bytes say which one a file is. */
    internal fun isRar5(f: File): Boolean = try {
        val head = ByteArray(8)
        RandomAccessFile(f, "r").use { it.readFully(head) }
        head.contentEquals(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00))
    } catch (t: Throwable) { false }

    private fun nativeProblem(e: Throwable): Throwable {
        if (e is Stop || e is Enough || e is ArchivePasswordException) return e
        if ((e.message ?: "").contains("ncrypt")) return IOException("This one is locked with a password in a way Unicorn can't open yet. It can open locked zip, 7z and older RAR files.")
        if (e is LibException) return IOException("The archive is damaged, or of a kind Unicorn doesn't know", e)
        return e
    }

    private fun walkNative(f: File, onEntry: (Raw, (OutputStream) -> Unit) -> Boolean) {
        val utf8 = Charsets.UTF_8
        val a: Long = try { Lib.readNew() } catch (t: Throwable) { throw IOException("This kind of archive can't be opened on this phone", t) }
        try {
            Lib.setCharset(a, utf8.name().toByteArray(utf8))
            Lib.readSupportFilterAll(a)
            Lib.readSupportFormatAll(a)
            // "notes.txt.zst" is one squeezed file, not a box of files.
            val single = extOf(f.name) in SQUEEZED
            if (single) Lib.readSupportFormatRaw(a)
            Lib.readOpenFileName(a, f.absolutePath.toByteArray(utf8), BUF.toLong())
            val buf = java.nio.ByteBuffer.allocateDirect(BUF)
            val chunk = ByteArray(BUF)
            while (true) {
                val e: Long = try { Lib.readNextHeader(a) } catch (w: LibException) {
                    // A name that can't be written in Unicode is a warning, not the end of the archive.
                    if (w.code == Lib.ERRNO_WARN || w.code == Lib.ERRNO_RETRY) continue else throw w
                }
                if (e == 0L) break
                val given: String = LibEntry.pathnameUtf8(e) ?: LibEntry.pathname(e)?.let { String(it, utf8) } ?: ""
                val name = if (single && Lib.format(a) == Lib.FORMAT_RAW) baseName(f.name) else given
                val type = LibEntry.filetype(e)
                val dir = type == LibEntry.AE_IFDIR
                val special = !dir && type != LibEntry.AE_IFREG && type != 0
                val locked = try { LibEntry.isEncrypted(e) } catch (t: Throwable) { false }
                val size = if (dir) 0L else if (LibEntry.sizeIsSet(e)) LibEntry.size(e) else -1L
                val at = if (LibEntry.mtimeIsSet(e)) LibEntry.mtime(e) * 1000L else 0L
                val go = onEntry(raw(name, dir, size, at, special, false)) { os ->
                    if (locked) throw nativeProblem(IOException("encrypted"))
                    while (true) {
                        buf.clear()
                        Lib.readData(a, buf)
                        buf.flip()
                        val n = buf.remaining()
                        if (n == 0) break
                        buf.get(chunk, 0, n)
                        os.write(chunk, 0, n)
                    }
                }
                if (!go) break
            }
        } catch (t: Throwable) {
            throw nativeProblem(t)
        } finally {
            try { Lib.free(a) } catch (t: Throwable) { }
        }
    }

    // ---- rar 4 (junrar)

    private fun openRar(f: File, password: CharArray?): Archive {
        val pw: String? = if (password == null) null else String(password)
        try {
            return Archive(f, pw)
        } catch (e: UnsupportedRarV5Exception) {
            throw IOException("This RAR file starts with something Unicorn doesn't know", e)
        } catch (e: RarException) {
            // Encrypted headers: no password -> junrar fails to build the decipherer; wrong one -> garbage headers.
            if (rarHeadersEncrypted(f)) throw ArchivePasswordException(password != null)
            throw IOException("Could not read this RAR file" + (e.message?.let { ": $it" } ?: ""), e)
        } catch (e: RuntimeException) {
            throw IOException("Could not read this RAR file", e)
        }
    }

    /** True when the RAR has encrypted headers (opening it without a password cannot build the decipherer). */
    private fun rarHeadersEncrypted(f: File): Boolean = try {
        val noPw: String? = null
        Archive(f, noPw).close()
        false
    } catch (e: InitDeciphererFailedException) {
        true
    } catch (t: Throwable) {
        false
    }

    /** Feeds zero-length writes to os so a skipped solid entry still honours cancel, but writes nothing. */
    private class DrainOut(private val os: OutputStream) : OutputStream() {
        private val none = ByteArray(0)
        override fun write(b: Int) { os.write(none, 0, 0) }
        override fun write(b: ByteArray, off: Int, len: Int) { os.write(b, off, 0) }
    }

    private fun mapRar(e: Throwable, password: CharArray?, encrypted: Boolean): Throwable {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth < 8) {
            if (c is Stop || c is Enough || c is ArchivePasswordException) return c
            c = c.cause
            depth++
        }
        // RAR 4 only verifies the password through the CRC at the end; a wrong key can also make the decoder fail earlier.
        if (encrypted) return ArchivePasswordException(password != null)
        return IOException("Could not read this RAR file" + (e.message?.let { ": $it" } ?: ""), e)
    }

    private fun walkRar(f: File, password: CharArray?, onEntry: (Raw, (OutputStream) -> Unit) -> Boolean) {
        val a = openRar(f, password)
        try {
            val headers: List<RarHeader> = a.fileHeaders
            val headersEncrypted = try { a.isEncrypted } catch (t: Throwable) { false }
            if (headersEncrypted && headers.isEmpty()) throw ArchivePasswordException(password != null)
            // Solid archives: an entry can only be decoded after the solid entries before it were decoded.
            val skipped = ArrayList<RarHeader>()
            for (h in headers) {
                if (!h.isDirectory && !h.isSolid) skipped.clear()
                val mod = try { h.getMTime()?.time ?: 0L } catch (t: Throwable) { 0L }
                val r = raw(h.fileName, h.isDirectory, h.fullUnpackSize, mod, false, h.isEncrypted)
                var used = false
                val go = onEntry(r) { os ->
                    used = true
                    if (h.isEncrypted && password == null) throw ArchivePasswordException(false)
                    try {
                        if (h.isSolid) for (p in skipped) a.extractFile(p, DrainOut(os))
                        skipped.clear()
                        a.extractFile(h, os)
                    } catch (e: RarException) {
                        throw mapRar(e, password, h.isEncrypted)
                    } catch (e: RuntimeException) {
                        throw mapRar(e, password, h.isEncrypted)
                    }
                }
                if (!used && !h.isDirectory) skipped.add(h)
                if (!go) break
            }
        } finally {
            try { a.close() } catch (t: Throwable) { }
        }
    }

    // ---- tar, tar.gz/bz2/xz, plain gz/bz2/xz (commons-compress)

    private fun decompressor(ins: InputStream, fmt: Fmt): InputStream = when (fmt) {
        Fmt.GZ -> GzipCompressorInputStream(ins)
        Fmt.BZ2 -> BZip2CompressorInputStream(ins)
        Fmt.XZ -> XZCompressorInputStream(ins)
        else -> ins
    }

    private fun looksLikeTar(b: BufferedInputStream): Boolean {
        b.mark(1024)
        val head = ByteArray(512)
        var n = 0
        while (n < 512) {
            val r = b.read(head, n, 512 - n)
            if (r < 0) break
            n += r
        }
        b.reset()
        return n >= 512 && TarArchiveInputStream.matches(head, n)
    }

    /** Uncompressed size of a gzip file from its trailer (mod 4 GiB), or -1. */
    private fun gzipSize(f: File): Long = try {
        RandomAccessFile(f, "r").use { raf ->
            if (raf.length() < 18) -1L else {
                raf.seek(raf.length() - 4)
                val b0 = raf.read().toLong()
                val b1 = raf.read().toLong()
                val b2 = raf.read().toLong()
                val b3 = raf.read().toLong()
                b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
            }
        }
    } catch (t: Throwable) { -1L }

    private fun walkStream(f: File, compression: Fmt, forceTar: Boolean, onEntry: (Raw, (OutputStream) -> Unit) -> Boolean) {
        FileInputStream(f).use { fis ->
            val dec = try { decompressor(BufferedInputStream(fis, BUF), compression) } catch (e: IOException) {
                throw IOException("The file is damaged or not a " + compression.name.lowercase(Locale.ROOT) + " file", e)
            }
            // Closing b closes the decompressor too (GzipCompressorInputStream ends its native Inflater).
            BufferedInputStream(dec, BUF).use { b -> walkDecoded(f, b, compression, forceTar, onEntry) }
        }
    }

    private fun walkDecoded(f: File, b: BufferedInputStream, compression: Fmt, forceTar: Boolean, onEntry: (Raw, (OutputStream) -> Unit) -> Boolean) {
        run {
            if (forceTar || looksLikeTar(b)) {
                val tin = TarArchiveInputStream(b)
                while (true) {
                    val e = tin.nextEntry ?: break
                    val special = e.isSymbolicLink || e.isLink || (!e.isFile && !e.isDirectory)
                    val mod = try { e.lastModifiedDate?.time ?: 0L } catch (t: Throwable) { 0L }
                    val r = raw(e.name, e.isDirectory, e.size, mod, special, false)
                    val go = onEntry(r) { os -> tin.copyTo(os, BUF) }
                    if (!go) break
                }
            } else {
                val size = if (compression == Fmt.GZ) gzipSize(f) else -1L
                val name = baseName(f.name)
                onEntry(raw(name, false, size, f.lastModified(), false, false)) { os -> b.copyTo(os, BUF) }
            }
        }
    }
}
