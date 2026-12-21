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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Home screen, drawer and the file browser: listing, hidden files, copy and paste, delete and undo, rename. */
@RunWith(AndroidJUnit4::class)
class BrowserScreenTest : ScreenTestBase() {

    @Test
    fun homeShowsStorageAndLibrary_andTheDockOpensEveryPlace() {
        waitShown(text("Internal storage"), longWait)
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Archives") and hasClickAction())
        for (tile in listOf("Images", "Videos", "Music", "Documents")) waitShown(clickableText(tile))

        tapDock("Tools")
        for (row in listOf("Unicorn Text", "Theme Studio", "Tidy up")) waitShown(clickableText(row))
        openTool("Vault")
        waitShown(text("Vault"))
        pressBack()

        tapDock("Files")
        waitShown(button("Drives and places"))
        tapButton("Drives and places")
        waitShown(text("Go to"))
        waitShown(clickableText("Internal storage"))
        pressBack()
        tapDock("Home")
        waitShown(text("Internal storage"))
    }

    @Test
    fun browseToFolderListsFilesAndHiddenFileNeedsShowHidden() {
        files.text("visible-alpha.txt", "alpha\n")
        files.text("visible-beta.txt", "beta\n")
        files.text(".hidden-gamma.txt", "gamma\n")

        openBrowserAt(files.dir.absolutePath)
        waitRow("visible-alpha.txt")
        waitRow("visible-beta.txt")
        waitShown(text("Show 1 hidden item"))
        assertFalse("a hidden file is listed while Show hidden files is off", isShown(text(".hidden-gamma.txt")))

        tapButton("More")
        tapMenuItem("Hidden files")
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
        waitShown(clickableText("Copy here"))
        waitShown(clickableText("Move here"))

        goToPath(files.path("to"))
        waitShown(text("This folder is empty"))
        tap(clickableText("Copy here") and isEnabled())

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

        // Delete goes to the bin at once; Undo is in the message above the dock.
        deleteRow("trash-me.txt")
        waitFor("trash-me.txt gone from the folder") { !victim.exists() }
        tap(clickableText("Undo"))
        waitFor("trash-me.txt back in the folder") { victim.isFile }
        waitRow("trash-me.txt")

        // Delete again and restore it from the Bin screen.
        deleteRow("trash-me.txt")
        waitFor("trash-me.txt gone from the folder") { !victim.exists() }
        openTool("Bin")
        tap(row("trash-me.txt"))
        tapText("Restore")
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
        tapText("More")
        tapText("Rename")
        shown(inDialog(hasSetTextAction())).performTextReplacement("new-name.txt")
        tap(inDialog(clickableText("Rename")) and isEnabled())

        waitFor("new-name.txt on disk") { files.file("new-name.txt").isFile }
        assertFalse(files.file("old-name.txt").exists())
        assertEquals("rename me\n", files.read("new-name.txt"))
        waitRow("new-name.txt")
    }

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
        // Images is a wall of pictures: the name is there for screen readers only.
        val tile = button(name)
        waitShown(tile, longWait)

        longPress(tile)
        waitShown(text("1 selected"))
        tapText("Delete")
        waitFor("the photo gone from its folder") { !photo.exists() }
        waitGone(tile)
        tap(clickableText("Undo"))
        waitFor("the photo back in its folder") { photo.isFile }
        waitFor("the photo back in the media index", longWait) { inMediaIndex(photo.absolutePath) }
        waitShown(tile, longWait)
    }

    private fun inMediaIndex(path: String): Boolean = try {
        files.ctx.contentResolver.query(
            android.provider.MediaStore.Files.getContentUri("external"),
            arrayOf(android.provider.MediaStore.Files.FileColumns.DATA),
            "_data = ? AND media_type = 1", arrayOf(path), null,
        )?.use { it.count > 0 } ?: false
    } catch (t: Throwable) { false }

    /** Long-press a row, then Delete in the dock. No question is asked: the file goes to the bin and can come back. */
    private fun deleteRow(name: String) {
        selectByLongPress(name)
        tapText("Delete")
    }

    @Test
    fun undoInHistoryTakesBackARename() {
        files.text("before.txt", "same file\n")
        openBrowserAt(files.dir.absolutePath)
        waitRow("before.txt")
        selectByLongPress("before.txt")
        tapText("More")
        tapText("Rename")
        shown(inDialog(hasSetTextAction())).performTextReplacement("after.txt")
        tap(inDialog(clickableText("Rename")) and isEnabled())
        waitFor("after.txt on disk") { files.file("after.txt").isFile }
        openTool("History")
        waitShown(textPart("Renamed “before.txt”"))
        rule.onAllNodes(clickableText("Undo")).onFirst().performClick()
        waitFor("before.txt back") { files.file("before.txt").isFile && !files.file("after.txt").exists() }
    }

    @Test
    fun searchUnderstandsKindsAndSizes() {
        files.text("report-one.pdf", "x")
        files.text("report-two.txt", "x")
        files.text("deep/down/report-three.pdf", "x")
        openBrowserAt(files.dir.absolutePath)
        waitRow("report-one.pdf")
        tapButton("Search")
        shown(hasTestTag("search")).performTextReplacement("report pdf")
        waitRow("report-one.pdf")
        waitRow("report-three.pdf")
        waitGone(row("report-two.txt"))
    }
}
