package com.karthik.unicorn

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Unicorn Text on its own: a new note saves itself and takes its name from its first line; an empty one leaves nothing. */
@RunWith(AndroidJUnit4::class)
class PadScreenTest {
    @get:Rule(order = 0) val files = UiTestFiles()
    @get:Rule(order = 1) val rule = createEmptyComposeRule()

    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir: File get() = Notes.dir(ctx)

    @Before fun clean() {
        dir.listFiles()?.filter { it.name.startsWith("Zebra") || it.name.startsWith("New note") }?.forEach { it.delete() }
        ctx.getSharedPreferences("pad", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun wait(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        rule.waitUntil(ms) { try { ok() } catch (t: Throwable) { false } }
        assertTrue(what, ok())
    }

    private fun tap(text: String) {
        wait("the button $text") { rule.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
    }

    private fun type(s: ActivityScenario<PadActivity>, text: String) {
        wait("the editor ready") { var ok = false; s.onActivity { a -> ok = findCodeEditText(a.window.decorView)?.let { it.isCursorVisible && it.filters.isEmpty() } ?: false }; ok }
        s.onActivity { a -> findCodeEditText(a.window.decorView)?.let { it.text.insert(it.selectionEnd.coerceAtLeast(0), text) } }
        rule.waitForIdle()
    }

    private fun open(): ActivityScenario<PadActivity> = ActivityScenario.launch(Intent(ctx, PadActivity::class.java).setAction(Intent.ACTION_MAIN))

    @Test fun newNote_savesItself_andIsNamedAfterItsFirstLine() {
        val s = open()
        tap("New note")
        type(s, "Zebra crossing\n\nLook both ways.")
        wait("the text on disk without pressing save") { dir.listFiles()?.any { it.readText().contains("Look both ways.") } == true }
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        wait("the note renamed") { File(dir, "Zebra crossing.txt").isFile }
        assertEquals("Zebra crossing\n\nLook both ways.", File(dir, "Zebra crossing.txt").readText())
        wait("the note in the list") { rule.onAllNodes(hasText("Zebra crossing", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        s.close()
    }

    @Test fun emptyNote_leavesNoFile() {
        val before = dir.listFiles()?.size ?: 0
        val s = open()
        tap("New note")
        wait("the empty file") { (dir.listFiles()?.size ?: 0) == before + 1 }
        wait("the editor") { rule.onAllNodes(hasContentDescription("Stop editing")).fetchSemanticsNodes().isNotEmpty() }
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        wait("nothing left behind") { (dir.listFiles()?.size ?: 0) == before }
        s.close()
    }

    @Test fun textSharedFromAnotherApp_becomesANote() {
        val i = Intent(ctx, PadActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Zebra words from elsewhere")
        val s = ActivityScenario.launch<PadActivity>(i)
        wait("the note on disk") { dir.listFiles()?.any { it.readText() == "Zebra words from elsewhere" } == true }
        s.close()
        dir.listFiles()?.filter { it.readText().startsWith("Zebra words") }?.forEach { it.delete() }
    }
}
