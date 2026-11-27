package com.ekarthikp.pocketagent

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.ToolCall
import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** One parameter of a tool, as shown to the model. */
class Param(val name: String, val type: String, val description: String, val required: Boolean = true)

/** One tool the model can call. */
class ToolSpec(
    val name: String,
    val description: String,
    val params: List<Param>,
    val needsControl: Boolean = false,
) {
    fun toJson(): String {
        val properties = JSONObject()
        val required = JSONArray()
        for (p in params) {
            properties.put(p.name, JSONObject().put("type", p.type).put("description", p.description))
            if (p.required) required.put(p.name)
        }
        val parameters = JSONObject().put("type", "object").put("properties", properties)
        if (required.length() > 0) parameters.put("required", required)
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", parameters)
            .toString()
    }
}

object Tools {
    private const val MAX_OUTPUT = 3000

    val specs: List<ToolSpec> = listOf(
        ToolSpec("list_files", "List files and folders in the workspace.", listOf(
            Param("path", "string", "Folder inside the workspace. Leave empty for the top folder.", required = false),
        )),
        ToolSpec("read_file", "Read a text file from the workspace.", listOf(
            Param("path", "string", "File path inside the workspace, for example app/index.html"),
        )),
        ToolSpec("write_file", "Create or replace a text file in the workspace with the full new content.", listOf(
            Param("path", "string", "File path inside the workspace, for example notes/todo.md"),
            Param("content", "string", "The complete text of the file"),
        )),
        ToolSpec("run_js", "Run JavaScript code and get back what it printed with console.log and its final value. Use it to test code or calculate.", listOf(
            Param("code", "string", "JavaScript source code to run"),
        )),
        ToolSpec("run_shell", "Run a shell command (sh) in the workspace folder and get its output. Basic Unix tools only: ls, cat, grep, sed, wc, sort, mkdir, mv, rm.", listOf(
            Param("command", "string", "The shell command"),
        )),
        ToolSpec("device_status", "Get the current date and time, battery level and free storage of this phone.", emptyList()),
        ToolSpec("set_alarm", "Set an alarm in the phone's clock app.", listOf(
            Param("hour", "integer", "Hour in 24-hour time, 0 to 23"),
            Param("minute", "integer", "Minute, 0 to 59"),
            Param("label", "string", "Short label for the alarm", required = false),
        )),
        ToolSpec("set_timer", "Start a countdown timer in the phone's clock app.", listOf(
            Param("seconds", "integer", "Length of the timer in seconds"),
            Param("label", "string", "Short label for the timer", required = false),
        )),
        ToolSpec("add_calendar_event", "Open the calendar with a new event filled in so the user can save it.", listOf(
            Param("title", "string", "Event title"),
            Param("start", "string", "Start date and time as YYYY-MM-DD HH:MM in 24-hour time"),
            Param("duration_minutes", "integer", "Length in minutes. Default 60.", required = false),
        )),
        ToolSpec("flashlight", "Turn the phone's flashlight on or off.", listOf(
            Param("on", "boolean", "true to turn it on, false to turn it off"),
        )),
        ToolSpec("open_app", "Open an installed app by its name, for example YouTube or Calculator.", listOf(
            Param("name", "string", "App name as shown on the home screen"),
        )),
        ToolSpec("open_url", "Open a web address in the browser for the user to see.", listOf(
            Param("url", "string", "Full web address starting with https://"),
        )),
        ToolSpec("fetch_url", "Download a web page and return its text. Needs an internet connection.", listOf(
            Param("url", "string", "Full web address starting with https://"),
        )),
        ToolSpec("schedule_message", "Schedule a chat message to be sent LATER, at a day and time the user gives (for example tomorrow at 7 am). Use this whenever the user names a future time.", listOf(
            Param("app", "string", "The messaging app, for example WhatsApp"),
            Param("contact", "string", "The person's name as it appears in the app"),
            Param("message", "string", "The exact text to send"),
            Param("day", "string", "today, tomorrow, a weekday like monday, or a date like 2026-12-31", required = false),
            Param("time", "string", "Time of day, like 7 am or 18:30"),
        )),
        ToolSpec("send_message", "Send a chat message NOW to a person in a messaging app such as WhatsApp. Does the whole job by itself: opens the app, finds the person, types the message, presses Send and checks it. Always use this to message someone right away.", listOf(
            Param("app", "string", "The messaging app, for example WhatsApp"),
            Param("contact", "string", "The person's name as it appears in the app"),
            Param("message", "string", "The exact text to send"),
        ), needsControl = true),
        ToolSpec("read_screen", "Read the app that is on screen now. Returns a numbered list of what can be tapped or typed in, then the plain text.", emptyList(), needsControl = true),
        ToolSpec("tap", "Tap something on screen. Returns the new screen.", listOf(
            Param("target", "string", "The number of the element from read_screen, or its visible text"),
        ), needsControl = true),
        ToolSpec("type_text", "Type text into the text field on screen (the focused one, or the first one). Tap a field first to choose it. Returns the new screen.", listOf(
            Param("text", "string", "The text to type"),
        ), needsControl = true),
        ToolSpec("scroll", "Scroll the screen to see more. Returns the new screen.", listOf(
            Param("direction", "string", "down or up"),
        ), needsControl = true),
        ToolSpec("press_key", "Press a phone key. Returns the new screen.", listOf(
            Param("key", "string", "One of: back, home, recents, enter"),
        ), needsControl = true),
    )

    /**
     * Tool descriptions for the model. The screen tools are always offered; when app control is
     * off they answer with a message saying so, which works better than the model guessing.
     */
    fun providers(): List<ToolProvider> =
        specs.map { spec ->
            tool(object : OpenApiTool {
                override fun getToolDescriptionJsonString(): String = spec.toJson()

                // Never called: the agent runs tools itself so every step can be shown.
                override fun execute(paramsJsonString: String): String = "\"\""
            })
        }

    const val CONTROL_OFF = "App control is off."

    private const val QUOTE = "<|\"|>"

    /**
     * Reads tool calls out of an engine error. When the model writes a call the engine cannot
     * parse (for example with a made-up argument name), the error text still contains the raw
     * call, like <|tool_call>call:type_text{text:<|"|>hello<|"|>}<tool_call|>.
     */
    fun salvageCalls(error: String): List<ToolCall> {
        val found = ArrayList<ToolCall>()
        val pattern = Regex(
            "<\\|tool_call>\\s*call:([A-Za-z_][A-Za-z0-9_]*)\\s*\\{(.*?)\\}\\s*<tool_call\\|>",
            RegexOption.DOT_MATCHES_ALL,
        )
        for (match in pattern.findAll(error)) {
            val name = match.groupValues[1]
            if (specs.none { it.name == name }) continue
            found.add(ToolCall(name, parseLooseArgs(match.groupValues[2])))
            if (found.size >= 3) break
        }
        return found
    }

    private fun parseLooseArgs(body: String): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        val n = body.length
        var i = 0
        var positional = 0
        while (i < n) {
            while (i < n && (body[i].isWhitespace() || body[i] == ',')) i++
            if (i >= n) break
            var key: String
            if (body.startsWith(QUOTE, i)) {
                // A value with no name in front of it.
                key = "_arg" + positional++
            } else {
                val colon = body.indexOf(':', i)
                if (colon < 0) break
                key = body.substring(i, colon).trim().trim('"', '\'')
                if (key.isEmpty()) key = "_arg" + positional++
                i = colon + 1
                while (i < n && body[i].isWhitespace()) i++
            }
            if (body.startsWith(QUOTE, i)) {
                val from = i + QUOTE.length
                val end = body.indexOf(QUOTE, from)
                if (end < 0) {
                    map[key] = body.substring(from)
                    i = n
                } else {
                    map[key] = body.substring(from, end)
                    i = end + QUOTE.length
                }
            } else {
                var end = body.indexOf(',', i)
                if (end < 0) end = n
                val raw = body.substring(i, end).trim()
                i = end
                map[key] = when {
                    raw == "true" -> true
                    raw == "false" -> false
                    raw == "null" -> null
                    raw.toDoubleOrNull() != null -> raw.toDouble()
                    else -> raw.trim('"', '\'')
                }
            }
        }
        return map
    }

    /**
     * Fits the arguments the model sent to the names the tool really has. A value sent under an
     * unknown name goes to the first parameter of the right type that is still empty.
     */
    fun normalizeArgs(name: String, args: Map<String, Any?>): Map<String, Any?> {
        val spec = specs.firstOrNull { it.name == name } ?: return args
        val known = spec.params.map { it.name }
        if (args.keys.all { it in known }) return args
        val result = LinkedHashMap<String, Any?>()
        val strays = ArrayList<Any?>()
        for ((key, value) in args) {
            if (key in known) result[key] = value else strays.add(value)
        }
        for (value in strays) {
            val free = spec.params.filter { it.name !in result }
            val pick = free.firstOrNull { it.required && fits(it, value) }
                ?: free.firstOrNull { fits(it, value) }
                ?: continue
            result[pick.name] = value
        }
        return result
    }

    /** A message for the model when a call leaves out something the tool needs, else null. */
    private fun missingArgs(name: String, args: Map<String, Any?>): String? {
        val spec = specs.firstOrNull { it.name == name }
            ?: return "There is no tool called $name. The tools are: " + specs.joinToString(", ") { it.name } + "."
        val missing = spec.params.filter { p ->
            p.required && (args[p.name] == null ||
                (p.type == "string" && p.name != "content" && args[p.name].toString().isBlank()))
        }
        if (missing.isEmpty()) return null
        val all = spec.params.joinToString(", ") { it.name + (if (it.required) "" else " (optional)") }
        return "The call to $name is missing: " + missing.joinToString(", ") { it.name } +
            ". Its arguments are: $all. Call it again with exactly these argument names."
    }

    private fun fits(param: Param, value: Any?): Boolean = when (param.type) {
        "integer", "number" -> value is Number || (value is String && value.trim().toDoubleOrNull() != null)
        "boolean" -> value is Boolean || (value is String && value.trim().lowercase() in setOf("true", "false", "on", "off", "yes", "no"))
        else -> value is String
    }

    /** Short one-line form of a call for the chat, like write_file(path=app.js). */
    fun describeCall(name: String, args: Map<String, Any?>): String {
        if (args.isEmpty()) return "$name()"
        val parts = args.entries.joinToString(", ") { (k, v) ->
            var s = argText(v).replace('\n', ' ')
            if (s.length > 48) s = s.substring(0, 48) + "..."
            "$k=$s"
        }
        return "$name($parts)"
    }

    private fun argText(v: Any?): String = when (v) {
        null -> ""
        is Double -> if (v == Math.floor(v) && !v.isInfinite() && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        is Float -> if (v == Math.floor(v.toDouble()).toFloat()) v.toLong().toString() else v.toString()
        else -> v.toString()
    }

    private fun Map<String, Any?>.str(key: String): String = argText(this[key]).trim()

    private fun Map<String, Any?>.rawStr(key: String): String = argText(this[key])

    private fun Map<String, Any?>.int(key: String): Int? {
        val v = this[key] ?: return null
        return when (v) {
            is Number -> v.toInt()
            else -> v.toString().trim().toDoubleOrNull()?.toInt()
        }
    }

    private fun Map<String, Any?>.bool(key: String): Boolean? {
        val v = this[key] ?: return null
        return when (v) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            else -> when (v.toString().trim().lowercase()) {
                "true", "on", "yes", "1" -> true
                "false", "off", "no", "0" -> false
                else -> null
            }
        }
    }

    private fun clip(text: String, max: Int = MAX_OUTPUT): String =
        if (text.length <= max) text else text.substring(0, max) + "\n...(cut, ${text.length - max} more characters)"

    /** Runs one tool call and returns a plain-text result for the model. Never throws. */
    suspend fun execute(context: Context, name: String, args: Map<String, Any?>): String {
        val app = context.applicationContext
        missingArgs(name, args)?.let { return it }
        return try {
            when (name) {
                "list_files" -> listFiles(app, args.str("path"))
                "read_file" -> readFile(app, args.str("path"))
                "write_file" -> writeFile(app, args.str("path"), args.rawStr("content"))
                "run_js" -> {
                    val code = args.rawStr("code")
                    if (code.isBlank()) "No code was given." else clip(JsRunner.run(app, code))
                }
                "run_shell" -> runShell(app, args.rawStr("command"))
                "device_status" -> deviceStatus(app)
                "set_alarm" -> setAlarm(app, args.int("hour"), args.int("minute"), args.str("label"))
                "set_timer" -> setTimer(app, args.int("seconds"), args.str("label"))
                "add_calendar_event" -> addCalendarEvent(app, args.str("title"), args.str("start"), args.int("duration_minutes"))
                "flashlight" -> flashlight(app, args.bool("on"))
                "open_app" -> openApp(app, args.str("name"))
                "open_url" -> openUrl(app, args.str("url"))
                "fetch_url" -> fetchUrl(args.str("url"))
                "schedule_message" -> scheduleMessage(
                    app, args.str("app"), args.str("contact"), args.rawStr("message").trim(), args.str("day"), args.str("time"),
                )
                "send_message" -> Macros.sendMessage(
                    ownPackage = app.packageName,
                    app = args.str("app"),
                    contact = args.str("contact"),
                    message = args.rawStr("message").trim(),
                    openApp = { appName -> openApp(app, appName) },
                )
                "read_screen", "tap", "type_text", "scroll", "press_key" -> control(name, args)
                else -> "There is no tool called $name."
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            "Error: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    // ---- Files and code ----

    private suspend fun listFiles(context: Context, path: String): String = withContext(Dispatchers.IO) {
        val dir = Workspace.resolve(context, path) ?: return@withContext "That path is outside the workspace."
        if (!dir.exists()) return@withContext "No such folder: $path"
        if (dir.isFile) return@withContext "$path is a file, not a folder."
        val entries = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) ?: emptyList()
        if (entries.isEmpty()) return@withContext "The folder is empty."
        val sb = StringBuilder()
        for (f in entries.take(100)) {
            if (f.isDirectory) sb.append(f.name).append("/\n") else sb.append(f.name).append("  (").append(f.length()).append(" bytes)\n")
        }
        if (entries.size > 100) sb.append("...and ${entries.size - 100} more")
        sb.toString().trim()
    }

    private suspend fun readFile(context: Context, path: String): String = withContext(Dispatchers.IO) {
        if (path.isEmpty()) return@withContext "No path was given."
        val file = Workspace.resolve(context, path) ?: return@withContext "That path is outside the workspace."
        if (!file.exists()) return@withContext "No such file: $path"
        if (file.isDirectory) return@withContext "$path is a folder. Use list_files."
        if (file.length() > 400_000L) return@withContext "The file is too large to read here (${file.length()} bytes)."
        clip(file.readText(), 6000)
    }

    private suspend fun writeFile(context: Context, path: String, content: String): String = withContext(Dispatchers.IO) {
        if (path.isEmpty()) return@withContext "No path was given."
        val file = Workspace.resolve(context, path) ?: return@withContext "That path is outside the workspace."
        if (file.isDirectory) return@withContext "$path is a folder."
        file.parentFile?.mkdirs()
        file.writeText(content)
        "Saved ${Workspace.relative(context, file)} (${content.length} characters)."
    }

    private suspend fun runShell(context: Context, command: String): String = withContext(Dispatchers.IO) {
        if (command.isBlank()) return@withContext "No command was given."
        val root = Workspace.root(context)
        val builder = ProcessBuilder("sh", "-c", command)
            .directory(root)
            .redirectErrorStream(true)
        builder.environment()["HOME"] = root.absolutePath
        builder.environment()["TMPDIR"] = context.cacheDir.absolutePath
        val process = builder.start()
        val output = StringBuilder()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().use { r ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val n = r.read(buffer)
                        if (n < 0) break
                        synchronized(output) {
                            if (output.length < 20_000) output.append(buffer, 0, n)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        reader.isDaemon = true
        reader.start()
        val finished = process.waitFor(20, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        reader.join(1000)
        val text = synchronized(output) { output.toString() }.trim()
        when {
            !finished -> clip(text) + "\nStopped: the command ran longer than 20 seconds."
            text.isEmpty() -> "Done (exit code ${process.exitValue()}, no output)."
            process.exitValue() != 0 -> clip(text) + "\n(exit code ${process.exitValue()})"
            else -> clip(text)
        }
    }

    // ---- Phone tasks ----

    private fun deviceStatus(context: Context): String {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.getDefault()).format(Date())
        val battery = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val stat = StatFs(context.filesDir.absolutePath)
        val freeGb = stat.availableBytes / 1e9
        return "Now: $now. Battery: $battery%. Free storage: ${"%.1f".format(freeGb)} GB."
    }

    /** Starts an activity. Uses the control service when it is on, which also works from the background. */
    private fun launch(context: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launcher: Context = ControlService.instance ?: context
        launcher.startActivity(intent)
    }

    private fun setAlarm(context: Context, hour: Int?, minute: Int?, label: String): String {
        if (hour == null || hour !in 0..23) return "hour must be between 0 and 23."
        val min = minute ?: 0
        if (min !in 0..59) return "minute must be between 0 and 59."
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, min)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return try {
            launch(context, intent)
            "Alarm set for %02d:%02d.".format(hour, min)
        } catch (e: ActivityNotFoundException) {
            "No clock app accepted the alarm."
        }
    }

    private fun setTimer(context: Context, seconds: Int?, label: String): String {
        if (seconds == null || seconds !in 1..86_400) return "seconds must be between 1 and 86400."
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return try {
            launch(context, intent)
            "Timer started for $seconds seconds."
        } catch (e: ActivityNotFoundException) {
            "No clock app accepted the timer."
        }
    }

    private fun addCalendarEvent(context: Context, title: String, start: String, durationMinutes: Int?): String {
        if (title.isEmpty()) return "A title is needed."
        val cleaned = start.replace('T', ' ').trim()
        val begin = try {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }.parse(cleaned)
        } catch (e: Exception) {
            null
        } ?: return "start must look like 2026-12-31 18:30."
        val minutes = (durationMinutes ?: 60).coerceIn(5, 24 * 60)
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin.time)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin.time + minutes * 60_000L)
        return try {
            launch(context, intent)
            "The calendar is open with the event filled in. The user needs to press Save."
        } catch (e: ActivityNotFoundException) {
            "No calendar app is installed."
        }
    }

    private fun flashlight(context: Context, on: Boolean?): String {
        if (on == null) return "on must be true or false."
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = manager.cameraIdList.firstOrNull { cameraId ->
            manager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "This phone has no flashlight."
        manager.setTorchMode(id, on)
        return if (on) "Flashlight is on." else "Flashlight is off."
    }

    private fun scheduleMessage(
        context: Context,
        app: String,
        contact: String,
        message: String,
        day: String,
        time: String,
    ): String {
        val now = System.currentTimeMillis()
        val at = Scheduler.parseWhen(day, time, now)
            ?: return "Could not understand the time \"$day $time\". Give day as today, tomorrow, a weekday or YYYY-MM-DD, and time like 7 am or 18:30. Nothing was scheduled."
        if (at <= now) return "That time (${Scheduler.formatTime(at)}) has already passed. Nothing was scheduled. Ask the user for a time in the future."
        if (at - now > 366L * 24 * 60 * 60 * 1000) return "That is more than a year away. Nothing was scheduled."
        val appName = app.ifBlank { "WhatsApp" }
        val item = Scheduler.add(context, appName, contact, message, at)
        val sb = StringBuilder()
        sb.append("Scheduled. The message \"").append(item.message).append("\" will be sent to ").append(item.contact)
            .append(" in ").append(appName).append(" on ").append(Scheduler.formatTime(at)).append(". ")
        sb.append("It goes out at that time if the phone is unlocked, otherwise as soon as the phone is next unlocked. The user can see or cancel it in the Settings tab.")
        if (!ControlService.isOn) {
            sb.append(" Warning: app control is off right now. It must be on at that time, so tell the user to turn on Control other apps in the Settings tab.")
        }
        return sb.toString()
    }

    /** Opens an installed app by its name. Used by the scheduled-message sender too. */
    fun openAppByName(context: Context, name: String): String = openApp(context, name)

    private fun openApp(context: Context, name: String): String {
        if (name.isEmpty()) return "An app name is needed."
        val pm = context.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(query, 0)
        val wanted = name.lowercase()
        val labelled = apps.map { Pair(it.loadLabel(pm).toString(), it) }
        val match = labelled.firstOrNull { it.first.lowercase() == wanted }
            ?: labelled.firstOrNull { it.first.lowercase().startsWith(wanted) }
            ?: labelled.firstOrNull { it.first.lowercase().contains(wanted) }
            ?: labelled.firstOrNull { wanted.contains(it.first.lowercase()) && it.first.length >= 4 }
        if (match == null) {
            val close = labelled.map { it.first }.sortedBy { it.lowercase() }.take(60).joinToString(", ")
            return "No installed app is called \"$name\". Some installed apps: $close"
        }
        val info = match.second.activityInfo
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(info.packageName, info.name)
        return try {
            launch(context, intent)
            "Opened ${match.first}."
        } catch (e: Exception) {
            "Could not open ${match.first}."
        }
    }

    private fun normalizeUrl(url: String): String? {
        var u = url.trim()
        if (u.isEmpty()) return null
        if (u.startsWith("http://")) u = "https://" + u.removePrefix("http://")
        if (!u.startsWith("https://")) {
            if (u.contains("://")) return null
            u = "https://$u"
        }
        return u
    }

    private fun openUrl(context: Context, url: String): String {
        val u = normalizeUrl(url) ?: return "Only https web addresses can be opened."
        return try {
            launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(u)))
            "Opened $u in the browser."
        } catch (e: ActivityNotFoundException) {
            "No browser is installed."
        }
    }

    private suspend fun fetchUrl(url: String): String = withContext(Dispatchers.IO) {
        val u = normalizeUrl(url) ?: return@withContext "Only https web addresses can be fetched."
        val connection = URL(u).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) PocketAgent")
            connection.setRequestProperty("Accept", "text/html,text/plain,application/json;q=0.9,*/*;q=0.5")
            val code = connection.responseCode
            if (code !in 200..299) return@withContext "The site answered with error $code."
            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() < 600_000) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
            val body = String(bytes, Charsets.UTF_8)
            val type = connection.contentType ?: ""
            val text = if (type.contains("html") || body.trimStart().startsWith("<")) htmlToText(body) else body
            if (text.isBlank()) "The page had no readable text." else clip(text, 2500)
        } finally {
            connection.disconnect()
        }
    }

    private fun htmlToText(html: String): String {
        var s = html
        s = s.replace(Regex("(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?i)<(br|/p|/div|/li|/h[1-6]|/tr)[^>]*>"), "\n")
        s = s.replace(Regex("(?s)<[^>]+>"), " ")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        s = s.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        s = s.replace(Regex(" ?\\n ?"), "\n").replace(Regex("\\n{3,}"), "\n\n")
        return s.trim()
    }

    // ---- Operating other apps ----

    private suspend fun control(name: String, args: Map<String, Any?>): String {
        val service = ControlService.instance
            ?: return "$CONTROL_OFF Stop and tell the user to turn on Control other apps in the Settings tab of Pocket Agent, then ask again."
        val action: String = withContext(Dispatchers.Main) {
            when (name) {
                "tap" -> service.tap(args.str("target"))
                "type_text" -> service.typeText(args.rawStr("text"), args.str("target").ifEmpty { null })
                "scroll" -> service.scroll(args.str("direction").ifEmpty { "down" })
                "press_key" -> service.pressKey(args.str("key"))
                else -> ""
            }
        }
        // Let the other app react before looking at the result.
        delay(if (name == "read_screen") 150L else 900L)
        val screen = withContext(Dispatchers.Main) { service.readScreen() }
        var hint = ""
        if (name == "type_text" && action.startsWith("Typed")) {
            // Small models often tap the wrong number next, so point at the send button.
            val send = withContext(Dispatchers.Main) { service.sendButtonIndex() }
            if (send >= 0) hint = "\nThe text is typed but NOT sent yet. To send it, call tap with target $send (the Send button)."
        }
        return if (action.isEmpty()) clip(screen) else clip(action + hint + "\nScreen now:\n" + screen)
    }
}
