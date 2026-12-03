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
import org.robolectric.shadows.ShadowEnvironment
import java.io.File

/**
 * The recycle bin. Trash only works inside a storage volume, and Fs.volumes starts from
 * Environment.getExternalStorageDirectory(), which Robolectric shadows: it is pointed at a
 * temporary folder here, so that folder is the primary volume and .UnicornTrash is made in it.
 */
@RunWith(RobolectricTestRunner::class)
class TrashTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var ctx: Context
    private lateinit var volume: File
    private lateinit var docs: File

    @Before
    fun setUp() {
        PrivShell.mode = AccessMode.NONE
        volume = tmp.root
        ShadowEnvironment.setExternalStorageDirectory(volume.toPath())
        ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("trash", Context.MODE_PRIVATE).edit().clear().commit()
        docs = TestFiles.folder(volume, "Documents")
    }

    @Test
    fun volumeRoot_isTheShadowedExternalStorage() {
        assertEquals(volume.absolutePath, Fs.primaryRoot())
        assertEquals(volume.absolutePath, Fs.volumeRootOf(ctx, File(docs, "a.txt").absolutePath))
    }

    @Test
    fun moveToTrash_thenEntries_thenRestore_bringsTheFileBack() {
        val f = TestFiles.file(docs, "report.txt", "quarterly")
        val e = Trash.moveToTrash(ctx, f.absolutePath)
        assertNotNull(e)
        assertFalse(f.exists())
        val inBin = File(e!!.trashPath)
        assertTrue(inBin.isFile)
        assertEquals(File(volume, Trash.DIR_NAME).absolutePath, inBin.parentFile!!.absolutePath)
        assertEquals(f.absolutePath, e.originalPath)
        assertEquals(9L, e.size)

        val list = Trash.entries(ctx)
        assertEquals(1, list.size)
        assertEquals(e.trashPath, list[0].trashPath)
        assertEquals(f.absolutePath, list[0].originalPath)

        assertEquals(f.absolutePath, Trash.restore(ctx, list[0]))
        assertEquals("quarterly", TestFiles.read(f))
        assertFalse(inBin.exists())
        assertTrue(Trash.entries(ctx).isEmpty())
    }

    @Test
    fun restore_whenOriginalNameIsTaken_restoresUnderAFreeName() {
        val f = TestFiles.file(docs, "a.txt", "trashed")
        val e = Trash.moveToTrash(ctx, f.absolutePath)!!
        TestFiles.file(docs, "a.txt", "new file in its place")
        val back = Trash.restore(ctx, e)
        assertEquals(File(docs, "a (1).txt").absolutePath, back)
        assertEquals("new file in its place", TestFiles.read(File(docs, "a.txt")))
        assertEquals("trashed", TestFiles.read(File(docs, "a (1).txt")))
    }

    @Test
    fun moveToTrash_folder_keepsContentsAndRecreatesMissingParentOnRestore() {
        val dir = TestFiles.folder(docs, "Project")
        TestFiles.file(dir, "src/main.kt", "fun main() {}")
        TestFiles.file(dir, "README", "hi")
        val before = TestFiles.snapshot(dir)
        val e = Trash.moveToTrash(ctx, dir.absolutePath)!!
        assertTrue(e.isDir)
        assertEquals(15L, e.size)
        assertFalse(dir.exists())
        docs.deleteRecursively()
        assertEquals(dir.absolutePath, Trash.restore(ctx, e))
        assertEquals(before, TestFiles.snapshot(dir))
    }

    @Test
    fun entries_areNewestFirst() {
        val a = Trash.moveToTrash(ctx, TestFiles.file(docs, "a.txt", "a").absolutePath)!!
        val b = Trash.moveToTrash(ctx, TestFiles.file(docs, "b.txt", "b").absolutePath)!!
        val prefs = ctx.getSharedPreferences("trash", Context.MODE_PRIVATE)
        prefs.edit().putString(a.trashPath, "1000|${a.originalPath}").putString(b.trashPath, "2000|${b.originalPath}").commit()
        assertEquals(listOf(b.trashPath, a.trashPath), Trash.entries(ctx).map { it.trashPath })
    }

    @Test
    fun entries_dropIndexLinesWhoseFileIsGone() {
        val e = Trash.moveToTrash(ctx, TestFiles.file(docs, "a.txt", "a").absolutePath)!!
        File(e.trashPath).delete()
        assertTrue(Trash.entries(ctx).isEmpty())
        assertFalse(ctx.getSharedPreferences("trash", Context.MODE_PRIVATE).contains(e.trashPath))
    }

    @Test
    fun purge_deletesForGood() {
        val dir = TestFiles.folder(docs, "old")
        TestFiles.file(dir, "x/y.bin", "zzz")
        val e = Trash.moveToTrash(ctx, dir.absolutePath)!!
        assertTrue(Trash.purge(ctx, e))
        assertFalse(File(e.trashPath).exists())
        assertFalse(dir.exists())
        assertTrue(Trash.entries(ctx).isEmpty())
    }

    @Test
    fun purgeExpired_removesOnlyEntriesOlderThanKeepDays() {
        val old = Trash.moveToTrash(ctx, TestFiles.file(docs, "old.txt", "o").absolutePath)!!
        val fresh = Trash.moveToTrash(ctx, TestFiles.file(docs, "fresh.txt", "f").absolutePath)!!
        val longAgo = System.currentTimeMillis() - (Trash.KEEP_DAYS + 1) * 24L * 60 * 60 * 1000
        ctx.getSharedPreferences("trash", Context.MODE_PRIVATE).edit()
            .putString(old.trashPath, "$longAgo|${old.originalPath}").commit()
        assertEquals(1, Trash.purgeExpired(ctx))
        assertFalse(File(old.trashPath).exists())
        assertTrue(File(fresh.trashPath).exists())
        assertEquals(listOf(fresh.trashPath), Trash.entries(ctx).map { it.trashPath })
    }

    @Test
    fun empty_removesEverything() {
        Trash.moveToTrash(ctx, TestFiles.file(docs, "a.txt", "a").absolutePath)
        Trash.moveToTrash(ctx, TestFiles.file(docs, "b.txt", "b").absolutePath)
        Trash.moveToTrash(ctx, TestFiles.folder(docs, "c").absolutePath)
        assertEquals(3, Trash.empty(ctx))
        assertTrue(Trash.entries(ctx).isEmpty())
        assertEquals(listOf(".nomedia"), TestFiles.names(File(volume, Trash.DIR_NAME)))
    }

    @Test
    fun canTrash_isFalseInsideTheBinForTheVolumeRootAndForMissingPaths() {
        val f = TestFiles.file(docs, "a.txt", "a")
        assertTrue(Trash.canTrash(ctx, f.absolutePath))
        val e = Trash.moveToTrash(ctx, f.absolutePath)!!
        assertFalse(Trash.canTrash(ctx, e.trashPath))
        assertNull(Trash.moveToTrash(ctx, e.trashPath))
        assertFalse(Trash.canTrash(ctx, File(volume, Trash.DIR_NAME).absolutePath))
        assertFalse(Trash.canTrash(ctx, volume.absolutePath))
        assertFalse(Trash.canTrash(ctx, File(docs, "missing.txt").absolutePath))
        assertNull(Trash.moveToTrash(ctx, File(docs, "missing.txt").absolutePath))
    }

    @Test
    fun canTrash_isFalseOutsideAnyVolume() {
        val outside = File(ctx.filesDir, "private.txt")
        outside.parentFile?.mkdirs()
        outside.writeText("x")
        assertFalse(Trash.canTrash(ctx, outside.absolutePath))
        assertNull(Trash.moveToTrash(ctx, outside.absolutePath))
        assertTrue(outside.exists())
    }
}
