package com.karthik.unicorn

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * With animations on, as on every real phone, a page that nobody touches must stop drawing. One that does not warms the
 * phone and empties the battery. The other screen tests run with animations off and cannot see this.
 */
@RunWith(AndroidJUnit4::class)
class RestTest {
    @get:Rule val files = UiTestFiles()

    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val ins get() = InstrumentationRegistry.getInstrumentation()

    @Before fun moving() { files.shell("settings put global animator_duration_scale 1"); Thread.sleep(800) }
    @After fun still() { files.shell("settings put global animator_duration_scale 0") }

    /** Milliseconds each frame took, for as long as `block` runs. */
    private fun frames(a: Activity, block: () -> Unit): List<Long> {
        val out = CopyOnWriteArrayList<Long>()
        val t = HandlerThread("frames")
        t.start()
        val l = Window.OnFrameMetricsAvailableListener { _, m, _ -> out.add(m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000) }
        ins.runOnMainSync { a.window.addOnFrameMetricsAvailableListener(l, Handler(t.looper)) }
        block()
        ins.runOnMainSync { a.window.removeOnFrameMetricsAvailableListener(l) }
        t.quitSafely()
        return out
    }

    private class Look(val name: String, val arrive: List<Long>, val rest: List<Long>)

    private fun look(name: String, a: Activity, go: () -> Unit): Look {
        val arrive = frames(a) { ins.runOnMainSync(go); Thread.sleep(3500) }
        val rest = frames(a) { Thread.sleep(2000) }
        return Look(name, arrive, rest)
    }

    @Test fun everyPage_stopsDrawing_whenNobodyTouchesIt() {
        val pic = files.png("Rest/One.png")
        val txt = files.text("Rest/Words.txt", "Some words\n\nand some more\n")
        val note = files.text("Rest/List.md", "# List\n\n- [ ] Milk\n- [x] Eggs\n")
        val seen = ArrayList<Look>()
        val main = ActivityScenario.launch(MainActivity::class.java)
        var act: MainActivity? = null
        main.onActivity { act = it }
        val a = act!!
        fun vm(): ExplorerViewModel = ViewModelProvider(a)[ExplorerViewModel::class.java]
        Thread.sleep(4000)
        val folder = pic.parentFile!!.absolutePath
        val stops: List<Pair<String, () -> Unit>> = listOf(
            "home" to { vm().home() },
            "folder" to { vm().browsePath(folder) },
            "photos" to { vm().browse(Loc.Cat(Category.IMAGES)) },
            "tools" to { vm().dock(Dest.Tools) },
            "studio" to { vm().go(Dest.Studio) },
            "settings" to { vm().go(Dest.Settings) },
            "swipe" to { TidyRound.last = null; vm().go(Dest.Swipe("photos")) },
            "tidy" to { vm().go(Dest.Cleaner) },
            "map" to { vm().go(Dest.Analyzer(folder)) },
            "apps" to { vm().go(Dest.Apps) },
            "bin" to { vm().go(Dest.Trash) },
            "picture" to { vm().go(Dest.Image(listOf(pic.absolutePath), 0)) },
            "text" to { vm().go(Dest.Text(txt.absolutePath, false)) },
            "note" to { vm().go(Dest.Text(note.absolutePath, false)) },
        )
        for ((n, go) in stops) seen.add(look(n, a, go))
        main.close()
        val pad = ActivityScenario.launch<PadActivity>(Intent(ctx, PadActivity::class.java).setAction(Intent.ACTION_MAIN))
        var pa: PadActivity? = null
        pad.onActivity { pa = it }
        val p = pa!!
        seen.add(look("notes", p) { })
        seen.add(look("writing", p) { ViewModelProvider(p)[PadViewModel::class.java].write() })
        pad.close()
        fun mid(x: List<Long>): Long = if (x.isEmpty()) 0 else x.sorted()[x.size / 2]
        val table = seen.joinToString("\n") { s -> "%-9s arriving %3d frames, middle %4d ms, longest %5d ms   at rest %3d frames".format(s.name, s.arrive.size, mid(s.arrive), s.arrive.maxOrNull() ?: 0, s.rest.size) }
        android.util.Log.i("Rest", "\n" + table)
        File(ctx.getExternalFilesDir(null), "rest.txt").writeText(table + "\n")
        // A blinking cursor needs four in two seconds.
        val busy = seen.filter { it.rest.size > 12 }
        assertTrue("Still drawing with nobody there: " + busy.joinToString { it.name + " (" + it.rest.size + " frames in 2 s)" } + "\n" + table, busy.isEmpty())
    }
}
