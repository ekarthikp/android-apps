package com.ekarthikp.taipeitalk

import android.app.Application
import android.content.Context
import android.os.Build
import com.ekarthikp.taipeitalk.audio.Speaker
import com.ekarthikp.taipeitalk.core.Course
import com.ekarthikp.taipeitalk.core.CourseParser
import com.ekarthikp.taipeitalk.core.HanziDict
import com.ekarthikp.taipeitalk.data.ProgressStore
import com.ekarthikp.taipeitalk.data.SettingsStore
import com.ekarthikp.taipeitalk.notify.Reminders
import com.ekarthikp.taipeitalk.zen.ZenManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TaipeiTalkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Graph.init(this)
    }
}

/** App-wide singletons. The accessibility service runs in the same process and shares them. */
object Graph {
    lateinit var app: Application
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var progress: ProgressStore
        private set
    lateinit var zen: ZenManager
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val speaker: Speaker by lazy { Speaker(app, settings).also { it.start() } }

    private val courseDeferred = CompletableDeferred<Course>()
    private val hanziDeferred = CompletableDeferred<HanziDict?>()
    @Volatile
    private var loadingStarted = false

    @Volatile
    var course: Course? = null
        private set

    fun init(app: Application) {
        this.app = app
        settings = SettingsStore(app)
        progress = ProgressStore(app, scope)
        zen = ZenManager(app) { settings.value.dailyGoal }
        Reminders.ensureChannels(app)
    }

    /** Starts loading the course and the character dictionary (once). */
    fun ensureLoaded() {
        if (loadingStarted) return
        synchronized(this) {
            if (loadingStarted) return
            loadingStarted = true
        }
        scope.launch(Dispatchers.IO) {
            try {
                val text = app.assets.open("course.json").bufferedReader().use { it.readText() }
                val c = CourseParser.parse(text)
                course = c
                courseDeferred.complete(c)
            } catch (e: Throwable) {
                courseDeferred.completeExceptionally(e)
            }
            val dict = try {
                app.assets.open("hanzi.txt").bufferedReader().useLines { HanziDict.parse(it) }
            } catch (e: Throwable) {
                null
            }
            hanziDeferred.complete(dict)
        }
    }

    suspend fun awaitCourse(): Course {
        ensureLoaded()
        return courseDeferred.await()
    }

    suspend fun awaitHanzi(): HanziDict? {
        ensureLoaded()
        return hanziDeferred.await()
    }
}

object CrashLog {
    private const val FILE = "crash.txt"

    fun install(ctx: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val header = "Taipei Talk ${BuildInfo.version(ctx)} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n$stamp\n\n"
                File(ctx.filesDir, FILE).writeText(header + e.stackTraceToString())
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(t, e)
        }
    }

    fun read(ctx: Context): String? = File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText()
    fun clear(ctx: Context) {
        File(ctx.filesDir, FILE).delete()
    }
}

object BuildInfo {
    fun version(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }
}
