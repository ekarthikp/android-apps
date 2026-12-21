package com.karthik.unicorn

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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

/** The things that go wrong when files are copied: a stop halfway, a full or fussy drive, an app that is killed. */
@RunWith(RobolectricTestRunner::class)
class ReliableCopyTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var src: File
    private lateinit var dst: File
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        PrivShell.mode = AccessMode.NONE
        src = tmp.newFolder("src")
        dst = tmp.newFolder("dst")
    }

    @Test fun stoppedCopy_leavesNoHalfFile_andCanCarryOn() {
        for (i in 1..6) TestFiles.bytesFile(src, "set/$i.bin", TestFiles.pattern(300_000 + i))
        var moved = 0L
        val stop = OpCallbacks(isActive = { moved < 900_000 }, onProgress = { _, n -> moved += n })
        assertNull(Fs.copy(Fs.toItem(File(src, "set")), dst.absolutePath, Conflict.REPLACE, stop))
        assertTrue("no half-written file", TestFiles.noTempFiles(dst))
        for (f in File(dst, "set").listFiles() ?: emptyArray()) assertEquals("only whole files", TestFiles.sha256(File(src, "set/" + f.name)), TestFiles.sha256(f))
        val had = File(dst, "set").list()?.size ?: 0
        assertTrue("it stopped halfway", had in 1..5)

        var written = 0
        val again = OpCallbacks(skipSame = true, onProgress = { _, _ -> written++ })
        assertNotNull(Fs.copy(Fs.toItem(File(src, "set")), dst.absolutePath, Conflict.REPLACE, again))
        assertEquals(TestFiles.snapshot(File(src, "set")), TestFiles.snapshot(File(dst, "set")))
    }

    @Test fun checkedCopy_isTheSameFile() {
        val f = TestFiles.bytesFile(src, "a.bin", TestFiles.pattern(700_001))
        val to = Fs.copy(Fs.toItem(f), dst.absolutePath, Conflict.KEEP_BOTH, OpCallbacks(verify = true))
        assertEquals(TestFiles.sha256(f), TestFiles.sha256(File(to!!)))
    }

    @Test fun namesAWindowsDriveCannotHold_areChanged() {
        val l = Fs.limitsFor("vfat")!!
        val fixed = l.fix("What? 10:30 \"draft\".txt")
        assertTrue(fixed, fixed.none { it in l.badChars })
        assertTrue(fixed, fixed.endsWith(".txt"))
        assertEquals("plain.txt", l.fix("plain.txt"))
        assertNull(Fs.limitsFor("ext4"))
        assertEquals(4L * 1024 * 1024 * 1024 - 1, l.maxFile)
    }

    @Test fun noteAboutARunningCopy_survivesOddNames() {
        val names = listOf("/a/line\nbreak.txt", "/a/back\\slash", "/a/😀 b", "/a/\\n")
        CopyNote.write(ctx, names, "/dest\nfolder", true)
        val n = CopyNote.read(ctx)!!
        assertEquals(names, n.sources)
        assertEquals("/dest\nfolder", n.dest)
        assertTrue(n.move)
        CopyNote.clear(ctx)
        assertNull(CopyNote.read(ctx))
    }

    @Test fun historyKeepsEverythingNeededToUndo() {
        HistoryLog.clear(ctx)
        val a = HistoryLog.add(ctx, ActKind.MOVE, "Moved \"x\u0001y\"\nnew line", "to B", listOf("/a/one" to "/b/one", "/a/t\\wo\n" to "/b/t\\wo\n"))
        val b = HistoryLog.decode(HistoryLog.encode(a).replace("x\u0001y", "xy"))
        assertEquals(a.pairs, HistoryLog.find(ctx, a.id)!!.pairs)
        assertTrue(a.canUndo)
        HistoryLog.setUndone(ctx, a.id)
        assertFalse(HistoryLog.find(ctx, a.id)!!.canUndo)
        assertNull("rubbish on disk is skipped", HistoryLog.decode("not a line"))
        assertTrue(b == null || b.kind == ActKind.MOVE)
        assertFalse("deleted for good can't be undone", Act(1, System.currentTimeMillis(), ActKind.DELETE, "", "", listOf("/a" to "")).canUndo)
    }

    @Test fun onlyTheLast300ThingsAreKept() {
        HistoryLog.clear(ctx)
        repeat(310) { HistoryLog.add(ctx, ActKind.CREATE, "n$it", "", emptyList()) }
        val all = HistoryLog.all(ctx)
        assertEquals(300, all.size)
        assertEquals("n309", all.first().text)
        assertEquals("ids never repeat", 300, all.map { it.id }.toSet().size)
    }

    @Test fun headingsNeverRepeat() {
        val now = System.currentTimeMillis()
        val items = List(40) { i -> FileItem("/x/$i", "$i." + listOf("jpg", "pdf", "txt", "zip")[i % 4], i % 9 == 0, (i * 40_000_000L), now - i * 86_400_000L * 3) }
        for (by in SortBy.entries) {
            val sorted = sortItems(items, by, asc = false, foldersFirst = i(by))
            val s = listSections(sorted, by, now) ?: continue
            assertEquals(s.map { it.label }.distinct(), s.map { it.label })
            assertEquals(sorted, s.flatMap { it.items })
        }
    }

    private fun i(by: SortBy) = by != SortBy.SIZE

    @Test fun readAloud_splitsIntoSentences() {
        assertEquals(listOf("Shopping", "Milk.", "Eggs and bread."), TextReader.split("# Shopping\n\n- [ ] Milk. Eggs and bread.\n---"))
        assertTrue(TextReader.split("word ".repeat(1000)).all { it.length <= 600 })
        assertTrue(TextReader.split("").isEmpty())
    }
}
