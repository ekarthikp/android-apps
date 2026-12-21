@file:OptIn(ExperimentalFoundationApi::class)

package com.karthik.unicorn

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/*
 * Folders look like folders and files look like sheets of paper with their type written on them, so a file's
 * type is told by shape, colour and word together. All drawn on a 48 x 48 grid.
 */

/** A small picture on the folders everyone has, so they are recognised without reading. */
internal fun folderSign(name: String): ImageVector? = when (name.lowercase()) {
    "download", "downloads" -> Ic.Download
    "dcim", "camera" -> Ic.Camera
    "pictures", "images", "photos" -> Ic.Image
    "screenshots" -> Ic.Screenshot
    "movies", "videos", "video" -> Ic.Video
    "music" -> Ic.Music
    "documents", "docs" -> Ic.Doc
    "android" -> Ic.Android
    "whatsapp", "telegram", "whatsapp images", "whatsapp documents" -> Ic.Chat
    "recordings", "voice recorder", "podcasts", "audiobooks" -> Ic.Mic
    "books", "ebooks" -> Ic.Book
    "work", "office" -> Ic.Wrench
    else -> null
}

private fun roundedQuad(p: Path, k: Float, x0: Float, y0: Float, x1: Float, x2: Float, y2: Float, x3: Float, r: Float) {
    // x0..x1 is the top edge at y0, x2..x3 the bottom edge (right to left) at y2.
    p.moveTo((x0 + r) * k, y0 * k)
    p.lineTo((x1 - r) * k, y0 * k)
    p.quadraticTo(x1 * k, y0 * k, x1 * k, (y0 + r) * k)
    p.lineTo(x2 * k, (y2 - r) * k)
    p.quadraticTo(x2 * k, y2 * k, (x2 - r) * k, y2 * k)
    p.lineTo((x3 + r) * k, y2 * k)
    p.quadraticTo(x3 * k, y2 * k, x3 * k, (y2 - r) * k)
    p.lineTo(x0 * k, (y0 + r) * k)
    p.quadraticTo(x0 * k, y0 * k, (x0 + r) * k, y0 * k)
    p.close()
}

/** open: 0 closed, 1 flap tipped forward (while pressed, or when something is dragged over it). */
@Composable
fun FolderPicture(
    size: Dp,
    modifier: Modifier = Modifier,
    color: Color = LocalLook.current.folder,
    back: Color = LocalLook.current.folderBack,
    sign: ImageVector? = null,
    emoji: String = "",
    open: Float = 0f,
    empty: Boolean = false,
) {
    val round = LocalLook.current.prefs.corners
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val k = this.size.minDimension / 48f
            val r = (4.6f * round).coerceIn(1f, 7f)
            val b = Path()
            b.moveTo((5f + r) * k, 8f * k)
            b.lineTo(18.6f * k, 8f * k)
            b.quadraticTo(21.4f * k, 8f * k, 23f * k, 9.8f * k)
            b.lineTo(25.4f * k, 12.4f * k)
            b.lineTo((43f - r) * k, 12.4f * k)
            b.quadraticTo(43f * k, 12.4f * k, 43f * k, (12.4f + r) * k)
            b.lineTo(43f * k, 36f * k)
            b.lineTo(5f * k, 36f * k)
            b.lineTo(5f * k, (8f + r) * k)
            b.quadraticTo(5f * k, 8f * k, (5f + r) * k, 8f * k)
            b.close()
            drawPath(b, back)
            if (!empty) {
                val lift = open * 2.6f
                drawRoundRect(
                    Color.White.copy(alpha = 0.88f), Offset(8.6f * k, (15.6f - lift) * k), Size(30.8f * k, 16f * k), CornerRadius(1.8f * k, 1.8f * k),
                )
            }
            val f = Path()
            val tip = open * 5f
            val wide = open * 2.2f
            roundedQuad(f, k, 5.0f - wide, 18.2f + tip, 43.0f + wide, 41.7f, 40.4f, 6.3f, r)
            drawPath(f, color)
        }
        if (emoji.isNotEmpty()) {
            val s = with(LocalDensity.current) { (size * 0.33f).toSp() }
            Text(emoji, fontSize = s, lineHeight = s * 1.15f, modifier = Modifier.offset(y = size * (0.115f + open * 0.05f)))
        } else if (sign != null) {
            Icon(sign, contentDescription = null, tint = Color(ColorMath.shift(argb(color), -0.24)), modifier = Modifier.offset(y = size * (0.115f + open * 0.05f)).size(size * 0.36f))
        }
    }
}

internal fun argb(c: Color): Int {
    fun b(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (0xff shl 24) or (b(c.red) shl 16) or (b(c.green) shl 8) or b(c.blue)
}

/** A sheet with a folded corner and the file type written on it. */
@Composable
private fun PaperPicture(kind: FileKind, ext: String, size: Dp, modifier: Modifier) {
    val look = LocalLook.current
    val c = look.kind(kind)
    val sheet = Color(ColorMath.mix(argb(look.bg), argb(c), if (look.dark) 0.26 else 0.20))
    val fold = Color(ColorMath.mix(argb(look.bg), argb(c), if (look.dark) 0.58 else 0.50))
    val ink = Color(ColorMath.readable(argb(c), 4.6, argb(sheet)))
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val k = this.size.minDimension / 48f
            val r = (4.6f * look.prefs.corners).coerceIn(1f, 7f)
            val l = 8.5f
            val t = 3.5f
            val rt = 39.5f
            val bt = 44.5f
            val cut = 11f
            val p = Path()
            p.moveTo((l + r) * k, t * k)
            p.lineTo((rt - cut) * k, t * k)
            p.lineTo(rt * k, (t + cut) * k)
            p.lineTo(rt * k, (bt - r) * k)
            p.quadraticTo(rt * k, bt * k, (rt - r) * k, bt * k)
            p.lineTo((l + r) * k, bt * k)
            p.quadraticTo(l * k, bt * k, l * k, (bt - r) * k)
            p.lineTo(l * k, (t + r) * k)
            p.quadraticTo(l * k, t * k, (l + r) * k, t * k)
            p.close()
            drawPath(p, sheet)
            val q = Path()
            q.moveTo((rt - cut) * k, t * k)
            q.lineTo(rt * k, (t + cut) * k)
            q.lineTo((rt - cut + 3.2f) * k, (t + cut) * k)
            q.quadraticTo((rt - cut) * k, (t + cut) * k, (rt - cut) * k, (t + cut - 3.2f) * k)
            q.close()
            drawPath(q, fold)
        }
        val word = ext.uppercase().take(4)
        if (word.isEmpty()) {
            Icon(kindIcon(kind), contentDescription = null, tint = ink, modifier = Modifier.offset(y = size * 0.1f).size(size * 0.38f))
        } else {
            val part = when (word.length) { 1, 2 -> 0.29f; 3 -> 0.245f; else -> 0.195f }
            val s = with(LocalDensity.current) { (size * part).toSp() }
            Text(
                word, maxLines = 1, softWrap = false,
                style = TextStyle(fontFamily = Fonts.title(FontChoice.UNICORN), fontWeight = FontWeight(800), fontSize = s, lineHeight = s, letterSpacing = (-0.02).em, color = ink),
                modifier = Modifier.offset(y = size * 0.14f),
            )
        }
    }
}

/** The picture for a kind of file, in the style chosen in Theme Studio. */
@Composable
fun FileIconBox(kind: FileKind, size: Dp = 42.dp, modifier: Modifier = Modifier, ext: String = "") {
    val look = LocalLook.current
    if (kind == FileKind.FOLDER && look.prefs.iconStyle != IconStyle.LINE) {
        FolderPicture(size, modifier)
        return
    }
    when (look.prefs.iconStyle) {
        IconStyle.PAPER -> PaperPicture(kind, ext, size, modifier)
        IconStyle.TILE -> {
            val c = look.kind(kind)
            Box(
                modifier.size(size).padding(size * 0.03f).clip(RoundedCornerShape(size * 0.27f * look.prefs.corners.coerceIn(0.3f, 1.5f)))
                    .background(Color(ColorMath.mix(argb(look.bg), argb(c), if (look.dark) 0.24 else 0.17))),
                contentAlignment = Alignment.Center,
            ) { Icon(kindIcon(kind), contentDescription = null, tint = c, modifier = Modifier.size(size * 0.52f)) }
        }
        IconStyle.LINE -> Box(modifier.size(size), contentAlignment = Alignment.Center) {
            Icon(if (kind == FileKind.FOLDER) Ic.Folder else kindIcon(kind), contentDescription = null, tint = look.kind(kind), modifier = Modifier.size(size * 0.62f))
        }
    }
}

/** A folder with the colour, emoji or sign that belongs to it. */
@Composable
fun FolderIcon(path: String, size: Dp, modifier: Modifier = Modifier, open: Float = 0f) {
    val look = LocalLook.current
    val style = LookStore.folders[path]
    if (look.prefs.iconStyle == IconStyle.LINE && style == null) {
        FileIconBox(FileKind.FOLDER, size, modifier)
        return
    }
    val own = style != null && style.color != 0
    val color = if (own) Color(remember(style, look) { ColorMath.readable(style!!.color, if (look.dark) 3.0 else 1.55, look.c.bg) }) else look.folder
    val back = if (own) Color(ColorMath.shift(argb(color), -0.13)) else look.folderBack
    FolderPicture(size, modifier, color, back, sign = folderSign(nameOf(path)), emoji = style?.emoji ?: "", open = open)
}

/**
 * Thumbnail for images, videos, APKs and music with cover art; otherwise the file's picture. `wall`: photos side by
 * side, so the picture fills its square and a missing one keeps the square instead of leaving a hole.
 */
@Composable
fun FileThumb(item: FileItem, size: Dp = 42.dp, modifier: Modifier = Modifier, open: Float = 0f, wall: Boolean = false) {
    if (item.isDir) {
        FolderIcon(item.path, size, modifier, open)
        return
    }
    val look = LocalLook.current
    val ctx = LocalContext.current.applicationContext
    // A page of a PDF says something once it is large; small, the sheet with PDF on it is easier to spot.
    val enabled = Store.settings.thumbs && Thumbs.supports(item) && (item.kind != FileKind.PDF || size >= 64.dp)
    val px = with(LocalDensity.current) { size.roundToPx() }
    val first: ImageBitmap? = remember(item.path, item.modified, enabled, px) { if (enabled) Thumbs.ready(item, px)?.asImageBitmap() else null }
    var tried: Boolean by remember(item.path, item.modified, enabled) { mutableStateOf(first != null || !enabled) }
    val bmp: ImageBitmap? by produceState<ImageBitmap?>(initialValue = first, item.path, item.modified, enabled) {
        if (first == null) { value = if (enabled) Thumbs.load(ctx, item, px)?.asImageBitmap() else null; tried = true }
    }
    val b = bmp
    // A picture that had to be read from storage fades in; one that was ready is simply there.
    val shown: Float by animateFloatAsState(if (b != null) 1f else 0f, Motion.quick(), label = "picture")
    val shape = RoundedCornerShape((if (wall) 9f else minOf(size.value * 0.24f, 18f)).dp * look.prefs.corners.coerceIn(0.3f, 1.5f))
    if (b != null && item.kind == FileKind.PDF) {
        Box(modifier.size(size).padding(size * 0.02f).clip(shape).background(look.raised)) {
            Image(
                bitmap = b, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize().padding(start = size * 0.15f, end = size * 0.15f, top = size * 0.13f).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).graphicsLayer { this.alpha = if (first != null) 1f else shown },
            )
            Text(
                "PDF", style = look.tiny.copy(color = look.kind(FileKind.PDF), fontWeight = FontWeight.Bold), maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart).padding(size * 0.06f).clip(RoundedCornerShape(5.dp)).background(look.bg).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    } else if (b != null) {
        Box(modifier.size(size), contentAlignment = Alignment.Center) {
            Image(
                bitmap = b, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().padding(if (wall) 0.dp else size * 0.02f).clip(shape).background(look.panel).graphicsLayer { this.alpha = if (first != null) 1f else shown },
            )
            if (item.kind == FileKind.VIDEO && size >= 40.dp) {
                Box(
                    Modifier.size((size.value * 0.36f).coerceIn(16f, 34f).dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Ic.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size((size.value * 0.24f).coerceIn(11f, 22f).dp)) }
            }
        }
    } else if (wall) {
        Box(modifier.size(size).clip(shape).background(look.panel), contentAlignment = Alignment.Center) { if (tried) FileIconBox(item.kind, 44.dp, Modifier, item.ext) }
    } else {
        FileIconBox(item.kind, size, modifier, item.ext)
    }
}
