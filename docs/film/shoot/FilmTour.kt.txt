package com.karthik.unicorn

// check:allow up down moveBy

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Not a test: the film shoot. Puts the real app through the scenes of the launch film and photographs every state.
 * Sizes, names and the drive are stand-ins; every pixel is drawn by the app itself.
 */
@RunWith(AndroidJUnit4::class)
class FilmTour {
    @get:Rule val rule = createEmptyComposeRule()

    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context get() = ins.targetContext
    private val out: File get() = File(ctx.getExternalFilesDir(null), "film").also { it.mkdirs() }
    private val problems = StringBuilder()
    private var act: MainActivity? = null
    private val lab = Executors.newFixedThreadPool(3)
    private val room = Semaphore(6)

    private fun rest(ms: Long) {
        var left = ms
        while (left > 0) {
            Thread.sleep(minOf(50L, left))
            try { rule.mainClock.advanceTimeBy(50) } catch (t: Throwable) { }
            left -= 50
        }
    }

    /** Photographs the screen as it is now. The developing happens on the side, so the next picture need not wait. */
    private fun grab(name: String, settle: Long = 90) {
        ins.runOnMainSync { }
        Thread.sleep(settle)
        val hard: Bitmap = ins.uiAutomation.takeScreenshot() ?: return
        val b = hard.copy(Bitmap.Config.ARGB_8888, false)
        hard.recycle()
        room.acquire()
        lab.execute {
            try { FileOutputStream(File(out, "$name.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { b.recycle(); room.release() }
        }
        Log.i("Film", name + " " + hard.width + "x" + hard.height)
    }

    private fun shot(name: String, wait: Long = 600) { rule.waitForIdle(); rest(wait); grab(name) }

    private fun step(name: String, block: () -> Unit) {
        try { block() } catch (t: Throwable) {
            problems.append("== ").append(name).append('\n').append(t.toString().take(1500)).append('\n').append(t.stackTraceToString().take(1500)).append('\n')
            File(out, "problems.txt").writeText(problems.toString())
            Log.e("Film", "step $name", t)
            if (t.toString().contains("NotIdle") && name == "home") throw t
        } finally { rule.mainClock.autoAdvance = true }
    }

    private fun ui(block: () -> Unit) { ins.runOnMainSync(block); rule.waitForIdle() }
    private fun vm(): ExplorerViewModel = ViewModelProvider(act!!)[ExplorerViewModel::class.java]
    private fun wait(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (try { ok() } catch (t: Throwable) { false }) return; rest(100) }
        throw AssertionError("waited for $what")
    }
    private fun has(t: String) = rule.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun tapText(t: String) { wait("text $t") { rule.onAllNodes(hasText(t) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }; rule.onAllNodes(hasText(t) and hasClickAction()).onFirst().performClick(); rule.waitForIdle() }
    private fun tapDesc(t: String) { wait("button $t") { rule.onAllNodes(hasContentDescription(t) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }; rule.onAllNodes(hasContentDescription(t) and hasClickAction()).onFirst().performClick(); rule.waitForIdle() }
    private fun at(rel: String) = joinPath(Fs.primaryRoot(), rel)
    private fun look(palette: String, mode: ThemeMode) = ui { LookStore.update { it.copy(palette = palette) }; Store.update { it.copy(theme = mode) } }

    @Suppress("UNCHECKED_CAST")
    private fun put(owner: Any, field: String, value: Any?) {
        val f = owner.javaClass.getDeclaredField(field + "\$delegate")
        f.isAccessible = true
        (f.get(owner) as MutableState<Any?>).value = value
    }

    private val gb = 1024.0 * 1024.0 * 1024.0
    private fun bytes(n: Double): Long = (n * gb).toLong()
    private val size = 228.0

    /** Storage as the story needs it, in GB. The drive list is one live list, so adding to it is all it takes. */
    private val drives = mutableStateListOf<Volume>()
    private fun phone(free: Double) = Volume(Fs.primaryRoot(), "Internal storage", false, bytes(size), bytes(free))
    private fun totals(videos: Double, photos: Double, other: Double, nPhotos: Int, nVideos: Int): MediaIndex.Totals {
        val b = LongArray(FileKind.entries.size)
        val n = IntArray(FileKind.entries.size)
        fun set(k: FileKind, g: Double, c: Int) { b[k.ordinal] = bytes(g); n[k.ordinal] = c }
        set(FileKind.VIDEO, videos, nVideos); set(FileKind.IMAGE, photos, nPhotos)
        set(FileKind.ARCHIVE, other * 0.6, 18); set(FileKind.AUDIO, other * 0.3, 312); set(FileKind.PDF, other * 0.1, 96); set(FileKind.APK, 0.0, 7)
        return MediaIndex.Totals(b, n)
    }
    private fun full() { ui { drives[0] = phone(3.1); put(HomeData, "totals", totals(97.0, 78.0, 13.0, 2951, 214)) } }
    private fun roomy() { ui { drives[0] = phone(96.1); put(HomeData, "totals", totals(81.4, 0.6, 13.0, 37, 208)) } }

    private fun tapBox(e: CodeEditText, item: String) {
        val lay = e.layout ?: return
        val line = lay.getLineForOffset(e.text.indexOf(item))
        val x = e.paddingLeft + 12f
        val y = e.paddingTop + (lay.getLineTop(line) + lay.getLineBottom(line)) / 2f
        val t = android.os.SystemClock.uptimeMillis()
        e.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0))
        e.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 60, android.view.MotionEvent.ACTION_UP, x, y, 0))
    }

    private val palettes = listOf(
        "opal" to ThemeMode.DARK, "bubblegum" to ThemeMode.LIGHT, "blueprint" to ThemeMode.DARK, "matcha" to ThemeMode.LIGHT, "cola" to ThemeMode.DARK,
        "reef" to ThemeMode.LIGHT, "phosphor" to ThemeMode.DARK, "marigold" to ThemeMode.LIGHT, "lavender" to ThemeMode.LIGHT, "midnight" to ThemeMode.DARK,
        "citrus" to ThemeMode.LIGHT, "opal" to ThemeMode.LIGHT,
    )
    private fun tag(p: Pair<String, ThemeMode>) = p.first + "-" + (if (p.second == ThemeMode.LIGHT) "light" else "dark")

    @Test
    fun film() {
        for (n in listOf("unicorn", "look", "recents", "tidy", "pad", "text_editor")) ctx.getSharedPreferences(n, Context.MODE_PRIVATE).edit().clear().commit()
        out.listFiles()?.forEach { it.delete() }
        val sc = ActivityScenario.launch(MainActivity::class.java)
        sc.onActivity { act = it }
        look("opal", ThemeMode.DARK)

        step("home") {
            wait("home") { has("Browse") }
            wait("numbers", 40_000) { HomeData.totals != null && HomeData.fresh != null }
            rest(2500)
            ui { drives.clear(); drives.add(phone(3.1)); put(vm(), "volumes", drives) }
            rest(3000)
            full()
            shot("home-full", 2500)
            runBlocking(Dispatchers.Main) { HomeData.grow.snapTo(0f) }
            shot("home-hollow", 900)
            // The app's own way of filling the horn.
            rule.mainClock.autoAdvance = false
            ins.runOnMainSync { }
            runBlocking(Dispatchers.Main) { HomeData.grow.snapTo(1f) }
            rule.mainClock.advanceTimeBy(200)
            rule.mainClock.autoAdvance = true
            shot("home-full-2", 600)
        }
        step("drive") {
            val attic = Volume("/storage/ATTIC-0001", "Attic", true, 1_000_000_000_000L, bytes(802.0), usb = true)
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
            grab("drive-00")
            ins.runOnMainSync {
                drives.add(attic)
                vm().messages.tryEmit(UiMessage("Attic connected, " + formatSize(attic.free) + " free", "Open") { })
            }
            for (i in 1..54) { rule.mainClock.advanceTimeBy(16); grab("drive-%02d".format(i), 60) }
            rule.mainClock.autoAdvance = true
            rest(9000)
            shot("drive-quiet", 500)
            val op = Op(9999, "Moving 2,914 items", true)
            val all = bytes(77.4)
            ui { op.phase = OpPhase.RUNNING; op.total = all; op.done = 0L; op.perSecond = 118_000_000L; op.item = "IMG_4021.jpg"; vm().ops.add(op) }
            wait("the job bar") { has("Moving 2,914") }
            rest(700)
            for (i in 0..48) { ui { op.done = (all * (i / 48.0)).toLong() }; rest(450); grab("move-%02d".format(i), 60) }
            ui {
                vm().ops.remove(op)
                drives[0] = phone(80.5); drives[1] = attic.copy(free = bytes(724.6))
                put(HomeData, "totals", totals(97.0, 0.6, 13.0, 37, 214))
                vm().messages.tryEmit(UiMessage("Moved 2,914 items to Attic", "Undo") { })
            }
            shot("moved", 900)
            rest(9000)
            shot("moved-quiet", 500)
            ui { drives.removeAt(1) }
            rest(800)
        }
        step("home palettes") {
            roomy(); rest(600)
            for (p in palettes) { look(p.first, p.second); shot("home-" + tag(p), 900) }
            look("opal", ThemeMode.DARK)
        }
        // The same page with other letters, corners and icons as well.
        step("home styles") {
            roomy(); rest(600)
            val plain = LookStore.prefs
            val dressed = listOf(
                Triple("bubblegum" to ThemeMode.LIGHT, FontChoice.ROUND, 1.6f), Triple("blueprint" to ThemeMode.DARK, FontChoice.MONO, 0.2f), Triple("matcha" to ThemeMode.LIGHT, FontChoice.BOOK, 1f),
                Triple("cola" to ThemeMode.DARK, FontChoice.ROUND, 1.3f), Triple("reef" to ThemeMode.LIGHT, FontChoice.UNICORN, 1.4f), Triple("phosphor" to ThemeMode.DARK, FontChoice.MONO, 0.4f),
                Triple("marigold" to ThemeMode.LIGHT, FontChoice.UNICORN, 1f), Triple("lavender" to ThemeMode.LIGHT, FontChoice.ROUND, 1.6f), Triple("midnight" to ThemeMode.DARK, FontChoice.BOOK, 0.6f),
            )
            for ((p, f, c) in dressed) {
                ui { LookStore.update { it.copy(font = f, corners = c) } }
                look(p.first, p.second); shot("styled-" + tag(p), 1200)
            }
            ui { LookStore.update { it.copy(font = plain.font, corners = plain.corners) } }
            look("opal", ThemeMode.DARK)
        }
        step("files palettes") {
            ui { vm().browsePath(at("Download")) }
            wait("list") { has("stuff.zip") }
            rest(3000)
            for (p in palettes) { look(p.first, p.second); shot("files-" + tag(p), 900) }
            look("opal", ThemeMode.DARK)
        }
        step("studio palettes") {
            ui { vm().go(Dest.Studio) }; wait("studio") { has("Theme Studio") }; rest(1200)
            for (p in palettes) { look(p.first, p.second); shot("studio-" + tag(p), 900) }
            look("opal", ThemeMode.DARK)
            ui { vm().home() }
        }
        step("photos palettes") {
            ui { vm().browse(Loc.Cat(Category.IMAGES)) }
            wait("grid") { !vm().current.listing?.items.isNullOrEmpty() }
            rest(4000)
            for (p in palettes) { look(p.first, p.second); shot("photos-" + tag(p), 900) }
            look("opal", ThemeMode.DARK)
            ui { vm().home() }
        }
        step("swipe") {
            ui { TidyRound.last = null; vm().go(Dest.Swipe("videos")) }
            wait("card") { has(" of ") }
            shot("swipe-0", 5000)
            // The card held under a finger, with its stamp.
            rule.onAllNodes(hasContentDescription("Fireworks.mp4")).onFirst().performTouchInput { down(center); repeat(12) { moveBy(Offset(-40f, 0f)) } }
            shot("swipe-held", 700)
            rule.onAllNodes(hasContentDescription("Fireworks.mp4")).onFirst().performTouchInput { repeat(12) { moveBy(Offset(40f, 0f)) }; up() }
            rest(900)
            val keep = setOf(3)
            for (i in 0..6) { tapDesc(if (i in keep) "Keep" else "Bin"); rest(900); shot("swipe-" + (i + 1), 1500) }
            ui { TidyRound.last = null; vm().closeScreen() }
        }
        step("note") {
            look("marigold", ThemeMode.LIGHT)
            val pad = ActivityScenario.launch<PadActivity>(Intent(ctx, PadActivity::class.java).setAction(Intent.ACTION_MAIN))
            wait("notes") { has("New note") }
            shot("notes-marigold-light", 1500)
            tapText("New note"); rest(2500)
            var box: CodeEditText? = null
            pad.onActivity { a -> box = findCodeEditText(a.window.decorView) }
            val e = box ?: throw AssertionError("no editor")
            grab("type-000", 200)
            // The editor starts the next line with a box by itself.
            val script = "# Sunday\n\n- [ ] Delete the fireworks\nBack up the photos\nCall Mum"
            ins.runOnMainSync { e.text.replace(0, e.text.length, ""); e.setSelection(0) }
            var n = 0
            for (ch in script) {
                n++
                ins.runOnMainSync { e.text.insert(e.text.length, ch.toString()); e.setSelection(e.text.length) }
                rest(100)
                grab("type-%03d".format(n), 70)
            }
            rest(1200)
            grab("typed", 200)
            for ((i, w) in listOf("Delete the fireworks", "Back up the photos", "Call Mum").withIndex()) {
                pad.onActivity { tapBox(e, w) }
                rest(900)
                grab("ticked-" + (i + 1), 200)
            }
            tapDesc("Stop editing"); rest(1500); grab("note-read", 300)
            for (p in palettes) { look(p.first, p.second); rest(900); grab("note-" + tag(p), 200) }
            pad.close()
        }
        lab.shutdown()
        lab.awaitTermination(180, TimeUnit.SECONDS)
        File(out, "problems.txt").writeText(problems.toString().ifEmpty { "none\n" })
        sc.close()
    }
}
