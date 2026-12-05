package com.karthik.unicorn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The file engine (Fs) on real temporary folders. No elevated shell: PrivShell stays in NONE mode. */
@RunWith(RobolectricTestRunner::class)
class FsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var src: File
    private lateinit var dst: File

    @Before
    fun setUp() {
        PrivShell.mode = AccessMode.NONE
        src = tmp.newFolder("src")
        dst = tmp.newFolder("dst")
    }

    private fun item(f: File): FileItem = Fs.toItem(f)

    // ---------------------------------------------------------------- list

    @Test
    fun list_returnsEveryChildIncludingHidden_andSortsWithSortItems() {
        TestFiles.file(src, "b10.txt", "x")
        TestFiles.file(src, "b2.txt", "x")
        TestFiles.file(src, ".hidden", "x")
        TestFiles.folder(src, "Zfolder")
        val listing = Fs.list(src.absolutePath)
        assertNull(listing.error)
        assertEquals(setOf("b10.txt", "b2.txt", ".hidden", "Zfolder"), listing.items.map { it.name }.toSet())
        val sorted = sortItems(listing.items, SortBy.NAME, asc = true, foldersFirst = true).map { it.name }
        assertEquals(listOf("Zfolder", ".hidden", "b2.txt", "b10.txt"), sorted)
        assertTrue(listing.items.first { it.name == "Zfolder" }.isDir)
    }

    @Test
    fun list_missingFolder_returnsErrorListingInsteadOfThrowing() {
        val listing = Fs.list(File(tmp.root, "nope").absolutePath)
        assertTrue(listing.items.isEmpty())
        assertNotNull(listing.error)
    }

    // ---------------------------------------------------------------- uniqueName

    @Test
    fun uniqueName_file_addsCounterBeforeExtension() {
        assertEquals("a.txt", Fs.uniqueName(src.absolutePath, "a.txt"))
        TestFiles.file(src, "a.txt", "1")
        assertEquals("a (1).txt", Fs.uniqueName(src.absolutePath, "a.txt"))
        TestFiles.file(src, "a (1).txt", "2")
        assertEquals("a (2).txt", Fs.uniqueName(src.absolutePath, "a.txt"))
    }

    @Test
    fun uniqueName_folderAndDotfile_keepWholeName() {
        TestFiles.folder(src, "v1.0")
        assertEquals("v1.0 (1)", Fs.uniqueName(src.absolutePath, "v1.0"))
        TestFiles.file(src, ".env", "x")
        assertEquals(".env (1)", Fs.uniqueName(src.absolutePath, ".env"))
    }

    // ---------------------------------------------------------------- copy

    @Test
    fun copy_noConflict_copiesBytesAndKeepsSource() {
        val f = TestFiles.bytesFile(src, "data.bin", TestFiles.pattern(70_000))
        val out = Fs.copy(item(f), dst.absolutePath, Conflict.KEEP_BOTH, OpCallbacks())
        assertEquals(File(dst, "data.bin").absolutePath, out)
        assertArrayEquals(f.readBytes(), File(dst, "data.bin").readBytes())
        assertTrue(f.exists())
        assertTrue(TestFiles.noTempFiles(tmp.root))
    }

    @Test
    fun copy_keepBoth_writesNumberedCopyAndLeavesTargetAlone() {
        val f = TestFiles.file(src, "a.txt", "new")
        TestFiles.file(dst, "a.txt", "old")
        val out = Fs.copy(item(f), dst.absolutePath, Conflict.KEEP_BOTH, OpCallbacks())
        assertEquals(File(dst, "a (1).txt").absolutePath, out)
        assertEquals("old", TestFiles.read(File(dst, "a.txt")))
        assertEquals("new", TestFiles.read(File(dst, "a (1).txt")))
    }

    @Test
    fun copy_replace_overwritesTarget() {
        val f = TestFiles.file(src, "a.txt", "new")
        TestFiles.file(dst, "a.txt", "old old old")
        val out = Fs.copy(item(f), dst.absolutePath, Conflict.REPLACE, OpCallbacks())
        assertEquals(File(dst, "a.txt").absolutePath, out)
        assertEquals("new", TestFiles.read(File(dst, "a.txt")))
        assertEquals(listOf("a.txt"), TestFiles.names(dst))
    }

    @Test
    fun copy_replaceOntoItself_makesACopyInsteadOfDestroyingTheFile() {
        val f = TestFiles.file(src, "a.txt", "keep me")
        val out = Fs.copy(item(f), src.absolutePath, Conflict.REPLACE, OpCallbacks())
        assertEquals(File(src, "a (1).txt").absolutePath, out)
        assertEquals("keep me", TestFiles.read(f))
        assertEquals("keep me", TestFiles.read(File(src, "a (1).txt")))
    }

    @Test
    fun copy_skip_returnsEmptyAndChangesNothing() {
        val f = TestFiles.file(src, "a.txt", "new")
        TestFiles.file(dst, "a.txt", "old")
        val out = Fs.copy(item(f), dst.absolutePath, Conflict.SKIP, OpCallbacks())
        assertEquals("", out)
        assertEquals("old", TestFiles.read(File(dst, "a.txt")))
        assertEquals(listOf("a.txt"), TestFiles.names(dst))
    }

    @Test
    fun copy_keepNewer_skipsWhenTargetIsNewer() {
        val f = TestFiles.file(src, "a.txt", "older source", modified = 1_500_000_000_000L)
        TestFiles.file(dst, "a.txt", "newer target", modified = 1_600_000_000_000L)
        val out = Fs.copy(item(f), dst.absolutePath, Conflict.KEEP_NEWER, OpCallbacks())
        assertEquals("", out)
        assertEquals("newer target", TestFiles.read(File(dst, "a.txt")))
    }

    @Test
    fun copy_keepNewer_replacesWhenSourceIsNewer() {
        val f = TestFiles.file(src, "a.txt", "newer source", modified = 1_600_000_000_000L)
        TestFiles.file(dst, "a.txt", "older target", modified = 1_500_000_000_000L)
        val out = Fs.copy(item(f), dst.absolutePath, Conflict.KEEP_NEWER, OpCallbacks())
        assertEquals(File(dst, "a.txt").absolutePath, out)
        assertEquals("newer source", TestFiles.read(File(dst, "a.txt")))
        assertEquals(1_600_000_000_000L, File(dst, "a.txt").lastModified())
    }

    @Test
    fun copy_folderIntoItselfOrItsChild_isRefused() {
        val dir = TestFiles.folder(src, "album")
        val inner = TestFiles.folder(dir, "inner")
        TestFiles.file(dir, "p.jpg", "x")
        assertNull(Fs.copy(item(dir), dir.absolutePath, Conflict.KEEP_BOTH, OpCallbacks()))
        assertNull(Fs.copy(item(dir), inner.absolutePath, Conflict.KEEP_BOTH, OpCallbacks()))
        assertEquals(listOf("inner", "p.jpg"), TestFiles.names(dir))
        assertTrue(TestFiles.names(inner).isEmpty())
    }

    @Test
    fun copy_folder_recursiveKeepsContentsAndLastModified() {
        val dir = TestFiles.folder(src, "album")
        TestFiles.file(dir, "one.txt", "1", modified = 1_500_000_000_000L)
        TestFiles.file(dir, "sub/two.txt", "22", modified = 1_510_000_000_000L)
        TestFiles.folder(dir, "empty")
        File(dir, "sub").setLastModified(1_420_000_000_000L)
        dir.setLastModified(1_400_000_000_000L)
        val out = Fs.copy(item(dir), dst.absolutePath, Conflict.KEEP_BOTH, OpCallbacks())
        val copy = File(dst, "album")
        assertEquals(copy.absolutePath, out)
        assertEquals(TestFiles.snapshot(dir), TestFiles.snapshot(copy))
        assertEquals(1_400_000_000_000L, copy.lastModified())
        assertEquals(1_420_000_000_000L, File(copy, "sub").lastModified())
        assertEquals(1_500_000_000_000L, File(copy, "one.txt").lastModified())
        assertEquals(1_510_000_000_000L, File(copy, "sub/two.txt").lastModified())
    }

    @Test
    fun copy_cancelledMidway_leavesNoPartialFile() {
        val f = TestFiles.bytesFile(src, "big.bin", TestFiles.pattern(1_100_000))
        var stop = false
        val cb = OpCallbacks(isActive = { !stop }, onProgress = { _, _ -> stop = true })
        val out = Fs.copy(item(f), dst.absolutePath, Conflict.KEEP_BOTH, cb)
        assertNull(out)
        assertTrue(TestFiles.names(dst).isEmpty())
        assertEquals(1_100_000L, f.length())
    }

    @Test
    fun copy_progressCallback_addsUpToTotalBytes() {
        val dir = TestFiles.folder(src, "set")
        TestFiles.bytesFile(dir, "a.bin", TestFiles.pattern(10))
        TestFiles.bytesFile(dir, "b/c.bin", TestFiles.pattern(600_000))
        TestFiles.bytesFile(dir, "empty.bin", ByteArray(0))
        var total = 0L
        val cb = OpCallbacks(onProgress = { _, n -> total += n })
        assertNotNull(Fs.copy(item(dir), dst.absolutePath, Conflict.KEEP_BOTH, cb))
        assertEquals(600_010L, total)
        assertEquals(600_010L, Fs.totalSize(listOf(item(dir)), { true }))
    }

    // ---------------------------------------------------------------- move

    @Test
    fun move_toOtherFolder_removesSource() {
        val f = TestFiles.file(src, "a.txt", "hello")
        val out = Fs.move(item(f), dst.absolutePath, Conflict.KEEP_BOTH, OpCallbacks())
        assertEquals(File(dst, "a.txt").absolutePath, out)
        assertFalse(f.exists())
        assertEquals("hello", TestFiles.read(File(dst, "a.txt")))
    }

    @Test
    fun move_folder_keepsContents() {
        val dir = TestFiles.folder(src, "docs")
        TestFiles.file(dir, "x/y.txt", "deep")
        val before = TestFiles.snapshot(dir)
        val out = Fs.move(item(dir), dst.absolutePath, Conflict.KEEP_BOTH, OpCallbacks())
        assertEquals(File(dst, "docs").absolutePath, out)
        assertFalse(dir.exists())
        assertEquals(before, TestFiles.snapshot(File(dst, "docs")))
    }

    @Test
    fun move_conflictRules_keepBothSkipReplace() {
        val a = TestFiles.file(src, "a.txt", "A-new")
        val b = TestFiles.file(src, "b.txt", "B-new")
        val c = TestFiles.file(src, "c.txt", "C-new")
        TestFiles.file(dst, "a.txt", "A-old")
        TestFiles.file(dst, "b.txt", "B-old")
        TestFiles.file(dst, "c.txt", "C-old")
        assertEquals(File(dst, "a (1).txt").absolutePath, Fs.move(item(a), dst.absolutePath, Conflict.KEEP_BOTH, OpCallbacks()))
        assertEquals("", Fs.move(item(b), dst.absolutePath, Conflict.SKIP, OpCallbacks()))
        assertEquals(File(dst, "c.txt").absolutePath, Fs.move(item(c), dst.absolutePath, Conflict.REPLACE, OpCallbacks()))
        assertEquals("A-old", TestFiles.read(File(dst, "a.txt")))
        assertEquals("A-new", TestFiles.read(File(dst, "a (1).txt")))
        assertEquals("B-old", TestFiles.read(File(dst, "b.txt")))
        assertTrue("a skipped move must keep its source", b.exists())
        assertEquals("C-new", TestFiles.read(File(dst, "c.txt")))
        assertFalse(a.exists())
        assertFalse(c.exists())
    }

    @Test
    fun move_keepNewer_skipsOlderSourceAndKeepsIt() {
        val f = TestFiles.file(src, "a.txt", "older", modified = 1_500_000_000_000L)
        TestFiles.file(dst, "a.txt", "newer", modified = 1_600_000_000_000L)
        assertEquals("", Fs.move(item(f), dst.absolutePath, Conflict.KEEP_NEWER, OpCallbacks()))
        assertTrue(f.exists())
        assertEquals("newer", TestFiles.read(File(dst, "a.txt")))
    }

    @Test
    fun move_intoSameFolder_returnsSourcePathAndChangesNothing() {
        val f = TestFiles.file(src, "a.txt", "x")
        assertEquals(f.absolutePath, Fs.move(item(f), src.absolutePath, Conflict.KEEP_BOTH, OpCallbacks()))
        assertEquals(listOf("a.txt"), TestFiles.names(src))
    }

    @Test
    fun move_folderIntoItsOwnChild_isRefused() {
        val dir = TestFiles.folder(src, "top")
        val inner = TestFiles.folder(dir, "inner")
        assertNull(Fs.move(item(dir), inner.absolutePath, Conflict.KEEP_BOTH, OpCallbacks()))
        assertTrue(inner.isDirectory)
    }

    // ---------------------------------------------------------------- delete / rename / create

    @Test
    fun delete_folder_isRecursive() {
        val dir = TestFiles.folder(src, "junk")
        TestFiles.file(dir, "a/b/c.txt", "x")
        TestFiles.file(dir, ".hidden", "y")
        assertTrue(Fs.delete(item(dir), OpCallbacks()))
        assertFalse(dir.exists())
        assertTrue(TestFiles.names(src).isEmpty())
    }

    @Test
    fun rename_freeName_renames() {
        val f = TestFiles.file(src, "old.txt", "x")
        assertEquals(File(src, "new.txt").absolutePath, Fs.rename(item(f), "new.txt"))
        assertEquals(listOf("new.txt"), TestFiles.names(src))
    }

    @Test
    fun rename_takenName_isRefusedAndBothFilesStay() {
        val f = TestFiles.file(src, "a.txt", "A")
        TestFiles.file(src, "b.txt", "B")
        assertNull(Fs.rename(item(f), "b.txt"))
        assertEquals("A", TestFiles.read(File(src, "a.txt")))
        assertEquals("B", TestFiles.read(File(src, "b.txt")))
    }

    @Test
    fun rename_caseOnly_onTheSameFile_isAllowed() {
        val f = TestFiles.file(src, "photo.JPG", "img")
        assertEquals(File(src, "photo.jpg").absolutePath, Fs.rename(item(f), "photo.jpg"))
        assertEquals(listOf("photo.jpg"), TestFiles.names(src))
        assertEquals("img", TestFiles.read(File(src, "photo.jpg")))
    }

    @Test
    fun rename_caseOnly_ontoAnotherFile_isRefused() {
        val lower = TestFiles.file(src, "a.txt", "lower")
        TestFiles.file(src, "A.txt", "upper")
        assertNull(Fs.rename(item(lower), "A.txt"))
        assertEquals("lower", TestFiles.read(File(src, "a.txt")))
        assertEquals("upper", TestFiles.read(File(src, "A.txt")))
    }

    @Test
    fun rename_invalidNames_areRefused() {
        val f = TestFiles.file(src, "a.txt", "x")
        assertNull(Fs.rename(item(f), "sub/b.txt"))
        assertNull(Fs.rename(item(f), ""))
        assertNull(Fs.rename(item(f), ".."))
        assertEquals(listOf("a.txt"), TestFiles.names(src))
    }

    @Test
    fun mkdirAndCreateFile_createOnceAndRefuseTakenOrBadNames() {
        val d = Fs.mkdir(src.absolutePath, "New folder")
        assertEquals(File(src, "New folder").absolutePath, d)
        assertTrue(File(src, "New folder").isDirectory)
        assertNull(Fs.mkdir(src.absolutePath, "New folder"))
        assertNull(Fs.mkdir(src.absolutePath, "a/b"))
        val f = Fs.createFile(src.absolutePath, "note.txt")
        assertEquals(File(src, "note.txt").absolutePath, f)
        assertEquals(0L, File(src, "note.txt").length())
        assertNull(Fs.createFile(src.absolutePath, "note.txt"))
        assertNull(Fs.createFile(src.absolutePath, "New folder"))
    }

    // ---------------------------------------------------------------- search

    private fun searchAll(root: File, q: String, hidden: Boolean, isActive: () -> Boolean = { true }): List<FileItem> {
        val out = ArrayList<FileItem>()
        Fs.search(root.absolutePath, q, hidden, isActive) { batch -> out.addAll(batch) }
        return out
    }

    @Test
    fun search_isCaseInsensitiveAndRecursive_skipsHiddenAndTrash() {
        TestFiles.file(src, "Report.PDF", "x")
        TestFiles.file(src, "deep/down/my report.txt", "x")
        TestFiles.folder(src, "REPORTS")
        TestFiles.file(src, "other.txt", "x")
        TestFiles.file(src, ".report-hidden", "x")
        TestFiles.file(src, ".UnicornTrash/123_report.txt", "x")
        val names = searchAll(src, "report", hidden = false).map { it.name }.toSet()
        assertEquals(setOf("Report.PDF", "my report.txt", "REPORTS"), names)
    }

    @Test
    fun search_includeHidden_findsDotfiles() {
        TestFiles.file(src, ".report-hidden", "x")
        TestFiles.file(src, ".cfg/report.ini", "x")
        val names = searchAll(src, "REPORT", hidden = true).map { it.name }.toSet()
        assertEquals(setOf(".report-hidden", "report.ini"), names)
    }

    @Test
    fun search_stopsWhenNoLongerActive() {
        TestFiles.file(src, "report.txt", "x")
        assertTrue(searchAll(src, "report", hidden = true, isActive = { false }).isEmpty())
        assertTrue(searchAll(src, "   ", hidden = true).isEmpty())
    }

    // ---------------------------------------------------------------- content

    @Test
    fun checksum_matchesKnownDigests() {
        val f = TestFiles.file(src, "abc.txt", "abc")
        assertEquals("900150983cd24fb0d6963f7d28e17f72", Fs.checksum(f.absolutePath, "MD5") { true })
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Fs.checksum(f.absolutePath, "SHA-1") { true })
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Fs.checksum(f.absolutePath, "SHA-256") { true })
        val empty = TestFiles.bytesFile(src, "empty", ByteArray(0))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Fs.checksum(empty.absolutePath, "SHA-256") { true })
    }

    @Test
    fun checksum_cancelledOrFolder_returnsNull() {
        val f = TestFiles.file(src, "abc.txt", "abc")
        assertNull(Fs.checksum(f.absolutePath, "MD5") { false })
        assertNull(Fs.checksum(src.absolutePath, "MD5") { true })
    }

    @Test
    fun writeTextThenReadText_roundTripsCrlfAndUnicode() {
        val path = File(src, "notes.txt").absolutePath
        val text = "line one\r\nline two\r\nünïcødé ✓\n"
        assertTrue(Fs.writeText(path, text))
        assertEquals(text, Fs.readText(path, 1 shl 20))
        assertArrayEquals(text.toByteArray(Charsets.UTF_8), File(path).readBytes())
    }

    @Test
    fun writeText_replacesExistingFileAndLeavesNoTempFile() {
        val f = TestFiles.file(src, "notes.txt", "a much longer original text that must be fully replaced")
        assertTrue(Fs.writeText(f.absolutePath, "short"))
        assertEquals("short", TestFiles.read(f))
        assertEquals(listOf("notes.txt"), TestFiles.names(src))
    }

    @Test
    fun readText_stopsAtMaxBytes_andMissingFileGivesNull() {
        val f = TestFiles.file(src, "long.txt", "0123456789")
        assertEquals("0123", Fs.readText(f.absolutePath, 4))
        assertNull(Fs.readText(File(src, "missing.txt").absolutePath, 100))
    }

    @Test
    fun readBytes_returnsExactBytes_andNullWhenLarger() {
        val data = TestFiles.pattern(70_000)
        val f = TestFiles.bytesFile(src, "data.bin", data)
        assertArrayEquals(data, Fs.readBytes(f.absolutePath, 70_000))
        assertArrayEquals(data, Fs.readBytes(f.absolutePath, 1 shl 20))
        assertNull("never a prefix", Fs.readBytes(f.absolutePath, 69_999))
        val empty = TestFiles.bytesFile(src, "empty.bin", ByteArray(0))
        assertArrayEquals(ByteArray(0), Fs.readBytes(empty.absolutePath, 0))
        assertNull(Fs.readBytes(File(src, "missing.bin").absolutePath, 100))
        assertNull(Fs.readBytes(src.absolutePath, 100))
    }

    @Test
    fun writeBytes_replacesAtomically_keepsNoTempFile() {
        val f = TestFiles.file(src, "notes.bin", "a much longer original content that must be fully replaced by the new bytes")
        val bytes = byteArrayOf(0, 1, 2, 0xFF.toByte(), 0xFE.toByte(), 0x0D, 0x0A, 0x7F)
        assertTrue(Fs.writeBytes(f.absolutePath, bytes))
        assertArrayEquals(bytes, f.readBytes())
        assertEquals(listOf("notes.bin"), TestFiles.names(src))
        assertTrue(TestFiles.noTempFiles(tmp.root))
        val fresh = File(src, "new.bin")
        assertTrue(Fs.writeBytes(fresh.absolutePath, bytes))
        assertArrayEquals(bytes, Fs.readBytes(fresh.absolutePath, 100))
        assertFalse(Fs.writeBytes(src.absolutePath, bytes))
    }

    @Test
    fun writeText_stillUtf8() {
        val path = File(src, "u.txt").absolutePath
        val text = "ünïcødé ✓ 😀\r\n"
        assertTrue(Fs.writeText(path, text))
        assertArrayEquals(text.toByteArray(Charsets.UTF_8), File(path).readBytes())
        assertArrayEquals(text.toByteArray(Charsets.UTF_8), Fs.readBytes(path, 1 shl 20))
    }

    @Test
    fun dirStatsAndTotalSize_countEverythingBelow() {
        TestFiles.file(src, "a.txt", "abc")
        TestFiles.file(src, "sub/b.txt", "hello")
        TestFiles.folder(src, "sub/deeper")
        val st = Fs.dirStats(src.absolutePath) { true }
        assertEquals(DirStats(8, 2, 2), st)
        val single = TestFiles.file(dst, "c.txt", "1234567")
        assertEquals(15L, Fs.totalSize(listOf(item(src), item(single)), { true }))
    }

    @Test
    fun itemOfAndExists_reportFilesAndMissingPaths() {
        val f = TestFiles.file(src, "a.txt", "abc")
        val found = Fs.itemOf(f.absolutePath)
        assertNotNull(found)
        assertEquals(3L, found!!.size)
        assertFalse(found.isDir)
        assertTrue(Fs.exists(f.absolutePath))
        assertNull(Fs.itemOf(File(src, "missing").absolutePath))
        assertFalse(Fs.exists(File(src, "missing").absolutePath))
    }
}
