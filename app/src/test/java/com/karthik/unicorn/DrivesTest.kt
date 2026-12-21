package com.karthik.unicorn

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.time.Duration

/** Android says a drive was plugged in: the windows that are open hear it, whichever they are. */
@RunWith(RobolectricTestRunner::class)
class DrivesTest {
    private fun pluggedIn(ctx: Context) {
        ctx.sendBroadcast(Intent(Intent.ACTION_MEDIA_MOUNTED, Uri.parse("file:///storage/0F1D-9C2A")))
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    }

    @Test
    fun aWindowOpenedLaterHearsAboutDrives_aClosedOneDoesNot() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        var first = 0
        var second = 0
        val stopFirst = Drives.watch(ctx) { first++ }
        pluggedIn(ctx)
        assertEquals(1, first)

        stopFirst()
        val stopSecond = Drives.watch(ctx) { second++ }
        pluggedIn(ctx)
        assertEquals(1, first)
        assertEquals(1, second)
        stopSecond()
    }
}
