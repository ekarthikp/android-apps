package com.karthik.unicorn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Settings, "Changing phones": a setup goes into a file and comes back out of it. */
@RunWith(AndroidJUnit4::class)
class SetupScreenTest : ScreenTestBase() {
    private val saved: File get() = File(joinPath(Fs.primaryRoot(), "UnicornExplorer"), Setup.FILE)

    @After
    fun tidy() {
        saved.delete()
        rule.runOnUiThread { for (p in Store.bookmarks.filter { it.contains("/UiTest/") }) Store.toggleBookmark(p) }
    }

    @Test
    fun aSetupIsSaved_broughtBackByTappingTheFile_andUndone() {
        val place = files.folder("starred").absolutePath
        rule.runOnUiThread { LookStore.update { it.copy(palette = "dusk") }; Store.toggleBookmark(place) }
        tapButton("Settings", longWait)
        tapScrolling(clickableText("Save my setup"))
        waitShown(text("Your setup is saved"), longWait)
        assertTrue("the file is written", saved.isFile)
        tapText("Show the file")
        waitRow(Setup.FILE, longWait)
        waitShown(text("1 selected"))
        pressBack()
        waitGone(text("1 selected"))

        rule.runOnUiThread { LookStore.update { it.copy(palette = "opal") }; Store.toggleBookmark(place) }
        tap(row(Setup.FILE))
        waitShown(text("Bring this setup back?"), longWait)
        waitShown(textPart("1 place"))
        tapText("Bring it back")
        waitFor("the colours and the place back") { LookStore.prefs.palette == "dusk" && Store.isBookmarked(place) }
        tapText("Undo")
        waitFor("everything as it was") { LookStore.prefs.palette == "opal" && !Store.isBookmarked(place) }
    }
}
