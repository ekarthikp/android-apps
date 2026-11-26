package com.karthik.unicorn

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Record format and codes shared by the app and the fast helper process (UnicornFsService).
 * Pure Kotlin + java.io: the helper has no Application, so nothing here may touch app singletons.
 *
 * Batch layout (big-endian, DataOutputStream): u8 end(0|1), then records: u8 flags, i64 size, i64 mtimeMs, UTF name.
 */
object FsWire {
    /** Bump on ANY change to the three .aidl files or to the record format. */
    const val PROTOCOL = 1

    const val MODE_READ = 0
    const val MODE_WRITE = 1

    const val F_DIR = 1
    const val F_LINK = 2
    const val F_OTHER = 4

    const val OK = 0
    const val E_PERM = 1
    const val E_NOENT = 2
    const val E_IO = 5
    const val E_ACCES = 13
    const val E_EXIST = 17
    const val E_XDEV = 18
    const val E_NOTDIR = 20
    const val E_ISDIR = 21
    const val E_INVAL = 22
    const val E_CANCELED = 125

    /** Longest name/path writeUTF can carry. */
    private const val UTF_MAX = 65535

    data class Rec(val flags: Int, val size: Long, val mtimeMs: Long, val name: String)

    /** Length of s in the modified UTF-8 that DataOutputStream.writeUTF writes. */
    fun utfLength(s: String): Int {
        var n = 0
        for (c in s) {
            val v = c.code
            n += when {
                v in 1..0x7f -> 1
                v <= 0x7ff -> 2 // includes U+0000, which writeUTF encodes as 2 bytes
                else -> 3
            }
        }
        return n
    }

    /** Builds one batch of at most maxBytes (a single record bigger than that is still carried alone). */
    class Writer(maxBytes: Int) {
        private val limit = maxBytes.coerceAtLeast(64)
        private val buf = ByteArrayOutputStream(minOf(limit, 16 * 1024))
        private val out = DataOutputStream(buf)
        private var count = 0

        init { out.writeByte(0) }

        val records: Int get() = count

        /** False when the batch is full; the record was not added. A record whose name cannot be encoded is dropped (true). */
        fun add(r: Rec): Boolean {
            val len = utfLength(r.name)
            if (len > UTF_MAX) return true
            if (count > 0 && buf.size() + 4 + 17 + len > limit) return false
            out.writeByte(r.flags and 0xff)
            out.writeLong(r.size)
            out.writeLong(r.mtimeMs)
            out.writeUTF(r.name)
            count++
            return true
        }

        fun finish(end: Boolean): ByteArray {
            out.flush()
            val b = buf.toByteArray()
            b[0] = if (end) 1 else 0
            return b
        }
    }

    /** Decodes a batch. Null, empty or malformed input counts as the end, so a reader loop always stops. */
    fun read(batch: ByteArray?): Pair<List<Rec>, Boolean> {
        if (batch == null || batch.isEmpty()) return emptyList<Rec>() to true
        val list = ArrayList<Rec>()
        var end = batch[0].toInt() == 1
        try {
            val input = DataInputStream(ByteArrayInputStream(batch, 1, batch.size - 1))
            while (input.available() > 0) {
                val flags = input.readUnsignedByte()
                val size = input.readLong()
                val mtime = input.readLong()
                val name = input.readUTF()
                list.add(Rec(flags, size, mtime, name))
            }
        } catch (t: Throwable) {
            end = true
        }
        return list to end
    }

    /** dir != null: path = joinPath(dir, r.name); else r.name is a full path. Always viaShell = true. */
    fun toItem(r: Rec, dir: String?): FileItem {
        val path = if (dir != null) joinPath(dir, r.name) else r.name
        val isDir = (r.flags and F_DIR) != 0
        return FileItem(path, nameOf(path), isDir, if (isDir) 0L else r.size, r.mtimeMs, viaShell = true)
    }
}
