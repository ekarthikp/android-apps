@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.karthik.unicorn

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Safe from any thread: a toast made off the main thread would throw, so it is posted to the main thread. */
fun toast(ctx: Context, msg: String) {
    val app = ctx.applicationContext ?: ctx
    val show = Runnable { try { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() } catch (t: Throwable) { } }
    val main = android.os.Looper.getMainLooper()
    if (android.os.Looper.myLooper() == main) show.run() else android.os.Handler(main).post(show)
}

/** Colours every TopAppBar in the app must use, so the bar matches the theme. */
@Composable
fun barColors(): TopAppBarColors {
    val x = LocalExtra.current
    return TopAppBarDefaults.topAppBarColors(
        containerColor = x.bar,
        scrolledContainerColor = x.bar,
        navigationIconContentColor = x.onBar,
        titleContentColor = x.onBar,
        actionIconContentColor = x.onBar,
    )
}

/** Standard top bar: back arrow (when onBack != null), title, optional subtitle, action icons. */
@Composable
fun UnicornTopBar(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Column {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = LocalExtra.current.onBar.copy(alpha = 0.75f))
                }
            }
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            }
        },
        actions = actions,
        colors = barColors(),
    )
}

/** Rounded square with the icon for a file kind. */
@Composable
fun FileIconBox(kind: FileKind, size: Dp = 42.dp, modifier: Modifier = Modifier) {
    val c = kindColor(kind)
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(c.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(kindIcon(kind), contentDescription = null, tint = c, modifier = Modifier.size(size * 0.56f))
    }
}

/** Thumbnail for images, videos, APKs and music with cover art; falls back to FileIconBox. */
@Composable
fun FileThumb(item: FileItem, size: Dp = 42.dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current.applicationContext
    val enabled = Store.settings.thumbs && Thumbs.supports(item)
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bmp by produceState<ImageBitmap?>(initialValue = null, item.path, item.modified, enabled) {
        value = if (enabled) Thumbs.load(ctx, item, px)?.asImageBitmap() else null
    }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(RoundedCornerShape(size * 0.2f)),
        )
    } else {
        FileIconBox(item.kind, size, modifier)
    }
}

/** Standard list row for a file: thumbnail, name, "size · date" line, tag dot, optional trailing content. */
@Composable
fun FileRow(
    item: FileItem,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.background
    Row(
        modifier
            .fillMaxWidth()
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            FileThumb(item, 42.dp)
            if (selected) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.onPrimary) }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (item.isHidden) 0.55f else 1f),
            )
            val sub = subtitle ?: if (item.isDir) formatDate(item.modified) else formatSize(item.size) + "  ·  " + formatDate(item.modified)
            if (sub.isNotEmpty()) {
                Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val tag = Store.tags[item.path]
        if (tag != null) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(10.dp).clip(CircleShape).background(TagColors[tag.coerceIn(0, TagColors.lastIndex)]))
        }
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            trailing()
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp),
    )
}

/** Centered icon + title + hint, for empty lists and "nothing here" states. */
@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(hint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One-line text prompt. `validate` returns an error message, or null when the text is acceptable. */
@Composable
fun TextInputDialog(
    title: String,
    initial: String = "",
    label: String = "",
    confirmLabel: String = "OK",
    validate: (String) -> String? = { null },
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val error = validate(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                label = if (label.isEmpty()) null else ({ Text(label) }),
                isError = error != null && text.isNotEmpty(),
                supportingText = if (error != null && text.isNotEmpty()) ({ Text(error) }) else null,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(enabled = error == null && text.isNotBlank(), onClick = { onConfirm(text.trim()) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Password / PIN prompt. `numeric` shows the number keyboard. */
@Composable
fun PasswordDialog(
    title: String,
    message: String? = null,
    error: String? = null,
    numeric: Boolean = false,
    confirmLabel: String = "OK",
    onConfirm: (CharArray) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (message != null) {
                    Text(message, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password),
                    isError = error != null,
                    supportingText = if (error != null) ({ Text(error) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = text.isNotEmpty(), onClick = { onConfirm(text.toCharArray()) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Modal progress for a running operation. Not dismissable except through Cancel. */
@Composable
fun ProgressDialog(state: OpState, onCancel: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(state.title) },
        text = {
            Column {
                if (state.detail.isNotEmpty()) {
                    Text(state.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                }
                if (state.total > 0) {
                    val f = (state.done.toFloat() / state.total.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text(formatSize(state.done) + " of " + formatSize(state.total), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel") }
        },
    )
}

/** Thumbnail decoding with an in-memory cache. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val gate = Semaphore(4)
    private val RASTER = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")

    fun supports(item: FileItem): Boolean {
        if (item.isDir || item.viaShell) return false
        return when (item.kind) {
            FileKind.IMAGE -> item.ext in RASTER
            FileKind.VIDEO, FileKind.AUDIO -> true
            FileKind.APK -> item.ext == "apk"
            else -> false
        }
    }

    suspend fun load(ctx: Context, item: FileItem, px: Int): Bitmap? {
        val key = item.path + "|" + item.modified + "|" + px
        cache.get(key)?.let { return it }
        val bmp = gate.withPermit {
            withContext(Dispatchers.IO) {
                try { decode(ctx, item, px) } catch (t: Throwable) { null }
            }
        }
        if (bmp != null) cache.put(key, bmp)
        return bmp
    }

    private fun decode(ctx: Context, item: FileItem, px: Int): Bitmap? = when (item.kind) {
        FileKind.IMAGE -> decodeSampled(item.path, px, Bitmap.Config.RGB_565)
        FileKind.VIDEO -> {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(item.path)
                r.getFrameAtTime(-1)?.let { scaleDown(it, px) }
            } finally {
                try { r.release() } catch (t: Throwable) { }
            }
        }
        FileKind.AUDIO -> {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(item.path)
                val art = r.embeddedPicture
                if (art == null) null else BitmapFactory.decodeByteArray(art, 0, art.size)?.let { scaleDown(it, px) }
            } finally {
                try { r.release() } catch (t: Throwable) { }
            }
        }
        FileKind.APK -> {
            val pm = ctx.packageManager
            val ai = pm.getPackageArchiveInfo(item.path, 0)?.applicationInfo
            if (ai == null) null else {
                ai.sourceDir = item.path
                ai.publicSourceDir = item.path
                ai.loadIcon(pm).toBitmap(px.coerceAtLeast(48), px.coerceAtLeast(48))
            }
        }
        else -> null
    }

    private fun scaleDown(src: Bitmap, px: Int): Bitmap {
        val big = maxOf(src.width, src.height)
        if (big <= px * 2) return src
        val f = (px * 2).toFloat() / big
        return Bitmap.createScaledBitmap(src, (src.width * f).toInt().coerceAtLeast(1), (src.height * f).toInt().coerceAtLeast(1), true)
    }

    /** Degrees (0, 90, 180, 270) the image must be rotated by, read from EXIF. */
    fun exifRotation(path: String): Int = try {
        when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (t: Throwable) { 0 }

    /**
     * Decodes an image file so that its shorter side is at least `minPx` when possible (power-of-two
     * downsampling), already rotated upright. Returns null when the file is not a decodable image.
     * Blocking: call off the main thread.
     */
    fun decodeSampled(path: String, minPx: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap? {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= minPx && bounds.outHeight / (sample * 2) >= minPx) sample *= 2
        val opts = BitmapFactory.Options()
        opts.inSampleSize = sample
        opts.inPreferredConfig = config
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
        val rot = if (extOf(path) in setOf("jpg", "jpeg", "heic", "heif", "webp")) exifRotation(path) else 0
        if (rot == 0) return bmp
        val m = Matrix()
        m.postRotate(rot.toFloat())
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
}
