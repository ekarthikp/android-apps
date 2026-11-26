package com.karthik.unicorn

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The vault file is damaged, truncated, reordered or was encrypted with another key. */
class VaultCorruptException(msg: String) : IOException(msg)

/**
 * Pure JVM crypto core of the vault (no Android imports, tested with tools/tests/VaultCryptoTest.kt).
 *
 * Wrapped master key ("meta"):  version(1) | iterations(4) | salt(16) | nonce(12) | AES-GCM(master key 32) + tag(16)
 *          AAD = version | iterations | salt. Every meta has exactly META_BYTES bytes.
 *          version 1 (app 1.0): PBKDF2 at 150,000 iterations (the iterations field is honoured).
 *          version 2 (app 1.1): PBKDF2 at the iterations in the field (600,000 for new wraps). A version 2 meta
 *          may also be a "relabelled" version 1 meta (see relabelLegacyMeta): same salt, nonce and ciphertext
 *          under a version 2 header, so slots that could not be migrated yet look like migrated ones on disk.
 *          Unwrapping a version 2 meta therefore tries its own parameters first, then the 1.0 parameters
 *          with the original 1.0 header as AAD.
 * Small blobs:                   version(1) | nonce(12) | AES-GCM(data) + tag(16)
 * Files:   header = magic "UNVF"(4) | version(1) | nonce prefix(4) | file salt(16)
 *          then chunks of AES-GCM(<= 64 KB) + tag(16). Chunk nonce = prefix(4) | chunk index(8).
 *          AAD = header | chunk index(8) | last flag(1), so tampering, reordering and truncation fail.
 *          Every file is encrypted under its own sub key HMAC-SHA256(master, "unicorn-vault-file" | salt),
 *          so the 4-byte random nonce prefix can never collide across files under the same key.
 */
object VaultCrypto {
    /** PBKDF2 iterations for new wraps (OWASP 2023 minimum for PBKDF2-HMAC-SHA256). */
    const val ITERATIONS = 600000
    /** Iterations of every meta written by app 1.0 (meta version 1). */
    const val LEGACY_ITERATIONS = 150000
    const val CHUNK = 64 * 1024
    const val KEY_BYTES = 32
    const val SALT_BYTES = 16
    private const val TAG_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val META_VERSION: Byte = 2
    private const val META_VERSION_LEGACY: Byte = 1
    private const val META_HEADER_BYTES = 1 + 4 + SALT_BYTES
    private const val BLOB_VERSION: Byte = 1
    private const val FILE_VERSION: Byte = 1
    private val FILE_MAGIC = byteArrayOf('U'.code.toByte(), 'N'.code.toByte(), 'V'.code.toByte(), 'F'.code.toByte())
    const val FILE_HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES
    /** Size of a wrapped master key blob; every slot meta file has exactly this size. */
    const val META_BYTES = 1 + 4 + SALT_BYTES + NONCE_BYTES + KEY_BYTES + TAG_BYTES

    private val rng = SecureRandom()

    fun randomBytes(n: Int): ByteArray {
        val b = ByteArray(n)
        rng.nextBytes(b)
        return b
    }

    fun newMasterKey(): ByteArray = randomBytes(KEY_BYTES)

    /** Random id for a blob file name (hex, 32 chars). */
    fun newId(): String = toHex(randomBytes(16))

    fun toHex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) {
            val v = x.toInt() and 0xff
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 15])
        }
        return sb.toString()
    }

    /** PBKDF2WithHmacSHA256, 256-bit key. */
    fun deriveKey(pin: CharArray, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin, salt, iterations, KEY_BYTES * 8)
        try {
            val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            return f.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** Wraps the master key under a key derived from the PIN with a fresh salt. Blocking (PBKDF2). */
    fun wrapMasterKey(master: ByteArray, pin: CharArray, iterations: Int = ITERATIONS): ByteArray {
        require(master.size == KEY_BYTES) { "master key must be 32 bytes" }
        val salt = randomBytes(SALT_BYTES)
        val kek = deriveKey(pin, salt, iterations)
        try {
            val nonce = randomBytes(NONCE_BYTES)
            val header = ByteBuffer.allocate(META_HEADER_BYTES).put(META_VERSION).putInt(iterations).put(salt).array()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            c.updateAAD(header)
            val ct = c.doFinal(master)
            return header + nonce + ct
        } finally {
            Arrays.fill(kek, 0)
        }
    }

    /** Result of unwrapping a meta. legacy: the wrap still uses the 1.0 parameters and should be migrated. */
    class Unwrapped(val key: ByteArray, val legacy: Boolean)

    /** Header (the AAD) of a version 1 meta with this salt, as app 1.0 wrote it. */
    private fun legacyHeader(salt: ByteArray): ByteArray =
        ByteBuffer.allocate(META_HEADER_BYTES).put(META_VERSION_LEGACY).putInt(LEGACY_ITERATIONS).put(salt).array()

    /** AES-GCM unwrap with a key derived at `iterations`; null on any failure. */
    private fun tryUnwrap(blob: ByteArray, pin: CharArray, iterations: Int, aad: ByteArray): ByteArray? {
        if (iterations < 1000 || iterations > 10_000_000) return null
        val salt = blob.copyOfRange(5, META_HEADER_BYTES)
        val kek = try { deriveKey(pin, salt, iterations) } catch (e: Exception) { return null }
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(TAG_BYTES * 8, blob, META_HEADER_BYTES, NONCE_BYTES))
            c.updateAAD(aad)
            val k = c.doFinal(blob, META_HEADER_BYTES + NONCE_BYTES, blob.size - META_HEADER_BYTES - NONCE_BYTES)
            if (k.size == KEY_BYTES) k else null
        } catch (e: AEADBadTagException) {
            null
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: RuntimeException) {
            null
        } finally {
            Arrays.fill(kek, 0)
        }
    }

    /**
     * Unwraps a meta of either version. Null when the PIN is wrong or the blob is damaged. Never throws.
     * Blocking: up to two PBKDF2 runs for a version 2 meta (own parameters, then the 1.0 parameters).
     */
    fun unwrapMeta(blob: ByteArray, pin: CharArray): Unwrapped? {
        if (blob.size != META_BYTES) return null
        val iterations = ByteBuffer.wrap(blob, 1, 4).int
        return when (blob[0]) {
            META_VERSION_LEGACY -> tryUnwrap(blob, pin, iterations, blob.copyOfRange(0, META_HEADER_BYTES))?.let { Unwrapped(it, true) }
            META_VERSION -> {
                val k = tryUnwrap(blob, pin, iterations, blob.copyOfRange(0, META_HEADER_BYTES))
                if (k != null) Unwrapped(k, iterations < ITERATIONS)
                else tryUnwrap(blob, pin, LEGACY_ITERATIONS, legacyHeader(blob.copyOfRange(5, META_HEADER_BYTES)))?.let { Unwrapped(it, true) }
            }
            else -> null
        }
    }

    /** Returns the master key, or null when the PIN is wrong or the blob is damaged. Never throws. Blocking. */
    fun unwrapMasterKey(blob: ByteArray, pin: CharArray): ByteArray? = unwrapMeta(blob, pin)?.key

    /** True when this meta was written by app 1.0 (version 1). Cheap, no key derivation. */
    fun isLegacyMeta(blob: ByteArray): Boolean = blob.size == META_BYTES && blob[0] == META_VERSION_LEGACY

    /**
     * The same wrap under a version 2 header: a 1.0 meta (or 1.0 filler) relabelled so that it has the
     * layout and header values of a freshly written meta. Needs no PIN. unwrapMeta still opens it with the
     * old PIN (through the 1.0 fallback) and reports it as legacy. Null when `blob` is not a 1.0 meta at
     * 150,000 iterations (nothing to relabel).
     */
    fun relabelLegacyMeta(blob: ByteArray): ByteArray? {
        if (!isLegacyMeta(blob) || ByteBuffer.wrap(blob, 1, 4).int != LEGACY_ITERATIONS) return null
        val out = blob.copyOf()
        out[0] = META_VERSION
        ByteBuffer.wrap(out, 1, 4).putInt(ITERATIONS)
        return out
    }

    /** A blob with the same size and header as a wrapped key, for an unused slot (indistinguishable on disk). */
    fun fillerMeta(): ByteArray {
        val b = randomBytes(META_BYTES)
        b[0] = META_VERSION
        ByteBuffer.wrap(b, 1, 4).putInt(ITERATIONS)
        return b
    }

    /** Encrypts a small byte array (the index). */
    fun encryptBytes(key: ByteArray, data: ByteArray): ByteArray {
        val nonce = randomBytes(NONCE_BYTES)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
        c.updateAAD(byteArrayOf(BLOB_VERSION))
        return byteArrayOf(BLOB_VERSION) + nonce + c.doFinal(data)
    }

    /** Decrypts what encryptBytes produced; null when the key is wrong or the data was changed. */
    fun decryptBytes(key: ByteArray, blob: ByteArray): ByteArray? {
        if (blob.size < 1 + NONCE_BYTES + TAG_BYTES || blob[0] != BLOB_VERSION) return null
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, blob, 1, NONCE_BYTES))
            c.updateAAD(blob, 0, 1)
            c.doFinal(blob, 1 + NONCE_BYTES, blob.size - 1 - NONCE_BYTES)
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun fileKey(master: ByteArray, salt: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(master, "HmacSHA256"))
        mac.update("unicorn-vault-file".toByteArray(Charsets.UTF_8))
        return mac.doFinal(salt)
    }

    private fun chunkNonce(prefix: ByteArray, index: Long): ByteArray =
        ByteBuffer.allocate(NONCE_BYTES).put(prefix).putLong(index).array()

    private fun chunkAad(header: ByteArray, index: Long, last: Boolean): ByteArray =
        ByteBuffer.allocate(header.size + 9).put(header).putLong(index).put(if (last) 1.toByte() else 0.toByte()).array()

    /** Reads until buf is full or the stream ends; returns the number of bytes read. */
    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    /** Size of the encrypted file for a plain file of `plainSize` bytes. */
    fun encryptedSize(plainSize: Long): Long {
        val chunks = if (plainSize == 0L) 1L else (plainSize + CHUNK - 1) / CHUNK
        return FILE_HEADER_BYTES + plainSize + chunks * TAG_BYTES
    }

    /**
     * Streams `input` into `output` encrypted. onProgress gets the plain bytes processed since the last call.
     * Returns false when isActive() turned false (output is then incomplete and must be discarded).
     * Does not close the streams.
     */
    fun encryptStream(
        master: ByteArray, input: InputStream, output: OutputStream,
        onProgress: (Long) -> Unit = {}, isActive: () -> Boolean = { true },
    ): Boolean {
        val prefix = randomBytes(4)
        val salt = randomBytes(SALT_BYTES)
        val header = FILE_MAGIC + byteArrayOf(FILE_VERSION) + prefix + salt
        val fk = fileKey(master, salt)
        try {
            val key = SecretKeySpec(fk, "AES")
            output.write(header)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            var cur = ByteArray(CHUNK)
            var next = ByteArray(CHUNK)
            var curLen = readFully(input, cur)
            var index = 0L
            while (true) {
                if (!isActive()) return false
                var last = curLen < CHUNK
                var nextLen = 0
                if (!last) {
                    nextLen = readFully(input, next)
                    if (nextLen == 0) last = true
                }
                c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, chunkNonce(prefix, index)))
                c.updateAAD(chunkAad(header, index, last))
                output.write(c.doFinal(cur, 0, curLen))
                if (curLen > 0) onProgress(curLen.toLong())
                if (last) break
                val t = cur; cur = next; next = t
                curLen = nextLen
                index++
            }
            output.flush()
            return true
        } finally {
            Arrays.fill(fk, 0)
        }
    }

    /**
     * Streams an encrypted `input` into `output` as plain bytes. onProgress gets plain bytes since the last call.
     * Returns false when isActive() turned false. Throws VaultCorruptException when the data was changed,
     * truncated, reordered or the key is wrong. Plain bytes are only written after their chunk authenticated.
     * Does not close the streams.
     */
    fun decryptStream(
        master: ByteArray, input: InputStream, output: OutputStream,
        onProgress: (Long) -> Unit = {}, isActive: () -> Boolean = { true },
    ): Boolean {
        val header = ByteArray(FILE_HEADER_BYTES)
        try {
            DataInputStream(input).readFully(header)
        } catch (e: EOFException) {
            throw VaultCorruptException("The file is too short")
        }
        for (i in 0 until 4) if (header[i] != FILE_MAGIC[i]) throw VaultCorruptException("Not a vault file")
        if (header[4] != FILE_VERSION) throw VaultCorruptException("Unknown vault file version")
        val prefix = header.copyOfRange(5, 9)
        val salt = header.copyOfRange(9, 9 + SALT_BYTES)
        val fk = fileKey(master, salt)
        try {
            val key = SecretKeySpec(fk, "AES")
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            val full = CHUNK + TAG_BYTES
            var cur = ByteArray(full)
            var next = ByteArray(full)
            var curLen = readFully(input, cur)
            var index = 0L
            while (true) {
                if (!isActive()) return false
                if (curLen < TAG_BYTES) throw VaultCorruptException("The file is truncated")
                var last = curLen < full
                var nextLen = 0
                if (!last) {
                    nextLen = readFully(input, next)
                    if (nextLen == 0) last = true
                }
                val plain = try {
                    c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, chunkNonce(prefix, index)))
                    c.updateAAD(chunkAad(header, index, last))
                    c.doFinal(cur, 0, curLen)
                } catch (e: GeneralSecurityException) {
                    throw VaultCorruptException("The file is damaged or was changed")
                }
                output.write(plain)
                if (plain.isNotEmpty()) onProgress(plain.size.toLong())
                if (last) break
                val t = cur; cur = next; next = t
                curLen = nextLen
                index++
            }
            output.flush()
            return true
        } finally {
            Arrays.fill(fk, 0)
        }
    }

    /** Convenience for tests and small files. */
    fun encryptAll(master: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        encryptStream(master, data.inputStream(), out)
        return out.toByteArray()
    }

    /** Convenience for tests and small files; throws VaultCorruptException. */
    fun decryptAll(master: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        decryptStream(master, data.inputStream(), out)
        return out.toByteArray()
    }

    /** Wait in ms before the next PIN try after `failures` wrong tries: none for the first 5, then 30 s doubling, at most 1 h. */
    fun lockoutDelayMs(failures: Int): Long {
        if (failures < 5) return 0
        val steps = (failures - 5).coerceAtMost(7)
        return (30_000L shl steps).coerceAtMost(3_600_000L)
    }
}
