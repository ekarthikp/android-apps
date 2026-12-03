package com.karthik.unicorn

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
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

/**
 * Vault storage (setUp, unlock, import, open, export, lock, second PIN, change PIN) on the
 * Robolectric app's files and cache folders. Fingerprint unlock is out of scope.
 */
@RunWith(RobolectricTestRunner::class)
class VaultTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext<Context>()
        forgetVaultContext()
        Vault.lock()
        File(ctx.filesDir, "vault").deleteRecursively()
        File(ctx.cacheDir, "vault_tmp").deleteRecursively()
        ctx.getSharedPreferences("vault_guard", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        Vault.lock()
        forgetVaultContext()
    }

    /**
     * Vault is a process-wide object that keeps the first application context it sees (fine in the
     * app, which has one). Each Robolectric test has a new application with new folders, so the
     * remembered context is cleared before and after every test.
     */
    private fun forgetVaultContext() {
        val field = Vault::class.java.getDeclaredField("appCtx")
        field.isAccessible = true
        field.set(null, null)
    }

    private fun pin(s: String): CharArray = s.toCharArray()

    private fun entryNamed(name: String): VaultEntry = Vault.entries(ctx)!!.first { it.name == name }

    @Test
    fun setUp_createsAndOpensVault_onlyOnce() {
        assertFalse(Vault.isSetUp(ctx))
        assertFalse(Vault.setUp(ctx, pin("12")))
        assertTrue(Vault.setUp(ctx, pin("1234")))
        assertTrue(Vault.isSetUp(ctx))
        assertTrue(Vault.isUnlocked)
        assertEquals(emptyList<VaultEntry>(), Vault.entries(ctx))
        assertFalse(Vault.setUp(ctx, pin("5678")))
    }

    @Test
    fun unlock_rightPinOpens_wrongPinFails() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        Vault.lock()
        assertFalse(Vault.isUnlocked)
        assertNull(Vault.entries(ctx))
        val wrong = Vault.unlock(ctx, pin("9999"))
        assertFalse(wrong.ok)
        assertFalse(Vault.isUnlocked)
        val right = Vault.unlock(ctx, pin("1234"))
        assertTrue(right.ok)
        assertTrue(Vault.isUnlocked)
        assertNotNull(Vault.entries(ctx))
    }

    @Test
    fun importFiles_withDeleteOriginals_removesOriginalsAndOpenFileGivesSameBytes() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val photo = TestFiles.bytesFile(tmp.root, "photo.jpg", TestFiles.pattern(300_000))
        val note = TestFiles.file(tmp.root, "note.txt", "secret note")
        val photoBytes = photo.readBytes()
        val n = Vault.importFiles(ctx, listOf(photo.absolutePath, note.absolutePath), true, OpCallbacks())
        assertEquals(2, n)
        assertFalse(photo.exists())
        assertFalse(note.exists())
        val names = Vault.entries(ctx)!!.map { it.name }.toSet()
        assertEquals(setOf("photo.jpg", "note.txt"), names)
        val opened = Vault.openFile(ctx, entryNamed("photo.jpg"), OpCallbacks())
        assertNotNull(opened)
        assertArrayEquals(photoBytes, File(opened!!).readBytes())
        assertEquals(File(File(ctx.cacheDir, "vault_tmp"), "photo.jpg").absolutePath, opened)
    }

    @Test
    fun importFiles_folder_keepsRelativeNamesAndExportRestoresIdenticalFiles() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val album = TestFiles.folder(tmp.root, "album")
        TestFiles.file(album, "a.txt", "alpha")
        TestFiles.bytesFile(album, "sub/b.bin", TestFiles.pattern(150_000))
        val before = TestFiles.snapshot(album)
        assertEquals(2, Vault.importFiles(ctx, listOf(album.absolutePath), true, OpCallbacks()))
        assertFalse("the emptied folder is removed", album.exists())
        val names = Vault.entries(ctx)!!.map { it.name }.toSet()
        assertEquals(setOf("album/a.txt", "album/sub/b.bin"), names)
        for (e in Vault.entries(ctx)!!) {
            val back = Vault.export(ctx, e, OpCallbacks())
            assertNotNull(back)
        }
        assertEquals(before, TestFiles.snapshot(album))
        assertEquals(2, Vault.entries(ctx)!!.size)
    }

    @Test
    fun export_whenNameIsTaken_keepsBothFiles() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val f = TestFiles.file(tmp.root, "doc.txt", "from vault")
        assertEquals(1, Vault.importFiles(ctx, listOf(f.absolutePath), true, OpCallbacks()))
        TestFiles.file(tmp.root, "doc.txt", "new file")
        val back = Vault.export(ctx, entryNamed("doc.txt"), OpCallbacks())
        assertEquals(File(tmp.root, "doc (1).txt").absolutePath, back)
        assertEquals("new file", TestFiles.read(File(tmp.root, "doc.txt")))
        assertEquals("from vault", TestFiles.read(File(tmp.root, "doc (1).txt")))
    }

    @Test
    fun importFiles_withoutDelete_keepsOriginals_andLockedVaultImportsNothing() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val f = TestFiles.file(tmp.root, "keep.txt", "stay")
        assertEquals(1, Vault.importFiles(ctx, listOf(f.absolutePath), false, OpCallbacks()))
        assertTrue(f.exists())
        Vault.lock()
        assertEquals(0, Vault.importFiles(ctx, listOf(f.absolutePath), true, OpCallbacks()))
        assertTrue(f.exists())
    }

    @Test
    fun lock_wipesDecryptedTempFiles() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val f = TestFiles.file(tmp.root, "x.txt", "temp copy")
        assertEquals(1, Vault.importFiles(ctx, listOf(f.absolutePath), false, OpCallbacks()))
        val opened = Vault.openFile(ctx, entryNamed("x.txt"), OpCallbacks())!!
        assertTrue(File(opened).exists())
        Vault.lock()
        assertFalse(File(opened).exists())
        assertFalse(File(ctx.cacheDir, "vault_tmp").exists())
        assertFalse(Vault.isUnlocked)
    }

    @Test
    fun filesSurviveLockAndUnlock() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val f = TestFiles.file(tmp.root, "diary.txt", "dear diary")
        assertEquals(1, Vault.importFiles(ctx, listOf(f.absolutePath), true, OpCallbacks()))
        Vault.lock()
        assertTrue(Vault.unlock(ctx, pin("1234")).ok)
        val opened = Vault.openFile(ctx, entryNamed("diary.txt"), OpCallbacks())!!
        assertEquals("dear diary", TestFiles.read(File(opened)))
    }

    @Test
    fun secondPin_opensASeparateVault() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val mine = TestFiles.file(tmp.root, "mine.txt", "real")
        assertEquals(1, Vault.importFiles(ctx, listOf(mine.absolutePath), true, OpCallbacks()))
        assertNull(Vault.setSecondPin(ctx, pin("5678")))
        assertTrue(Vault.hasSecondPin(ctx))
        Vault.lock()

        assertTrue(Vault.unlock(ctx, pin("5678")).ok)
        assertEquals(emptyList<VaultEntry>(), Vault.entries(ctx))
        assertFalse(Vault.canManageSecondPin())
        val decoy = TestFiles.file(tmp.root, "decoy.txt", "boring")
        assertEquals(1, Vault.importFiles(ctx, listOf(decoy.absolutePath), true, OpCallbacks()))
        assertEquals(listOf("decoy.txt"), Vault.entries(ctx)!!.map { it.name })
        Vault.lock()

        assertTrue(Vault.unlock(ctx, pin("1234")).ok)
        assertEquals(listOf("mine.txt"), Vault.entries(ctx)!!.map { it.name })
        assertTrue(Vault.canManageSecondPin())
    }

    @Test
    fun setSecondPin_sameAsMainPin_isRefused() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        assertNotNull(Vault.setSecondPin(ctx, pin("1234")))
        assertFalse(Vault.hasSecondPin(ctx))
    }

    @Test
    fun changePin_keepsFilesReadable_andOldPinStopsWorking() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val f = TestFiles.file(tmp.root, "keep.txt", "still here")
        assertEquals(1, Vault.importFiles(ctx, listOf(f.absolutePath), true, OpCallbacks()))
        assertNotNull(Vault.changePin(ctx, pin("0000"), pin("4321")))
        assertNull(Vault.changePin(ctx, pin("1234"), pin("4321")))
        Vault.lock()
        assertFalse(Vault.unlock(ctx, pin("1234")).ok)
        assertTrue(Vault.unlock(ctx, pin("4321")).ok)
        val opened = Vault.openFile(ctx, entryNamed("keep.txt"), OpCallbacks())!!
        assertEquals("still here", TestFiles.read(File(opened)))
    }

    @Test
    fun delete_removesEntryAndBlob() {
        assertTrue(Vault.setUp(ctx, pin("1234")))
        val f = TestFiles.file(tmp.root, "gone.txt", "bye")
        assertEquals(1, Vault.importFiles(ctx, listOf(f.absolutePath), true, OpCallbacks()))
        val e = entryNamed("gone.txt")
        assertEquals(1, Vault.delete(ctx, listOf(e.id)))
        assertTrue(Vault.entries(ctx)!!.isEmpty())
        val blobs = File(ctx.filesDir, "vault/a/f").listFiles()?.map { it.name } ?: emptyList()
        assertFalse(blobs.contains(e.id))
    }
}
