package com.karthik.unicorn

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Books and Word documents, laid out for reading: headings, lists, tables and pictures, in letters of the size and font
 * the reader picked.
 */

// check:allow maxWidth

/** Where a find match is: paragraph and letter. */
internal data class DocHit(val block: Int, val pos: Int)

private class DocType(look: Look) {
    private val s: Float = look.prefs.readScale
    private val font: FontFamily = Fonts.text(look.prefs.readFont)
    private val titles: FontFamily = Fonts.title(look.prefs.readFont)
    private val ink: Color = look.ink
    val body: TextStyle = TextStyle(fontFamily = font, fontSize = (17f * s).sp, lineHeight = 1.58.em, color = ink)
    val quote: TextStyle = body.copy(fontStyle = FontStyle.Italic, color = look.mute)
    val code: TextStyle = TextStyle(fontFamily = Fonts.mono, fontSize = (14f * s).sp, lineHeight = 1.5.em, color = ink)
    val cell: TextStyle = body.copy(fontSize = (15f * s).sp, lineHeight = 1.4.em)
    val title: TextStyle = head(31f)
    val h1: TextStyle = head(25f)
    val h2: TextStyle = head(21f)
    val h3: TextStyle = head(18f)

    private fun head(size: Float): TextStyle =
        TextStyle(fontFamily = titles, fontWeight = FontWeight.Bold, fontSize = (size * s).sp, lineHeight = 1.2.em, letterSpacing = (-0.012).em, color = ink)
}

/** Letters `from` until `to` of a paragraph, dressed, with the words being looked for marked. */
private fun inked(p: DocPara, from: Int, to: Int, q: String, current: Int, look: Look): AnnotatedString {
    val b = AnnotatedString.Builder(p.text.substring(from, to))
    for (i in p.inks) {
        val a = maxOf(i.from, from) - from
        val z = minOf(i.to, to) - from
        if (z <= a) continue
        val h = i.how
        val lines = ArrayList<TextDecoration>()
        if (h and PenMark.UNDER != 0) lines.add(TextDecoration.Underline)
        if (h and PenMark.STRIKE != 0) lines.add(TextDecoration.LineThrough)
        b.addStyle(
            SpanStyle(
                fontWeight = if (h and PenMark.BOLD != 0) FontWeight.Bold else null,
                fontStyle = if (h and PenMark.ITALIC != 0) FontStyle.Italic else null,
                textDecoration = if (lines.isEmpty()) null else TextDecoration.combine(lines),
                color = if (h and PenMark.LINK != 0) look.accent else Color.Unspecified,
                fontFamily = if (h and PenMark.MONO != 0) Fonts.mono else null,
            ),
            a, z,
        )
    }
    if (q.isNotEmpty()) {
        var k = p.text.indexOf(q, from, ignoreCase = true)
        while (k >= 0 && k + q.length <= to) {
            val now = k == current
            b.addStyle(SpanStyle(background = if (now) look.accent else look.accentSoft, color = if (now) look.onAccent else look.onAccentSoft), k - from, k - from + q.length)
            k = p.text.indexOf(q, k + q.length, ignoreCase = true)
        }
    }
    return b.toAnnotatedString()
}

@Composable
internal fun RichDocView(doc: RichDoc, file: String, q: String, hit: DocHit?, reading: Int, state: LazyListState, room: PaddingValues) {
    val look = LocalLook.current
    val type = remember(look) { DocType(look) }
    val paras = doc.paras
    LaunchedEffect(hit) { if (hit != null) try { state.animateScrollToItem((hit.block - 1).coerceAtLeast(0)) } catch (t: Throwable) { } }
    LaunchedEffect(reading) {
        val seen = state.layoutInfo.visibleItemsInfo
        // Reading aloud turns the page only when it gets near the end of it.
        if (reading >= 0 && (seen.isEmpty() || reading < seen.first().index || reading >= seen.last().index - 1)) try { state.animateScrollToItem((reading - 1).coerceAtLeast(0)) } catch (t: Throwable) { }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Lines longer than about 75 letters are hard to follow, so a tablet gets margins instead.
        LazyColumn(state = state, modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = room.calculateBottomPadding() + 40.dp)) {
            // Each paragraph is selectable on its own: a selection across rows of a lazy list crashes when one of them scrolls away.
            items(paras.size) { i: Int -> Para(doc, i, file, q, if (hit != null && hit.block == i) hit.pos else -1, type, i == reading) }
        }
    }
}

@Composable
private fun Para(doc: RichDoc, i: Int, file: String, q: String, current: Int, type: DocType, lit: Boolean) {
    val look = LocalLook.current
    val p = doc.paras[i]
    val m = Modifier.fillMaxWidth().then(if (lit) Modifier.background(look.accentSoft.copy(alpha = 0.55f)) else Modifier).padding(horizontal = 22.dp)
    val align = if (p.align == 1) TextAlign.Center else if (p.align == 2) TextAlign.End else TextAlign.Start
    val words = remember(p, q, current, look) { if (p.kind == ParaKind.ROW) AnnotatedString("") else inked(p, 0, p.text.length, q, current, look) }
    when (p.kind) {
        ParaKind.PICTURE -> Picture(file, p.picture, m)
        ParaKind.RULE -> Box(m.padding(vertical = 22.dp), contentAlignment = Alignment.Center) { Box(Modifier.width(72.dp).height(2.dp).clip(CircleShape).background(look.line)) }
        ParaKind.ROW -> Cells(doc, i, q, current, type, m)
        ParaKind.LIST -> SelectionContainer {
            Row(m.padding(start = (p.level * 20).dp, top = 4.dp, bottom = 4.dp)) {
                Text(p.mark, style = type.body.copy(color = look.accent), modifier = Modifier.widthIn(min = 24.dp).padding(end = 8.dp))
                Text(words, style = type.body, modifier = Modifier.weight(1f))
            }
        }
        ParaKind.QUOTE -> SelectionContainer {
            Row(m.padding(vertical = 6.dp).height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().clip(CircleShape).background(look.accent.copy(alpha = 0.6f)))
                Text(words, style = type.quote, modifier = Modifier.padding(start = 16.dp))
            }
        }
        ParaKind.CODE -> SelectionContainer {
            Box(m.padding(vertical = 5.dp).clip(look.chip).background(look.panel).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp)) { Text(words, style = type.code, softWrap = false) }
        }
        ParaKind.BODY -> if (p.text.isEmpty()) Spacer(Modifier.height(8.dp)) else SelectionContainer { Text(words, style = type.body, textAlign = align, modifier = m.padding(vertical = 6.dp)) }
        else -> {
            val st = when (p.kind) { ParaKind.TITLE -> type.title; ParaKind.H1 -> type.h1; ParaKind.H2 -> type.h2; else -> type.h3 }
            val above = if (i == 0) 6 else if (p.kind == ParaKind.H3) 18 else 28
            SelectionContainer { Text(words, style = st, textAlign = align, modifier = m.padding(top = above.dp, bottom = 8.dp).semantics { heading() }) }
        }
    }
}

@Composable
private fun Cells(doc: RichDoc, i: Int, q: String, current: Int, type: DocType, m: Modifier) {
    val look = LocalLook.current
    val p = doc.paras[i]
    val first = i == 0 || doc.paras[i - 1].kind != ParaKind.ROW
    val cells = remember(p) {
        val out = ArrayList<IntRange>()
        var a = 0
        while (true) { val t = p.text.indexOf('\t', a); if (t < 0) { out.add(a until p.text.length); break }; out.add(a until t); a = t + 1 }
        out
    }
    SelectionContainer {
        Row(m.then(if (first) Modifier.padding(top = 10.dp) else Modifier).height(IntrinsicSize.Min).background(if (first) look.panel else Color.Transparent).border(0.5.dp, look.line)) {
            for (c in cells) Box(Modifier.weight(1f).fillMaxHeight().border(0.5.dp, look.line).padding(horizontal = 9.dp, vertical = 7.dp)) {
                Text(inked(p, c.first, c.last + 1, q, current, look), style = if (first) type.cell.copy(fontWeight = FontWeight.SemiBold) else type.cell)
            }
        }
    }
}

@Composable
private fun Picture(file: String, name: String, m: Modifier) {
    val look = LocalLook.current
    val pic: ImageBitmap? by produceState<ImageBitmap?>(null, file, name) { value = withContext(Dispatchers.IO) { docPicture(file, name) } }
    val b = pic
    BoxWithConstraints(m.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        if (b == null) Box(Modifier.fillMaxWidth().height(160.dp).clip(look.control).background(look.panel))
        else {
            // A small drawing keeps its size; a photo takes the whole line.
            val wide = if (b.width >= 480) maxWidth else minOf(b.width.dp, maxWidth)
            Image(b, contentDescription = "Picture", contentScale = ContentScale.FillWidth, modifier = Modifier.width(wide).clip(look.chip))
        }
    }
}

/** Blocking. A picture from inside a document, no larger than a screen needs. Null when it can't be drawn. */
private fun docPicture(file: String, name: String): ImageBitmap? = try {
    val bytes = DocRich.picture(File(file), name)
    if (bytes == null) null else {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var n = 1
        while (o.outWidth / n > 1600 || o.outHeight / n > 2400) n *= 2
        o.inJustDecodeBounds = false
        o.inSampleSize = n
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)?.asImageBitmap()
    }
} catch (t: Throwable) { null }

/** "Chapter 3, 34%" for a book, a word count for a document. */
internal fun docSubtitle(d: RichDoc, at: Int, words: Int): String {
    if (!d.book) return if (words == 1) "1 word" else countLabel(words) + " words"
    val part = (at * 100f / d.paras.size.coerceAtLeast(1)).roundToInt()
    if (at == 0) return d.author.ifEmpty { "Not started yet" }
    val chapter = d.chapters.lastOrNull { it.second <= at }?.first
    return if (chapter == null) "$part% read" else "$chapter, $part%"
}

@Composable
internal fun DocLookSheet(onDismiss: () -> Unit) {
    val look = LocalLook.current
    val p = look.prefs
    USheet(onDismiss, "How it reads") {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn("Smaller", Modifier.weight(1f), kind = BtnKind.SOFT, enabled = p.readScale > 0.75f) { LookStore.update { it.copy(readScale = (it.readScale - 0.1f).coerceIn(0.7f, 2f)) } }
            Text("${(p.readScale * 100).roundToInt()}%", style = look.figures, textAlign = TextAlign.Center, modifier = Modifier.width(56.dp))
            Btn("Larger", Modifier.weight(1f), kind = BtnKind.SOFT, enabled = p.readScale < 1.95f) { LookStore.update { it.copy(readScale = (it.readScale + 0.1f).coerceIn(0.7f, 2f)) } }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in FontChoice.entries) Chip(f.label, p.readFont == f) { LookStore.update { it.copy(readFont = f) } }
        }
        Spacer(Modifier.height(10.dp))
        ToggleRow("Keep the screen on", "While a book or document is open", p.readAwake) { on: Boolean -> LookStore.update { it.copy(readAwake = on) } }
    }
}

@Composable
internal fun ChaptersSheet(d: RichDoc, at: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val look = LocalLook.current
    val here = d.chapters.indexOfLast { it.second <= at }
    val state = rememberLazyListState((here - 3).coerceAtLeast(0))
    USheet(onDismiss, "Contents", scroll = false) {
        LazyColumn(state = state, modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
            items(d.chapters.size) { i: Int ->
                val c = d.chapters[i]
                val on = i == here
                Row(
                    Modifier.fillMaxWidth().press(shrink = 0.985f) { onPick(c.second) }.heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(c.first, style = look.name.copy(color = if (on) look.accent else look.ink), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (on) Icon(Ic.Bookmark, contentDescription = "You are here", tint = look.accent)
                    else Text("${(c.second * 100f / d.paras.size.coerceAtLeast(1)).roundToInt()}%", style = look.figures)
                }
            }
        }
    }
}

/** The screen does not go dark in the middle of a page. */
@Composable
internal fun KeepAwake(on: Boolean) {
    val ctx = LocalContext.current
    DisposableEffect(on) {
        var c: Context? = ctx
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        val w = (c as? Activity)?.window
        if (on) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { if (on) w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
