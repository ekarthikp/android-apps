package com.karthik.unicorn

import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A drive is plugged in and pulled out again while the app is open. The emulator can do both with a virtual one. */
@RunWith(AndroidJUnit4::class)
class DriveScreenTest {
    @get:Rule(order = 0) val files = UiTestFiles()
    @get:Rule(order = 1) val app = ActivityScenarioRule(MainActivity::class.java)

    private val ins get() = InstrumentationRegistry.getInstrumentation()

    private fun sh(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().toString(Charsets.UTF_8).trim() }

    private fun <T> vm(read: (ExplorerViewModel) -> T): T {
        var out: T? = null
        app.scenario.onActivity { a -> out = read(ViewModelProvider(a)[ExplorerViewModel::class.java]) }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    private fun waitFor(what: String, ms: Long = 60_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return; Thread.sleep(150) }
        assertTrue(what, ok())
    }

    @After fun pull() { sh("sm set-virtual-disk false") }

    @Test fun driveAppearsByItself_canBeOpened_andLeavesNobodyStranded() {
        waitFor("the phone's own storage") { vm { it.volumes.isNotEmpty() } }
        val before = vm { it.volumes.size }
        sh("sm set-virtual-disk true")
        Thread.sleep(2500)
        val disk = sh("sm list-disks").lines().lastOrNull { it.startsWith("disk:") }?.trim()
        assumeTrue("this emulator has no virtual drive", disk != null)
        sh("sm partition $disk public")
        waitFor("the drive in the list, with nobody pressing refresh") { vm { it.volumes.size } == before + 1 }
        val drive = vm { it.volumes.last() }
        assertTrue("its size is known", drive.total > 0 && drive.free > 0)
        app.scenario.onActivity { a -> ViewModelProvider(a)[ExplorerViewModel::class.java].browsePath(drive.path) }
        waitFor("its folder open") { vm { it.current.listing != null && it.current.loc.dirPath == drive.path } }

        sh("sm set-virtual-disk false")
        waitFor("the drive gone from the list") { vm { it.volumes.size } == before }
        waitFor("nobody left looking at a folder that is gone") { vm { it.current.loc.dirPath?.startsWith(drive.path) != true || it.dest == Dest.Home } }
    }
}
