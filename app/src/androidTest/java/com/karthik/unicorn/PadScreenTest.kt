package com.karthik.unicorn

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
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

    /** Touches the start of the line with these words, where its tick box or dot is. */
    private fun touchStart(s: ActivityScenario<PadActivity>, words: String) {
        s.onActivity { a ->
            val e = findCodeEditText(a.window.decorView)!!
            val lay = e.layout
            val line = lay.getLineForOffset(e.text.indexOf(words))
            val x = e.paddingLeft + 14f
            val y = e.paddingTop + (lay.getLineTop(line) + lay.getLineBottom(line)) / 2f
            val t = SystemClock.uptimeMillis()
            e.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
            e.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0))
        }
        rule.waitForIdle()
    }

    @Test fun boxTickedWhileReading_isSaved_andStaysInReading() {
        dir.mkdirs()
        val f = File(dir, "Zebra list.md")
        f.writeText("# Zebra list\n\n- [ ] Milk\n- [ ] Eggs\n")
        val s = open()
        tap("Zebra list")
        wait("the note") { var ok = false; s.onActivity { a -> ok = (findCodeEditText(a.window.decorView)?.text?.length ?: 0) > 10 && findCodeEditText(a.window.decorView)?.layout != null }; ok }
        touchStart(s, "Eggs")
        wait("the tick on disk") { f.readText() == "# Zebra list\n\n- [ ] Milk\n- [x] Eggs\n" }
        assertTrue("still reading", rule.onAllNodes(hasContentDescription("Edit")).fetchSemanticsNodes().isNotEmpty())
        touchStart(s, "Eggs")
        wait("the tick off again") { f.readText() == "# Zebra list\n\n- [ ] Milk\n- [ ] Eggs\n" }
        s.close()
        f.delete()
    }

    /** The colour in the top left of the tick box on this line, where neither the outline nor the tick is. */
    private fun insideBox(s: ActivityScenario<PadActivity>, words: String): Int {
        var x = 0
        var y = 0
        s.onActivity { a ->
            val e = findCodeEditText(a.window.decorView)!!
            val span = e.text.getSpans(e.text.indexOf(words) - 2, e.text.indexOf(words), BoxSpan::class.java).first()
            val size = span.look.em * 1.12f
            val at = IntArray(2)
            e.getLocationOnScreen(at)
            val line = e.layout.getLineForOffset(e.text.indexOf(words))
            x = (at[0] + e.paddingLeft + span.look.dp * 0.9f + size * 0.24f).toInt()
            y = (at[1] + e.paddingTop + e.layout.getLineBaseline(line) + (e.paint.fontMetrics.ascent + e.paint.fontMetrics.descent) / 2f - size * 0.24f).toInt()
        }
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        return shot.getPixel(x, y)
    }

    /** Every other test runs with animations off. The tick draws itself in, and once it did not show until the page was drawn again. */
    @Test fun tickedBox_isFilled_withAnimationsOn() {
        files.shell("settings put global animator_duration_scale 1")
        Thread.sleep(800)
        dir.mkdirs()
        val f = File(dir, "Zebra list.md")
        f.writeText("# Zebra list\n\n- [ ] Milk\n- [ ] Eggs\n")
        try {
            val s = open()
            tap("Zebra list")
            wait("the note") { var ok = false; s.onActivity { a -> ok = (findCodeEditText(a.window.decorView)?.text?.length ?: 0) > 10 && findCodeEditText(a.window.decorView)?.layout != null }; ok }
            Thread.sleep(1200)
            val before = insideBox(s, "Eggs")
            touchStart(s, "Eggs")
            wait("the tick on disk") { f.readText() == "# Zebra list\n\n- [ ] Milk\n- [x] Eggs\n" }
            Thread.sleep(1200)
            val after = insideBox(s, "Eggs")
            val moved = listOf(16, 8, 0).sumOf { kotlin.math.abs((before shr it and 0xff) - (after shr it and 0xff)) }
            assertTrue("the box is filled: was ${Integer.toHexString(before)}, is ${Integer.toHexString(after)}", moved > 90)
            s.close()
        } finally {
            files.shell("settings put global animator_duration_scale 0")
            f.delete()
        }
    }

    @Test fun oneDelete_takesTheWholeBox_andUndoBringsItBack() {
        val s = open()
        tap("New note")
        type(s, "Zebra food\n- [ ] ")
        s.onActivity { a ->
            val e = findCodeEditText(a.window.decorView)!!
            assertTrue("the box is drawn", e.text.getSpans(0, e.text.length, BoxSpan::class.java).size == 1)
            e.text.delete(e.text.length - 1, e.text.length)
            assertEquals("Zebra food\n", e.text.toString())
            e.controller!!.undo()
            assertEquals("Zebra food\n- [ ] ", e.text.toString())
        }
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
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
