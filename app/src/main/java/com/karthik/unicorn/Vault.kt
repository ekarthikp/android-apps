package com.karthik.unicorn

import android.app.KeyguardManager
import android.content.Context
import android.content.DialogInterface
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.Environment
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.KeyStore
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One file stored in the vault. name may contain '/' for files that came from an imported folder. */
data class VaultEntry(val id: String, val name: String, val size: Long, val added: Long, val folder: String)

/** Result of a PIN unlock try. waitMs > 0: too many wrong tries, wait this long. */
data class PinResult(val ok: Boolean, val waitMs: Long = 0)

/**
 * The encrypted vault. Two slots on disk, "a" and "b", look identical: each has a meta file
 * (salt + wrapped master key), an encrypted index and one encrypted blob per file. Slot a is the
 * vault created first; slot b holds the second (decoy) vault, or random filler when there is none.
 * The master key lives only in memory while unlocked.
 */
object Vault {
    private const val INDEX_MAGIC = 0x55564958 // "UVIX"
    private const val INDEX_VERSION = 1
    private const val FLAG_OTHER_SLOT = 1
    private const val FP_ALIAS = "unicorn_vault_fp"

    private val stateLock = Any()
    private val ioLock = Any()
    @Volatile private var masterKey: ByteArray? = null
    @Volatile private var openSlot: String? = null
    @Volatile private var generation = 0L
    @Volatile private var appCtx: Context? = null

    private class Session(val key: ByteArray, val slot: String, val gen: Long)
    private class Index(var flags: Int, val entries: MutableList<VaultEntry>)

    // ---------------------------------------------------------------- paths

    private fun remember(ctx: Context) {
        if (appCtx == null) appCtx = ctx.applicationContext
    }

    private fun root(ctx: Context): File = File(ctx.filesDir, "vault")
    private fun slotDir(ctx: Context, slot: String): File = File(root(ctx), slot)
    private fun metaFile(ctx: Context, slot: String): File = File(slotDir(ctx, slot), "meta")
    /** The previous meta while a meta is being replaced; removed once the new one was read back and verified. */
    private fun metaBakFile(ctx: Context, slot: String): File = File(slotDir(ctx, slot), "meta.bak")
    private fun indexFile(ctx: Context, slot: String): File = File(slotDir(ctx, slot), "index")
    private fun fpFile(ctx: Context, slot: String): File = File(slotDir(ctx, slot), "fp")
    private fun blobDir(ctx: Context, slot: String): File = File(slotDir(ctx, slot), "f")
    private fun tmpDir(ctx: Context): File = File(ctx.cacheDir, "vault_tmp")
    private fun other(slot: String): String = if (slot == "a") "b" else "a"

    private fun session(): Session? = synchronized(stateLock) {
        val k = masterKey ?: return null
        val s = openSlot ?: return null
        Session(k.copyOf(), s, generation)
    }

    private fun stillOpen(s: Session): Boolean = generation == s.gen && masterKey != null

    // ---------------------------------------------------------------- public state

    fun isSetUp(ctx: Context): Boolean {
        remember(ctx)
        // a meta that is missing while its meta.bak survives (crash inside writeAtomic's fallback) still counts:
        // otherwise the setup screen would show and setUp would overwrite slot a
        return (metaFile(ctx, "a").isFile || metaBakFile(ctx, "a").isFile) &&
            (metaFile(ctx, "b").isFile || metaBakFile(ctx, "b").isFile)
    }

    val isUnlocked: Boolean get() = masterKey != null

    /** Forget keys, wipe decrypted temp files; safe to call any time, any thread. */
    fun lock() {
        synchronized(stateLock) {
            masterKey?.let { Arrays.fill(it, 0) }
            masterKey = null
            openSlot = null
            generation++
        }
        val c = appCtx ?: return
        try { tmpDir(c).deleteRecursively() } catch (t: Throwable) { }
    }

    private fun open(key: ByteArray, slot: String) {
        synchronized(stateLock) {
            masterKey?.let { Arrays.fill(it, 0) }
            masterKey = key
            openSlot = slot
            generation++
        }
    }

    // ---------------------------------------------------------------- disk helpers

    private fun writeAtomic(f: File, data: ByteArray) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        val fos = FileOutputStream(tmp)
        try {
            fos.write(data)
            fos.flush()
            try { fos.fd.sync() } catch (t: Throwable) { }
        } finally {
            fos.close()
        }
        if (!tmp.renameTo(f)) {
            f.delete()
            if (!tmp.renameTo(f)) {
                tmp.delete()
                throw IOException("Could not save vault data")
            }
        }
    }

    private fun encodeIndex(idx: Index): ByteArray {
        val bos = ByteArrayOutputStream()
        val out = DataOutputStream(bos)
        out.writeInt(INDEX_MAGIC)
        out.writeInt(INDEX_VERSION)
        out.writeInt(idx.flags)
        out.writeInt(idx.entries.size)
        for (e in idx.entries) {
            out.writeUTF(e.id)
            out.writeUTF(e.name)
            out.writeLong(e.size)
            out.writeLong(e.added)
            out.writeUTF(e.folder)
        }
        out.flush()
        return bos.toByteArray()
    }

    private fun decodeIndex(b: ByteArray): Index? = try {
        val inp = DataInputStream(ByteArrayInputStream(b))
        if (inp.readInt() != INDEX_MAGIC || inp.readInt() != INDEX_VERSION) null else {
            val flags = inp.readInt()
            val n = inp.readInt()
            val list = ArrayList<VaultEntry>(n.coerceIn(0, 100000))
            for (i in 0 until n) list.add(VaultEntry(inp.readUTF(), inp.readUTF(), inp.readLong(), inp.readLong(), inp.readUTF()))
            Index(flags, list)
        }
    } catch (e: Exception) {
        null
    }

    /** Null when the index cannot be decrypted: callers must then not write it back. */
    private fun readIndex(ctx: Context, slot: String, key: ByteArray): Index? {
        val f = indexFile(ctx, slot)
        if (!f.isFile) return null
        val plain = VaultCrypto.decryptBytes(key, f.readBytes()) ?: return null
        return decodeIndex(plain)
    }

    private fun writeIndex(ctx: Context, slot: String, key: ByteArray, idx: Index) {
        writeAtomic(indexFile(ctx, slot), VaultCrypto.encryptBytes(key, encodeIndex(idx)))
    }

    /** Random data shaped like an empty index, for an unused slot. */
    private fun fillerIndex(): ByteArray =
        VaultCrypto.encryptBytes(VaultCrypto.newMasterKey(), encodeIndex(Index(0, mutableListOf())))

    private fun createSlot(ctx: Context, slot: String, pin: CharArray, flags: Int): ByteArray {
        val dir = slotDir(ctx, slot)
        dir.mkdirs()
        blobDir(ctx, slot).mkdirs()
        val key = VaultCrypto.newMasterKey()
        writeIndex(ctx, slot, key, Index(flags, mutableListOf()))
        metaBakFile(ctx, slot).delete()
        writeAtomic(metaFile(ctx, slot), VaultCrypto.wrapMasterKey(key, pin))
        try { relabelOther(ctx, slot) } catch (t: Throwable) { }
        return key
    }

    private fun wipeSlot(ctx: Context, slot: String) {
        try { blobDir(ctx, slot).deleteRecursively() } catch (t: Throwable) { }
        fpFile(ctx, slot).delete()
        metaBakFile(ctx, slot).delete()
        blobDir(ctx, slot).mkdirs()
        writeAtomic(indexFile(ctx, slot), fillerIndex())
        writeAtomic(metaFile(ctx, slot), VaultCrypto.fillerMeta())
        try { relabelOther(ctx, slot) } catch (t: Throwable) { }
    }

    private class MetaHit(val u: VaultCrypto.Unwrapped, val bytes: ByteArray, val fromBackup: Boolean)

    /** Tries the slot's meta, then its backup (left by an interrupted replaceMeta). Never throws. Blocking. */
    private fun tryUnwrapMeta(ctx: Context, slot: String, pin: CharArray): MetaHit? {
        try {
            val f = metaFile(ctx, slot)
            if (f.isFile) {
                val b = f.readBytes()
                VaultCrypto.unwrapMeta(b, pin)?.let { return MetaHit(it, b, false) }
            }
        } catch (t: Throwable) { }
        try {
            val bak = metaBakFile(ctx, slot)
            if (bak.isFile) {
                val b = bak.readBytes()
                VaultCrypto.unwrapMeta(b, pin)?.let { return MetaHit(it, b, true) }
            }
        } catch (t: Throwable) { }
        return null
    }

    private fun tryUnwrap(ctx: Context, slot: String, pin: CharArray): ByteArray? = tryUnwrapMeta(ctx, slot, pin)?.u?.key

    /** After a successful PIN check: resolve a meta.bak left by an interrupted replacement. Call under ioLock. Never throws. */
    private fun settleBackup(ctx: Context, slot: String, hit: MetaHit) {
        try {
            val bak = metaBakFile(ctx, slot)
            if (hit.fromBackup) {
                // the backup is the meta that works with this PIN: put it back
                writeAtomic(metaFile(ctx, slot), hit.bytes)
                if (readBackEquals(metaFile(ctx, slot), hit.bytes)) bak.delete()
            } else if (bak.isFile) {
                // meta works with this PIN, so the leftover backup (possibly an older, weaker wrap) can go
                bak.delete()
            }
        } catch (t: Throwable) { }
    }

    private fun readBackEquals(f: File, data: ByteArray): Boolean = try { f.readBytes().contentEquals(data) } catch (t: Throwable) { false }

    /**
     * Replaces a slot's meta without ever leaving it unopenable. Call under ioLock.
     * 1. the current meta is copied to meta.bak (temp file, fsync, rename) and read back;
     * 2. the new meta is written the same way over meta;
     * 3. it is read back, compared and checked with `verify` (for a re-wrap: unwrapped with the PIN);
     * 4. only then is meta.bak removed. On any failure the old meta is put back. If even that fails,
     *    meta.bak stays and tryUnwrapMeta falls back to it.
     */
    private fun replaceMeta(ctx: Context, slot: String, newMeta: ByteArray, verify: (ByteArray) -> Boolean): Boolean {
        val f = metaFile(ctx, slot)
        val bak = metaBakFile(ctx, slot)
        // never overwrite a backup that may hold the only working wrap; callers settle it first
        if (bak.exists()) return false
        val old = try { f.readBytes() } catch (t: Throwable) { return false }
        try {
            writeAtomic(bak, old)
            if (!readBackEquals(bak, old)) { bak.delete(); return false }
        } catch (t: Throwable) {
            bak.delete()
            return false
        }
        var ok = false
        try {
            writeAtomic(f, newMeta)
            val back = f.readBytes()
            ok = back.contentEquals(newMeta) && verify(back)
        } catch (t: Throwable) {
            ok = false
        }
        if (ok) {
            bak.delete()
            return true
        }
        try {
            writeAtomic(f, old)
            if (readBackEquals(f, old)) bak.delete()
        } catch (t: Throwable) { }
        return false
    }

    /*
     * Why the other slot is relabelled (indistinguishability of slots a and b).
     *
     * Before 1.1 both meta files had the same size and the same visible header (version 1, 150,000), whether
     * slot b held a second vault or random filler. A migration changes the visible header of the slot that was
     * opened to version 2 / 600,000. If the other slot kept its 1.0 header, the pair would show one of these:
     *   - a new, b old: b could not be migrated together with a, so b is a real vault whose PIN was not
     *     entered since the update (filler would simply have been rewritten);
     *   - b new, a old: b was opened with a PIN, so a second vault exists.
     * Either state would reveal the second PIN, which is worse than 1.0. The PIN of the other slot is not
     * known here, so a real other vault cannot be re-wrapped now. Instead, in the same step, the other slot's
     * meta is relabelled if it is still a 1.0 meta: same salt, nonce and ciphertext under a version 2 /
     * 600,000 header (VaultCrypto.relabelLegacyMeta). This is applied to whatever the slot holds, real wrap or
     * filler, without knowing which, so it reveals nothing; and the 1.0 filler is random bytes under the same
     * header, so relabelled filler and relabelled real wrap stay indistinguishable. Afterwards both metas have
     * the same size (META_BYTES), the same layout and the same header values, and every new wrap, changed PIN,
     * new second vault and new filler is written as version 2 / 600,000 too, so this holds from then on.
     * A relabelled real slot opens through the 1.0 fallback in unwrapMeta and is then properly migrated.
     * Cost: a wrong PIN on a version 2 meta costs one 600,000 and one 150,000 derivation. A relabelled slot
     * has 1.0 strength until its owner opens it once, exactly as before the update.
     * meta.bak exists only while a replacement is in progress (or after a crash in one), in either slot.
     * File times: index and blob writes already showed when a slot was used; a migration adds one more meta
     * write at a time the owner opened that slot, the same kind of trace a PIN change always left.
     */
    /** Relabels the other slot's 1.0 meta (see above) and drops a backup it no longer needs. Call under ioLock. */
    private fun relabelOther(ctx: Context, slot: String) {
        val y = other(slot)
        val f = metaFile(ctx, y)
        if (!f.isFile) return
        val cur = f.readBytes()
        val bak = metaBakFile(ctx, y)
        if (bak.isFile) {
            // left by an interrupted relabel: safe to drop only when meta holds the same wrap
            val b = try { bak.readBytes() } catch (t: Throwable) { null }
            if (b != null && (b.contentEquals(cur) || VaultCrypto.relabelLegacyMeta(b)?.contentEquals(cur) == true)) bak.delete()
            else return
        }
        val relabelled = VaultCrypto.relabelLegacyMeta(cur) ?: return
        replaceMeta(ctx, y, relabelled) { back -> back.contentEquals(relabelled) }
    }

    /**
     * Brings the opened slot to the current KDF parameters, off the unlock path. Runs on its own thread:
     * derives the new wrap outside the lock, then under ioLock checks that the meta did not change meanwhile
     * (a PIN change), replaces it with replaceMeta (verified by unwrapping with the same PIN to the same
     * master key) and relabels the other slot in the same step. Files are not touched; only the wrap changes.
     * Takes ownership of `pin` and `key` (wiped at the end). Any failure leaves the old meta in place.
     */
    private fun upgradeInBackground(ctx: Context, slot: String, pin: CharArray, key: ByteArray, snapshot: ByteArray, legacy: Boolean) {
        val app = ctx.applicationContext ?: ctx
        val worker = Thread {
            try {
                val fresh = if (legacy) VaultCrypto.wrapMasterKey(key, pin) else null
                synchronized(ioLock) {
                    if (fresh != null) {
                        val cur = try { metaFile(app, slot).readBytes() } catch (e: Throwable) { null }
                        if (cur != null && cur.contentEquals(snapshot)) {
                            replaceMeta(app, slot, fresh) { back ->
                                val k = VaultCrypto.unwrapMasterKey(back, pin)
                                val same = k != null && k.contentEquals(key)
                                if (k != null) Arrays.fill(k, 0)
                                same
                            }
                        }
                    }
                    relabelOther(app, slot)
                }
            } catch (e: Throwable) {
            } finally {
                Arrays.fill(pin, '0')
                Arrays.fill(key, 0)
            }
        }
        worker.priority = Thread.MIN_PRIORITY
        worker.start()
    }

    /** Removes blobs that are not in the index and temp files left by an interrupted operation. */
    private fun cleanOrphans(ctx: Context, slot: String, key: ByteArray) {
        synchronized(ioLock) {
            val idx = readIndex(ctx, slot, key) ?: return
            val ids = idx.entries.map { it.id }.toHashSet()
            val files = blobDir(ctx, slot).listFiles() ?: return
            for (f in files) if (f.name !in ids) f.delete()
        }
    }

    // ---------------------------------------------------------------- PIN

    fun isValidPin(pin: CharArray): Boolean = pin.size in 4..16 && pin.all { it in '0'..'9' }

    private fun guard(ctx: Context) = ctx.getSharedPreferences("vault_guard", Context.MODE_PRIVATE)

    /** Milliseconds until the next PIN try is allowed. */
    fun lockoutRemaining(ctx: Context): Long {
        val sp = guard(ctx)
        val fails: Int = sp.getInt("fails", 0)
        val delay: Long = VaultCrypto.lockoutDelayMs(fails)
        if (delay == 0L) return 0L
        val at: Long = sp.getLong("failAt", 0L)
        val now: Long = System.currentTimeMillis()
        if (now < at) return delay // clock was moved back
        return (at + delay - now).coerceAtLeast(0L)
    }

    /** Creates the vault (slot a) and opens it. Blocking. */
    fun setUp(ctx: Context, pin: CharArray): Boolean {
        remember(ctx)
        if (!isValidPin(pin)) return false
        return try {
            synchronized(ioLock) {
                if (isSetUp(ctx)) return false
                root(ctx).mkdirs()
                val key = createSlot(ctx, "a", pin, 0)
                val b = slotDir(ctx, "b")
                b.mkdirs()
                File(b, "f").mkdirs()
                writeAtomic(indexFile(ctx, "b"), fillerIndex())
                writeAtomic(metaFile(ctx, "b"), VaultCrypto.fillerMeta())
                open(key, "a")
            }
            guard(ctx).edit().putInt("fails", 0).apply()
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** Tries the PIN on slot a, then slot b. Blocking (key derivation). */
    fun unlock(ctx: Context, pin: CharArray): PinResult {
        remember(ctx)
        synchronized(ioLock) {
            val wait = lockoutRemaining(ctx)
            if (wait > 0) return PinResult(false, wait)
            var slot = "a"
            var hit = tryUnwrapMeta(ctx, "a", pin)
            if (hit == null) {
                slot = "b"
                hit = tryUnwrapMeta(ctx, "b", pin)
            }
            val sp = guard(ctx)
            if (hit == null) {
                val fails = sp.getInt("fails", 0) + 1
                sp.edit().putInt("fails", fails).putLong("failAt", System.currentTimeMillis()).commit()
                return PinResult(false, VaultCrypto.lockoutDelayMs(fails))
            }
            val key = hit.u.key
            sp.edit().putInt("fails", 0).apply()
            val snapshot = hit.bytes
            settleBackup(ctx, slot, hit)
            try {
                val otherMeta = metaFile(ctx, other(slot))
                val otherOld = otherMeta.isFile && VaultCrypto.isLegacyMeta(otherMeta.readBytes())
                if (hit.u.legacy || otherOld || metaBakFile(ctx, other(slot)).isFile) {
                    upgradeInBackground(ctx, slot, pin.copyOf(), key.copyOf(), snapshot, hit.u.legacy)
                }
            } catch (t: Throwable) { }
            try { tmpDir(ctx).deleteRecursively() } catch (t: Throwable) { }
            try { cleanOrphans(ctx, slot, key) } catch (t: Throwable) { }
            open(key, slot)
            return PinResult(true)
        }
    }

    /** Re-wraps the master key of the open vault under a new PIN. Returns an error message or null. Blocking. */
    fun changePin(ctx: Context, current: CharArray, newPin: CharArray): String? {
        val s = session() ?: return "The vault is locked"
        try {
            if (!isValidPin(newPin)) return "Use at least 4 digits"
            synchronized(ioLock) {
                val hit = tryUnwrapMeta(ctx, s.slot, current) ?: return "The current PIN is wrong"
                val k = hit.u.key
                val same = k.contentEquals(s.key)
                Arrays.fill(k, 0)
                if (!same) return "The current PIN is wrong"
                settleBackup(ctx, s.slot, hit)
                val o = tryUnwrap(ctx, other(s.slot), newPin)
                if (o != null) { Arrays.fill(o, 0); return "Choose a different PIN" }
                val fresh = VaultCrypto.wrapMasterKey(s.key, newPin)
                val saved = replaceMeta(ctx, s.slot, fresh) { back ->
                    val k = VaultCrypto.unwrapMasterKey(back, newPin)
                    val ok = k != null && k.contentEquals(s.key)
                    if (k != null) Arrays.fill(k, 0)
                    ok
                }
                if (!saved) return "Could not change the PIN"
                try { relabelOther(ctx, s.slot) } catch (t: Throwable) { }
            }
            return null
        } catch (t: Throwable) {
            return "Could not change the PIN"
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    /** The second-PIN setting is only offered in the vault created first. */
    fun canManageSecondPin(): Boolean = openSlot == "a"

    /** Blocking. */
    fun hasSecondPin(ctx: Context): Boolean {
        val s = session() ?: return false
        return try {
            s.slot == "a" && ((readIndex(ctx, "a", s.key)?.flags ?: 0) and FLAG_OTHER_SLOT) != 0
        } catch (t: Throwable) {
            false
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    /** Creates (or replaces) the second vault opened by `pin`. Its old contents are erased. Error message or null. Blocking. */
    fun setSecondPin(ctx: Context, pin: CharArray): String? {
        val s = session() ?: return "The vault is locked"
        try {
            if (s.slot != "a") return "Not available here"
            if (!isValidPin(pin)) return "Use at least 4 digits"
            synchronized(ioLock) {
                val a = tryUnwrap(ctx, "a", pin)
                if (a != null) { Arrays.fill(a, 0); return "Choose a PIN different from your vault PIN" }
                val idx = readIndex(ctx, "a", s.key) ?: return "The vault index could not be read"
                wipeSlot(ctx, "b")
                val bk = createSlot(ctx, "b", pin, 0)
                Arrays.fill(bk, 0)
                idx.flags = idx.flags or FLAG_OTHER_SLOT
                writeIndex(ctx, "a", s.key, idx)
            }
            return null
        } catch (t: Throwable) {
            return "Could not set the second PIN"
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    /** Removes the second PIN and erases the files of the second vault. Error message or null. Blocking. */
    fun removeSecondPin(ctx: Context): String? {
        val s = session() ?: return "The vault is locked"
        try {
            if (s.slot != "a") return "Not available here"
            synchronized(ioLock) {
                val idx = readIndex(ctx, "a", s.key) ?: return "The vault index could not be read"
                wipeSlot(ctx, "b")
                idx.flags = idx.flags and FLAG_OTHER_SLOT.inv()
                writeIndex(ctx, "a", s.key, idx)
            }
            return null
        } catch (t: Throwable) {
            return "Could not remove the second PIN"
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    // ---------------------------------------------------------------- files

    /** Files in the open vault, newest first. Null when locked or the index cannot be read. Blocking. */
    fun entries(ctx: Context): List<VaultEntry>? {
        val s = session() ?: return null
        return try {
            synchronized(ioLock) { readIndex(ctx, s.slot, s.key)?.entries?.sortedByDescending { it.added } }
        } catch (t: Throwable) {
            null
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    private object NullOut : OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }

    /**
     * Encrypts each path into the open vault. Folders are walked; their files keep the relative path in
     * the name. The index is written after each file, and an original is deleted only after its blob was
     * verified and the index saved. Blocking; returns files stored.
     */
    fun importFiles(ctx: Context, paths: List<String>, deleteOriginals: Boolean, cb: OpCallbacks): Int {
        remember(ctx)
        val s = session() ?: return 0
        var stored = 0
        try {
            val own = ctx.filesDir.absolutePath
            val jobs = ArrayList<Triple<File, String, String>>() // file, stored name, original folder
            val roots = ArrayList<File>()
            for (p in paths) {
                val f = File(p)
                if (f.absolutePath.startsWith(own)) continue
                if (f.isDirectory) {
                    roots.add(f)
                    val base = f.parentFile?.absolutePath ?: "/"
                    for (x in f.walkTopDown()) {
                        if (x.isFile) jobs.add(Triple(x, x.absolutePath.removePrefix(base).trimStart('/'), base))
                    }
                } else if (f.isFile) {
                    jobs.add(Triple(f, f.name, f.parentFile?.absolutePath ?: "/"))
                }
            }
            val blobs = blobDir(ctx, s.slot)
            blobs.mkdirs()
            for ((src, name, folder) in jobs) {
                if (!cb.isActive() || !stillOpen(s)) break
                val id = VaultCrypto.newId()
                val blob = File(blobs, id)
                val tmp = File(blobs, "$id.tmp")
                try {
                    var ok: Boolean
                    val fos = FileOutputStream(tmp)
                    try {
                        val out = BufferedOutputStream(fos, 128 * 1024)
                        ok = BufferedInputStream(FileInputStream(src), 128 * 1024).use { inp ->
                            VaultCrypto.encryptStream(s.key, inp, out, { n -> cb.onProgress(name, n) }, { cb.isActive() && stillOpen(s) })
                        }
                        out.flush()
                        try { fos.fd.sync() } catch (t: Throwable) { }
                    } finally {
                        fos.close()
                    }
                    if (!ok) { tmp.delete(); break }
                    if (deleteOriginals) {
                        // read the blob back before the original goes away
                        BufferedInputStream(FileInputStream(tmp), 128 * 1024).use { VaultCrypto.decryptStream(s.key, it, NullOut) }
                    }
                    // rename under ioLock so cleanOrphans (on unlock) can never delete a blob before it is indexed
                    val saved = synchronized(ioLock) {
                        val idx = readIndex(ctx, s.slot, s.key)
                        if (idx == null || !tmp.renameTo(blob)) false else {
                            idx.entries.add(VaultEntry(id, name, src.length(), System.currentTimeMillis(), folder))
                            writeIndex(ctx, s.slot, s.key, idx)
                            true
                        }
                    }
                    if (!saved) { tmp.delete(); break }
                    stored++
                    if (deleteOriginals) src.delete()
                } catch (t: Throwable) {
                    tmp.delete()
                }
            }
            if (deleteOriginals) {
                for (r in roots) {
                    try {
                        for (d in r.walkBottomUp()) if (d.isDirectory && (d.list()?.isEmpty() == true)) d.delete()
                    } catch (t: Throwable) { }
                }
            }
        } catch (t: Throwable) {
        } finally {
            Arrays.fill(s.key, 0)
        }
        return stored
    }

    private fun decryptTo(ctx: Context, s: Session, e: VaultEntry, target: File, cb: OpCallbacks): Boolean {
        val blob = File(blobDir(ctx, s.slot), e.id)
        if (!blob.isFile) throw IOException("The encrypted file is missing")
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, "." + target.name + ".vaultpart")
        var ok = false
        try {
            val fos = FileOutputStream(part)
            try {
                val out = BufferedOutputStream(fos, 128 * 1024)
                ok = BufferedInputStream(FileInputStream(blob), 128 * 1024).use { inp ->
                    VaultCrypto.decryptStream(s.key, inp, out, { n -> cb.onProgress(e.name, n) }, { cb.isActive() && stillOpen(s) })
                }
                out.flush()
                try { fos.fd.sync() } catch (t: Throwable) { }
            } finally {
                fos.close()
            }
            if (!ok) return false
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IOException("Could not write " + target.name)
            return true
        } finally {
            if (!ok || part.exists()) part.delete()
        }
    }

    /** Decrypts to cacheDir/vault_tmp/<original name>. Returns the path, null when cancelled. Throws IOException with a message. Blocking. */
    fun openFile(ctx: Context, e: VaultEntry, cb: OpCallbacks): String? {
        remember(ctx)
        val s = session() ?: throw IOException("The vault is locked")
        try {
            val dir = tmpDir(ctx)
            dir.mkdirs()
            val target = File(dir, nameOf(e.name).ifEmpty { e.id })
            return if (decryptTo(ctx, s, e, target, cb)) target.absolutePath else null
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    /**
     * Decrypts back to the original folder when it still exists, else to <primary storage>/UnicornExplorer/FromVault.
     * The file stays in the vault. Returns the new path, null when cancelled. Throws IOException with a message. Blocking.
     */
    fun export(ctx: Context, e: VaultEntry, cb: OpCallbacks): String? {
        val s = session() ?: throw IOException("The vault is locked")
        try {
            val orig = File(e.folder)
            val dir = if (orig.isDirectory && orig.canWrite()) orig
            else File(Environment.getExternalStorageDirectory(), "UnicornExplorer/FromVault")
            var target = File(dir, e.name)
            target.parentFile?.mkdirs()
            if (target.exists()) {
                val parent = target.parentFile ?: dir
                val (base, ext) = splitName(target.name)
                var i = 1
                while (target.exists()) { target = File(parent, "$base ($i)$ext"); i++ }
            }
            return if (decryptTo(ctx, s, e, target, cb)) target.absolutePath else null
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    /** Removes files from the vault for good. Returns how many were removed. Blocking. */
    fun delete(ctx: Context, ids: Collection<String>): Int {
        val s = session() ?: return 0
        try {
            val gone = synchronized(ioLock) {
                val idx = readIndex(ctx, s.slot, s.key) ?: return 0
                val set = ids.toHashSet()
                val removed = idx.entries.filter { it.id in set }
                idx.entries.removeAll { it.id in set }
                writeIndex(ctx, s.slot, s.key, idx)
                removed
            }
            for (e in gone) File(blobDir(ctx, s.slot), e.id).delete()
            return gone.size
        } catch (t: Throwable) {
            return 0
        } finally {
            Arrays.fill(s.key, 0)
        }
    }

    // ---------------------------------------------------------------- fingerprint

    /** API 28+, a secure lock screen and enrolled biometrics. */
    fun fingerprintSupported(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        return try {
            val km = ctx.getSystemService(KeyguardManager::class.java)
            if (km == null || !km.isDeviceSecure) return false
            if (Build.VERSION.SDK_INT >= 30) {
                val bm = ctx.getSystemService(BiometricManager::class.java)
                bm != null && bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
            } else if (Build.VERSION.SDK_INT == 29) {
                val bm = ctx.getSystemService(BiometricManager::class.java)
                @Suppress("DEPRECATION")
                bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
            } else {
                ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
            }
        } catch (t: Throwable) {
            false
        }
    }

    /** Whether the locked screen should show the fingerprint button. */
    fun fingerprintUnlockOffered(ctx: Context): Boolean =
        fingerprintSupported(ctx) && (fpFile(ctx, "a").isFile || fpFile(ctx, "b").isFile)

    /** Fingerprint unlock is on for the open vault. */
    fun fingerprintEnabledHere(ctx: Context): Boolean {
        val slot = openSlot ?: return false
        return fpFile(ctx, slot).isFile
    }

    fun disableFingerprint(ctx: Context) {
        val slot = openSlot ?: return
        fpFile(ctx, slot).delete()
        if (!fpFile(ctx, other(slot)).isFile) deleteFpKey()
    }

    private fun deleteFpKey() {
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(FP_ALIAS)) ks.deleteEntry(FP_ALIAS)
        } catch (t: Throwable) { }
    }

    @RequiresApi(28)
    private fun newFpKey(): SecretKey {
        deleteFpKey()
        val spec = KeyGenParameterSpec.Builder(FP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(spec)
        return kg.generateKey()
    }

    @RequiresApi(28)
    private fun prompt(ctx: Context, title: String, cipher: Cipher, onResult: (Cipher?, String?) -> Unit) {
        val exec = ctx.mainExecutor
        val p = BiometricPrompt.Builder(ctx)
            .setTitle(title)
            .setNegativeButton("Use PIN", exec, DialogInterface.OnClickListener { _, _ -> onResult(null, null) })
            .build()
        p.authenticate(BiometricPrompt.CryptoObject(cipher), CancellationSignal(), exec, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val c = result.cryptoObject?.cipher
                if (c != null) onResult(c, null) else onResult(null, "Fingerprint did not unlock the key")
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val cancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED ||
                    errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                onResult(null, if (cancelled) null else errString.toString())
            }
        })
    }

    /**
     * Turns on fingerprint unlock for the open vault: shows the system prompt, then saves the master key
     * wrapped by a Keystore key. onDone runs on the main thread with an error message, or null on success.
     * Call from the main thread with an Activity context.
     */
    fun enableFingerprint(ctx: Context, onDone: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT < 28 || !fingerprintSupported(ctx)) { onDone("Fingerprint unlock is not available on this phone"); return }
        val slot = openSlot ?: run { onDone("The vault is locked"); return }
        try {
            // newFpKey() destroys the old Keystore key, so any earlier fingerprint setup stops working now
            fpFile(ctx, "a").delete()
            fpFile(ctx, "b").delete()
            val key = newFpKey()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key)
            prompt(ctx, "Turn on fingerprint unlock", c) { done, err ->
                if (done == null) { onDone(err ?: "Cancelled"); return@prompt }
                val s = session()
                if (s == null || s.slot != slot) { onDone("The vault is locked"); return@prompt }
                Thread {
                    val msg = try {
                        val iv = done.iv
                        val ct = done.doFinal(s.key)
                        fpFile(ctx, other(slot)).delete()
                        writeAtomic(fpFile(ctx, slot), byteArrayOf(iv.size.toByte()) + iv + ct)
                        null
                    } catch (t: Throwable) {
                        "Could not turn on fingerprint unlock"
                    } finally {
                        Arrays.fill(s.key, 0)
                    }
                    ctx.mainExecutor.execute { onDone(msg) }
                }.start()
            }
        } catch (t: Throwable) {
            onDone("Could not turn on fingerprint unlock. Make sure a fingerprint is enrolled.")
        }
    }

    /**
     * Unlocks the vault fingerprint unlock was turned on in. onDone runs on the main thread with
     * an error message, null on success, or "" when the user cancelled. Call from the main thread with an Activity context.
     */
    fun unlockWithFingerprint(ctx: Context, onDone: (String?) -> Unit) {
        remember(ctx)
        if (Build.VERSION.SDK_INT < 28) { onDone("Fingerprint unlock is not available on this phone"); return }
        val slot = if (fpFile(ctx, "a").isFile) "a" else if (fpFile(ctx, "b").isFile) "b" else null
        if (slot == null) { onDone("Fingerprint unlock is off"); return }
        try {
            val blob = fpFile(ctx, slot).readBytes()
            val ivLen = blob[0].toInt()
            if (ivLen <= 0 || blob.size < 1 + ivLen + 16) throw IOException("bad")
            val iv = blob.copyOfRange(1, 1 + ivLen)
            val ct = blob.copyOfRange(1 + ivLen, blob.size)
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            val key = ks.getKey(FP_ALIAS, null) as? SecretKey ?: throw KeyPermanentlyInvalidatedException()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            prompt(ctx, "Unlock vault", c) { done, err ->
                if (done == null) { onDone(err ?: ""); return@prompt }
                val mk = try { done.doFinal(ct) } catch (t: Throwable) { null }
                if (mk == null || mk.size != VaultCrypto.KEY_BYTES) { onDone("Fingerprint unlock failed. Use your PIN."); return@prompt }
                guard(ctx).edit().putInt("fails", 0).apply()
                open(mk, slot)
                onDone(null)
            }
        } catch (e: KeyPermanentlyInvalidatedException) {
            fpFile(ctx, "a").delete()
            fpFile(ctx, "b").delete()
            deleteFpKey()
            onDone("Fingerprints changed, so fingerprint unlock was turned off. Use your PIN.")
        } catch (t: Throwable) {
            onDone("Fingerprint unlock failed. Use your PIN.")
        }
    }
}
