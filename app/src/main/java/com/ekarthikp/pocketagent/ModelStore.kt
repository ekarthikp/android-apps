package com.ekarthikp.pocketagent

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

data class ModelInfo(
    val fileName: String,
    val title: String,
    val note: String,
    val url: String?,
    val sizeBytes: Long,
)

data class ModelState(
    val info: ModelInfo,
    val ready: Boolean,
    val downloading: Boolean,
    val progress: Float, // 0..1, or -1 when unknown
    val status: String,
)

/** Model files live in the app's own external folder so the system downloader can write there. */
object ModelStore {
    private const val TEMP_SUFFIX = ".download"

    val catalog: List<ModelInfo> = listOf(
        ModelInfo(
            fileName = "gemma-4-E2B-it.litertlm",
            title = "Gemma 4 E2B",
            note = "Fast. Good for phone tasks and short code. 2.6 GB download.",
            url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm?download=true",
            sizeBytes = 2_590_000_000L,
        ),
        ModelInfo(
            fileName = "gemma-4-E4B-it.litertlm",
            title = "Gemma 4 E4B",
            note = "Smarter at code, about half the speed. Needs a 12 GB phone. 3.7 GB download.",
            url = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm?download=true",
            sizeBytes = 3_660_000_000L,
        ),
    )

    private val _states = MutableStateFlow<List<ModelState>>(emptyList())
    val states: StateFlow<List<ModelState>> = _states

    private val lastError = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun dir(context: Context): File {
        val app = context.applicationContext
        val base = app.getExternalFilesDir(null) ?: app.filesDir
        val dir = File(base, "models")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun file(context: Context, fileName: String): File = File(dir(context), fileName)

    fun isReady(context: Context, fileName: String): Boolean {
        if (fileName.isEmpty()) return false
        val f = file(context, fileName)
        return f.exists() && f.length() > 1_000_000L
    }

    fun totalRamGb(context: Context): Double {
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem / 1_000_000_000.0
    }

    /** True when the phone has enough memory for the bigger model (12 GB phones report about 11). */
    fun canRunLargeModel(context: Context): Boolean = totalRamGb(context) >= 10.0

    fun titleFor(fileName: String): String =
        catalog.firstOrNull { it.fileName == fileName }?.title ?: fileName.removeSuffix(".litertlm")

    /** Checks downloads and files on disk and publishes the result. Call from a background thread. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val result = ArrayList<ModelState>()

        for (info in catalog) {
            var downloading = false
            var progress = -1f
            var status = ""
            val id = Prefs.downloadId(app, info.fileName)
            if (id >= 0) {
                var found = false
                try {
                    dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                        if (c.moveToFirst()) {
                            found = true
                            val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                            val soFar = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                            when (st) {
                                DownloadManager.STATUS_SUCCESSFUL -> {
                                    val temp = file(app, info.fileName + TEMP_SUFFIX)
                                    val target = file(app, info.fileName)
                                    if (temp.exists() && temp.length() > 1_000_000L) {
                                        if (target.exists()) target.delete()
                                        temp.renameTo(target)
                                        lastError.remove(info.fileName)
                                    } else {
                                        temp.delete()
                                        lastError[info.fileName] = "Download finished but the file was not usable. Try again."
                                    }
                                    Prefs.setDownloadId(app, info.fileName, -1)
                                }
                                DownloadManager.STATUS_FAILED -> {
                                    lastError[info.fileName] = "Download failed (code $reason). Check the connection and free space, then try again."
                                    try { dm.remove(id) } catch (_: Exception) {}
                                    file(app, info.fileName + TEMP_SUFFIX).delete()
                                    Prefs.setDownloadId(app, info.fileName, -1)
                                }
                                DownloadManager.STATUS_PAUSED -> {
                                    downloading = true
                                    progress = fraction(soFar, total, info.sizeBytes)
                                    status = "Waiting for network. " + sizeText(soFar, total, info.sizeBytes)
                                }
                                else -> {
                                    downloading = true
                                    progress = fraction(soFar, total, info.sizeBytes)
                                    status = sizeText(soFar, total, info.sizeBytes)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    found = true
                    downloading = true
                    status = "Checking download"
                }
                if (!found) {
                    // The download was removed from outside the app (for example from the notification).
                    file(app, info.fileName + TEMP_SUFFIX).delete()
                    Prefs.setDownloadId(app, info.fileName, -1)
                }
            }
            val ready = !downloading && isReady(app, info.fileName)
            if (ready) lastError.remove(info.fileName)
            if (!downloading && !ready) status = lastError[info.fileName] ?: ""
            result.add(ModelState(info, ready, downloading, progress, status))
        }

        // Model files the user imported themselves.
        val known = catalog.map { it.fileName }.toSet()
        val extra = dir(app).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".litertlm") && it.name !in known }
            ?.sortedBy { it.name }
            ?: emptyList()
        for (f in extra) {
            val info = ModelInfo(f.name, f.name.removeSuffix(".litertlm"), "Imported file", null, f.length())
            result.add(ModelState(info, f.length() > 1_000_000L, false, -1f, ""))
        }
        _states.value = result
    }

    private fun fraction(soFar: Long, total: Long, expected: Long): Float {
        val size = if (total > 0) total else expected
        if (size <= 0) return -1f
        return (soFar.toDouble() / size.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    private fun sizeText(soFar: Long, total: Long, expected: Long): String {
        val size = if (total > 0) total else expected
        return "%.2f of %.2f GB".format(soFar / 1e9, size / 1e9)
    }

    fun startDownload(context: Context, info: ModelInfo) {
        val url = info.url ?: return
        val app = context.applicationContext
        if (Prefs.downloadId(app, info.fileName) >= 0) return
        lastError.remove(info.fileName)
        try {
            file(app, info.fileName + TEMP_SUFFIX).delete()
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(info.title + " model")
                .setDescription("Pocket Agent")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(app, "models", info.fileName + TEMP_SUFFIX)
            val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = dm.enqueue(request)
            Prefs.setDownloadId(app, info.fileName, id)
        } catch (e: Exception) {
            lastError[info.fileName] = "Could not start the download: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    fun cancelDownload(context: Context, info: ModelInfo) {
        val app = context.applicationContext
        val id = Prefs.downloadId(app, info.fileName)
        if (id >= 0) {
            try {
                (app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id)
            } catch (_: Exception) {
            }
        }
        Prefs.setDownloadId(app, info.fileName, -1)
        file(app, info.fileName + TEMP_SUFFIX).delete()
    }

    fun delete(context: Context, fileName: String) {
        file(context, fileName).delete()
    }

    /**
     * Copies a .litertlm file the user picked into the models folder. Returns the file name on
     * success, or throws with a readable message.
     */
    suspend fun importFrom(context: Context, uri: Uri, onProgress: (Float) -> Unit): String =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            var name = "imported-model.litertlm"
            var size = -1L
            app.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) c.getString(nameIndex)?.let { name = it }
                    if (sizeIndex >= 0 && !c.isNull(sizeIndex)) size = c.getLong(sizeIndex)
                }
            }
            if (!name.endsWith(".litertlm")) {
                throw IllegalArgumentException("Pick a file that ends in .litertlm")
            }
            name = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val temp = file(app, "$name.import")
            val target = file(app, name)
            try {
                val input = app.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open the file")
                input.use { ins ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(1 shl 20)
                        var copied = 0L
                        var lastReported = 0L
                        while (true) {
                            val n = ins.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            copied += n
                            if (size > 0 && copied - lastReported > 16L * 1024 * 1024) {
                                lastReported = copied
                                onProgress((copied.toDouble() / size.toDouble()).toFloat().coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) throw IllegalStateException("Could not save the file")
            } catch (e: Exception) {
                temp.delete()
                throw e
            }
            name
        }
}
