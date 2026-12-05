package com.karthik.unicorn

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Home screen, drawer and the file browser: listing, hidden files, copy and paste, delete and undo, rename. */
@RunWith(AndroidJUnit4::class)
class BrowserScreenTest : ScreenTestBase() {

    @Test
    fun homeShowsStorageLibraryToolsAndDrawerOpens() {
        waitShown(text("Internal storage"), longWait)
        waitShown(text("LIBRARY")) // SectionTitle shows titles in capitals
        for (tile in listOf("Images", "Videos", "Music", "Documents")) waitShown(clickableText(tile))

        // The Tools tiles sit below the Library tiles; on a small screen they need a scroll.
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(clickableText("Recycle bin"))
        waitShown(text("TOOLS"))
        for (tile in listOf("Vault", "Recycle bin", "Ask Claude")) waitShown(clickableText(tile))

        tapButton("Menu")
        showDrawerItem("Device root")
        showDrawerItem("Organise with Claude")

        pressBack()
        waitGone(drawerItem("Device root"))
        waitShown(text("Unicorn Explorer"))
    }

    @Test
    fun browseToFolderListsFilesAndHiddenFileNeedsShowHidden() {
        files.text("visible-alpha.txt", "alpha\n")
        files.text("visible-beta.txt", "beta\n")
        files.text(".hidden-gamma.txt", "gamma\n")

        openBrowserAt(files.dir.absolutePath)
        waitRow("visible-alpha.txt")
        waitRow("visible-beta.txt")
        waitShown(text("1 hidden item"))
        assertFalse("a hidden file is listed while Show hidden files is off", isShown(text(".hidden-gamma.txt")))

        tapButton("More options")
        tapMenuItem("Show hidden files")
        waitRow(".hidden-gamma.txt")
        waitRow("visible-alpha.txt")
    }

    @Test
    fun copyAndPasteIntoSecondFolder() {
        val body = "copy me please\n"
        files.text("from/copy-me.txt", body)
        files.folder("to")

        openBrowserAt(files.path("from"))
        waitRow("copy-me.txt")
        selectByLongPress("copy-me.txt")
        tapText("Copy")
        waitShown(clickableText("Paste here"))
        waitShown(text("1 item to copy"))

        goToPath(files.path("to"))
        waitShown(text("This folder is empty"))
        tap(clickableText("Paste here") and isEnabled())

        waitFor("to/copy-me.txt on disk") { files.file("to/copy-me.txt").isFile }
        waitRow("copy-me.txt")
        assertEquals(body, files.read("to/copy-me.txt"))
        assertTrue("the original must stay where it was", files.file("from/copy-me.txt").isFile)
        assertEquals(body, files.read("from/copy-me.txt"))
    }

    @Test
    fun deleteUndoThenRestoreFromRecycleBin() {
        files.text("trash-me.txt", "throw me away\n")
        files.text("keep-me.txt", "stay\n")
        val victim = files.file("trash-me.txt")

        openBrowserAt(files.dir.absolutePath)
        waitRow("trash-me.txt")

        // Delete to the recycle bin, then Undo from the snackbar.
        deleteRow("trash-me.txt")
        waitFor("trash-me.txt gone from the folder") { !victim.exists() }
        tap(clickableText("Undo"))
        waitFor("trash-me.txt back in the folder") { victim.isFile }
        waitRow("trash-me.txt")

        // Delete again and restore it from the Recycle bin screen.
        deleteRow("trash-me.txt")
        waitFor("trash-me.txt gone from the folder") { !victim.exists() }
        tapButton("Menu")
        tapDrawerItem("Recycle bin")
        waitShown(text("Recycle bin"))
        tap(row("trash-me.txt"))
        tapMenuItem("Restore")
        waitFor("trash-me.txt back in the folder") { victim.isFile }
        assertEquals("throw me away\n", files.read("trash-me.txt"))
        assertTrue(files.file("keep-me.txt").isFile)
    }

    @Test
    fun renameThroughDialog() {
        files.text("old-name.txt", "rename me\n")

        openBrowserAt(files.dir.absolutePath)
        waitRow("old-name.txt")
        selectByLongPress("old-name.txt")
        tap(clickableText("Rename") and isEnabled())
        shown(inDialog(hasSetTextAction())).performTextReplacement("new-name.txt")
        tap(inDialog(clickableText("Rename")) and isEnabled())

        waitFor("new-name.txt on disk") { files.file("new-name.txt").isFile }
        assertFalse(files.file("old-name.txt").exists())
        assertEquals("rename me\n", files.read("new-name.txt"))
        waitRow("new-name.txt")
    }

    /** Long-press a row, Delete in the bottom bar, confirm (to the recycle bin) in the dialog. */
    @Test
    fun deleteFromImagesThenUndoBringsThePhotoBack() {
        // A real picture, known to Android's media index, so it is listed under Library > Images.
        val name = "undo-photo-" + System.currentTimeMillis() + ".png"
        val photo = files.file(name)
        val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.rgb(200, 120, 40))
        java.io.FileOutputStream(photo).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        MediaSync.scan(files.ctx, listOf(photo.absolutePath))
        waitFor("the photo in the media index", longWait) { inMediaIndex(photo.absolutePath) }

        waitShown(clickableText("Images"), longWait)
        tap(clickableText("Images"))
        waitRow(name, longWait)

        deleteRow(name)
        waitFor("the photo gone from its folder") { !photo.exists() }
        waitGone(row(name))
        tap(clickableText("Undo"))
        waitFor("the photo back in its folder") { photo.isFile }
        waitFor("the photo back in the media index", longWait) { inMediaIndex(photo.absolutePath) }
        waitRow(name, longWait)
    }

    private fun inMediaIndex(path: String): Boolean = try {
        files.ctx.contentResolver.query(
            android.provider.MediaStore.Files.getContentUri("external"),
            arrayOf(android.provider.MediaStore.Files.FileColumns.DATA),
            "_data = ? AND media_type = 1", arrayOf(path), null,
        )?.use { it.count > 0 } ?: false
    } catch (t: Throwable) { false }

    private fun deleteRow(name: String) {
        selectByLongPress(name)
        tapText("Delete")
        // The dialog checks in the background whether the file can go to the recycle bin; Delete is enabled after.
        waitShown(inDialog(textPart("recycle bin")))
        tap(inDialog(clickableText("Delete")) and isEnabled())
        waitGone(inDialog(hasText("Delete") and hasClickAction()))
    }
}
