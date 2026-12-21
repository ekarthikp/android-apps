package com.karthik.unicorn

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Books and films open where they were left, and Images and Documents keep a view of their own. */
@RunWith(RobolectricTestRunner::class)
class SpotsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() { Store.init(ctx); Recents.init(ctx); Recents.clearAll() }

    @Test fun halfWay_isRemembered_startAndEndAreNot() {
        Recents.keepSpot("/b.epub", 40, 100)
        assertEquals(40L, Recents.spots["/b.epub"]!!.at)
        assertEquals(0.4f, Recents.spots["/b.epub"]!!.part, 0.001f)
        Recents.keepSpot("/b.epub", 99, 100)
        assertNull("finished", Recents.spots["/b.epub"])
        Recents.keepSpot("/b.epub", 1, 100)
        assertNull("barely started", Recents.spots["/b.epub"])
        for (bad in listOf("", "/a\nb", "/data/vault_tmp/x.mp4", "/data/cache/handed/x.epub")) Recents.keepSpot(bad, 40, 100)
        Recents.keepSpot("/z", 5, 0)
        assertTrue(Recents.spots.isEmpty())
    }

    @Test fun onlyTheLastHundred() {
        repeat(130) { Recents.keepSpot("/f$it", 50, 100) }
        assertEquals(100, Recents.spots.size)
        assertNull(Recents.spots["/f0"])
        Recents.forget("/f129")
        assertNull(Recents.spots["/f129"])
    }

    @Test fun aWallHasNoHolesInIt() {
        fun g(l: String, n: Int) = RecentGroup(l, List(n) { FileItem("/$l$it", "$it.jpg", false, 1, 1) })
        assertEquals(listOf("This week" to 7, "November" to 9), wallGroups(listOf(g("Today", 1), g("Yesterday", 1), g("Earlier this week", 5), g("November", 9))).map { it.label to it.items.size })
        assertEquals(listOf("Today and yesterday"), wallGroups(listOf(g("Today", 2), g("Yesterday", 1))).map { it.label })
        assertEquals("big groups stay apart", 3, wallGroups(listOf(g("Today", 8), g("Yesterday", 9), g("November", 9))).size)
        assertEquals(1, wallGroups(listOf(g("Today", 1))).size)
        assertTrue(wallGroups(emptyList()).isEmpty())
    }

    @Test fun picturesStartAsAWall_untilSomeoneChoosesOtherwise() {
        val pics = Loc.Cat(Category.IMAGES)
        assertEquals(true, viewOf(pics)!!.grid)
        assertEquals(SortBy.DATE, viewOf(pics)!!.sortBy)
        Store.setFolderView(pics.viewKey!!, viewOf(pics)!!.copy(grid = false))
        assertEquals(false, viewOf(pics)!!.grid)
        assertEquals("the order stays", SortBy.DATE, viewOf(pics)!!.sortBy)
        assertNull(viewOf(Loc.Dir("/some/folder")))
        assertNull(viewOf(Loc.Cat(Category.AUDIO)))
        Store.setFolderView(pics.viewKey!!, null)
    }
}
