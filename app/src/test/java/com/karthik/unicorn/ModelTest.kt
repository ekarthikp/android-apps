package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure helpers in Model.kt (plain JUnit, no Android). */
class ModelTest {

    private fun item(name: String, isDir: Boolean = false, size: Long = 0L, modified: Long = 0L) =
        FileItem("/x/$name", name, isDir, size, modified)

    @Test
    fun naturalCompare_ordersNumbersByValueAndIgnoresCase() {
        assertTrue(naturalCompare("file2", "file10") < 0)
        assertTrue(naturalCompare("file10", "file2") > 0)
        assertTrue(naturalCompare("apple", "Banana") < 0)
        assertEquals(0, naturalCompare("File7", "file7"))
        assertEquals(0, naturalCompare("img007", "img7"))
        assertTrue(naturalCompare("a", "ab") < 0)
        val sorted = listOf("file10", "File2", "file1", "file01b").sortedWith(Comparator { a, b -> naturalCompare(a, b) })
        assertEquals(listOf("file1", "file01b", "File2", "file10"), sorted)
    }

    @Test
    fun sortItems_byName_putsFoldersFirstInBothDirections() {
        val items = listOf(item("b10.txt"), item("Zeta", isDir = true), item("b2.txt"), item("alpha", isDir = true))
        val asc = sortItems(items, SortBy.NAME, asc = true, foldersFirst = true).map { it.name }
        assertEquals(listOf("alpha", "Zeta", "b2.txt", "b10.txt"), asc)
        val desc = sortItems(items, SortBy.NAME, asc = false, foldersFirst = true).map { it.name }
        assertEquals(listOf("Zeta", "alpha", "b10.txt", "b2.txt"), desc)
        val mixed = sortItems(items, SortBy.NAME, asc = true, foldersFirst = false).map { it.name }
        assertEquals(listOf("alpha", "b2.txt", "b10.txt", "Zeta"), mixed)
    }

    @Test
    fun sortItems_bySizeAndDate_breakTiesByName() {
        val items = listOf(item("b", size = 5, modified = 20), item("a", size = 5, modified = 10), item("c", size = 1, modified = 30))
        assertEquals(listOf("c", "a", "b"), sortItems(items, SortBy.SIZE, asc = true, foldersFirst = true).map { it.name })
        assertEquals(listOf("c", "b", "a"), sortItems(items, SortBy.DATE, asc = false, foldersFirst = true).map { it.name })
    }

    @Test
    fun extOf_handlesDotfilesTrailingDotsAndCase() {
        assertEquals("gz", extOf("archive.tar.gz"))
        assertEquals("jpg", extOf("PHOTO.JPG"))
        assertEquals("", extOf(".bashrc"))
        assertEquals("", extOf("noext"))
        assertEquals("", extOf("trailing."))
        assertEquals("", extOf(""))
    }

    @Test
    fun kindOfExt_mapsKnownExtensionsAndFallsBackToOther() {
        assertEquals(FileKind.IMAGE, kindOfExt("jpg"))
        assertEquals(FileKind.VIDEO, kindOfExt("mp4"))
        assertEquals(FileKind.VIDEO, kindOfExt("ts"))
        assertEquals(FileKind.AUDIO, kindOfExt("flac"))
        assertEquals(FileKind.PDF, kindOfExt("pdf"))
        assertEquals(FileKind.CODE, kindOfExt("kt"))
        assertEquals(FileKind.APK, kindOfExt("apk"))
        assertEquals(FileKind.ARCHIVE, kindOfExt("zip"))
        assertEquals(FileKind.MODEL, kindOfExt("litertlm"))
        assertEquals(FileKind.OTHER, kindOfExt("xyz"))
        assertEquals(FileKind.OTHER, kindOfExt(""))
        assertEquals(FileKind.TEXT, kindOfName("README.md"))
        assertEquals(FileKind.FOLDER, item("pics.jpg", isDir = true).kind)
    }

    @Test
    fun parentOf_nameOf_joinPath_edgeCases() {
        assertEquals("/", parentOf("/"))
        assertEquals("/", parentOf(""))
        assertEquals("/", parentOf("/a"))
        assertEquals("/a", parentOf("/a/b"))
        assertEquals("/a", parentOf("/a/b/"))
        assertEquals("/", nameOf("/"))
        assertEquals("b", nameOf("/a/b/"))
        assertEquals("b.txt", nameOf("/a/b.txt"))
        assertEquals("/a", joinPath("/", "a"))
        assertEquals("/x/a", joinPath("/x/", "a"))
        assertEquals("/x/a", joinPath("/x", "a"))
    }

    @Test
    fun splitName_keepsDotfilesWholeAndSplitsAtLastDot() {
        assertEquals("report.final" to ".pdf", splitName("report.final.pdf"))
        assertEquals(".env" to "", splitName(".env"))
        assertEquals("noext" to "", splitName("noext"))
        assertEquals("a" to ".", splitName("a."))
    }

    @Test
    fun formatSize_boundaries() {
        assertEquals("-", formatSize(-1))
        assertEquals("0 B", formatSize(0))
        assertEquals("1023 B", formatSize(1023))
        assertEquals("1.0 KB", formatSize(1024))
        assertEquals("1.5 KB", formatSize(1536))
        assertEquals("99.9 KB", formatSize(102297))
        assertEquals("100 KB", formatSize(102400))
        assertEquals("1.0 MB", formatSize(1024L * 1024))
        assertEquals("1.0 GB", formatSize(1024L * 1024 * 1024))
        assertEquals("1.0 TB", formatSize(1024L * 1024 * 1024 * 1024))
        assertEquals("2048 TB", formatSize(2048L * 1024 * 1024 * 1024 * 1024))
    }

    @Test
    fun fileItem_hiddenExtAndParent() {
        val f = FileItem("/s/docs/.secret.TXT", ".secret.TXT", false, 1, 1)
        assertTrue(f.isHidden)
        assertEquals("txt", f.ext)
        assertEquals("/s/docs", f.parent)
        assertEquals("", FileItem("/s/a.b", "a.b", true, 0, 0).ext)
    }
}
