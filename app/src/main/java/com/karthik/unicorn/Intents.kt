package com.karthik.unicorn

import android.content.Context
import android.content.Intent
import android.media.ExifInterface
import android.net.Uri
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/** Opening and sharing files through other apps. All methods return false instead of throwing. */
object Opener {
    fun mimeOf(name: String): String {
        val ext = extOf(name)
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        return when (kindOfExt(ext)) {
            FileKind.IMAGE -> "image/*"
            FileKind.VIDEO -> "video/*"
            FileKind.AUDIO -> "audio/*"
            FileKind.TEXT, FileKind.CODE -> "text/plain"
            FileKind.WEB -> "text/html"
            FileKind.PDF -> "application/pdf"
            FileKind.APK -> "application/vnd.android.package-archive"
            FileKind.ARCHIVE -> "application/zip"
            else -> "*/*"
        }
    }

    fun uriFor(ctx: Context, path: String): Uri =
        FileProvider.getUriForFile(ctx, ctx.packageName + ".files", File(path))

    /** Opens the file in the default app for its type (or `mime` when given). */
    fun openExternal(ctx: Context, path: String, mime: String? = null): Boolean = try {
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriFor(ctx, path), mime ?: mimeOf(nameOf(path)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (t: Throwable) { false }

    /** Shows the system "Open with" chooser. */
    fun openWith(ctx: Context, path: String, mime: String? = null): Boolean = try {
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriFor(ctx, path), mime ?: mimeOf(nameOf(path)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (t: Throwable) { false }

    /**
     * Shares files through the system share sheet (which includes Quick Share to nearby devices).
     * With stripLocation = true, JPEG photos are copied first and their GPS position, camera model
     * and timestamps are removed from the copy. Blocking when stripLocation is true: call off the main thread.
     */
    /** A message to the people who make Unicorn: straight to their address when the app knows it, else through any app. */
    fun write(ctx: Context, subject: String, text: String): Boolean {
        val to = ctx.getString(R.string.support_email)
        val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, arrayOf(to)).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
        if (to.isNotBlank()) try { ctx.startActivity(mail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (t: Throwable) { }
        return try {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
            ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (t: Throwable) { false }
    }

    fun share(ctx: Context, paths: List<String>, stripLocation: Boolean = false): Boolean = try {
        val files = paths.map { File(it) }.filter { it.isFile }
        if (files.isEmpty()) false else {
            val shareDir = File(ctx.cacheDir, "share")
            if (stripLocation) { shareDir.deleteRecursively(); shareDir.mkdirs() }
            val uris = ArrayList<Uri>()
            for (f in files) {
                val ext = extOf(f.name)
                val out = if (stripLocation && (ext == "jpg" || ext == "jpeg")) stripped(f, shareDir) else f
                uris.add(uriFor(ctx, out.absolutePath))
            }
            val mimes = files.map { mimeOf(it.name) }.distinct()
            val type = if (mimes.size == 1) mimes[0] else "*/*"
            val i = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            i.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            true
        }
    } catch (t: Throwable) { false }

    private val PRIVATE_TAGS = listOf(
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME,
        "DateTimeOriginal", "DateTimeDigitized", "Software", "Artist", "UserComment",
        "LensMake", "LensModel", "ImageUniqueID", "CameraOwnerName", "BodySerialNumber",
    )

    private fun stripped(src: File, dir: File): File {
        val out = File(dir, src.name)
        return try {
            src.copyTo(out, overwrite = true)
            val exif = ExifInterface(out.absolutePath)
            for (tag in PRIVATE_TAGS) exif.setAttribute(tag, null)
            exif.saveAttributes()
            out
        } catch (t: Throwable) { src }
    }

    /** Wallpaper, contact photo and whatever else other apps offer. */
    fun useAs(ctx: Context, path: String): Boolean = try {
        val i = Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(uriFor(ctx, path), mimeOf(nameOf(path))).putExtra("mimeType", mimeOf(nameOf(path)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Use as").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        true
    } catch (t: Throwable) { false }

    fun edit(ctx: Context, path: String): Boolean = try {
        val i = Intent(Intent.ACTION_EDIT).setDataAndType(uriFor(ctx, path), mimeOf(nameOf(path)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Edit with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (t: Throwable) { false }

    fun appInfo(ctx: Context, pkg: String): Boolean = try {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (t: Throwable) { false }

    fun uninstall(ctx: Context, pkg: String): Boolean = try {
        ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (t: Throwable) { false }

    fun launch(ctx: Context, pkg: String): Boolean = try {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) false else { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
    } catch (t: Throwable) { false }
}
