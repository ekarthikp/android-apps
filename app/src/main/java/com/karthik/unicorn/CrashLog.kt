package com.karthik.unicorn

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash reports that never leave the phone: an uncaught exception is written to
 * filesDir/crashes/<yyyyMMdd-HHmmss>.txt, and CrashPrompt offers it on the next start.
 */
object CrashLog {
    private const val MAX_FILES = 5
    private const val MAX_NOTES = 40
    private const val MAX_TRACE_CHARS = 60_000

    private val notes = ArrayDeque<String>()
    private val lock = Any()
    @Volatile private var installed = false
    @Volatile private var dir: File? = null
    @Volatile private var header: String = ""

    /** Sets the uncaught-exception handler. Call first thing in onCreate. Never throws. */
    fun install(ctx: Context) {
        if (installed) return
        try {
            val app = ctx.applicationContext ?: ctx
            dir = File(app.filesDir, "crashes")
            header = buildHeader(app)
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                write(thread, error)
                if (previous != null) {
                    previous.uncaughtException(thread, error)
                } else {
                    try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (t: Throwable) { }
                    System.exit(10)
                }
            }
            installed = true
        } catch (t: Throwable) { }
    }

    /** Breadcrumb (last 40 kept). Any thread, cheap. Pass only screen names unless a file name is really needed. */
    fun note(text: String) {
        try {
            val line = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "  " + text.take(200)
            synchronized(lock) {
                notes.addLast(line)
                while (notes.size > MAX_NOTES) notes.removeFirst()
            }
        } catch (t: Throwable) { }
    }

    /** Crash files, newest first. */
    fun files(ctx: Context): List<File> = try {
        val d = File(ctx.applicationContext.filesDir, "crashes")
        (d.listFiles() ?: emptyArray()).filter { it.isFile && it.name.endsWith(".txt") }.sortedByDescending { it.name }
    } catch (t: Throwable) { emptyList() }

    private fun buildHeader(ctx: Context): String {
        var versionName = "?"
        var versionCode = "?"
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            versionName = pi.versionName ?: "?"
            versionCode = PackageInfoCompat.getLongVersionCode(pi).toString()
        } catch (t: Throwable) { }
        return "Unicorn Explorer " + versionName + " (" + versionCode + ")\n" +
            "Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\n" +
            "Device " + Build.MANUFACTURER + " " + Build.MODEL + "\n"
    }

    private fun write(thread: Thread, error: Throwable) {
        try {
            val d = dir ?: return
            d.mkdirs()
            val now = Date()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
            var f = File(d, "$stamp.txt")
            var n = 2
            while (f.exists() && n < 50) { f = File(d, "$stamp-$n.txt"); n++ }

            val trace = try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                sw.toString()
            } catch (t: Throwable) { error.toString() }
            val crumbs = try { synchronized(lock) { notes.toList() } } catch (t: Throwable) { emptyList() }

            val sb = StringBuilder()
            sb.append(header)
            sb.append("Time ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(now)).append('\n')
            sb.append("Thread ").append(thread.name).append('\n')
            sb.append('\n').append(if (trace.length > MAX_TRACE_CHARS) trace.take(MAX_TRACE_CHARS) + "\n... (cut)\n" else trace)
            sb.append("\nLast steps:\n")
            if (crumbs.isEmpty()) sb.append("(none)\n") else for (c in crumbs) sb.append(c).append('\n')
            f.writeText(sb.toString())

            val all = (d.listFiles() ?: emptyArray()).filter { it.isFile && it.name.endsWith(".txt") }.sortedByDescending { it.name }
            for (old in all.drop(MAX_FILES)) try { old.delete() } catch (t: Throwable) { }
        } catch (t: Throwable) { }
    }
}

private const val CRASH_PREFS = "crash"
private const val CRASH_KEY_SHOWN = "lastShown"

/** Placed once in AppRoot. Offers view / share / delete of a crash report newer than the last one shown. */
@Composable
fun CrashPrompt() {
    val ctx = LocalContext.current
    var file: File? by remember { mutableStateOf<File?>(null) }
    var text: String by remember { mutableStateOf("") }
    var viewing: Boolean by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val found: Pair<File, String>? = withContext(Dispatchers.IO) {
            try {
                val sp = ctx.applicationContext.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                val shown = sp.getString(CRASH_KEY_SHOWN, "") ?: ""
                val newest = CrashLog.files(ctx).firstOrNull()
                if (newest != null && newest.name > shown) {
                    // Remember first, so the same report is never offered twice (even if the app dies now).
                    sp.edit().putString(CRASH_KEY_SHOWN, newest.name).commit()
                    val body = try { newest.readText().take(200_000) } catch (t: Throwable) { "" }
                    Pair(newest, body)
                } else null
            } catch (t: Throwable) { null }
        }
        if (found != null) { text = found.second; file = found.first }
    }

    val f = file ?: return
    val close: () -> Unit = { viewing = false; file = null }

    if (!viewing) {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Unicorn Explorer closed unexpectedly last time") },
            text = {
                Text(
                    "A crash report was saved on this phone. Nothing was sent anywhere. You can read it, or share it yourself to help fix the problem.",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { viewing = true }) { Text("View") }
                    TextButton(onClick = {
                        if (!Opener.share(ctx, listOf(f.absolutePath))) toast(ctx, "Could not share the report")
                    }) { Text("Share") }
                }
            },
            dismissButton = { TextButton(onClick = close) { Text("Dismiss") } },
        )
    } else {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Crash report") },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Text(
                            text.ifEmpty { "(the report could not be read)" },
                            fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState()),
                        )
                    }
                    Row {
                        TextButton(onClick = {
                            try {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Crash report", text))
                                toast(ctx, "Copied")
                            } catch (t: Throwable) { toast(ctx, "Could not copy") }
                        }) { Text("Copy") }
                        TextButton(onClick = {
                            if (!Opener.share(ctx, listOf(f.absolutePath))) toast(ctx, "Could not share the report")
                        }) { Text("Share") }
                        TextButton(onClick = {
                            val ok = try { f.delete() } catch (t: Throwable) { false }
                            toast(ctx, if (ok) "Report deleted" else "Could not delete the report")
                            close()
                        }) { Text("Delete report", color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("Close") } },
        )
    }
}
