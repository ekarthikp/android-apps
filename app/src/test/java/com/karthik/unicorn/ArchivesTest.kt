package com.karthik.unicorn

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Archives on real files (plain JUnit: Archives.kt has no Android code). */
class ArchivesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var work: File
    private lateinit var out: File

    @Before
    fun setUp() {
        work = tmp.newFolder("work")
        out = tmp.newFolder("out")
    }

    /** Writes a zip with java.util.zip, entries in the given order (null content = folder entry). */
    private fun rawZip(name: String, entries: List<Pair<String, String?>>): File {
        val f = File(tmp.root, name)
        val zos = ZipOutputStream(FileOutputStream(f))
        try {
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                if (content != null) zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        } finally {
            zos.close()
        }
        return f
    }

    /** True when this JVM writes file names as UTF-8 (CI runners use C.UTF-8; a plain C locale would mangle them). */
    private fun utf8FileNames(): Boolean = "UTF-8".equals(System.getProperty("sun.jnu.encoding") ?: "", ignoreCase = true)

    /** A folder with nested names and an odd one, zipped with Archives.createZip. */
    private fun sampleZip(password: CharArray?): Pair<File, File> {
        val album = TestFiles.folder(work, "album")
        TestFiles.file(album, "one.txt", "first file")
        TestFiles.file(album, "nested/deeper/two.txt", "second file")
        TestFiles.file(album, "with space & (x).txt", "odd name")
        TestFiles.file(album, "notes/readme.md", "# hi")
        TestFiles.bytesFile(album, "nested/blob.bin", TestFiles.pattern(200_000))
        val zip = File(tmp.root, if (password == null) "plain.zip" else "secret.zip")
        assertTrue(Archives.createZip(listOf(album.absolutePath), zip.absolutePath, password, OpCallbacks()))
        return album to zip
    }

    @Test
    fun createZip_list_extractAll_roundTripKeepsNestedAndUnicodeNames() {
        val (album, zip) = sampleZip(null)
        val paths = Archives.list(zip.absolutePath, null).map { it.path }.toSet()
        assertTrue(paths.contains("album/one.txt"))
        assertTrue(paths.contains("album/nested/deeper/two.txt"))
        assertTrue(paths.contains("album/nested/deeper"))
        assertTrue(paths.contains("album/with space & (x).txt"))
        val n = Archives.extractAll(zip.absolutePath, out.absolutePath, null, OpCallbacks())
        assertEquals(5, n)
        assertEquals(TestFiles.snapshot(album), TestFiles.snapshot(File(out, "album")))
        assertFalse(Archives.isEncrypted(zip.absolutePath))
        assertTrue(TestFiles.names(tmp.root).none { it.startsWith(".plain.zip.part") })
    }

    @Test
    fun list_entriesHaveNoLeadingOrTrailingSlashAndEachFolderOnce() {
        val (_, zip) = sampleZip(null)
        val entries = Archives.list(zip.absolutePath, null)
        for (e in entries) {
            assertFalse(e.path, e.path.startsWith("/") || e.path.endsWith("/"))
            assertEquals(e.path.substringAfterLast('/'), e.name)
        }
        assertEquals(entries.size, entries.map { it.path }.toSet().size)
        val blob = entries.first { it.path == "album/nested/blob.bin" }
        assertEquals(200_000L, blob.size)
        assertFalse(blob.isDir)
    }

    @Test
    fun createZip_unicodeFileNames_roundTrip() {
        assumeTrue(utf8FileNames())
        val dir = TestFiles.folder(work, "mixed")
        TestFiles.file(dir, "Ünïcødé ✓.txt", "unicode name")
        TestFiles.file(dir, "日本語/ファイル.txt", "japanese")
        TestFiles.file(dir, "emoji 🦄.txt", "unicorn")
        val zip = File(tmp.root, "unicode.zip")
        assertTrue(Archives.createZip(listOf(dir.absolutePath), zip.absolutePath, null, OpCallbacks()))
        val paths = Archives.list(zip.absolutePath, null).map { it.path }.toSet()
        assertTrue(paths.contains("mixed/Ünïcødé ✓.txt"))
        assertTrue(paths.contains("mixed/日本語/ファイル.txt"))
        assertTrue(paths.contains("mixed/emoji 🦄.txt"))
        assertEquals(3, Archives.extractAll(zip.absolutePath, out.absolutePath, null, OpCallbacks()))
        assertEquals(TestFiles.snapshot(dir), TestFiles.snapshot(File(out, "mixed")))
    }

    @Test
    fun list_unicodeEntryNamesWrittenByAnotherTool_areKept() {
        val zip = rawZip("other-tool.zip", listOf("Fotos/Ünïcødé ✓.txt" to "u", "日本語/ファイル.txt" to "j"))
        val paths = Archives.list(zip.absolutePath, null).map { it.path }
        assertEquals(listOf("Fotos", "Fotos/Ünïcødé ✓.txt", "日本語", "日本語/ファイル.txt"), paths)
        assertEquals(2, Archives.extractAll(zip.absolutePath, out.absolutePath, null, OpCallbacks()))
        assertEquals("j", TestFiles.read(File(out, "日本語/ファイル.txt")))
    }

    @Test
    fun passwordZip_rightPassword_listsAndExtractsIdenticalBytes() {
        val (album, zip) = sampleZip("s3cret!".toCharArray())
        assertTrue(Archives.isEncrypted(zip.absolutePath))
        assertTrue(Archives.list(zip.absolutePath, "s3cret!".toCharArray()).any { it.path == "album/one.txt" })
        assertEquals(5, Archives.extractAll(zip.absolutePath, out.absolutePath, "s3cret!".toCharArray(), OpCallbacks()))
        assertEquals(TestFiles.snapshot(album), TestFiles.snapshot(File(out, "album")))
    }

    @Test
    fun passwordZip_missingPassword_throwsPasswordNeeded() {
        val (_, zip) = sampleZip("s3cret!".toCharArray())
        val e = assertThrows(ArchivePasswordException::class.java) { Archives.list(zip.absolutePath, null) }
        assertFalse(e.wrongPassword)
    }

    @Test
    fun passwordZip_wrongPassword_throwsWrongPassword() {
        val (_, zip) = sampleZip("s3cret!".toCharArray())
        val e = assertThrows(ArchivePasswordException::class.java) { Archives.list(zip.absolutePath, "nope".toCharArray()) }
        assertTrue(e.wrongPassword)
    }

    @Test
    fun passwordZip_extractWithWrongPassword_throwsAndLeavesNoFiles() {
        val (_, zip) = sampleZip("s3cret!".toCharArray())
        val e = assertThrows(ArchivePasswordException::class.java) {
            Archives.extractAll(zip.absolutePath, out.absolutePath, "nope".toCharArray(), OpCallbacks())
        }
        assertTrue(e.wrongPassword)
        assertTrue(out.walkTopDown().none { it.isFile })
    }

    @Test
    fun zipSlip_entryClimbingOut_isNotListedAndNeverWritten() {
        val zip = rawZip("evil.zip", listOf("../evil.txt" to "pwned", "a/../../evil2.txt" to "pwned", "safe/ok.txt" to "fine"))
        val paths = Archives.list(zip.absolutePath, null).map { it.path }
        assertEquals(listOf("safe", "safe/ok.txt"), paths)
        val n = Archives.extractAll(zip.absolutePath, out.absolutePath, null, OpCallbacks())
        assertEquals(1, n)
        assertEquals("fine", TestFiles.read(File(out, "safe/ok.txt")))
        assertFalse(File(tmp.root, "evil.txt").exists())
        assertFalse(File(tmp.root, "evil2.txt").exists())
        assertFalse(File(out, "evil.txt").exists())
    }

    @Test
    fun zip_absoluteEntryPath_landsInsideTheTarget() {
        val zip = rawZip("abs.zip", listOf("/abs.txt" to "inside"))
        assertEquals(listOf("abs.txt"), Archives.list(zip.absolutePath, null).map { it.path })
        assertEquals(1, Archives.extractAll(zip.absolutePath, out.absolutePath, null, OpCallbacks()))
        assertEquals("inside", TestFiles.read(File(out, "abs.txt")))
    }

    @Test
    fun zip_duplicateEntryNames_giveUniqueArchiveEntryPaths() {
        val zip = rawZip(
            "dup.zip",
            listOf("dir/" to null, "dir/x.txt" to "1", "./dir/x.txt" to "2", "dir//x.txt" to "3", "dir/y.txt" to "4"),
        )
        val paths = Archives.list(zip.absolutePath, null).map { it.path }
        assertEquals(paths.size, paths.toSet().size)
        assertEquals(listOf("dir", "dir/x.txt", "dir/y.txt"), paths)
    }

    @Test
    fun extractEntry_writesOnlyThatFile() {
        val (album, zip) = sampleZip(null)
        val dest = File(out, "single/two.txt")
        assertTrue(Archives.extractEntry(zip.absolutePath, "album/nested/deeper/two.txt", dest.absolutePath, null))
        assertEquals(TestFiles.read(File(album, "nested/deeper/two.txt")), TestFiles.read(dest))
        assertFalse(Archives.extractEntry(zip.absolutePath, "album/missing.txt", File(out, "m.txt").absolutePath, null))
    }

    private fun tarGz(name: String, build: (TarArchiveOutputStream) -> Unit): File {
        val f = File(tmp.root, name)
        val tar = TarArchiveOutputStream(GzipCompressorOutputStream(FileOutputStream(f)))
        try {
            build(tar)
            tar.finish()
        } finally {
            tar.close()
        }
        return f
    }

    private fun putFile(tar: TarArchiveOutputStream, path: String, bytes: ByteArray, modified: Long) {
        val e = TarArchiveEntry(path)
        e.setSize(bytes.size.toLong())
        e.setModTime(modified)
        tar.putArchiveEntry(e)
        tar.write(bytes)
        tar.closeArchiveEntry()
    }

    @Test
    fun tarGz_roundTrip_listsAndExtractsWithTimes() {
        val big = TestFiles.pattern(300_000)
        val f = tarGz("photos.tar.gz") { tar ->
            tar.putArchiveEntry(TarArchiveEntry("photos/"))
            tar.closeArchiveEntry()
            putFile(tar, "photos/a.txt", "alpha".toByteArray(Charsets.UTF_8), 1_500_000_000_000L)
            putFile(tar, "photos/sub/b.bin", big, 1_510_000_000_000L)
        }
        val entries = Archives.list(f.absolutePath, null)
        assertEquals(listOf("photos", "photos/a.txt", "photos/sub", "photos/sub/b.bin"), entries.map { it.path })
        assertEquals(300_000L, entries.first { it.path == "photos/sub/b.bin" }.size)
        assertEquals(2, Archives.extractAll(f.absolutePath, out.absolutePath, null, OpCallbacks()))
        assertEquals("alpha", TestFiles.read(File(out, "photos/a.txt")))
        assertArrayEquals(big, File(out, "photos/sub/b.bin").readBytes())
        assertEquals(1_500_000_000_000L, File(out, "photos/a.txt").lastModified())
    }

    @Test
    fun tarGz_symlinkEntry_isSkipped() {
        val f = tarGz("links.tgz") { tar ->
            val link = TarArchiveEntry("evil-link", TarConstants.LF_SYMLINK)
            link.setLinkName("/etc/passwd")
            tar.putArchiveEntry(link)
            tar.closeArchiveEntry()
            putFile(tar, "real.txt", "real".toByteArray(Charsets.UTF_8), 1_500_000_000_000L)
        }
        assertEquals(listOf("real.txt"), Archives.list(f.absolutePath, null).map { it.path })
        assertEquals(1, Archives.extractAll(f.absolutePath, out.absolutePath, null, OpCallbacks()))
        assertFalse(File(out, "evil-link").exists())
    }

    @Test
    fun corruptZip_throwsIOExceptionNotACrash() {
        val bad = File(tmp.root, "bad.zip")
        bad.writeText("this is not a zip file at all ".repeat(50))
        assertThrows(IOException::class.java) { Archives.list(bad.absolutePath, null) }
        assertThrows(IOException::class.java) { Archives.extractAll(bad.absolutePath, out.absolutePath, null, OpCallbacks()) }
        val empty = File(tmp.root, "empty.zip")
        empty.writeBytes(ByteArray(0))
        assertThrows(IOException::class.java) { Archives.list(empty.absolutePath, null) }
        assertThrows(IOException::class.java) { Archives.list(File(tmp.root, "missing.zip").absolutePath, null) }
    }

    @Test
    fun isArchive_andBaseName() {
        assertTrue(Archives.isArchive("a.ZIP"))
        assertTrue(Archives.isArchive("x.tar.gz"))
        assertFalse(Archives.isArchive("photo.jpg"))
        assertEquals("photos", Archives.baseName("photos.tar.gz"))
        assertEquals("x", Archives.baseName("x.zip"))
        assertEquals("notes", Archives.baseName("notes"))
    }
}
