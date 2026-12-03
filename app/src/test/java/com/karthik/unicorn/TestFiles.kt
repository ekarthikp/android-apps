package com.karthik.unicorn

import java.io.File
import java.security.MessageDigest
import java.util.TreeMap

/** Small helpers shared by the engine tests: make files, read them back, snapshot a folder tree. */
object TestFiles {
    /** Writes UTF-8 text at dir/rel (parents created). modified > 0 sets the file time. */
    fun file(dir: File, rel: String, text: String, modified: Long = 0L): File {
        val f = File(dir, rel)
        f.parentFile?.mkdirs()
        f.writeText(text, Charsets.UTF_8)
        if (modified > 0L) f.setLastModified(modified)
        return f
    }

    fun bytesFile(dir: File, rel: String, bytes: ByteArray): File {
        val f = File(dir, rel)
        f.parentFile?.mkdirs()
        f.writeBytes(bytes)
        return f
    }

    fun folder(dir: File, rel: String): File {
        val d = File(dir, rel)
        d.mkdirs()
        return d
    }

    fun read(f: File): String = f.readText(Charsets.UTF_8)

    /** Deterministic bytes that are not all the same value. */
    fun pattern(size: Int): ByteArray = ByteArray(size) { i -> ((i * 31 + 7) and 0xff).toByte() }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(f.readBytes()).joinToString("") { b -> "%02x".format(b.toInt() and 0xff) }
    }

    /** Relative path ('/' separators) -> "D" for a folder, "F:<sha-256>" for a file. The root itself is left out. */
    fun snapshot(root: File): Map<String, String> {
        val out = TreeMap<String, String>()
        for (f in root.walkTopDown()) {
            if (f == root) continue
            val rel = f.relativeTo(root).path.replace(File.separatorChar, '/')
            out[rel] = if (f.isDirectory) "D" else "F:" + sha256(f)
        }
        return out
    }

    /** Sorted names directly inside dir. */
    fun names(dir: File): List<String> = (dir.list() ?: emptyArray<String>()).sorted()

    /** True when no temp file of a copy or write is left anywhere below dir. */
    fun noTempFiles(dir: File): Boolean =
        dir.walkTopDown().none { f -> f.name.endsWith(".unicorn-part") || f.name.endsWith(".unicorn-tmp") }
}
