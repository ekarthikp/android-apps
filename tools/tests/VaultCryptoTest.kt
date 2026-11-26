import com.karthik.unicorn.VaultCorruptException
import com.karthik.unicorn.VaultCrypto
import java.util.Random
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
