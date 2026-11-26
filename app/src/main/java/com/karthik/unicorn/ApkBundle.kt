@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.json.JSONObject
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

// ======================================================================= pure model and split choice
// (no android.* in this section, so it can be tested with tools/ktrun.sh)

enum class BundleSplitKind(val label: String) {
    BASE("Base app"), FEATURE("Feature"), ABI("CPU code"), DENSITY("Screen density"), LANGUAGE("Language"), OTHER("Other config")
}

/** One .apk entry inside a bundle. */
data class BundleApk(val entry: String, val size: Long)

/** An OBB expansion file inside an .xapk. `name` is the file name to use under Android/obb/<package>/. */
data class BundleObb(val entry: String, val name: String, val size: Long)

/** A split after the device match. */
data class BundleSplit(
    val entry: String,
    val name: String,
    val size: Long,
    val kind: BundleSplitKind,
    val module: String,
    val qualifier: String,
    val chosen: Boolean,
    val note: String,
)

private val BUNDLE_ABIS = setOf("armeabi", "armeabi_v7a", "arm64_v8a", "x86", "x86_64", "mips", "mips64", "riscv64")
private val BUNDLE_DPI = mapOf("ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240, "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640)
private val BUNDLE_LANG = Regex("^[a-z]{2,3}([_-]r?[a-z0-9]{2,4})?$")
private val BUNDLE_LANG_ALIASES = mapOf("in" to "id", "id" to "in", "iw" to "he", "he" to "iw", "ji" to "yi", "yi" to "ji", "tl" to "fil", "fil" to "tl")

fun bundleQualifierKind(q: String): BundleSplitKind = when {
    q in BUNDLE_ABIS -> BundleSplitKind.ABI
    q in BUNDLE_DPI || q == "nodpi" || q == "anydpi" -> BundleSplitKind.DENSITY
    BUNDLE_LANG.matches(q) -> BundleSplitKind.LANGUAGE
    else -> BundleSplitKind.OTHER
}

/** Split file name -> (module, config qualifier or ""). Handles Play ("split_config.xxhdpi"), SAI and bundletool ("base-arm64_v8a") names. */
fun bundleParseName(entry: String, pkg: String): Pair<String, String> {
    var n = nameOf(entry)
    if (n.lowercase(Locale.ROOT).endsWith(".apk")) n = n.substring(0, n.length - 4)
    if (n.startsWith("split_")) n = n.removePrefix("split_")
    if (n == "base" || n == "base-master" || n == "universal") return "base" to ""
    if (pkg.isNotEmpty() && n == pkg) return "base" to ""
    if (n.startsWith("config.")) return "base" to n.removePrefix("config.").lowercase(Locale.ROOT)
    val ci = n.indexOf(".config.")
    if (ci > 0) return n.substring(0, ci) to n.substring(ci + 8).lowercase(Locale.ROOT)
    val di = n.indexOf('-')
    if (di > 0) {
        val m = n.substring(0, di)
        val q = n.substring(di + 1).lowercase(Locale.ROOT)
        if (q == "master") return m to ""
        if (bundleQualifierKind(q) != BundleSplitKind.OTHER) return m to q
    }
    return n to ""
}

/** Adds the old/new ISO code of each language so "id" also matches "in" and so on. */
fun bundleLangSet(langs: List<String>): Set<String> {
    val out = LinkedHashSet<String>()
    for (l in langs) {
        val x = l.lowercase(Locale.ROOT)
        if (x.isEmpty()) continue
        out.add(x)
        BUNDLE_LANG_ALIASES[x]?.let { out.add(it) }
    }
    return out
}

/**
 * Picks the splits for this device: the base, every feature split, and the config splits that match
 * the ABI (best one per module), screen density (closest bucket per module) and the user's languages.
 * all = true chooses everything.
 */
fun bundleChoose(apks: List<BundleApk>, pkg: String, deviceAbis: List<String>, dpi: Int, langs: Set<String>, all: Boolean): List<BundleSplit> {
    if (apks.isEmpty()) return emptyList()
    data class P(val apk: BundleApk, var module: String, val q: String)
    val parsed = apks.map { a -> val (m, q) = bundleParseName(a.entry, pkg); P(a, m, q) }
    if (parsed.none { it.module == "base" && it.q.isEmpty() }) {
        val cands = parsed.filter { it.q.isEmpty() }
        val pick = (if (cands.isNotEmpty()) cands else parsed).maxByOrNull { it.apk.size }
        if (pick != null) {
            val old = pick.module
            for (p in parsed) if (p.module == old) p.module = "base"
        }
    }
    val abiPick = HashMap<String, String?>()
    val dpiPick = HashMap<String, String?>()
    for (m in parsed.map { it.module }.distinct()) {
        val mine = parsed.filter { it.module == m && it.q.isNotEmpty() }
        val abis = mine.filter { bundleQualifierKind(it.q) == BundleSplitKind.ABI }.map { it.q }.toSet()
        abiPick[m] = deviceAbis.firstOrNull { it in abis }
        val buckets = mine.mapNotNull { p -> BUNDLE_DPI[p.q]?.let { p.q to it } }
        dpiPick[m] = if (buckets.isEmpty()) null
            else (buckets.filter { it.second >= dpi }.minByOrNull { it.second } ?: buckets.maxByOrNull { it.second })?.first
    }
    val out = parsed.map { p ->
        val name = nameOf(p.apk.entry)
        val kind = if (p.q.isEmpty()) (if (p.module == "base") BundleSplitKind.BASE else BundleSplitKind.FEATURE) else bundleQualifierKind(p.q)
        val (chosen, note) = when (kind) {
            BundleSplitKind.BASE -> true to "Always needed"
            BundleSplitKind.FEATURE -> true to "Feature module"
            BundleSplitKind.ABI -> if (abiPick[p.module] == p.q) true to "Matches this device's CPU" else false to "For another CPU type"
            BundleSplitKind.DENSITY -> when {
                p.q == "nodpi" || p.q == "anydpi" -> true to "For every screen"
                dpiPick[p.module] == p.q -> true to "Matches this screen"
                else -> false to "For another screen density"
            }
            BundleSplitKind.LANGUAGE -> {
                val lang = p.q.split('_', '-').first()
                if (lang in langs) true to "One of your languages" else false to "Not one of your languages"
            }
            BundleSplitKind.OTHER -> true to "Unknown config, kept to be safe"
        }
        BundleSplit(p.apk.entry, name, p.apk.size, kind, p.module, p.q, chosen || all, note)
    }
    return out.sortedWith(compareBy<BundleSplit>({ it.kind.ordinal }, { it.module != "base" }, { it.name }))
}
// ======================================================================= end of pure section

/** What the bundle holds. error != null: it cannot be installed here (the message says why). */
data class BundleInfo(
    val path: String,
    val source: String,
    val label: String,
    val pkg: String,
    val versionName: String,
    val versionCode: Long,
    val apks: List<BundleApk>,
    val obbs: List<BundleObb>,
    val icon: Bitmap?,
    val installedVersion: String?,
    val installedCode: Long,
    val error: String?,
)

data class BundleObbResult(val placed: List<String>, val failed: List<String>, val noAccess: Boolean)

/** Reading split APK bundles (.apks, .xapk, .apkm) and installing them through PackageInstaller sessions. */
object ApkBundle {
    private const val BUF = 256 * 1024
    private const val ENCRYPTED_APKM =
        "This .apkm file is encrypted by its publisher (an older APKMirror format). It cannot be installed here; use the APKMirror Installer app for it."

    fun isBundle(name: String): Boolean = extOf(name) in setOf("apks", "xapk", "apkm")

    /** Blocking. Never throws. */
    fun read(ctx: Context, path: String): BundleInfo {
        val ext = extOf(path)
        fun fail(msg: String, src: String = path) =
            BundleInfo(path, src, nameOf(path), "", "", 0, emptyList(), emptyList(), null, null, 0, msg)
        val src = try { readablePath(ctx, path) } catch (t: Throwable) { null } ?: return fail("This file could not be read.")
        val zip = try { ZipFile(src) } catch (t: Throwable) {
            return fail(if (ext == "apkm") ENCRYPTED_APKM else "This is not a valid app bundle. It could not be opened as a zip file.", src)
        }
        return try {
            val entries: List<ZipEntry> = zip.entries().toList()
            val apkEntries = entries.filter { e ->
                !e.isDirectory && e.name.lowercase(Locale.ROOT).endsWith(".apk") &&
                    !e.name.startsWith("standalones/") && !e.name.contains("__MACOSX")
            }
            if (apkEntries.isEmpty()) {
                return fail(if (ext == "apkm") ENCRYPTED_APKM else "No APK files were found in this bundle.", src)
            }
            if (apkEntries.any { !looksLikeApk(zip, it) }) {
                return fail(
                    if (ext == "apkm") ENCRYPTED_APKM
                    else "The APK files inside this bundle are encrypted or damaged, so it cannot be installed here.", src,
                )
            }
            val apks = apkEntries.map { BundleApk(it.name, it.size) }
            var label = ""
            var pkg = ""
            var vName = ""
            var vCode = 0L
            val obbs = ArrayList<BundleObb>()
            readJson(zip, "manifest.json")?.let { j: JSONObject ->
                pkg = j.optString("package_name", "")
                label = j.optString("name", "")
                vName = j.optString("version_name", "")
                vCode = j.optLong("version_code", 0L)
                val ex = j.optJSONArray("expansions")
                if (ex != null) {
                    for (i in 0 until ex.length()) {
                        val o = ex.optJSONObject(i) ?: continue
                        val file = o.optString("file", "")
                        val e = if (file.isEmpty()) null else zip.getEntry(file)
                        if (e == null || e.isDirectory) continue
                        val target = safeObbName(nameOf(o.optString("install_path", file)).ifEmpty { nameOf(file) })
                        if (target != null) obbs.add(BundleObb(e.name, target, e.size))
                    }
                }
            }
            readJson(zip, "info.json")?.let { j: JSONObject ->
                if (pkg.isEmpty()) pkg = j.optString("pname", "")
                if (label.isEmpty()) label = j.optString("app_name", "")
                if (vName.isEmpty()) vName = j.optString("release_version", "")
                if (vCode == 0L) vCode = j.optLong("versioncode", 0L)
            }
            for (meta in listOf("meta.sai_v2.json", "meta.sai_v1.json")) {
                val j = readJson(zip, meta) ?: continue
                if (pkg.isEmpty()) pkg = j.optString("package", "")
                if (label.isEmpty()) label = j.optString("label", "")
                if (vName.isEmpty()) vName = j.optString("version_name", "")
                if (vCode == 0L) vCode = j.optLong("version_code", 0L)
            }
            for (e in entries) {
                if (e.isDirectory || !e.name.lowercase(Locale.ROOT).endsWith(".obb")) continue
                if (obbs.any { it.entry == e.name }) continue
                val n = safeObbName(nameOf(e.name)) ?: continue
                obbs.add(BundleObb(e.name, n, e.size))
            }
            var icon: Bitmap? = readIcon(zip)
            val pm = ctx.packageManager
            if (pkg.isEmpty() || label.isEmpty() || icon == null) {
                val base = bundleChoose(apks, pkg, emptyList(), 0, emptySet(), false).firstOrNull { it.kind == BundleSplitKind.BASE }
                val baseEntry = base?.let { zip.getEntry(it.entry) }
                // Without metadata the base APK is the only source; for just an icon, skip huge bases.
                if (baseEntry != null && (pkg.isEmpty() || label.isEmpty() || baseEntry.size in 0..(150L * 1024 * 1024))) {
                    val dir = File(ctx.cacheDir, "bundle-peek")
                    val tmp = File(dir, "base.apk")
                    try {
                        dir.mkdirs()
                        zip.getInputStream(baseEntry).use { input -> FileOutputStream(tmp).use { out -> input.copyTo(out, BUF) } }
                        val pi: PackageInfo? = pm.getPackageArchiveInfo(tmp.absolutePath, 0)
                        if (pi != null) {
                            if (pkg.isEmpty()) pkg = pi.packageName ?: ""
                            if (vName.isEmpty()) vName = pi.versionName ?: ""
                            if (vCode == 0L) vCode = versionCodeOf(pi)
                            val ai = pi.applicationInfo
                            if (ai != null) {
                                ai.sourceDir = tmp.absolutePath
                                ai.publicSourceDir = tmp.absolutePath
                                if (label.isEmpty()) label = try { ai.loadLabel(pm).toString() } catch (t: Throwable) { "" }
                                if (icon == null) icon = try { ai.loadIcon(pm).toBitmap(144, 144) } catch (t: Throwable) { null }
                            }
                        }
                    } catch (t: Throwable) {
                    } finally {
                        try { tmp.delete() } catch (t: Throwable) { }
                    }
                }
            }
            var installedVersion: String? = null
            var installedCode = 0L
            if (pkg.isNotEmpty()) {
                try {
                    val ip = pm.getPackageInfo(pkg, 0)
                    installedVersion = ip.versionName ?: ""
                    installedCode = versionCodeOf(ip)
                } catch (t: Throwable) { }
            }
            BundleInfo(path, src, label.ifEmpty { nameOf(path) }, pkg, vName, vCode, apks, obbs, icon, installedVersion, installedCode, null)
        } catch (t: Throwable) {
            fail("This bundle is damaged and could not be read.", src)
        } finally {
            try { zip.close() } catch (t: Throwable) { }
        }
    }

    /** The path itself when readable; otherwise a copy made through the elevated shell. */
    private fun readablePath(ctx: Context, path: String): String? {
        val f = File(path)
        if (f.isFile && f.canRead()) return path
        val item = Fs.itemOf(path) ?: return null
        return Fs.localCopyForViewing(ctx, item)
    }

    private fun versionCodeOf(pi: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()

    private fun safeObbName(n: String): String? {
        val x = n.trim()
        if (x.isEmpty() || x == "." || x == ".." || x.contains('/') || x.contains('\u0000')) return null
        return x
    }

    /** True when the entry starts with the zip magic "PK\3\4" (an APK is a zip). Encrypted entries fail to read or look random. */
    private fun looksLikeApk(zip: ZipFile, e: ZipEntry): Boolean = try {
        zip.getInputStream(e).use { s ->
            val b = ByteArray(4)
            var got = 0
            while (got < 4) {
                val n = s.read(b, got, 4 - got)
                if (n < 0) break
                got += n
            }
            got == 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()
        }
    } catch (t: Throwable) { false }

    private fun readJson(zip: ZipFile, name: String): JSONObject? = try {
        val e = zip.getEntry(name)
        if (e == null || e.isDirectory || e.size > 4L * 1024 * 1024) null
        else zip.getInputStream(e).use { s -> JSONObject(String(readCapped(s, 4 * 1024 * 1024), Charsets.UTF_8)) }
    } catch (t: Throwable) { null }

    private fun readCapped(s: InputStream, cap: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < cap) {
            val n = s.read(buf)
            if (n < 0) break
            out.write(buf, 0, minOf(n, cap - out.size()))
        }
        return out.toByteArray()
    }

    private fun readIcon(zip: ZipFile): Bitmap? = try {
        val e = zip.getEntry("icon.png")
        if (e == null || e.isDirectory || e.size > 4L * 1024 * 1024) null
        else zip.getInputStream(e).use { s -> BitmapFactory.decodeStream(s) }
    } catch (t: Throwable) { null }

    /** The split choice for this device. */
    fun plan(ctx: Context, info: BundleInfo, all: Boolean): List<BundleSplit> {
        val abis = try { Build.SUPPORTED_ABIS.map { it.lowercase(Locale.ROOT).replace('-', '_') } } catch (t: Throwable) { emptyList() }
        val dpi = try { ctx.resources.displayMetrics.densityDpi } catch (t: Throwable) { 320 }
        val langs = ArrayList<String>()
        try {
            val ll = LocaleList.getDefault()
            for (i in 0 until ll.size()) langs.add(ll.get(i).language)
        } catch (t: Throwable) { }
        langs.add(Locale.getDefault().language)
        return bundleChoose(info.apks, info.pkg, abis, dpi, bundleLangSet(langs), all)
    }

    /**
     * Blocking (suspend, runs on IO). Creates a session, streams each split straight from the zip into it,
     * then commits with `status`. The session is abandoned on cancel or error.
     */
    suspend fun install(
        ctx: Context,
        info: BundleInfo,
        splits: List<BundleSplit>,
        status: android.content.IntentSender,
        onProgress: (done: Long, total: Long, name: String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val installer = ctx.packageManager.packageInstaller
        val total = splits.sumOf { it.size.coerceAtLeast(0L) }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (total > 0) params.setSize(total)
        if (info.pkg.isNotEmpty()) params.setAppPackageName(info.pkg)
        if (info.label.isNotEmpty()) params.setAppLabel(info.label)
        if (info.icon != null) params.setAppIcon(info.icon)
        if (Build.VERSION.SDK_INT >= 26) params.setInstallReason(PackageManager.INSTALL_REASON_USER)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        if (Build.VERSION.SDK_INT >= 33) params.setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE)
        val id = installer.createSession(params)
        var committed = false
        try {
            val session = installer.openSession(id)
            try {
                ZipFile(info.source).use { zip ->
                    var done = 0L
                    var lastReport = 0L
                    splits.forEachIndexed { i, s ->
                        ensureActive()
                        val e = zip.getEntry(s.entry) ?: throw IOException("The split ${s.name} is missing from the bundle.")
                        val outName = "${i}_" + s.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val len = if (e.size >= 0) e.size else -1L
                        onProgress(done, total, s.name)
                        zip.getInputStream(e).use { input ->
                            session.openWrite(outName, 0, len).use { out ->
                                val buf = ByteArray(BUF)
                                while (true) {
                                    ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    if (done - lastReport >= 512 * 1024) {
                                        lastReport = done
                                        onProgress(done, total, s.name)
                                        if (total > 0) try { session.setStagingProgress((done.toFloat() / total).coerceIn(0f, 1f)) } catch (t: Throwable) { }
                                    }
                                }
                                session.fsync(out)
                            }
                        }
                    }
                    onProgress(done, total, "")
                }
                ensureActive()
                session.commit(status)
                committed = true
            } finally {
                try { session.close() } catch (t: Throwable) { }
            }
        } finally {
            if (!committed) try { installer.abandonSession(id) } catch (t: Throwable) { }
        }
    }

    /** Plain words for a failed install. */
    fun failureText(status: Int, message: String?): String {
        val m = message ?: ""
        val specific = when {
            m.contains("VERSION_DOWNGRADE") -> "This bundle is an older version than the app already installed. Android does not allow installing an older version over a newer one. Uninstall the app first if you really want this version (its data will be lost)."
            m.contains("UPDATE_INCOMPATIBLE") || m.contains("signatures do not match", true) || m.contains("INCONSISTENT_CERTIFICATES") ->
                "The installed app was signed by a different developer key than this bundle, so Android will not update it. Uninstall the installed app first (its data will be lost), then try again."
            m.contains("INSUFFICIENT_STORAGE") -> "There is not enough free space on the device. Free some space and try again."
            m.contains("MISSING_SPLIT") -> "A split this app needs was skipped. Turn on \"Install all splits\" and try again."
            m.contains("NO_MATCHING_ABIS") -> "This app has no code for this device's CPU type."
            m.contains("OLDER_SDK") || m.contains("DEPRECATED_SDK") -> "This app needs a newer version of Android than this device has."
            m.contains("USER_RESTRICTED") -> "Installing apps is blocked on this device by the user or a device policy."
            else -> null
        }
        if (specific != null) return specific
        val base = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "The install was cancelled."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android or a device policy blocked this install."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "It conflicts with an app already installed: either the signature differs or the installed version is newer. Uninstall the installed app first (its data will be lost), then try again."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This app does not work on this device (CPU type or Android version)."
            PackageInstaller.STATUS_FAILURE_INVALID -> "The APK files are invalid or incomplete. If some splits were skipped, turn on \"Install all splits\" and try again."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "There is not enough free space on the device. Free some space and try again."
            else -> "The install failed."
        }
        return if (m.isNotBlank()) "$base\n\nAndroid said: $m" else base
    }

    /**
     * Blocking. Places OBB files into <primary storage>/Android/obb/<package>/: directly when Android allows it,
     * else through the elevated shell (staged in the app's external cache first). Never throws.
     */
    fun placeObbs(ctx: Context, info: BundleInfo, isActive: () -> Boolean): BundleObbResult {
        val placed = ArrayList<String>()
        val failed = ArrayList<String>()
        if (info.obbs.isEmpty() || info.pkg.isEmpty()) return BundleObbResult(placed, info.obbs.map { it.name }, false)
        val destDir = joinPath(joinPath(Fs.primaryRoot(), "Android/obb"), info.pkg)
        try {
            ZipFile(info.source).use { zip ->
                for (o in info.obbs) {
                    if (!isActive()) { failed.add(o.name); continue }
                    val e = zip.getEntry(o.entry)
                    if (e == null) { failed.add(o.name); continue }
                    if (directObb(zip, e, destDir, o.name, isActive) || shellObb(ctx, zip, e, destDir, o.name, isActive)) placed.add(o.name)
                    else failed.add(o.name)
                }
            }
        } catch (t: Throwable) {
            for (o in info.obbs) if (o.name !in placed && o.name !in failed) failed.add(o.name)
        }
        return BundleObbResult(placed, failed, failed.isNotEmpty() && !PrivShell.available())
    }

    private fun streamTo(zip: ZipFile, e: ZipEntry, dst: File, isActive: () -> Boolean): Boolean {
        val parent = dst.parentFile ?: return false
        val tmp = File(parent, ".${dst.name}.unicorn-part")
        var done = false
        try {
            zip.getInputStream(e).use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        if (!isActive()) return false
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.fd.sync()
                }
            }
            if (dst.exists() && !dst.delete()) return false
            if (!tmp.renameTo(dst)) return false
            done = true
            return true
        } catch (t: Throwable) {
            return false
        } finally {
            if (!done) try { tmp.delete() } catch (t: Throwable) { }
        }
    }

    private fun directObb(zip: ZipFile, e: ZipEntry, destDir: String, name: String, isActive: () -> Boolean): Boolean = try {
        val d = File(destDir)
        (d.isDirectory || d.mkdirs()) && streamTo(zip, e, File(d, name), isActive)
    } catch (t: Throwable) { false }

    private fun shellObb(ctx: Context, zip: ZipFile, e: ZipEntry, destDir: String, name: String, isActive: () -> Boolean): Boolean {
        if (!PrivShell.available()) return false
        val stageDir = File(ctx.externalCacheDir ?: ctx.cacheDir, "obb-stage")
        val staged = File(stageDir, name)
        return try {
            stageDir.mkdirs()
            if (!streamTo(zip, e, staged, isActive)) return false
            if (!PrivShell.run("mkdir -p -- ${shq(destDir)}").ok) return false
            val r = Fs.copy(Fs.toItem(staged), destDir, Conflict.REPLACE, OpCallbacks(isActive = isActive))
            !r.isNullOrEmpty()
        } catch (t: Throwable) {
            false
        } finally {
            try { staged.delete() } catch (t: Throwable) { }
        }
    }
}

// ======================================================================= screen

private enum class BundlePhase { LOADING, READY, INSTALLING, WAITING, OBB, DONE, FAILED }

/** Holds the runtime receiver for the current session so it can be unregistered on dispose. */
private class BundleReceiverBox {
    var receiver: BroadcastReceiver? = null
    fun unregister(ctx: Context) {
        val r = receiver ?: return
        receiver = null
        try { ctx.unregisterReceiver(r) } catch (t: Throwable) { }
    }
}

@Composable
fun BundleInstallScreen(path: String, onBack: () -> Unit, onBrowse: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val scope = rememberCoroutineScope()
    var phase: BundlePhase by remember { mutableStateOf(BundlePhase.LOADING) }
    var info: BundleInfo? by remember { mutableStateOf(null) }
    var icon: ImageBitmap? by remember { mutableStateOf(null) }
    var installAll: Boolean by remember { mutableStateOf(false) }
    var splits: List<BundleSplit> by remember { mutableStateOf(emptyList()) }
    var canInstall: Boolean by remember { mutableStateOf(true) }
    var progDone: Long by remember { mutableStateOf(0L) }
    var progTotal: Long by remember { mutableStateOf(0L) }
    var progName: String by remember { mutableStateOf("") }
    var resultText: String by remember { mutableStateOf("") }
    var obbText: String by remember { mutableStateOf("") }
    var obbRetry: Boolean by remember { mutableStateOf(false) }
    var job: Job? by remember { mutableStateOf(null) }
    val box: BundleReceiverBox = remember { BundleReceiverBox() }

    fun recheckPermission() {
        canInstall = try {
            if (Build.VERSION.SDK_INT >= 26) app.packageManager.canRequestPackageInstalls() else true
        } catch (t: Throwable) { true }
    }

    LaunchedEffect(path) {
        phase = BundlePhase.LOADING
        val r = withContext(Dispatchers.IO) { try { ApkBundle.read(app, path) } catch (t: Throwable) { null } }
        val i = r ?: BundleInfo(path, path, nameOf(path), "", "", 0, emptyList(), emptyList(), null, null, 0, "This bundle could not be read.")
        info = i
        icon = try { i.icon?.asImageBitmap() } catch (t: Throwable) { null }
        splits = if (i.error == null) ApkBundle.plan(app, i, false) else emptyList()
        recheckPermission()
        phase = BundlePhase.READY
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) recheckPermission() }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            box.unregister(app)
        }
    }

    fun runObbs(i: BundleInfo) {
        phase = BundlePhase.OBB
        scope.launch {
            val r = withContext(Dispatchers.IO) { ApkBundle.placeObbs(app, i, { true }) }
            obbRetry = r.failed.isNotEmpty()
            obbText = when {
                r.failed.isEmpty() -> "Game data placed in Android/obb/${i.pkg}: " + r.placed.joinToString(", ")
                r.noAccess -> "The app is installed, but its game data could not be placed because Android/obb needs Shizuku or root. " +
                    "Turn one on in Settings, then tap Retry game data. Files: " + r.failed.joinToString(", ")
                else -> "The app is installed, but these game data files could not be copied to Android/obb/${i.pkg}: " + r.failed.joinToString(", ")
            }
            phase = BundlePhase.DONE
        }
    }

    fun startInstall() {
        val i = info ?: return
        recheckPermission()
        if (!canInstall) return
        val chosen = splits.filter { it.chosen }
        if (chosen.none { it.kind == BundleSplitKind.BASE }) {
            resultText = "No base APK was found in this bundle, so it cannot be installed."
            phase = BundlePhase.FAILED
            return
        }
        box.unregister(app)
        progDone = 0L
        progTotal = chosen.sumOf { it.size.coerceAtLeast(0L) }
        progName = ""
        obbText = ""
        obbRetry = false
        phase = BundlePhase.INSTALLING
        val action = app.packageName + ".BUNDLE_INSTALL." + System.nanoTime()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != action) return
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        } else {
                            @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        }
                        val started = try {
                            if (confirm != null) { ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } else false
                        } catch (t: Throwable) { false }
                        if (!started) {
                            box.unregister(app)
                            resultText = "Android asked for your confirmation, but the confirmation screen could not be opened."
                            phase = BundlePhase.FAILED
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        box.unregister(app)
                        val cur = info
                        if (cur != null) info = cur.copy(installedVersion = cur.versionName, installedCode = cur.versionCode)
                        resultText = "${i.label} was installed."
                        if (i.obbs.isNotEmpty()) runObbs(i) else phase = BundlePhase.DONE
                    }
                    else -> {
                        box.unregister(app)
                        resultText = ApkBundle.failureText(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                        phase = BundlePhase.FAILED
                    }
                }
            }
        }
        try {
            val filter = IntentFilter(action)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(receiver, filter)
            box.receiver = receiver
        } catch (t: Throwable) {
            resultText = "The installer could not be prepared."
            phase = BundlePhase.FAILED
            return
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = try {
            PendingIntent.getBroadcast(app, (System.nanoTime() and 0x7fffffff).toInt(), Intent(action).setPackage(app.packageName), flags)
        } catch (t: Throwable) { null }
        if (pi == null) {
            box.unregister(app)
            resultText = "The installer could not be prepared."
            phase = BundlePhase.FAILED
            return
        }
        job = scope.launch {
            try {
                ApkBundle.install(app, i, chosen, pi.intentSender) { d, t, n ->
                    progDone = d
                    progTotal = t
                    if (n.isNotEmpty()) progName = n
                }
                if (phase == BundlePhase.INSTALLING) phase = BundlePhase.WAITING
            } catch (c: CancellationException) {
                box.unregister(app)
                if (phase == BundlePhase.INSTALLING) phase = BundlePhase.READY
                throw c
            } catch (t: Throwable) {
                box.unregister(app)
                val m = t.message ?: ""
                resultText = when {
                    m.contains("space", true) || m.contains("ENOSPC") -> "There is not enough free space on the device. Free some space and try again."
                    t is SecurityException -> "Android does not allow this app to install packages right now."
                    else -> "The install could not be prepared." + (if (m.isNotBlank()) "\n\n$m" else "")
                }
                phase = BundlePhase.FAILED
            } finally {
                job = null
            }
        }
    }

    val cur = info
    Scaffold(topBar = { UnicornTopBar(nameOf(path), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (phase == BundlePhase.LOADING || cur == null) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(14.dp))
                    Text("Reading the bundle...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }
            val chosen = splits.filter { it.chosen }
            val skipped = splits.filter { !it.chosen }
            val chosenBytes = chosen.sumOf { it.size.coerceAtLeast(0L) }
            val obbBytes = cur.obbs.sumOf { it.size.coerceAtLeast(0L) }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item { BundleHeaderCard(cur, icon, chosenBytes + obbBytes) }
                if (cur.error != null) {
                    item { BundleNoticeCard(cur.error, error = true) }
                } else {
                    if (!canInstall && (phase == BundlePhase.READY || phase == BundlePhase.FAILED)) {
                        item {
                            BundleNoticeCard(
                                "Android does not let Unicorn Explorer install apps yet. Allow \"Install unknown apps\" for it in Settings, then come back.",
                                error = false,
                                action = "Open Settings",
                                onAction = {
                                    val ok = try {
                                        ctx.startActivity(
                                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                        true
                                    } catch (t: Throwable) { false }
                                    if (!ok) toast(ctx, "Settings could not be opened")
                                },
                            )
                        }
                    }
                    val hasAbi = splits.any { it.kind == BundleSplitKind.ABI }
                    if (hasAbi && !installAll && chosen.none { it.kind == BundleSplitKind.ABI }) {
                        item { BundleNoticeCard("This bundle has no CPU code split for this device. The install will probably fail.", error = false) }
                    }
                    if (cur.installedVersion != null && cur.versionCode > 0 && cur.installedCode > cur.versionCode && phase == BundlePhase.READY) {
                        item { BundleNoticeCard("The installed version (${cur.installedVersion}) is newer than this bundle. Android will refuse to install an older version.", error = false) }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Install all splits", fontSize = 15.sp, color = MaterialTheme.colorScheme.onBackground)
                                Text("Use this if the app crashes or will not install", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = installAll,
                                enabled = phase == BundlePhase.READY || phase == BundlePhase.FAILED,
                                onCheckedChange = { v: Boolean ->
                                    installAll = v
                                    splits = ApkBundle.plan(app, cur, v)
                                },
                            )
                        }
                    }
                    item { SectionTitle("Will install  ·  ${chosen.size}  ·  ${formatSize(chosenBytes)}") }
                    items(chosen, key = { s: BundleSplit -> "c:" + s.entry }) { s: BundleSplit -> BundleSplitRow(s) }
                    if (skipped.isNotEmpty()) {
                        item { SectionTitle("Skipped  ·  ${skipped.size}  ·  ${formatSize(skipped.sumOf { it.size.coerceAtLeast(0L) })}") }
                        items(skipped, key = { s: BundleSplit -> "s:" + s.entry }) { s: BundleSplit -> BundleSplitRow(s) }
                    }
                    if (cur.obbs.isNotEmpty()) {
                        item { SectionTitle("Game data (OBB)  ·  ${formatSize(obbBytes)}") }
                        items(cur.obbs, key = { o: BundleObb -> "o:" + o.entry }) { o: BundleObb ->
                            BundleLine(o.name, "Copied to Android/obb after install  ·  " + formatSize(o.size), true)
                        }
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                when (phase) {
                    BundlePhase.READY, BundlePhase.LOADING -> {
                        if (cur.error == null) {
                            Button(
                                onClick = { startInstall() },
                                enabled = canInstall && chosen.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (cur.installedVersion != null) "Update" else "Install") }
                            Spacer(Modifier.height(8.dp))
                        }
                        OutlinedButton(onClick = onBrowse, modifier = Modifier.fillMaxWidth()) { Text("Browse contents") }
                    }
                    BundlePhase.INSTALLING -> {
                        Text(
                            if (progName.isEmpty()) "Preparing..." else "Copying $progName",
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (progTotal > 0) {
                            val f = (progDone.toFloat() / progTotal.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                            Text(formatSize(progDone) + " of " + formatSize(progTotal), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                    }
                    BundlePhase.WAITING, BundlePhase.OBB -> {
                        Text(
                            if (phase == BundlePhase.OBB) "Placing game data..." else "Waiting for Android to finish the install...",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    BundlePhase.DONE -> {
                        BundleResult(resultText + (if (obbText.isNotEmpty()) "\n\n$obbText" else ""), ok = true)
                        Spacer(Modifier.height(12.dp))
                        if (obbRetry && cur.obbs.isNotEmpty()) {
                            OutlinedButton(onClick = { runObbs(cur) }, modifier = Modifier.fillMaxWidth()) { Text("Retry game data") }
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { if (!Opener.launch(ctx, cur.pkg)) toast(ctx, "This app has no screen to open") },
                                enabled = cur.pkg.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                            ) { Text("Open") }
                            Spacer(Modifier.width(10.dp))
                            OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text("Done") }
                        }
                    }
                    BundlePhase.FAILED -> {
                        BundleResult(resultText, ok = false)
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { recheckPermission(); phase = BundlePhase.READY },
                                modifier = Modifier.weight(1f),
                            ) { Text("Try again") }
                            Spacer(Modifier.width(10.dp))
                            OutlinedButton(onClick = onBrowse, modifier = Modifier.weight(1f)) { Text("Browse contents") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BundleHeaderCard(info: BundleInfo, icon: ImageBitmap?, totalBytes: Long) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)))
            } else {
                FileIconBox(FileKind.APK, 56.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(info.label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                if (info.pkg.isNotEmpty()) {
                    Text(info.pkg, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val parts = ArrayList<String>()
                if (info.versionName.isNotEmpty()) parts.add("Version " + info.versionName)
                if (info.error == null) parts.add(formatSize(totalBytes))
                if (parts.isNotEmpty()) {
                    Text(parts.joinToString("  ·  "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (info.error == null && info.pkg.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    val inst = info.installedVersion
                    Text(
                        if (inst == null) "New install" else "Update" + (if (inst.isNotEmpty()) " (installed: $inst)" else ""),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = LocalExtra.current.accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun BundleNoticeCard(text: String, error: Boolean, action: String? = null, onAction: () -> Unit = {}) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    Icons.Default.Warning, contentDescription = null,
                    tint = if (error) MaterialTheme.colorScheme.onErrorContainer else LocalExtra.current.accent,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text, fontSize = 14.sp,
                    color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (action != null) {
                Spacer(Modifier.height(10.dp))
                Button(onClick = onAction, modifier = Modifier.fillMaxWidth()) { Text(action) }
            }
        }
    }
}

@Composable
private fun BundleSplitRow(s: BundleSplit) {
    val kind = if (s.qualifier.isNotEmpty()) s.kind.label + ": " + s.qualifier else s.kind.label
    val module = if (s.module != "base" && s.kind != BundleSplitKind.FEATURE) "  ·  " + s.module else ""
    BundleLine(s.name, kind + module + "  ·  " + formatSize(s.size) + "  ·  " + s.note, s.chosen)
}

@Composable
private fun BundleLine(title: String, subtitle: String, active: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) { FileIconBox(FileKind.APK, 36.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textDecoration = if (active) null else TextDecoration.LineThrough,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (active) 1f else 0.55f),
            )
            Text(subtitle, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BundleResult(text: String, ok: Boolean) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (ok) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.errorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(
                if (ok) Icons.Default.CheckCircle else Icons.Default.Warning, contentDescription = null,
                tint = if (ok) LocalExtra.current.accent else MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text, fontSize = 14.sp,
                color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}
