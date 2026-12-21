package com.karthik.unicorn

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.zhanghai.android.libarchive.Archive as Lib
import me.zhanghai.android.libarchive.ArchiveEntry as LibEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Archives that need the native library, so they can only be tried on a phone or an emulator: RAR 5, disc images, zst. */
@RunWith(AndroidJUnit4::class)
class ArchiveKindsTest {
    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File

    @Before fun setUp() { dir = File(ctx.cacheDir, "kinds").also { it.deleteRecursively(); it.mkdirs() } }
    @After fun tearDown() { dir.deleteRecursively() }

    private fun file(name: String, base64: String): File = File(dir, name).also { it.writeBytes(android.util.Base64.decode(base64, android.util.Base64.DEFAULT)) }
    private fun sha(f: File): String = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { b -> "%02x".format(b) }.take(16)

    @Test fun rar5_listsAndExtracts() {
        val f = file("four.rar", RAR5)
        assertTrue(Archives.isRar5(f))
        assertFalse(Archives.isEncrypted(f.path))
        assertEquals(listOf("test1.bin", "test2.bin", "test3.bin", "test4.bin"), Archives.list(f.path, null).map { it.path })
        assertEquals(4096L, Archives.list(f.path, null)[0].size)
        val out = File(dir, "out")
        assertEquals(4, Archives.extractAll(f.path, out.path, null, OpCallbacks()))
        assertEquals(listOf("7d89f86f9f69d744", "f81e6fceeeab3663", "5e621f2b6ce8fed7", "2627f40180217252"), (1..4).map { sha(File(out, "test$it.bin")) })
        // One file from the middle of a solid archive.
        assertTrue(Archives.extractEntry(f.path, "test3.bin", File(dir, "three.bin").path, null))
        assertEquals("5e621f2b6ce8fed7", sha(File(dir, "three.bin")))
    }

    @Test fun lockedRar5_saysSo_insteadOfCrashing() {
        val f = file("locked.rar", LOCKED)
        try {
            Archives.extractAll(f.path, File(dir, "out").path, null, OpCallbacks())
            throw AssertionError("a locked archive was opened without its password")
        } catch (e: IOException) { assertTrue(e.message, (e.message ?: "").isNotEmpty()) }
    }

    @Test fun rubbish_isRefusedPolitely() {
        for (n in listOf("bad.rar", "bad.iso", "bad.cab", "bad.zst", "bad.lzh", "bad.deb")) {
            val f = File(dir, n)
            f.writeBytes(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00) + ByteArray(900) { i -> (i * 31).toByte() })
            try { Archives.list(f.path, null) } catch (e: IOException) { }
        }
    }

    private fun make(name: String, files: Map<String, String>, setUp: (Long) -> Unit): File {
        val out = File(dir, name)
        val a = Lib.writeNew()
        try {
            setUp(a)
            Lib.writeOpenFileName(a, out.path.toByteArray())
            for ((n, text) in files) {
                val e = LibEntry.new1()
                val bytes = text.toByteArray()
                LibEntry.setPathnameUtf8(e, n)
                LibEntry.setSize(e, bytes.size.toLong())
                LibEntry.setFiletype(e, LibEntry.AE_IFREG)
                LibEntry.setPerm(e, 420)
                Lib.writeHeader(a, e)
                val b = ByteBuffer.allocateDirect(bytes.size)
                b.put(bytes)
                b.flip()
                Lib.writeData(a, b)
                LibEntry.free(e)
            }
            Lib.writeClose(a)
        } finally { Lib.free(a) }
        return out
    }

    @Test fun discImage_andSqueezedTar() {
        val files = mapOf("readme.txt" to "hello from a disc", "docs/two.txt" to "second")
        val disc = make("disc.iso", files) { a -> Lib.writeSetFormatIso9660(a) }
        val box = make("box.tar.zst", files) { a -> Lib.writeAddFilterZstd(a); Lib.writeSetFormatPax(a) }
        for (f in listOf(disc, box)) {
            val names = Archives.list(f.path, null).filter { !it.isDir }.map { it.path.lowercase() }.sorted()
            assertEquals(f.name, listOf("docs/two.txt", "readme.txt"), names)
            val out = File(dir, f.name + ".out")
            assertEquals(f.name, 2, Archives.extractAll(f.path, out.path, null, OpCallbacks()))
            assertEquals("hello from a disc", out.walkTopDown().first { it.name.equals("readme.txt", true) }.readText())
        }
    }

    @Test fun oneSqueezedFile_getsItsNameBack() {
        val f = make("notes.txt.zst", mapOf("x" to "just one file")) { a -> Lib.writeAddFilterZstd(a); Lib.writeSetFormatRaw(a) }
        assertEquals(listOf("notes.txt"), Archives.list(f.path, null).map { it.path })
        assertTrue(Archives.extractEntry(f.path, "notes.txt", File(dir, "n.txt").path, null))
        assertEquals("just one file", File(dir, "n.txt").readText())
    }

    private companion object {
        // From libarchive's own tests (BSD licence).
        const val RAR5 = "UmFyIRoHAQAJ78hvCwEFBwQGAQGAgIAAGYyU/ycCAwv5AgSAIKSDAsayE36AHQEJdGVzdDEuYmluCgMTZ1+sWxpanhDJ53UBGGVUZSb0gFf18+fPkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkk" +
            "kkkkkkkkkkkkkkkkkkkkkkv885nDWtl1e+1F08qTnVyzt8e57rfRrMzrw8/HdNt72b6d/xjNZ55rDOrM6c/B3AAIAIAbDDfz8e/u7ezr6uno5+bl5OPi4eDf3t3c29rZ2NfW1dTT0tHQz87NzMvKyc" +
            "jHxsXEw8LBwL++vby7urm4t7a1tLOysbCvrq2sq6qpqKempaSjoqGgn56dnJuamZiXlpWUk5KRkI+OjYyLiomIh4aFhIOCgYB/fn18e3p5eP//v7/P372Y9gpnCmWvV8oojX8kIW1wFtxYDE0aLZQl" +
            "kTKA5tgxgxNmyIiWkIW1wF+YsBiaNFsoSyJlAc/IMYMTbyRES0hC2uAvxFgMTRotlCWRMoDn4BjBibeCIiWkIW1wF94sBiaNFsoSyJlAaYdeFfmOuV99xavpt6r5i+pz15Tl7inI2visX+ADtz4pEn" +
            "AgMLmQAEgCCkgwLLr2bxwB0BCXRlc3QyLmJpbgoDE3pfrFstVHMXQQ0WcAAgAgBqX8f3ueDF6n8w68O/j+X+AJaUzIcnAgMLqgAEgCCkgwLZI7GfwB0BCXRlc3QzLmJpbgoDE35frFvQPQADQD0ncA" +
            "AgAgBt1/H98w/vTQ8rKB9IY7gh9IY7gh9IY7gh7mHXh38fy/wAjXhTbCcCAwuZAASAIKSDAtQ+xBDAHQEJdGVzdDQuYmluCgMTgV+sW6EmHRJCDhZwACACAG2X8f3s8GL2P5h14d/H8v8AHXdWUQMF" +
            "BAA="
        const val LOCKED = "UmFyIRoHAQAzkrXlCgEFBgAFAQGAgAA1/zIeHwIDCxIEEiBVblrugAAABWEudHh0CgMCfCGEo4J82gFUaGlzIGlzIGZyb20gYS50eHR6QXGzUAIDPDAEEiAYRaMCgAMABWIudHh0MAEAAw/HRF7hgP" +
            "i1n9YrQzcIvFfN+jTfBqtdBdSTB3cPHY6AU+o1Zx1w8S1La5wanAoDAnJlmKaCfNoBY7pUstAQpUlftLrTwGmoOxu8uzgn14eTeHMvfJPi0ijEAN7+psA7fmxn1AVQANz4jXzxZh8CAwsSBBIgNT2a" +
            "lIAAAAVjLnR4dAoDAj5I6a6CfNoBVGhpcyBpcyBmcm9tIGMudHh07P3wXVICAzygAASSACDD32MSgAMABWQudHh0MAEAAw/HRF7hgPi1n9YrQzcIvFfN883Wsxy0W6d8rDZYjrMOaYNM1EjpFevWrH" +
            "e3owoDAnvFKfSPfNoB22ly9PZWjqb9GWXplbM2hTQ39Sqg0yeHsvXBAjLYql4dd1ZRAwUEAA=="
    }
}
