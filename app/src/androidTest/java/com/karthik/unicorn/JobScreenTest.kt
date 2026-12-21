package com.karthik.unicorn

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Swiping the app away must not stop a copy, and the next window has to show it. */
@RunWith(AndroidJUnit4::class)
class JobScreenTest {
    @get:Rule val files = UiTestFiles()

    private var held = false

    private fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    private fun <T> vm(s: ActivityScenario<MainActivity>, read: (ExplorerViewModel) -> T): T {
        var out: T? = null
        s.onActivity { a -> out = read(ViewModelProvider(a)[ExplorerViewModel::class.java]) }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    private fun waitFor(what: String, ms: Long = 60_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return; Thread.sleep(100) }
        assertTrue(what, ok())
    }

    @After
    fun letGo() { if (held) Jobs.bigLane.unlock() }

    @Test
    fun aCopyGoesOnWithoutAWindow_andTheNextWindowShowsIt() {
        for (i in 1..12) files.bytes("from/part-$i.bin", ByteArray(200_000) { i.toByte() })
        val from = files.file("from")
        val to = files.folder("to")
        // The lane is kept busy, so the copy cannot be over before the window is closed.
        held = Jobs.bigLane.tryLock()
        assertTrue("no other job is running", held)

        val first = ActivityScenario.launch(MainActivity::class.java)
        waitFor("the app is ready") { vm(first) { it.hasAccess && it.volumes.isNotEmpty() } }
        vm(first) { v -> v.transfer(from.listFiles()!!.mapNotNull { Fs.itemOf(it.absolutePath) }, to.absolutePath, false, Conflict.KEEP_BOTH) { } }
        waitFor("the copy is in the queue") { vm(first) { v -> v.ops.count { it.big } } == 1 }
        first.close()

        val second = ActivityScenario.launch(MainActivity::class.java)
        waitFor("the new window shows the copy") { vm(second) { v -> v.ops.count { it.big && it.active } } == 1 }
        second.close()

        held = false
        Jobs.bigLane.unlock()
        waitFor("every file is copied, with no window open") { to.list()?.size == 12 }
        waitFor("the job is over") { var left = -1; main { left = Jobs.ops.size }; left == 0 }
        for (i in 1..12) assertEquals(200_000L, files.file("to/part-$i.bin").length())
    }
}
