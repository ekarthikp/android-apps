package com.karthik.unicorn

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** One permission an app asks for, and whether it currently holds it. */
data class AppPermission(val name: String, val granted: Boolean) {
    /** "android.permission.CAMERA" -> "CAMERA"; other prefixes are kept so names stay unique. */
    val shortName: String get() = name.removePrefix("android.permission.")
}

/** An installed app. Sizes from the system (StorageStatsManager) are kept separately in [AppSizes]. */
data class AppEntry(
    val pkg: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val system: Boolean,
    val enabled: Boolean,
    val apkPath: String,
    val splitPaths: List<String>,
    val apkBytes: Long,
    val dataDir: String,
    val deviceDataDir: String,
    val firstInstall: Long,
    val lastUpdate: Long,
    val targetSdk: Int,
    val permissions: List<AppPermission>,
) {
    val hasSplits: Boolean get() = splitPaths.isNotEmpty()
}

/** Bytes reported by the system. `data` excludes the cache; `cache` is the cache alone. */
data class AppSizes(val app: Long, val data: Long, val cache: Long) {
    val total: Long get() = app + data + cache
    val dataAndCache: Long get() = data + cache
}

/**
 * One place on the device where an app keeps files.
 * `exists`: true / false, or null when it could not be determined (no access).
 * `bytes`: size, or -1 when unknown. `note`: why the size is missing, or extra detail.
 * `browsable`: the file browser can open this folder right now.
 */
data class DataLocation(
    val name: String,
    val path: String,
    val exists: Boolean?,
    val bytes: Long,
    val note: String,
    val browsable: Boolean,
)

object Apps {
    private const val NEEDS_ACCESS = "Needs Shizuku or root"
    private const val NEEDS_ROOT = "Readable only with root"
    private const val NEEDS_ROOT_NOT_SHELL = "Needs root. Shizuku without root runs as the shell user, which cannot read other apps' private folders."

    private val iconCache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val iconGate = Semaphore(4)

    /** Blocking. When each app was last on screen. Empty without usage access. Android remembers about two years. */
    fun lastUsed(ctx: Context): Map<String, Long> = try {
        val m = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        m.queryAndAggregateUsageStats(now - 730L * 86_400_000L, now).mapNotNull { (pkg, u) -> if (u.lastTimeUsed > 86_400_000L) pkg to u.lastTimeUsed else null }.toMap()
    } catch (t: Throwable) { emptyMap() }

    // ---------------------------------------------------------------- installed apps

    /** Blocking. Every installed package; a package that vanishes or fails while reading is skipped. */
    fun load(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val infos: List<PackageInfo> = try {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        } catch (t: Throwable) {
            // Binder transaction too large on some devices: fetch without permissions, then one by one.
            try {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0).map { pi ->
                    try {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pi.packageName, PackageManager.GET_PERMISSIONS)
                    } catch (t2: Throwable) { pi }
                }
            } catch (t2: Throwable) { emptyList() }
        }
        val out = ArrayList<AppEntry>(infos.size)
        for (pi in infos) {
            val e = try { toEntry(pm, pi) } catch (t: Throwable) { null }
            if (e != null) out.add(e)
        }
        return out
    }

    /** Blocking. Fresh information for one package, or null when it is no longer installed. */
    fun loadOne(ctx: Context, pkg: String): AppEntry? = try {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        toEntry(pm, pi)
    } catch (t: Throwable) { null }

    private fun toEntry(pm: PackageManager, pi: PackageInfo): AppEntry? {
        val ai: ApplicationInfo = pi.applicationInfo ?: return null
        val label = try { ai.loadLabel(pm).toString() } catch (t: Throwable) { pi.packageName }
        val apk = ai.sourceDir ?: ai.publicSourceDir ?: ""
        val splits = ai.splitSourceDirs?.filterNotNull()?.toList() ?: emptyList()
        var bytes = 0L
        for (p in listOf(apk) + splits) {
            if (p.isEmpty()) continue
            try { bytes += File(p).length() } catch (t: Throwable) { }
        }
        val reqs = pi.requestedPermissions
        val flags = pi.requestedPermissionsFlags
        val perms = ArrayList<AppPermission>()
        if (reqs != null) {
            for (i in reqs.indices) {
                val n = reqs[i] ?: continue
                val f = if (flags != null && i < flags.size) flags[i] else 0
                perms.add(AppPermission(n, (f and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0))
            }
        }
        val version = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
        val sys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 || (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        val deDir = if (Build.VERSION.SDK_INT >= 24) (ai.deviceProtectedDataDir ?: "") else ""
        return AppEntry(
            pkg = pi.packageName,
            label = label.ifBlank { pi.packageName },
            versionName = pi.versionName ?: "",
            versionCode = version,
            system = sys,
            enabled = ai.enabled,
            apkPath = apk,
            splitPaths = splits,
            apkBytes = bytes,
            dataDir = ai.dataDir ?: "",
            deviceDataDir = deDir,
            firstInstall = pi.firstInstallTime,
            lastUpdate = pi.lastUpdateTime,
            targetSdk = ai.targetSdkVersion,
            permissions = perms.sortedBy { it.shortName.lowercase(Locale.ROOT) },
        )
    }

    /** Suspends; icon bitmap for a package, cached. Null when the package is gone. */
    suspend fun icon(ctx: Context, pkg: String, px: Int): Bitmap? {
        val key = "$pkg|$px"
        iconCache.get(key)?.let { return it }
        val bmp = iconGate.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    val d = ctx.packageManager.getApplicationIcon(pkg)
                    val s = px.coerceAtLeast(24)
                    d.toBitmap(s, s, Bitmap.Config.ARGB_8888)
                } catch (t: Throwable) { null }
            }
        }
        if (bmp != null) iconCache.put(key, bmp)
        return bmp
    }

    // ---------------------------------------------------------------- sizes

    /** True when the user granted usage access, which StorageStatsManager needs for other apps. */
    fun hasUsageAccess(ctx: Context): Boolean = try {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        if (mode == AppOpsManager.MODE_DEFAULT) {
            ctx.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        } else mode == AppOpsManager.MODE_ALLOWED
    } catch (t: Throwable) { false }

    /** Opens the system screen where the user can grant usage access. */
    fun openUsageAccessSettings(ctx: Context): Boolean {
        val withPkg = try {
            val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            i.data = android.net.Uri.parse("package:" + ctx.packageName)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            true
        } catch (t: Throwable) { false }
        if (withPkg) return true
        return try {
            val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            true
        } catch (t: Throwable) { false }
    }

    /** Blocking. App / data / cache bytes from the system, or null without usage access or when the package is gone. */
    fun sizes(ctx: Context, pkg: String): AppSizes? = try {
        val ssm = ctx.getSystemService(StorageStatsManager::class.java)
        if (ssm == null) null else {
            val st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
            val cache: Long = st.cacheBytes.coerceAtLeast(0L)
            val appB: Long = st.appBytes.coerceAtLeast(0L)
            val dataB: Long = st.dataBytes
            AppSizes(appB, (dataB - cache).coerceAtLeast(0L), cache)
        }
    } catch (t: Throwable) { null }

    /** Blocking. Sizes for many packages; calls onBatch with partial results so the UI can fill in. */
    fun allSizes(
        ctx: Context,
        pkgs: List<String>,
        isActive: () -> Boolean,
        onBatch: (Map<String, AppSizes>) -> Unit,
    ) {
        val acc = HashMap<String, AppSizes>()
        var sinceFlush = 0
        for (p in pkgs) {
            if (!isActive()) return
            val s = sizes(ctx, p)
            if (s != null) acc[p] = s
            sinceFlush++
            if (sinceFlush >= 40) {
                onBatch(HashMap(acc))
                sinceFlush = 0
            }
        }
        onBatch(HashMap(acc))
    }

    // ---------------------------------------------------------------- data map

    /** Blocking. Every place this app keeps files, with existence and size where it can be found. */
    fun dataMap(ctx: Context, app: AppEntry, isActive: () -> Boolean): List<DataLocation> {
        val out = ArrayList<DataLocation>()
        val shell = safe(false) { PrivShell.available() }
        val root = shell && safe(false) { PrivShell.isRoot() }   // Sui and root-started Shizuku count as root

        if (app.apkPath.isNotEmpty()) {
            out.add(measure("App files (APK, libraries)", parentOf(app.apkPath), shell, rootOnly = false, isActive = isActive))
        }
        if (app.dataDir.isNotEmpty()) {
            out.add(measure("Internal data", app.dataDir, root, rootOnly = true, isActive = isActive, shellOnly = shell && !root))
        }
        if (app.deviceDataDir.isNotEmpty() && app.deviceDataDir != app.dataDir) {
            out.add(measure("Device-protected data", app.deviceDataDir, root, rootOnly = true, isActive = isActive, shellOnly = shell && !root))
        }

        val vols: List<Volume> = safe(emptyList()) { Fs.volumes(ctx) }
        val primary = safe("") { Fs.primaryRoot() }.ifEmpty { vols.firstOrNull()?.path ?: "" }
        val roots = ArrayList<Pair<String, String>>()
        if (primary.isNotEmpty()) roots.add(primary to "")
        for (v in vols) {
            if (v.path == primary || v.path.isEmpty()) continue
            roots.add(v.path to " (" + v.label.ifBlank { nameOf(v.path) } + ")")
        }
        for ((vr, suffix) in roots) {
            if (!isActive()) break
            out.add(measure("External data$suffix", joinPath(vr, "Android/data/" + app.pkg), shell, rootOnly = false, isActive = isActive))
            out.add(measure("OBB (game data)$suffix", joinPath(vr, "Android/obb/" + app.pkg), shell, rootOnly = false, isActive = isActive))
            out.add(measure("Media$suffix", joinPath(vr, "Android/media/" + app.pkg), shell, rootOnly = false, isActive = isActive))
        }
        return out
    }

    /** shellOnly: elevated access is on but runs as the shell user (Shizuku without root), so rootOnly places stay closed. */
    private fun measure(name: String, path: String, elevated: Boolean, rootOnly: Boolean, isActive: () -> Boolean, shellOnly: Boolean = false): DataLocation {
        val f = File(path)
        val restricted = safe(false) { Fs.isRestricted(path) }
        val javaReadable = !restricted && safe(false) { f.isDirectory && f.canRead() && f.listFiles() != null }
        if (javaReadable) {
            val st = safe(DirStats(-1, 0, 0)) { Fs.dirStats(path, isActive) }
            val note = if (st.bytes >= 0) count(st) else "Could not measure"
            return DataLocation(name, path, true, st.bytes, note, true)
        }
        if (elevated) {
            val q = shq(path)
            val r = safe(ShellResult(-1, "", "")) { PrivShell.run("if [ -e $q ]; then du -sk $q 2>/dev/null; else echo MISSING; fi") }
            val text = r.out.trim()
            if (text == "MISSING") return DataLocation(name, path, false, -1, "Not present", false)
            val kb = text.lineSequence().mapNotNull { line -> line.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() }.lastOrNull()
            if (kb != null) return DataLocation(name, path, true, kb * 1024, "", true)
            return DataLocation(name, path, null, -1, "Could not measure" + if (r.err.isNotBlank()) ": " + r.err.trim().take(80) else "", true)
        }
        // No java.io access and no elevated shell: say what is known.
        val seen = safe(false) { f.exists() }
        val reason = if (rootOnly) (if (shellOnly) NEEDS_ROOT_NOT_SHELL else NEEDS_ROOT) else NEEDS_ACCESS
        return when {
            seen -> DataLocation(name, path, true, -1, reason, false)
            restricted || rootOnly -> DataLocation(name, path, null, -1, reason, false)
            else -> DataLocation(name, path, false, -1, "Not present", false)
        }
    }

    private fun count(st: DirStats): String {
        val parts = ArrayList<String>()
        parts.add(if (st.files == 1) "1 file" else "${st.files} files")
        if (st.folders > 0) parts.add(if (st.folders == 1) "1 folder" else "${st.folders} folders")
        return parts.joinToString(", ")
    }

    private inline fun <T> safe(fallback: T, block: () -> T): T = try { block() } catch (t: Throwable) { fallback }

    // ---------------------------------------------------------------- APK backup

    /** "My App: Pro!" -> "My App Pro"; never empty, safe for every file system. */
    fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .take(80)
            .trim()
        return cleaned.ifEmpty { "app" }
    }

    fun backupName(app: AppEntry): String {
        val v = sanitize(app.versionName.ifBlank { app.versionCode.toString() })
        return sanitize(app.label) + "_" + v
    }

    fun backupDir(): String = joinPath(Fs.primaryRoot(), "UnicornExplorer/AppBackups")

    /**
     * Blocking. Copies the base APK (and its split APKs, into a folder) to
     * <primary>/UnicornExplorer/AppBackups. Returns the path written, or null on failure.
     * Never overwrites an earlier backup: a free name is chosen instead.
     */
    fun backupApk(app: AppEntry, cb: OpCallbacks = OpCallbacks()): String? = try {
        val dir = File(backupDir())
        if (!dir.isDirectory && !dir.mkdirs()) null else {
            val base = backupName(app)
            if (!app.hasSplits) {
                val name = Fs.uniqueName(dir.absolutePath, "$base.apk")
                val dest = File(dir, name)
                if (copyFile(File(app.apkPath), dest, cb)) dest.absolutePath else null
            } else {
                val folderName = Fs.uniqueName(dir.absolutePath, base)
                val folder = File(dir, folderName)
                if (!folder.mkdirs()) null else {
                    var ok = copyFile(File(app.apkPath), File(folder, "base.apk"), cb)
                    for (s in app.splitPaths) {
                        if (!ok) break
                        val sf = File(s)
                        ok = copyFile(sf, File(folder, sf.name), cb)
                    }
                    if (ok) folder.absolutePath else {
                        folder.deleteRecursively()
                        null
                    }
                }
            }
        }
    } catch (t: Throwable) { null }

    /** Copies through a temp file next to the target, then renames it into place. */
    private fun copyFile(src: File, dest: File, cb: OpCallbacks): Boolean {
        val tmp = File(dest.parentFile, "." + dest.name + ".part")
        return try {
            src.inputStream().use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        if (!cb.isActive()) throw InterruptedException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        cb.onProgress(src.name, n.toLong())
                    }
                }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.delete()
                false
            } else {
                dest.setLastModified(src.lastModified())
                true
            }
        } catch (t: Throwable) {
            tmp.delete()
            false
        }
    }
}
