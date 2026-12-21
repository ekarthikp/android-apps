package com.karthik.unicorn

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex

enum class OpPhase { WAITING, RUNNING, PAUSED, DONE, FAILED, STOPPED }

/** One file that could not be handled, and why. */
class OpProblem(val path: String, val reason: String)

/** One job in the queue. Compose state; written on the main thread. */
class Op(val id: Int, val title: String, val big: Boolean) {
    var phase: OpPhase by mutableStateOf(OpPhase.WAITING)
    var item: String by mutableStateOf("")
    var done: Long by mutableLongStateOf(0L)
    var total: Long by mutableLongStateOf(0L)
    var perSecond: Long by mutableLongStateOf(0L)
    var result: String by mutableStateOf("")
    var problems: List<OpProblem> by mutableStateOf(emptyList())
    /** Tries the files that failed once more. */
    var retry: (() -> Unit)? = null

    internal val stop = AtomicBoolean(false)
    internal val hold = AtomicBoolean(false)

    val active: Boolean get() = phase == OpPhase.WAITING || phase == OpPhase.RUNNING || phase == OpPhase.PAUSED

    /** 0..1, or -1 when the size is not known. */
    val fraction: Float get() = if (total > 0) (done.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else -1f

    val left: String
        get() {
            if (total <= 0 || perSecond <= 0) return ""
            val s = (total - done).coerceAtLeast(0) / perSecond
            return when {
                s < 5 -> "almost done"
                s < 60 -> "$s s left"
                s < 3600 -> "${(s + 30) / 60} min left"
                else -> "${s / 3600} h ${(s % 3600) / 60} min left"
            }
        }
}

/**
 * Jobs live here and not in a window: a copy goes on when the app is swiped away ([OpService] keeps the process
 * alive), and the next window finds it still running. Main thread.
 */
internal object Jobs {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val ops: SnapshotStateList<Op> = mutableStateListOf<Op>()
    val bigLane = Mutex()
    val quickLane = Mutex()
    private var last = 0

    /** The window that is open now; it is told how a job ended. */
    var window: ExplorerViewModel? = null

    /** The app is on screen. When it is not, a long job says in a notification how it went. */
    var visible = false

    /** A job that ended with failures while no window was open: shown when one opens. */
    var missed: Op? = null

    fun add(title: String, big: Boolean): Op = Op(++last, title, big).also { ops.add(it) }
}

/** Bytes per second, smoothed so the time left does not jump about. */
class SpeedMeter {
    private var at = 0L
    private var bytes = 0L
    private var rate = 0.0

    fun add(n: Long, now: Long = SystemClock.uptimeMillis()): Long {
        if (at == 0L) at = now
        bytes += n
        val dt = now - at
        if (dt >= 500) {
            val r = bytes * 1000.0 / dt
            rate = if (rate == 0.0) r else rate * 0.7 + r * 0.3
            at = now
            bytes = 0
        }
        return rate.toLong()
    }
}

/**
 * A note on disk about the copy that is running. If the phone dies or Android kills the app, the note is still
 * there next time, and the copy can carry on where it stopped.
 */
object CopyNote {
    class Note(val sources: List<String>, val dest: String, val move: Boolean, val startedAt: Long)

    private fun file(ctx: Context) = File(ctx.filesDir, "copy-in-progress.txt")

    /** Blocking. */
    fun write(ctx: Context, sources: List<String>, dest: String, move: Boolean) {
        try {
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(
                buildString {
                    append("1\n").append(if (move) "move" else "copy").append('\n').append(System.currentTimeMillis()).append('\n').append(esc(dest)).append('\n')
                    for (s in sources) append(esc(s)).append('\n')
                },
            )
            tmp.renameTo(f)
        } catch (t: Throwable) { }
    }

    fun clear(ctx: Context) { try { file(ctx).delete() } catch (t: Throwable) { } }

    /** Blocking. The copy that never finished, or null. */
    fun read(ctx: Context): Note? = try {
        val f = file(ctx)
        if (!f.isFile) null else {
            val l = f.readText().split('\n').filter { it.isNotEmpty() }
            if (l.size < 5 || l[0] != "1") null
            else Note(l.drop(4).map { unesc(it) }, unesc(l[3]), l[1] == "move", l[2].toLongOrNull() ?: 0L)
        }
    } catch (t: Throwable) { null }

    internal fun esc(s: String): String = s.replace("\\", "\\\\").replace("\n", "\\n")

    internal fun unesc(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                sb.append(if (s[i + 1] == 'n') '\n' else s[i + 1])
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}
