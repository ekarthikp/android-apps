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

/** Organise with Claude: paste a plan from the clipboard, apply it, check the disk, undo it, check again. */
@RunWith(AndroidJUnit4::class)
class ClaudePlanScreenTest : ScreenTestBase() {

    @Test
    fun applyPastedPlanThenUndo() {
        files.text("plan-a.txt", "move me\n")
        files.text("stays.txt", "not in the plan\n")
        val root = files.dir.absolutePath
        val plan = "Here is a tidy-up for this folder.\n\n" +
            "```unicorn-plan\n" +
            "{\n" +
            "  \"unicorn_plan\": 1,\n" +
            "  \"root\": \"" + root + "\",\n" +
            "  \"summary\": \"Put plan-a.txt in a Sorted folder.\",\n" +
            "  \"actions\": [\n" +
            "    {\"op\": \"mkdir\", \"path\": \"Sorted\"},\n" +
            "    {\"op\": \"move\", \"from\": \"plan-a.txt\", \"to\": \"Sorted/\"}\n" +
            "  ]\n" +
            "}\n" +
            "```\n"
        assertTrue("the test plan must parse", ClaudePlan.parse(plan).plan != null)

        openBrowserAt(root)
        waitRow("plan-a.txt")
        tapButton("More options")
        tapMenuItem("Organise this folder with Claude")
        waitShown(text("Organise with Claude"))
        tap(hasText("Apply a plan", substring = true) and hasClickAction())
        waitShown(clickableText("Paste from clipboard"))

        // The paste button only copies the clipboard into this field; typing it in tests the same plan path
        // without depending on the emulator clipboard.
        shown(hasSetTextAction()).performTextReplacement(plan)
        tap(clickableText("Read plan") and isEnabled())

        // The plan is read and checked against the files in the background.
        waitShown(text("Apply 2 changes"), longWait)
        rule.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(clickableText("Yes, this is the right folder"))
        tapText("Yes, this is the right folder")
        tap(clickableText("Apply 2 changes") and isEnabled())
        waitShown(text("Apply these changes?"))
        tapDialogButton("Apply")

        waitShown(text("Plan applied"), longWait)
        waitFor("Sorted/plan-a.txt on disk") { files.file("Sorted/plan-a.txt").isFile }
        assertFalse("plan-a.txt must have moved", files.file("plan-a.txt").exists())
        assertEquals("move me\n", files.read("Sorted/plan-a.txt"))
        assertTrue(files.file("stays.txt").isFile)

        tapText("Undo this plan")
        waitShown(text("Undo this plan?"))
        tapDialogButton("Undo")
        waitShown(text("Undo finished"), longWait)
        tapDialogButton("OK")

        waitFor("plan-a.txt back at the top of the folder") { files.file("plan-a.txt").isFile }
        assertFalse("the moved file must be back", files.file("Sorted/plan-a.txt").exists())
        assertFalse("the empty new folder must be removed", files.file("Sorted").exists())
        assertEquals("move me\n", files.read("plan-a.txt"))
        assertTrue(files.file("stays.txt").isFile)
    }
}
