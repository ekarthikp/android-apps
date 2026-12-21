package com.karthik.unicorn

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The text viewer (paged line selection and the document view, the 1.1 crash), the text editor, and every other built-in viewer. */
@RunWith(AndroidJUnit4::class)
class ViewerScreenTest : ScreenTestBase() {

    // ---------------------------------------------------------------- document view helpers
    // Compose matchers cannot see text inside the AndroidView, so these read the CodeEditText directly.

    private fun docText(): String {
        val main = rule.activity // read off the main thread: the getter goes through ActivityScenario
        return rule.runOnUiThread {
            val v = findCodeEditText(resumedActivity()?.window?.decorView) ?: findCodeEditText(main.window.decorView)
            v?.text?.toString() ?: ""
        }
    }

    private fun waitDocText(part: String, timeoutMs: Long = longWait) =
        waitFor("document text containing \"$part\"", timeoutMs) { docText().contains(part) }

    /** Inserts at the cursor, like typing. */
    private fun typeInDoc(s: String) {
        val main = rule.activity
        rule.runOnUiThread {
            val v = findCodeEditText(resumedActivity()?.window?.decorView) ?: findCodeEditText(main.window.decorView)
            if (v != null) v.text.insert(v.selectionEnd.coerceAtLeast(0), s)
        }
        rule.waitForIdle()
    }

    @Test
    fun textViewerSurvivesDragSelectionWhileScrolling() {
        files.numberedLines("big-40000.txt", 40000) // over 2 MB: paged viewer
        files.numberedLines("big-2000.txt", 2000) // document view

        openBrowserAt(files.dir.absolutePath)

        // Paged part: scroll half way, then the 1.1 crash gesture on the list of rows.
        tap(row("big-40000.txt"))
        waitShown(textPart("Line 00001 of 40000"), longWait)
        waitShown(textPart(" lines, "), longWait) // indexing finished
        rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(20000)
        waitShown(textPart("Line 20001 of 40000"))

        longPressAndDragPastBottom(rule.onAllNodes(hasScrollToIndexAction()).onFirst())
        waitShown(textPart(" selected"))
        assertTrue("the viewer must still show the file", isShown(textPart(" of 40000: the quick brown fox")))
        tapButton("Close selection")
        waitShown(text("big-40000.txt"))
        backToBrowser()

        // Document part: the same gesture on the EditText.
        tap(row("big-2000.txt"))
        waitDocText("Line 00001 of 2000")
        waitShown(textPart(" lines, "))
        longPressAndDragPastBottom(shown(hasTestTag("text-doc")))
        waitShown(text("big-2000.txt"))
        waitDocText("Line 02000 of 2000")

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
        waitShown(text("big-2000.txt"))
    }

    @Test
    fun textEditorTypesAndSaves() {
        files.text("edit-me.txt", "First line of the note\n")

        openBrowserAt(files.dir.absolutePath)
        tap(row("edit-me.txt"))
        waitDocText("First line of the note")

        tapButton("Edit")
        waitShown(text("Editing"))
        typeInDoc("Typed by the screen test. ")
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
        waitDocText("Markdown body line for the screen test")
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

    @Test
    fun aBookOpensAtTheChapterThatIsPicked_andWhereItWasLeft() {
        fun page(name: String) = "<html><body><h1>$name</h1>" + (1..25).joinToString("") { "<p>$name, paragraph $it, with enough words in it to fill more than one line of the page on any phone.</p>" } + "</body></html>"
        files.zip(
            "lamp.epub",
            linkedMapOf(
                "META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"b.opf\"/></rootfiles></container>",
                "b.opf" to "<package><metadata><dc:title>The Lamp</dc:title><dc:creator>A. Writer</dc:creator></metadata><manifest>" +
                    listOf("a", "b", "c").joinToString("") { "<item id=\"$it\" href=\"$it.xhtml\" media-type=\"application/xhtml+xml\"/>" } +
                    "</manifest><spine><itemref idref=\"a\"/><itemref idref=\"b\"/><itemref idref=\"c\"/></spine></package>",
                "a.xhtml" to page("Evening"), "b.xhtml" to page("Midnight"), "c.xhtml" to page("Morning"),
            ),
        )
        openBrowserAt(files.dir.absolutePath)
        tap(row("lamp.epub"))
        waitShown(text("The Lamp"), longWait)
        waitShown(text("A. Writer"))
        waitShown(textPart("Evening, paragraph 1,"))

        tapButton("Contents")
        tap(clickableText("Midnight"))
        waitShown(textPart("Midnight, paragraph 1,"))
        waitShown(textPart("Midnight, 3"))
        pressBack()

        waitRow("lamp.epub")
        tap(row("lamp.epub"))
        waitShown(textPart("Midnight, paragraph 1,"), longWait)
    }
}
