package com.karthik.unicorn

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Unicorn Text Editor 2.0: encodings, line endings, undo, replace, big files, disk changes, drafts, Open with. */
@RunWith(AndroidJUnit4::class)
class TextEditorScreenTest : ScreenTestBase() {

    /** Drafts from an earlier, interrupted run would show a banner over the file. */
    @Before
    fun clearDrafts() {
        File(files.ctx.filesDir, "text-drafts").deleteRecursively()
    }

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

    /** Inserts like typing: at `at`, or at the cursor when `at` is -1. */
    private fun typeInDoc(s: String, at: Int = -1) {
        val main = rule.activity
        rule.runOnUiThread {
            val v = findCodeEditText(resumedActivity()?.window?.decorView) ?: findCodeEditText(main.window.decorView)
            if (v != null) {
                val pos = if (at >= 0) at.coerceAtMost(v.text.length) else v.selectionEnd.coerceAtLeast(0)
                v.text.insert(pos, s)
            }
        }
        rule.waitForIdle()
    }

    private fun openFile(name: String, part: String) {
        openBrowserAt(files.dir.absolutePath)
        tap(row(name))
        waitDocText(part)
    }

    private fun startEditing() {
        tapButton("Edit")
        waitShown(text("Editing"))
    }

    private fun save() {
        tap(button("Save") and isEnabled())
    }

    private fun finishResumedTextActivity() {
        try {
            rule.runOnUiThread {
                val a = resumedActivity()
                if (a is TextEditActivity) a.finish()
            }
            rule.waitForIdle()
        } catch (t: Throwable) { }
    }

    private fun hex(b: ByteArray): String = b.joinToString(" ") { x -> "%02X".format(x.toInt() and 0xff) }

    // ---------------------------------------------------------------- tests

    @Test
    fun crlfFile_editAndSave_keepsCrlf() {
        files.bytes("crlf.txt", "one\r\ntwo\r\n".toByteArray(Charsets.UTF_8))
        openFile("crlf.txt", "one\ntwo")
        waitShown(textPart("CRLF"))
        startEditing()
        typeInDoc("zero\n", at = 0)
        waitShown(text("Edited"))
        save()
        val want = "zero\r\none\r\ntwo\r\n".toByteArray(Charsets.UTF_8)
        waitFor("CRLF endings kept: " + hex(want)) { files.readBytes("crlf.txt").contentEquals(want) }
    }

    @Test
    fun windows1252File_showsEncoding_andSavesSameEncoding() {
        files.bytes("cafe.txt", byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte(), 0x0D, 0x0A))
        openFile("cafe.txt", "café")
        waitShown(text("Windows-1252"))
        startEditing()
        typeInDoc("!", at = 4)
        waitShown(text("Edited"))
        save()
        val want = byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte(), 0x21, 0x0D, 0x0A)
        waitFor("saved as Windows-1252: " + hex(want)) { files.readBytes("cafe.txt").contentEquals(want) }
    }

    @Test
    fun utf16BomFile_opensAsText() {
        val body = "hello from utf-16\n".toByteArray(Charsets.UTF_16LE)
        files.bytes("wide.txt", byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body)
        openFile("wide.txt", "hello from utf-16")
        waitShown(text("UTF-16 LE BOM"))
    }

    @Test
    fun undoRedo_extraKeys() {
        files.text("undo.txt", "base\n")
        openFile("undo.txt", "base")
        startEditing()
        typeInDoc("abc", at = 0)
        waitDocText("abcbase")
        tapButton("Undo")
        waitFor("the typed text undone") { docText() == "base\n" }
        tapButton("Redo")
        waitDocText("abcbase")
    }

    @Test
    fun findReplaceAll_savesAllReplaced() {
        files.text("foo.txt", "foo foo foo")
        openFile("foo.txt", "foo foo foo")
        startEditing()
        tapButton("More")
        tapMenuItem("Replace")
        shown(hasTestTag("find-field")).performTextInput("foo")
        waitShown(text("1/3"))
        shown(hasTestTag("replace-field")).performTextInput("bar")
        tapText("All")
        waitFor("every match replaced") { docText() == "bar bar bar" }
        save()
        waitFor("the replaced text saved") { files.read("foo.txt") == "bar bar bar" }
    }

    @Test
    fun bigFile_opensPagedReadOnly() {
        files.numberedLines("big-3mb.txt", 50000)
        openBrowserAt(files.dir.absolutePath)
        tap(row("big-3mb.txt"))
        waitShown(textPart("Line 00001 of 50000"), longWait)
        waitShown(textPart("Files over 2 MB open read-only"))
        waitShown(text("Read-only"))
        assertFalse("a file over 2 MB must have no Edit button", isShown(button("Edit")))
    }

    @Test
    fun changedOnDisk_askedBeforeOverwrite() {
        files.text("changed.txt", "original\n")
        openFile("changed.txt", "original")
        startEditing()
        typeInDoc("mine ", at = 0)
        waitShown(text("Edited"))
        files.text("changed.txt", "from another app\n")
        save()
        waitShown(text("Changed outside the editor"))
        tapDialogButton("Overwrite")
        waitFor("the editor's text saved over the other app's") { files.read("changed.txt") == "mine original\n" }
    }

    @Test
    fun draft_offeredAfterReopen() {
        val f = files.text("draft.txt", "draft base\n")
        openFile("draft.txt", "draft base")
        startEditing()
        typeInDoc("unsaved draft ", at = 0)
        waitShown(text("Edited"))
        val drafts: File = File(files.ctx.filesDir, "text-drafts")
        waitFor("the draft written (2 s after the last edit)") { drafts.listFiles()?.any { d -> d.name.endsWith(".draft") } == true }

        // A new activity, so a new view model: only the draft file carries the edit over.
        val i = Intent(Intent.ACTION_VIEW, Uri.fromFile(f), files.ctx, TextEditActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        files.ctx.startActivity(i)
        try {
            waitShown(textPart("Unsaved changes from"), longWait)
            tapText("Restore")
            waitDocText("unsaved draft draft base")
        } finally {
            finishResumedTextActivity()
        }
    }

    @Test
    fun openWith_contentUri_titleIsDisplayName() {
        files.text("shared-note.txt", "Text shared by another app\n")
        val uri = Opener.uriFor(files.ctx, files.path("shared-note.txt"))
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(uri, "text/plain")
        i.setClass(files.ctx, TextEditActivity::class.java)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        files.ctx.startActivity(i)
        try {
            waitShown(text("shared-note.txt"), longWait)
            waitDocText("Text shared by another app")
        } finally {
            finishResumedTextActivity()
        }
    }

    @Test
    fun recreate_keepsEdits() {
        files.text("keep.txt", "keep me\n")
        openFile("keep.txt", "keep me")
        startEditing()
        typeInDoc("edited ", at = 0)
        waitShown(text("Edited"))
        rule.activityRule.scenario.recreate()
        waitDocText("edited keep me")
        waitShown(text("Edited"))
    }
}
