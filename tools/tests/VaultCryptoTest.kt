import com.karthik.unicorn.VaultCorruptException
import com.karthik.unicorn.VaultCrypto
import java.nio.ByteBuffer
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.system.exitProcess

private var failures = 0

private fun check(cond: Boolean, what: String) {
    if (cond) println("ok   $what") else { println("FAIL $what"); failures++ }
}

private fun detectsCorruption(master: ByteArray, data: ByteArray): Boolean = try {
    VaultCrypto.decryptAll(master, data)
    false
} catch (e: VaultCorruptException) {
    true
}

private fun roundTrip(master: ByteArray, size: Int, what: String) {
    val plain = ByteArray(size).also { Random(size.toLong() + 7).nextBytes(it) }
    val enc = VaultCrypto.encryptAll(master, plain)
    check(enc.size.toLong() == VaultCrypto.encryptedSize(size.toLong()), "$what: encrypted size")
    val dec = try { VaultCrypto.decryptAll(master, enc) } catch (e: Exception) { null }
    check(dec != null && dec.contentEquals(plain), "$what: round trip ($size bytes)")
}

/** A meta exactly as app 1.0 wrote it: version 1, 150,000 iterations (written independently of VaultCrypto's wrap). */
private fun legacyMeta(master: ByteArray, pin: CharArray): ByteArray = legacyMetaAt(master, pin, 150000)

private fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

private fun legacyMetaAt(master: ByteArray, pin: CharArray, iterations: Int): ByteArray {
    val salt = VaultCrypto.randomBytes(16)
    val kek = VaultCrypto.deriveKey(pin, salt, iterations)
    val nonce = VaultCrypto.randomBytes(12)
    val header = ByteBuffer.allocate(21).put(1.toByte()).putInt(iterations).put(salt).array()
    val c = Cipher.getInstance("AES/GCM/NoPadding")
    c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, nonce))
    c.updateAAD(header)
    return header + nonce + c.doFinal(master)
}

/** What the migration in Vault.kt does: re-wrap at the new parameters, read back, verify by unwrapping. */
private fun migrate(old: ByteArray, pin: CharArray): ByteArray? {
    val u = VaultCrypto.unwrapMeta(old, pin) ?: return null
    if (!u.legacy) return old
    val fresh = VaultCrypto.wrapMasterKey(u.key, pin)
    val check = VaultCrypto.unwrapMasterKey(fresh, pin)
    return if (check != null && check.contentEquals(u.key)) fresh else null
}

private fun iterationsOf(meta: ByteArray): Int = ByteBuffer.wrap(meta, 1, 4).int

fun main() {
    try {
        val pin = "4821".toCharArray()
        val master = VaultCrypto.newMasterKey()

        // key wrapping
        val meta = VaultCrypto.wrapMasterKey(master, pin)
        check(meta.size == VaultCrypto.META_BYTES, "wrapped key has fixed size")
        val back = VaultCrypto.unwrapMasterKey(meta, pin)
        check(back != null && back.contentEquals(master), "wrap/unwrap round trip")
        check(VaultCrypto.unwrapMasterKey(meta, "4822".toCharArray()) == null, "wrong PIN rejected")
        check(VaultCrypto.unwrapMasterKey(meta, "48210".toCharArray()) == null, "longer PIN rejected")
        check(VaultCrypto.unwrapMasterKey(VaultCrypto.fillerMeta(), pin) == null, "filler meta never unlocks")
        val badMeta = meta.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        check(VaultCrypto.unwrapMasterKey(badMeta, pin) == null, "tampered wrapped key rejected")
        check(!VaultCrypto.wrapMasterKey(master, pin).contentEquals(meta), "re-wrap uses a fresh salt")

        // parameters: new wraps use 600,000 iterations, version 2
        check(VaultCrypto.ITERATIONS == 600000, "new wraps use 600,000 iterations")
        check(meta[0] == 2.toByte() && iterationsOf(meta) == 600000, "new meta stores version 2 and 600,000 iterations")
        check(VaultCrypto.unwrapMeta(meta, pin)?.legacy == false, "new meta is not legacy")
        val filler = VaultCrypto.fillerMeta()
        check(filler.size == meta.size && filler[0] == meta[0] && iterationsOf(filler) == iterationsOf(meta), "filler meta has the same size and header as a new meta")

        // old format (1.0, 150k) still opens
        val old = legacyMeta(master, pin)
        check(old.size == VaultCrypto.META_BYTES && VaultCrypto.isLegacyMeta(old), "1.0 meta recognised as legacy")
        val oldU = VaultCrypto.unwrapMeta(old, pin)
        check(oldU != null && oldU.legacy && oldU.key.contentEquals(master), "1.0 meta (150k) still unwraps, flagged legacy")
        check(VaultCrypto.unwrapMasterKey(old, pin)?.contentEquals(master) == true, "1.0 meta unwraps through unwrapMasterKey")
        check(VaultCrypto.unwrapMeta(old, "4822".toCharArray()) == null, "wrong PIN rejected on 1.0 meta")
        check(VaultCrypto.unwrapMeta(meta, "1111".toCharArray()) == null, "wrong PIN rejected on new meta")

        // migration
        val migrated = migrate(old, pin)
        check(migrated != null && migrated.size == VaultCrypto.META_BYTES, "migration produces a meta of the fixed size")
        if (migrated != null) {
            check(migrated[0] == 2.toByte() && iterationsOf(migrated) == 600000, "migrated meta is version 2 at 600,000")
            val mu = VaultCrypto.unwrapMeta(migrated, pin)
            check(mu != null && !mu.legacy && mu.key.contentEquals(master), "migrated meta unwraps with the same PIN to the same master key")
            check(VaultCrypto.unwrapMeta(migrated, "4822".toCharArray()) == null, "wrong PIN rejected on migrated meta")
            check(migrate(migrated, pin).contentEquals(migrated), "migrated meta is not migrated again")
            // truncated or corrupted new meta is rejected; the backup (old meta) still opens
            check(VaultCrypto.unwrapMeta(migrated.copyOf(migrated.size - 1), pin) == null, "truncated new meta rejected")
            check(VaultCrypto.unwrapMeta(migrated.copyOf(0), pin) == null, "empty new meta rejected")
            for (pos in listOf(0, 3, 10, 25, migrated.size - 1)) {
                val bad = migrated.copyOf().also { it[pos] = (it[pos].toInt() xor 0x04).toByte() }
                check(VaultCrypto.unwrapMeta(bad, pin) == null, "new meta with byte $pos changed rejected")
            }
            check(VaultCrypto.unwrapMeta(old, pin)?.key?.contentEquals(master) == true, "backup (old meta) still works")
        }

        // relabelled 1.0 meta: same look as a new meta, still opens with the old PIN, still legacy
        val relabelled = VaultCrypto.relabelLegacyMeta(old)
        check(relabelled != null && relabelled.size == meta.size && relabelled[0] == meta[0] && iterationsOf(relabelled) == iterationsOf(meta),
            "relabelled 1.0 meta has the size and header of a new meta")
        if (relabelled != null) {
            val ru = VaultCrypto.unwrapMeta(relabelled, pin)
            check(ru != null && ru.legacy && ru.key.contentEquals(master), "relabelled 1.0 meta unwraps with the old PIN, flagged legacy")
            check(VaultCrypto.unwrapMeta(relabelled, "4822".toCharArray()) == null, "wrong PIN rejected on relabelled meta")
            check(migrate(relabelled, pin)?.let { VaultCrypto.unwrapMasterKey(it, pin)?.contentEquals(master) } == true, "relabelled meta migrates")
            check(VaultCrypto.unwrapMeta(relabelled.copyOf(relabelled.size - 2), pin) == null, "truncated relabelled meta rejected")
        }
        check(VaultCrypto.relabelLegacyMeta(meta) == null, "a new meta is never relabelled")
        val oldFiller = VaultCrypto.randomBytes(VaultCrypto.META_BYTES).also { it[0] = 1; ByteBuffer.wrap(it, 1, 4).putInt(150000) }
        val relFiller = VaultCrypto.relabelLegacyMeta(oldFiller)
        check(relFiller != null && relFiller[0] == meta[0] && iterationsOf(relFiller) == iterationsOf(meta), "1.0 filler relabels like a real 1.0 meta")
        check(relFiller != null && VaultCrypto.unwrapMeta(relFiller, pin) == null, "relabelled filler never unlocks")

        // fixed vectors produced by the real 1.0 code (git HEAD VaultCrypto.kt): byte-for-byte what is in the field
        val v10Master = ByteArray(32) { (it * 7 + 1).toByte() }
        val v10Pin = "270419".toCharArray()
        val v10Meta = hex("01000249f02d813841ff306baa1f82f343f4007468fb5dbbb79c081c690b047c0d9f4c2f7db86240befe2ca381b495f77f57e035b1fb007de4ee8df73a9e3f9f40afeb6afcf11a1e5dccb666dea15ff422")
        val v10Filler = hex("01000249f0f0d522c7270de491553cf953eaf7002bd1375963451952c2f9b765caa62d5bb039e36f57bddd00da2d065600ef3a4e0ed2d0e27d99dd304d2b1669418007036b4f9376a43f0ef822f82084f7")
        check(v10Meta.size == VaultCrypto.META_BYTES && v10Filler.size == VaultCrypto.META_BYTES, "1.0 vectors have META_BYTES")
        val v10u = VaultCrypto.unwrapMeta(v10Meta, v10Pin)
        check(v10u != null && v10u.legacy && v10u.key.contentEquals(v10Master), "real 1.0 meta opens with its PIN, flagged legacy")
        val wrongPins = listOf("270418", "2704190", "27041", "0000", "072419")
        check(wrongPins.all { VaultCrypto.unwrapMeta(v10Meta, it.toCharArray()) == null }, "real 1.0 meta refuses wrong PINs")
        check(VaultCrypto.unwrapMeta(v10Filler, v10Pin) == null, "real 1.0 filler never opens")
        val v10Rel = VaultCrypto.relabelLegacyMeta(v10Meta)
        check(v10Rel != null && v10Rel.copyOfRange(5, v10Rel.size).contentEquals(v10Meta.copyOfRange(5, v10Meta.size)),
            "relabel changes only the 5 header bytes")
        if (v10Rel != null) {
            val ru = VaultCrypto.unwrapMeta(v10Rel, v10Pin)
            check(ru != null && ru.legacy && ru.key.contentEquals(v10Master), "relabelled real 1.0 meta opens with the same PIN to the same key")
            check(wrongPins.all { VaultCrypto.unwrapMeta(v10Rel, it.toCharArray()) == null }, "relabelled real 1.0 meta refuses the same wrong PINs")
            check(VaultCrypto.relabelLegacyMeta(v10Rel) == null, "relabel is not applied twice")
            val mig = migrate(v10Rel, v10Pin)
            check(mig != null && VaultCrypto.unwrapMeta(mig, v10Pin)?.let { !it.legacy && it.key.contentEquals(v10Master) } == true,
                "relabelled real 1.0 meta migrates to a non-legacy meta with the same key")
            check(mig != null && VaultCrypto.unwrapMeta(mig, "270418".toCharArray()) == null, "migrated 1.0 meta refuses a wrong PIN")
        }
        val v10RelFiller = VaultCrypto.relabelLegacyMeta(v10Filler)
        check(v10RelFiller != null && v10Rel != null && v10RelFiller.copyOfRange(0, 5).contentEquals(v10Rel.copyOfRange(0, 5)),
            "relabelled 1.0 filler and relabelled real 1.0 meta share the header")
        check(v10RelFiller != null && VaultCrypto.unwrapMeta(v10RelFiller, v10Pin) == null, "relabelled 1.0 filler never opens")
        // a version 1 meta honours its iterations field (as 1.0 did); only a 150,000 one is relabelled
        val v1Low = legacyMetaAt(master, pin, 2000)
        check(VaultCrypto.unwrapMeta(v1Low, pin)?.let { it.legacy && it.key.contentEquals(master) } == true, "version 1 meta honours its iterations field")
        check(VaultCrypto.relabelLegacyMeta(v1Low) == null, "version 1 meta at other iterations is not relabelled")
        // a version 2 wrap below 600,000 is flagged for migration; an unknown version is refused
        val v2Low = VaultCrypto.wrapMasterKey(master, pin, 150000)
        check(VaultCrypto.unwrapMeta(v2Low, pin)?.let { it.legacy && it.key.contentEquals(master) } == true, "version 2 wrap below 600,000 is flagged legacy")
        val v3 = meta.copyOf().also { it[0] = 3 }
        check(VaultCrypto.unwrapMeta(v3, pin) == null, "unknown meta version refused")

        // small blobs
        val idx = "index data".toByteArray()
        val eb = VaultCrypto.encryptBytes(master, idx)
        check(VaultCrypto.decryptBytes(master, eb)?.contentEquals(idx) == true, "small blob round trip")
        check(VaultCrypto.decryptBytes(VaultCrypto.newMasterKey(), eb) == null, "small blob wrong key rejected")
        val ebBad = eb.copyOf().also { it[20] = (it[20].toInt() xor 0x40).toByte() }
        check(VaultCrypto.decryptBytes(master, ebBad) == null, "small blob tamper rejected")
        check(VaultCrypto.decryptBytes(master, VaultCrypto.encryptBytes(master, ByteArray(0)))?.size == 0, "empty small blob")

        // file streams
        val chunk = VaultCrypto.CHUNK
        roundTrip(master, 0, "empty file")
        roundTrip(master, 1, "1-byte file")
        roundTrip(master, chunk - 1, "one chunk minus one")
        roundTrip(master, chunk, "exactly one chunk")
        roundTrip(master, chunk + 1, "one chunk plus one")
        roundTrip(master, 2 * chunk, "exactly two chunks")
        roundTrip(master, 300 * 1024 + 123, "multi-chunk file")

        val plain = ByteArray(300 * 1024).also { Random(42).nextBytes(it) }
        val enc = VaultCrypto.encryptAll(master, plain)
        check(!VaultCrypto.encryptAll(master, plain).contentEquals(enc), "same file encrypts differently each time")

        // progress and cancel
        var seen = 0L
        val out = java.io.ByteArrayOutputStream()
        VaultCrypto.decryptStream(master, enc.inputStream(), out, { seen += it })
        check(seen == plain.size.toLong(), "progress adds up to the file size")
        var calls = 0
        val cancelled = VaultCrypto.encryptStream(master, plain.inputStream(), java.io.ByteArrayOutputStream(), {}, { calls++ < 2 })
        check(!cancelled, "encrypt stops when isActive turns false")

        // tampering
        for (pos in listOf(0, 4, 6, 20, VaultCrypto.FILE_HEADER_BYTES, VaultCrypto.FILE_HEADER_BYTES + 70000, enc.size / 2, enc.size - 1)) {
            val bad = enc.copyOf().also { it[pos] = (it[pos].toInt() xor 0x01).toByte() }
            check(detectsCorruption(master, bad), "flipped byte at $pos detected")
        }
        check(detectsCorruption(VaultCrypto.newMasterKey(), enc), "wrong key detected")

        // truncation, including at exact chunk boundaries
        val h = VaultCrypto.FILE_HEADER_BYTES
        val full = chunk + 16
        for (len in listOf(enc.size - 1, enc.size - 16, h + full, h + 2 * full, h + full + 5, h, h - 1, 3, 0)) {
            check(detectsCorruption(master, enc.copyOf(len)), "truncated to $len bytes detected")
        }
        val emptyEnc = VaultCrypto.encryptAll(master, ByteArray(0))
        check(detectsCorruption(master, emptyEnc.copyOf(h)), "empty file with its chunk cut off detected")

        // appended data and reordered chunks
        check(detectsCorruption(master, enc + ByteArray(20)), "appended bytes detected")
        val swapped = enc.copyOf()
        System.arraycopy(enc, h + full, swapped, h, full)
        System.arraycopy(enc, h, swapped, h + full, full)
        check(detectsCorruption(master, swapped), "swapped chunks detected")
        val dropped = enc.copyOfRange(0, h) + enc.copyOfRange(h + full, enc.size)
        check(detectsCorruption(master, dropped), "dropped first chunk detected")

        // lockout schedule
        check(VaultCrypto.lockoutDelayMs(4) == 0L && VaultCrypto.lockoutDelayMs(5) == 30_000L, "no delay before 5 tries, 30 s at 5")
        check(VaultCrypto.lockoutDelayMs(6) == 60_000L && VaultCrypto.lockoutDelayMs(100) == 3_600_000L, "delay grows and is capped")
    } catch (t: Throwable) {
        println("FAIL unexpected exception: $t")
        t.printStackTrace()
        failures++
    }
    if (failures > 0) {
        println("$failures check(s) failed")
        exitProcess(1)
    }
    println("VAULT CRYPTO OK")
}
