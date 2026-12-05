package com.karthik.unicorn

import android.content.Context
import android.media.MediaScannerConnection
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Tells Android's media index (MediaStore) that files appeared or went away. The Library views
 * (Images, Videos, Music, Documents, Recent) list from that index, so without this a file restored
 * from the recycle bin stays missing there. Blocking (waits a few seconds at most); never throws.
 */
object MediaSync {
    private const val MAX_FILES = 2000
    private const val WAIT_MS = 4000L

    /** Rescans [paths]; a folder's files are rescanned too. Paths that no longer exist drop out of the index. */
    fun scan(ctx: Context, paths: List<String>, wait: Boolean = true) {
        try {
            val all = ArrayList<String>()
            for (p in paths) collect(File(p), all)
            if (all.isEmpty()) return
            val latch = CountDownLatch(all.size)
            MediaScannerConnection.scanFile(ctx.applicationContext, all.toTypedArray(), null) { _, _ -> latch.countDown() }
            // JVM tests (Robolectric) never call back, so they don't wait.
            if (wait && android.os.Build.FINGERPRINT != "robolectric") latch.await(WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) { }
    }

    private fun collect(f: File, out: ArrayList<String>) {
        if (out.size >= MAX_FILES) return
        out.add(f.absolutePath)
        if (f.isDirectory) {
            val kids = try { f.listFiles() } catch (t: Throwable) { null } ?: return
            for (k in kids) { if (out.size >= MAX_FILES) return; collect(k, out) }
        }
    }
}
