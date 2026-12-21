package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SetupTextTest {
    private val tags = "/storage/emulated/0/a=b [x]\\n.txt\u00013\n/storage/emulated/0/Docs/é.pdf\u00011"

    @Test
    fun everythingComesBackAsItWas() {
        val text = SetupText.write(
            mapOf(
                "look" to mapOf("palette" to "mine:Tea [green] = nice", "corners" to 0.6f, "vivid" to true, "contrast" to 2),
                "unicorn" to mapOf("tags" to tags, "gridSize" to 2, "showHidden" to false),
            ),
            1766300000000, "samsung SM-S918B",
        )
        val c = SetupText.read(text)!!
        assertEquals(1766300000000, c.saved)
        assertEquals("samsung SM-S918B", c.from)
        assertEquals(tags, c.parts["unicorn"]!!["tags"])
        assertEquals(2, c.parts["unicorn"]!!["gridSize"])
        assertEquals(false, c.parts["unicorn"]!!["showHidden"])
        assertEquals("mine:Tea [green] = nice", c.parts["look"]!!["palette"])
        assertEquals(0.6f, c.parts["look"]!!["corners"])
        assertEquals(true, c.parts["look"]!!["vivid"])
        assertEquals(SetupText.write(c.parts, c.saved, c.from), text)
        assertNotNull(SetupText.read("\uFEFF" + text.replace("\n", "\r\n")))
    }

    @Test
    fun privateThingsAndAccessAreNeverWritten() {
        val text = SetupText.write(mapOf("unicorn" to mapOf("access" to "ROOT", "aiModelPath" to "/x", "sortBy" to "NAME"), "recents" to mapOf("opened" to "/secret"), "vault_guard" to mapOf("fails" to 3)), 1, "x")
        assertFalse(text.contains("ROOT") || text.contains("secret") || text.contains("fails") || text.contains("/x"))
    }

    @Test
    fun wrongTypesAndStrangeKeysAreSkipped() {
        val c = SetupText.read("Unicorn setup 1\nsaved=soon\n[look]\ncorners=NaN\ntextScale=big\ncontrast=1.5\nvivid=maybe\npalette=ink\nfont\n[unicorn]\naccess=ROOT\ngridSize=99999999999\n[trash]\na=b\n")!!
        assertEquals(mapOf("look" to mapOf<String, Any>("palette" to "ink")), c.parts)
        assertEquals(0L, c.saved)
    }

    @Test
    fun otherFilesAreNotASetup() {
        for (t in listOf("", "hello", "Unicorn setup 2\n[look]\npalette=ink\n", "Unicorn setup 1\n", "Unicorn setup 1\n[look]\n")) assertNull(t, SetupText.read(t))
    }
}
