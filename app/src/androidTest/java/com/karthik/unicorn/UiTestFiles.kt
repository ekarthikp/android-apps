package com.karthik.unicorn

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Test fixture for the screen tests. Runs outside the compose rule (order 0), so before the activity starts it:
 *  - makes sure all-files access is granted (appops through the instrumentation shell),
 *  - clears the app's SharedPreferences "unicorn" (and the Claude link, vault guard prefs), resets Store,
 *  - locks the vault and moves the vault and the Claude undo file aside (put back afterwards),
 *  - creates a fresh folder <primary storage>/UiTest/<test name>/ for the files the test needs.
 * Afterwards it deletes that folder, purges recycle bin entries that came from it and restores what it moved aside.
 */
class UiTestFiles : TestRule {
    lateinit var dir: File
        private set

    val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val stashed = ArrayList<Pair<File, File>>()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            setUp(description.methodName ?: "test")
            try {
                base.evaluate()
            } finally {
                tearDown()
            }
        }
    }

    /** Runs a shell command as the shell user and waits for it to finish. Returns its output. */
    fun shell(cmd: String): String {
        val pfd: ParcelFileDescriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
        return try {
            String(stream.readBytes(), Charsets.UTF_8)
        } finally {
            try { stream.close() } catch (t: Throwable) { }
        }
    }

    private fun setUp(testName: String) {
        val pkg = ctx.packageName
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")
        shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")

        // Settings and small stores: every test starts from the defaults.
        for (name in listOf("unicorn", "claude_link", "vault_guard")) {
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        // A crash report from an earlier run would open a dialog over the first screen.
        val newestCrash = try { CrashLog.files(ctx).firstOrNull() } catch (t: Throwable) { null }
        if (newestCrash != null) {
            ctx.getSharedPreferences("crash", Context.MODE_PRIVATE).edit().putString("lastShown", newestCrash.name).commit()
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Store.init(ctx)
            // Single pane even on a wide emulator, so every file name is on screen once.
            Store.update { AppSettings(dualPane = false) }
            LookStore.update { LookPrefs(motion = MotionLevel.OFF, power = true) }
            Recents.clearAll()
        }

        Vault.lock()
        stash(File(ctx.filesDir, "vault"))
        stash(File(ctx.filesDir, "claude-undo.json"))

        val safe = testName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        dir = File(Fs.primaryRoot(), "UiTest/$safe")
        dir.deleteRecursively()
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw IllegalStateException("Could not create ${dir.absolutePath}. Is all-files access granted?")
        }
    }

    private fun tearDown() {
        try { Vault.lock() } catch (t: Throwable) { }
        try {
            val root = dir.absolutePath
            for (e in Trash.entries(ctx)) {
                if (e.originalPath == root || e.originalPath.startsWith("$root/")) Trash.purge(ctx, e)
            }
        } catch (t: Throwable) { }
        try { dir.deleteRecursively() } catch (t: Throwable) { }
        try { dir.parentFile?.delete() } catch (t: Throwable) { } // only removes UiTest when it is empty
        for ((f, bak) in stashed.reversed()) {
            try {
                f.deleteRecursively()
                if (bak.exists()) bak.renameTo(f)
            } catch (t: Throwable) { }
        }
        stashed.clear()
    }

    /** Moves f aside so the test sees a fresh state. A stash left by an interrupted run is the real one: keep it. */
    private fun stash(f: File) {
        val bak = File(f.parentFile, f.name + ".uitest-stash")
        if (bak.exists()) f.deleteRecursively() else if (f.exists()) f.renameTo(bak)
        stashed.add(f to bak)
    }

    // ---------------------------------------------------------------- files for the tests

    fun file(rel: String): File = File(dir, rel)

    fun path(rel: String): String = file(rel).absolutePath

    fun folder(rel: String): File {
        val d = file(rel)
        d.mkdirs()
        return d
    }

    fun text(rel: String, content: String): File {
        val f = file(rel)
        f.parentFile?.mkdirs()
        f.writeText(content, Charsets.UTF_8)
        return f
    }

    fun read(rel: String): String = try { file(rel).readText(Charsets.UTF_8) } catch (t: Throwable) { "" }

    /** A file with exactly these bytes. */
    fun bytes(rel: String, content: ByteArray): File {
        val f = file(rel)
        f.parentFile?.mkdirs()
        f.writeBytes(content)
        return f
    }

    /** The file's bytes, or an empty array when it cannot be read. */
    fun readBytes(rel: String): ByteArray = try { file(rel).readBytes() } catch (t: Throwable) { ByteArray(0) }

    /** A text file of `lines` numbered lines ("Line 00001 of 2000: ..."). */
    fun numberedLines(rel: String, lines: Int): File {
        val sb = StringBuilder()
        for (i in 1..lines) {
            sb.append("Line ").append(i.toString().padStart(5, '0')).append(" of ").append(lines)
                .append(": the quick brown fox jumps over the lazy dog\n")
        }
        return text(rel, sb.toString())
    }

    fun png(rel: String): File {
        val f = file(rel)
        f.parentFile?.mkdirs()
        val bmp = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(40, 120, 200))
        val out = FileOutputStream(f)
        try {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        } finally {
            out.close()
            bmp.recycle()
        }
        return f
    }

    fun pdf(rel: String, line: String): File {
        val f = file(rel)
        f.parentFile?.mkdirs()
        val doc = PdfDocument()
        try {
            val info = PdfDocument.PageInfo.Builder(300, 400, 1).create()
            val page = doc.startPage(info)
            val paint = Paint()
            paint.textSize = 14f
            page.canvas.drawText(line, 20f, 60f, paint)
            doc.finishPage(page)
            val out = FileOutputStream(f)
            try { doc.writeTo(out) } finally { out.close() }
        } finally {
            doc.close()
        }
        return f
    }

    fun zip(rel: String, entries: Map<String, String>): File {
        val f = file(rel)
        f.parentFile?.mkdirs()
        val zos = ZipOutputStream(FileOutputStream(f))
        try {
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        } finally {
            zos.close()
        }
        return f
    }

    /** A minimal Word document with one paragraph. */
    fun docx(rel: String, paragraph: String): File = zip(
        rel,
        linkedMapOf(
            "[Content_Types].xml" to
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                "</Types>",
            "_rels/.rels" to
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
                "</Relationships>",
            "word/document.xml" to
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                "<w:body><w:p><w:r><w:t>" + paragraph + "</w:t></w:r></w:p></w:body></w:document>",
        ),
    )
}

/** The first text editor document view (CodeEditText) under `root`, depth first. Main thread. */
fun findCodeEditText(root: View?): CodeEditText? {
    if (root == null) return null
    if (root is CodeEditText) return root
    if (root is ViewGroup) {
        for (i in 0 until root.childCount) {
            val found = findCodeEditText(root.getChildAt(i))
            if (found != null) return found
        }
    }
    return null
}

/** The activity in the RESUMED stage (the text editor may run in TextEditActivity). Main thread. */
fun resumedActivity(): Activity? =
    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
