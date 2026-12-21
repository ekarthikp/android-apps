package com.karthik.unicorn

// check:allow up down moveBy

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Not a test: walks through the app and takes a picture of every screen, for looking at and for the store.
 * Run on its own (tools/shots/run.sh); the ordinary screen-test run leaves it out. A step that fails is written to
 * problems.txt and the tour goes on.
 */
@RunWith(AndroidJUnit4::class)
class ShotsTour {
    @get:Rule val rule = createEmptyComposeRule()

    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context get() = ins.targetContext
    private val out: File get() = File(ctx.getExternalFilesDir(null), "shots").also { it.mkdirs() }
    private val problems = StringBuilder()
    private var act: MainActivity? = null

    /** Real time passes, and with it the test's own clock, which delays and animations in the app run on. */
    private fun rest(ms: Long) {
        var left = ms
        while (left > 0) {
            Thread.sleep(minOf(50L, left))
            try { rule.mainClock.advanceTimeBy(50) } catch (t: Throwable) { }
            left -= 50
        }
    }

    private fun shot(name: String, wait: Long = 500) {
        rule.waitForIdle()
        rest(wait)
        val b: Bitmap = ins.uiAutomation.takeScreenshot() ?: return
        FileOutputStream(File(out, "$name.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i("Shots", name)
    }

    private var looked = false

    /** Which state keeps changing, when a page never comes to rest. */
    private fun whatMoves(): String {
        val seen = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val h = androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { changed, _ -> for (c in changed) { val k = c.toString().take(240); seen[k] = (seen[k] ?: 0) + 1 } }
        val end: String = try { rule.waitForIdle(); "at rest now" } catch (t: Throwable) { "still busy" } finally { h.dispose() }
        val roots = try { androidx.compose.runtime.Recomposer.runningRecomposers.value.joinToString { r -> r.state.toString() + (if (r.hasPendingWork) " pending" else "") } } catch (t: Throwable) { "?" }
        return end + ", recomposers: " + roots + "\n" + seen.entries.sortedByDescending { it.value }.take(25).joinToString("\n") { "" + it.value + " x " + it.key } + "\n"
    }

    private fun step(name: String, block: () -> Unit) {
        try { block() } catch (t: Throwable) {
            problems.append("== ").append(name).append('\n').append(t.toString().take(1500)).append('\n')
            val stuck = t.toString().contains("NotIdle")
            if (!looked && stuck) { looked = true; problems.append(whatMoves()) }
            File(out, "problems.txt").writeText(problems.toString())
            Log.e("Shots", "step $name", t)
            // Now and then Compose's own test clock breaks at the first page; nothing works after that. run.sh starts over.
            if (stuck && name == "home") throw t
        }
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
    private fun hold(t: String) { wait("row $t") { rule.onAllNodes(hasText(t) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }; rule.onAllNodes(hasText(t) and hasClickAction()).onFirst().performTouchInput { longClick() }; rule.waitForIdle() }
    /** A real back press, so an open sheet or menu gets it first. */
    private fun back() { ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(500); rule.waitForIdle() }
    private fun home() { ui { vm().home() }; rest(300) }
    private fun at(rel: String) = joinPath(Fs.primaryRoot(), rel)

    /** Runs a command the way adb shell does, and gives back what it printed. */
    private fun sh(cmd: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().toString(Charsets.UTF_8).trim() }

    private fun tapBox(e: CodeEditText, item: String) {
        val lay = e.layout ?: return
        val line = lay.getLineForOffset(e.text.indexOf(item))
        val x = e.paddingLeft + 12f
        val y = e.paddingTop + (lay.getLineTop(line) + lay.getLineBottom(line)) / 2f
        val t = android.os.SystemClock.uptimeMillis()
        e.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0))
        e.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 60, android.view.MotionEvent.ACTION_UP, x, y, 0))
    }

    private fun look(palette: String, mode: ThemeMode) = ui { LookStore.update { it.copy(palette = palette) }; Store.update { it.copy(theme = mode) } }

    @Test
    fun tour() {
        for (n in listOf("unicorn", "look", "recents", "tidy", "pad", "text_editor")) ctx.getSharedPreferences(n, Context.MODE_PRIVATE).edit().clear().commit()
        out.listFiles()?.forEach { it.delete() }
        val sc = ActivityScenario.launch(MainActivity::class.java)
        sc.onActivity { act = it }
        look("opal", ThemeMode.DARK)

        step("home") { wait("home") { has("Browse") }; wait("numbers", 30_000) { HomeData.totals != null && HomeData.fresh != null }; shot("01-home", 2500) }
        step("home-down") { rule.onAllNodes(hasText("Just in")).onFirst().performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, -90f)) }; up() }; shot("02-home-down", 1200) }
        step("files") {
            ui { vm().browsePath(at("Download")) }
            wait("list") { has("Invoice March.pdf") }
            shot("03-files", 1500)
            hold("Invoice March.pdf"); hold("Boarding pass LHR.pdf"); shot("04-picked")
            tapText("More"); shot("05-more", 900); back()
            tapText("Copy"); shot("06-tray")
            ui { vm().clearClipboard() }
            tapDesc("New"); shot("07-new"); back()
            tapDesc("Sort and view"); shot("08-sort", 900); back()
            tapDesc("Drives and places"); shot("09-places", 900); back()
        }
        step("folders") { ui { vm().browsePath(at("Documents")) }; wait("list") { has("Recipes") }; shot("10-folders", 1200) }
        step("undo") {
            ui { vm().browsePath(at("Download")) }
            wait("list") { has("setup-old-1.tmp") }
            hold("setup-old-1.tmp"); tapText("Delete"); wait("notice") { has("to the bin") || has("bin") }; shot("11-undo", 400)
            tapText("Undo"); rest(900)
        }
        step("photos") {
            ui { vm().browse(Loc.Cat(Category.IMAGES)) }
            wait("grid") { !vm().current.listing?.items.isNullOrEmpty() }
            shot("12-photos", 4000)
            ui { Store.update { it.copy(grid = true) }; vm().browsePath(at("Download")) }
            shot("12-tiles", 3500)
            ui { Store.update { it.copy(grid = false) } }
        }
        step("search") {
            home(); ui { vm().startSearch() }; shot("13-search-start", 900)
            ui { vm().setQuery(vm().current, "photos this month") }
            wait("results") { vm().current.visible.isNotEmpty() }
            shot("14-search", 2500)
            ui { vm().setQuery(vm().current, "taipei"); vm().setInsideFiles(vm().current, true) }
            wait("inside", 20_000) { vm().current.snippets.isNotEmpty() }
            shot("15-inside", 1500)
        }
        step("sheets") {
            ui { vm().browsePath(at("Pictures/Lake trip")) }
            wait("list") { has("Lake 1.jpg") }
            hold("Lake 1.jpg"); hold("Lake 2.jpg"); hold("Lake 3.jpg")
            tapText("More"); tapText("Rename all"); shot("52-rename", 1500); back()
            tapText("More"); tapText("Tag"); shot("53-tags", 900); back()
            ui { vm().clearSelection(vm().current) }
            hold("Lake 1.jpg"); tapText("More"); tapText("Details"); shot("54-details", 1500); back()
            ui { vm().clearSelection(vm().current) }
        }
        step("copying") {
            home()
            val op = Op(9999, "Copying 3 files to Elements", true)
            ui { op.phase = OpPhase.RUNNING; op.total = 1_840_000_000L; op.done = 780_000_000L; op.perSecond = 61_000_000L; op.item = "Big recording.mov"; vm().ops.add(op) }
            try {
                wait("the job bar") { has("Copying 3 files") }
                shot("16-copying", 900)
                rule.onAllNodes(hasText("Copying 3 files", substring = true) and hasClickAction()).onFirst().performClick(); shot("16-jobs", 1200); back()
                ui { vm().go(Dest.Settings) }; shot("16-job-elsewhere", 900); back()
            } finally { ui { vm().ops.remove(op) } }
        }
        step("drive") {
            home()
            sh("sm set-virtual-disk true"); rest(2500)
            val disk = sh("sm list-disks").lines().last().trim()
            sh("sm partition $disk public")
            wait("the drive in the list", 60_000) { vm().volumes.size > 1 }
            shot("56-drive-in", 700)
            tapText("Open"); shot("57-drive-open", 1500)
            sh("sm set-virtual-disk false")
            wait("the drive gone", 60_000) { vm().volumes.size == 1 }
            shot("58-drive-out", 700)
            rest(3000)
        }
        step("tools") { home(); ui { vm().dock(Dest.Tools) }; shot("17-tools", 900); ui { LookStore.update { it.copy(power = true) }; vm().go(Dest.Terminal(at("Documents"))) }; shot("55-terminal", 1500); back(); ui { LookStore.update { it.copy(power = false) } } }
        step("studio") {
            ui { vm().go(Dest.Studio) }; wait("studio") { has("Theme Studio") }; shot("18-studio", 1200)
            tapText("Main colour"); shot("19-colour", 1000); back()
            ui { LookStore.draft = null }
            for ((i, p) in listOf("blueprint" to ThemeMode.DARK, "bubblegum" to ThemeMode.LIGHT, "matcha" to ThemeMode.LIGHT, "cola" to ThemeMode.AMOLED).withIndex()) { look(p.first, p.second); shot("20-studio-${i + 1}-${p.first}", 900) }
            look("opal", ThemeMode.DARK); back()
        }
        step("history") { ui { vm().go(Dest.History) }; shot("21-history", 900); back() }
        step("tidy") { ui { vm().go(Dest.Cleaner) }; wait("scan", 60_000) { has("Could go") }; shot("22-tidy", 1500); tapText("Exact copies"); shot("23-copies", 1200); back(); back() }
        step("swipe") { ui { vm().go(Dest.Swipe("photos")) }; wait("card") { has(" of ") }; shot("24-swipe", 2500); tapDesc("Bin"); rest(600); tapDesc("Keep"); shot("25-swipe-2", 1200); ui { TidyRound.last = null; vm().closeScreen() } }
        step("map") { ui { vm().go(Dest.Analyzer(Fs.primaryRoot())) }; rest(3500); shot("26-map", 500); back() }
        step("apps") { ui { vm().go(Dest.Apps) }; rest(3500); shot("27-apps", 500); back() }
        step("vault") { ui { vm().go(Dest.Vault) }; shot("28-vault", 1200); back() }
        step("bin") {
            ui { vm().browsePath(at("Download")) }; wait("list") { has("setup-old-1.tmp") }
            hold("setup-old-1.tmp"); tapText("Delete"); rest(1200)
            ui { vm().go(Dest.Trash) }; shot("29-bin", 900); back()
        }
        step("settings") { ui { vm().go(Dest.Settings) }; shot("30-settings", 900); back() }
        step("ai") { ui { vm().go(Dest.Ai(null)) }; shot("31-ai", 900); back() }
        step("claude") { ui { vm().go(Dest.Claude(at("Download"))) }; shot("32-organise", 1200); back() }
        step("text") { ui { vm().go(Dest.Text(at("Documents/Code/hello.py"), false)) }; shot("33-code", 2500); back() }
        step("pdf") { ui { vm().go(Dest.Pdf(at("Download/Invoice March.pdf"))) }; shot("34-pdf", 2500); ui { LookStore.update { it.copy(darkPages = true) } }; shot("34-pdf-dark", 600); ui { LookStore.update { it.copy(darkPages = false) } }; back() }
        step("image") { ui { vm().go(Dest.Image((1..5).map { at("Pictures/Lake trip/Lake $it.jpg") }, 1)) }; shot("35-image", 2500); rule.onAllNodes(hasContentDescription("Lake 2.jpg")).onFirst().performTouchInput { doubleClick() }; shot("35-image-zoomed", 1500); back() }
        step("office") { ui { vm().go(Dest.Office(at("Documents/Budget 2027.xlsx"))) }; shot("36-sheet", 2500); back(); ui { vm().go(Dest.Office(at("Documents/Work/Project proposal.docx"))) }; shot("37-doc", 2500); back() }
        step("book") {
            ui { vm().open(Fs.toItem(File(at("Documents/Books/The Lighthouse Timetable.epub"))), emptyList()) }
            wait("the first page") { has("Marrow Point") || has("The Lighthouse Timetable") }
            shot("71-book", 2500)
            tapDesc("Contents"); shot("72-contents", 1200)
            rule.onAllNodes(hasText("What the fog carried", substring = true) and hasClickAction()).onLast().performClick(); shot("73-book-chapter", 1500)
            tapDesc("Letter size and font"); shot("74-book-look", 1200); back()
            back(); home(); shot("75-continue", 2000)
        }
        step("zip") { ui { vm().go(Dest.Archive(at("Download/Wedding photos.zip"))) }; shot("38-zip", 1800); back() }
        step("music") { ui { MusicPlayer.play(ctx, listOf("Slow River", "Night Bus", "Paper Boats").map { at("Music/$it.mp3") }, 0); vm().go(Dest.Music) }; shot("39-music", 3000); home(); shot("40-home-music", 1200); ui { MusicPlayer.stop() } }
        step("video") { ui { vm().go(Dest.Video(at("Movies/Train window.mp4"))) }; shot("41-video", 3500); back() }
        step("style") {
            ui { vm().browsePath(at("Documents")); LookStore.setFolder(at("Documents/Recipes"), FolderStyle(0xFFE5484D.toInt(), "🍳")); LookStore.setFolder(at("Documents/Work"), FolderStyle(0xFF3E7BFA.toInt(), "💼")); LookStore.setFolder(at("Documents/House"), FolderStyle(0xFF46A758.toInt(), "🏠")) }
            shot("42-coloured", 1500)
            hold("Recipes"); tapText("More"); rule.onAllNodes(hasText("Colour and emoji")).onFirst().performClick(); shot("43-folder-style", 1200); back(); ui { vm().clearSelection(vm().current) }
        }
        step("light") {
            look("opal", ThemeMode.LIGHT); home(); shot("44-home-light", 1500)
            ui { vm().browsePath(at("Download")) }; shot("45-files-light", 1500)
            look("reef", ThemeMode.LIGHT); home(); shot("46-home-reef", 1200)
            look("dusk", ThemeMode.DARK); shot("47-home-dusk", 900)
            look("citrus", ThemeMode.LIGHT); ui { vm().browsePath(at("Documents")) }; shot("48-files-citrus", 1200)
            ui { LookStore.update { it.copy(iconStyle = IconStyle.TILE) } }; shot("49-tiles", 900)
            ui { LookStore.update { it.copy(iconStyle = IconStyle.LINE, font = FontChoice.BOOK) } }; shot("50-line-book", 900)
            ui { LookStore.update { it.copy(iconStyle = IconStyle.PAPER, font = FontChoice.UNICORN) } }
            look("opal", ThemeMode.DARK)
        }
        step("licences") { ui { vm().go(Dest.Licences) }; shot("51-licences", 700); back() }
        step("setup") {
            look("dusk", ThemeMode.DARK)
            ui {
                Store.toggleBookmark(at("Documents/Recipes")); Store.toggleBookmark(at("Pictures"))
                Store.setTag(at("Download/Invoice March.pdf"), 1); Store.setTag(at("Download/Boarding pass LHR.pdf"), 3)
                vm().go(Dest.Settings)
            }
            rule.onAllNodes(hasText("Save my setup") and hasClickAction()).onFirst().performScrollTo().performClick()
            wait("saved") { has("Your setup is saved") }; shot("76-setup-saved", 1200); back(); back()
            look("opal", ThemeMode.DARK)
            ui { vm().lookForSetup() }; wait("offer") { has("Bring this setup back?") }; shot("77-setup-back", 1200); back()
            home(); ui { vm().offerSetup() }; wait("card") { has("Used Unicorn before?") }; shot("78-setup-card", 1200)
            ui { vm().startFresh() }
        }
        step("welcome") {
            ui { act!!.setContent { ThemedActivity(act!!) { WelcomeScreen(vm()) } } }; shot("59-welcome", 1500)
        }
        sc.close()

        step("save-to") {
            val i = Intent(ctx, SaveToActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Train times").putExtra(Intent.EXTRA_TEXT, "09:14 to York, platform 3")
            val a = ActivityScenario.launch<SaveToActivity>(i)
            wait("folders") { has("Save in") }
            shot("68-save-to", 1500)
            a.close()
        }

        step("pad") {
            val pad = ActivityScenario.launch<PadActivity>(Intent(ctx, PadActivity::class.java).setAction(Intent.ACTION_MAIN))
            wait("notes") { has("Packing for Taipei") }
            shot("60-notes", 1200)
            tapDesc("Start from a template"); shot("61-templates", 700); tapDesc("Start from a template")
            tapText("Packing for Taipei"); shot("62-note", 1800)
            // Ticks "Rain jacket" with a finger, while only reading.
            pad.onActivity { a -> findCodeEditText(a.window.decorView)?.let { e -> tapBox(e, "Rain jacket") } }
            shot("62-note-ticked", 900)
            tapDesc("Edit"); shot("63-note-edit", 2500)
            pad.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            rest(600)
            tapText("New note"); rest(1500)
            pad.onActivity { a -> findCodeEditText(a.window.decorView)?.let { e -> e.text.insert(0, "Dinner on Saturday\n\nAsk Priya about the "); e.setSelection(e.text.length) } }
            shot("64-typing", 1500)
            tapDesc("More"); shot("65-menu", 700)
            tapText("Text tools"); shot("66-tools", 1000)
            pad.close()
        }
        step("look-light-pad") {
            ui { Store.update { it.copy(theme = ThemeMode.LIGHT) } }
            val pad = ActivityScenario.launch<PadActivity>(Intent(ctx, PadActivity::class.java).setAction(Intent.ACTION_MAIN))
            wait("notes") { has("Packing for Taipei") }
            shot("67-notes-light", 1200)
            pad.close()
        }
        File(out, "problems.txt").writeText(problems.toString().ifEmpty { "none\n" })
    }
}
