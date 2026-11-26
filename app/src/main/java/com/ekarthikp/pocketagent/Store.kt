package com.ekarthikp.pocketagent

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One row in the chat: a user message, an assistant reply, a tool step or an info note. */
data class ChatItem(
    val id: Long,
    val role: String, // "user", "assistant", "tool", "info"
    val text: String,
    val detail: String = "",
)

object Roles {
    const val USER = "user"
    const val ASSISTANT = "assistant"
    const val TOOL = "tool"
    const val INFO = "info"
}

/** Small settings, kept in SharedPreferences. */
object Prefs {
    private const val FILE = "prefs"
    private const val KEY_MODEL = "selected_model"
    private const val KEY_GPU = "use_gpu"
    private const val KEY_LOADING = "engine_loading"

    private fun sp(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun selectedModel(context: Context): String = sp(context).getString(KEY_MODEL, "") ?: ""

    fun setSelectedModel(context: Context, fileName: String) {
        sp(context).edit().putString(KEY_MODEL, fileName).apply()
    }

    fun useGpu(context: Context): Boolean = sp(context).getBoolean(KEY_GPU, true)

    fun setUseGpu(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_GPU, value).apply()
    }

    /**
     * Set just before the model is loaded and cleared right after. If it is still set when the
     * app starts, the last load took the whole app down (a native crash), so the next load
     * should be more careful.
     */
    fun loadInProgress(context: Context): Boolean = sp(context).getBoolean(KEY_LOADING, false)

    fun setLoadInProgress(context: Context, value: Boolean) {
        // commit() on purpose: this must reach disk before a possible native crash.
        sp(context).edit().putBoolean(KEY_LOADING, value).commit()
    }

    // Strict tool-call checking (constrained decoding) is an experimental engine feature, so it
    // is tried once and switched off for good if the first reply with it fails.
    const val CONSTRAINED_UNTESTED = 0
    const val CONSTRAINED_TRYING = 1
    const val CONSTRAINED_WORKS = 2
    const val CONSTRAINED_OFF = 3

    fun constrainedState(context: Context): Int = sp(context).getInt("constrained_state", CONSTRAINED_UNTESTED)

    fun setConstrainedState(context: Context, value: Int) {
        sp(context).edit().putInt("constrained_state", value).commit()
    }

    fun downloadId(context: Context, fileName: String): Long =
        sp(context).getLong("download_$fileName", -1L)

    fun setDownloadId(context: Context, fileName: String, id: Long) {
        val editor = sp(context).edit()
        if (id < 0) editor.remove("download_$fileName") else editor.putLong("download_$fileName", id)
        editor.apply()
    }
}

/** Saves and restores the chat transcript as a JSON file in the app's private storage. */
object ChatStore {
    private const val FILE = "chat.json"
    private const val MAX_ITEMS = 400

    fun load(context: Context): List<ChatItem> {
        val file = File(context.applicationContext.filesDir, FILE)
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            val items = ArrayList<ChatItem>(array.length())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                items.add(
                    ChatItem(
                        id = o.optLong("id", i.toLong()),
                        role = o.optString("role", Roles.INFO),
                        text = o.optString("text", ""),
                        detail = o.optString("detail", ""),
                    )
                )
            }
            items
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, items: List<ChatItem>) {
        try {
            val array = JSONArray()
            for (item in items.takeLast(MAX_ITEMS)) {
                array.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("role", item.role)
                        .put("text", item.text)
                        .put("detail", item.detail)
                )
            }
            val dir = context.applicationContext.filesDir
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(array.toString())
            tmp.renameTo(File(dir, FILE))
        } catch (e: Exception) {
            // Losing the saved transcript is not worth crashing over.
        }
    }
}

/** The folder the assistant writes code and files into. Paths can never leave it. */
object Workspace {
    fun root(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "workspace")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** Resolves a path given by the model to a file inside the workspace, or null if it escapes. */
    fun resolve(context: Context, path: String): File? {
        val root = root(context).canonicalFile
        var clean = path.trim().replace('\\', '/')
        if (clean.startsWith("workspace/")) clean = clean.removePrefix("workspace/")
        clean = clean.trimStart('/')
        if (clean.isEmpty() || clean == "." || clean == "workspace") return root
        val file = File(root, clean).canonicalFile
        val inside = file.path == root.path || file.path.startsWith(root.path + File.separator)
        return if (inside) file else null
    }

    fun relative(context: Context, file: File): String {
        val root = root(context).canonicalFile.path
        val path = file.canonicalFile.path
        return if (path == root) "" else path.removePrefix(root + File.separator)
    }
}
