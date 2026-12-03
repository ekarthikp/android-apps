package com.karthik.unicorn

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Applying a checked Claude plan and undoing it, on a temporary volume (Robolectric's shadowed
 * external storage points at a TemporaryFolder, so Trash and the root checks see a real volume).
 */
@RunWith(RobolectricTestRunner::class)
class ClaudeLinkTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val elsewhere = TemporaryFolder()

    private lateinit var ctx: Context
    private lateinit var volume: File
    private lateinit var root: File

    @Before
    fun setUp() {
        PrivShell.mode = AccessMode.NONE
        volume = tmp.root
        ShadowEnvironment.setExternalStorageDirectory(volume.toPath())
        ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("trash", Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "claude-undo.json").delete()
        root = TestFiles.folder(volume, "Downloads")
        TestFiles.file(root, "IMG_0001.jpg", "jpeg bytes")
        TestFiles.file(root, "notes.txt", "my notes")
        TestFiles.file(root, "junk.tmp", "junk")
        TestFiles.file(root, "docs/readme.md", "# readme")
        TestFiles.file(root, "docs/inner/deep.txt", "deep")
    }

    private fun planText(rootPath: String, actions: String): String =
        "Here is the plan.\n\n```unicorn-plan\n{\"unicorn_plan\": 1, \"root\": " + ClaudeJson.quote(rootPath) +
            ", \"summary\": \"Tidy up\", \"actions\": [" + actions + "]}\n```\n"

    private fun checked(rootDir: File, actions: String): List<CheckedAction> {
        val parsed = ClaudePlan.parse(planText(rootDir.absolutePath, actions))
        assertNull(parsed.error, parsed.error)
        val plan = parsed.plan!!
        return ClaudePlan.validate(plan) { rel -> File(rootDir, rel).isDirectory }
    }

    private fun applyPlan(rootDir: File, actions: List<CheckedAction>): ClaudeRunResult = runBlocking {
        ClaudeLink.apply(ctx, rootDir.absolutePath, "Tidy up", actions, AtomicBoolean(false)) { _: OpState -> }
    }

    private fun undoPlan(j: ClaudeJournal): ClaudeRunResult = runBlocking {
        ClaudeLink.undo(ctx, j, AtomicBoolean(false)) { _: OpState -> }
    }

    private val tidyActions = """
        {"op": "mkdir", "path": "Photos/2023"},
        {"op": "move", "from": "IMG_0001.jpg", "to": "Photos/2023/"},
        {"op": "rename", "path": "notes.txt", "name": "Notes final.txt"},
        {"op": "move", "from": "docs", "to": "Archive/docs-old"},
        {"op": "trash", "path": "junk.tmp"}
    """.trimIndent()

    @Test
    fun apply_runsMkdirMoveRenameAndTrash() {
        val actions = checked(root, tidyActions)
        assertTrue(actions.all { it.ok })
        val r = applyPlan(root, actions)
        assertEquals(r.notes.toString(), 0, r.failed)
        assertEquals(5, r.done)
        assertTrue(File(root, "Photos/2023/IMG_0001.jpg").isFile)
        assertEquals("my notes", TestFiles.read(File(root, "Notes final.txt")))
        assertEquals("deep", TestFiles.read(File(root, "Archive/docs-old/inner/deep.txt")))
        assertFalse(File(root, "junk.tmp").exists())
        assertFalse(File(root, "docs").exists())
        assertEquals(1, Trash.entries(ctx).size)
        assertNotNull(r.journal)
        assertNotNull(ClaudeLink.loadJournal(ctx))
    }

    @Test
    fun undo_afterApply_leavesTheTreeExactlyAsBefore() {
        val before = TestFiles.snapshot(root)
        val r = applyPlan(root, checked(root, tidyActions))
        assertEquals(r.notes.toString(), 0, r.failed)
        assertTrue(TestFiles.snapshot(root) != before)
        val u = undoPlan(r.journal!!)
        assertEquals(u.notes.toString(), 0, u.failed)
        assertEquals(before, TestFiles.snapshot(root))
        assertNull(u.journal)
        assertNull(ClaudeLink.loadJournal(ctx))
        assertTrue(Trash.entries(ctx).isEmpty())
    }

    @Test
    fun apply_neverOverwrites_keepsBothWhenTheTargetNameIsTaken() {
        TestFiles.file(root, "Notes final.txt", "already here")
        val r = applyPlan(root, checked(root, """{"op": "rename", "path": "notes.txt", "name": "Notes final.txt"}"""))
        assertEquals(1, r.done)
        assertEquals("already here", TestFiles.read(File(root, "Notes final.txt")))
        assertEquals("my notes", TestFiles.read(File(root, "Notes final (1).txt")))
    }

    @Test
    fun plan_pathEscapingTheRoot_isRejectedAndNothingOutsideIsTouched() {
        val outside = TestFiles.file(volume, "outside.txt", "not yours")
        val actions = checked(
            root,
            """
            {"op": "move", "from": "../outside.txt", "to": "notes-folder/"},
            {"op": "trash", "path": "../outside.txt"},
            {"op": "trash", "path": "/etc/hosts"},
            {"op": "rename", "path": "notes.txt", "name": "../escaped.txt"},
            {"op": "move", "from": "notes.txt", "to": "../../escaped.txt"}
            """.trimIndent(),
        )
        assertEquals(5, actions.size)
        assertTrue(actions.none { it.ok })
        val before = TestFiles.snapshot(volume)
        val r = applyPlan(root, actions)
        assertEquals(0, r.done)
        assertNull(r.journal)
        assertEquals(before, TestFiles.snapshot(volume))
        assertEquals("not yours", TestFiles.read(outside))
    }

    @Test
    fun apply_withRootOutsideStorage_isRefusedAndChangesNothing() {
        val other = elsewhere.newFolder("Other")
        TestFiles.file(other, "a.txt", "a")
        val actions = checked(other, """{"op": "trash", "path": "a.txt"}""")
        assertTrue(actions.all { it.ok })
        val r = applyPlan(other, actions)
        assertEquals(0, r.done)
        assertEquals(1, r.failed)
        assertNull(r.journal)
        assertTrue(File(other, "a.txt").exists())
    }

    @Test
    fun saveAndLoadJournal_roundTrip() {
        val j = ClaudeJournal(
            root.absolutePath, 42L, "Tidy up",
            listOf(ClaudeStep("mkdir", File(root, "A").absolutePath), ClaudeStep("move", File(root, "x").absolutePath, File(root, "A/x").absolutePath)),
        )
        ClaudeLink.saveJournal(ctx, j)
        assertEquals(j, ClaudeLink.loadJournal(ctx))
        ClaudeLink.saveJournal(ctx, null)
        assertNull(ClaudeLink.loadJournal(ctx))
    }
}
