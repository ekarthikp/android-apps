package com.karthik.unicorn

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The text viewer (selection across lines, the 1.1 crash), the text editor, and every other built-in viewer. */
@RunWith(AndroidJUnit4::class)
class ViewerScreenTest : ScreenTestBase() {

    @Test
    fun textViewerSurvivesDragSelectionWhileScrolling() {
        files.numberedLines("big-2000.txt", 2000)

        openBrowserAt(files.dir.absolutePath)
        tap(row("big-2000.txt"))
        waitShown(textPart("Line 00001 of 2000"), longWait)
        waitShown(textPart(" lines  ·  "))

        // Scroll the line list half way.
        rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(1000)
        waitShown(textPart("Line 01001 of 2000"))

        // The 1.1 crash gesture on the scrolling list of lines.
        longPressAndDragPastBottom(rule.onAllNodes(hasScrollToIndexAction()).onFirst())
        waitShown(text("big-2000.txt"))
        assertTrue("the viewer must still show the file", isShown(textPart(" of 2000: the quick brown fox")))

        // "Select text": the whole file in one field. Same gesture there.
        tapButton("More")
        tapMenuItem("Select text")
        waitShown(text("Long-press, then drag the handles"))
        longPressAndDragPastBottom(shown(textPart("Line 00001 of 2000")))
        waitShown(text("big-2000.txt"))
        waitShown(text("Long-press, then drag the handles"))

        // "Copy all" puts the whole file on the clipboard (checked only where the device clipboard reads back).
        val canCheck = clipboardWorks()
        tapButton("More")
        tapMenuItem("Copy all")
        if (canCheck) {
            val cm = files.ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            waitFor("the whole file on the clipboard") {
                val clip: String = rule.runOnUiThread { cm.primaryClip?.getItemAt(0)?.text?.toString() ?: "" }
                clip.startsWith("Line 00001 of 2000") && clip.contains("Line 02000 of 2000")
            }
        }

        tapButton("Done selecting")
        waitShown(textPart(" lines  ·  "))
        waitShown(text("big-2000.txt"))
    }

    @Test
    fun textEditorTypesAndSaves() {
        files.text("edit-me.txt", "First line of the note\n")

        openBrowserAt(files.dir.absolutePath)
        tap(row("edit-me.txt"))
        waitShown(textPart("First line of the note"), longWait)

        tapButton("Edit")
        waitShown(text("Editing"))
        shown(hasSetTextAction()).performTextInput("Typed by the screen test. ")
        waitShown(text("Edited"))
        tap(button("Save") and isEnabled())

        waitFor("the typed text saved in edit-me.txt") { files.read("edit-me.txt").contains("Typed by the screen test.") }
        val saved = files.read("edit-me.txt")
        assertTrue("the old text must still be there: $saved", saved.contains("First line of the note"))
        waitShown(text("Editing"))
    }

    @Test
    fun everyViewerOpensAndBackReturnsToBrowser() {
        files.png("picture.png")
        files.pdf("paper.pdf", "PDF made by the screen test")
        files.zip("bundle.zip", linkedMapOf("inner-one.txt" to "one\n", "inner-two.txt" to "two\n"))
        files.text("readme.md", "# Heading\n\nMarkdown body line for the screen test.\n")
        files.docx("report.docx", "Docx paragraph from the screen test")

        openBrowserAt(files.dir.absolutePath)
        waitRow("picture.png")

        // Image
        tap(row("picture.png"))
        waitShown(text("1 / 1"), longWait)
        waitShown(hasContentDescription("picture.png"), longWait)
        backToBrowser()

        // PDF
        tap(row("paper.pdf"))
        waitShown(text("Page 1 of 1"), longWait)
        backToBrowser()

        // Zip: the archive browser lists its entries
        tap(row("bundle.zip"))
        waitShown(row("inner-one.txt"), longWait)
        waitShown(row("inner-two.txt"))
        backToBrowser()

        // Markdown: opens as text, and its preview renders
        tap(row("readme.md"))
        waitShown(textPart("Markdown body line for the screen test"), longWait)
        tapButton("More")
        tapMenuItem("Preview")
        waitShown(button("Find in page"), longWait)
        pressBack()
        waitShown(button("Find"))
        backToBrowser()

        // Word document
        tap(row("report.docx"))
        waitShown(textPart("Docx paragraph from the screen test"), longWait)
        backToBrowser()

        waitRow("picture.png")
    }
}
