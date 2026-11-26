@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

private const val PAGE = 64 * 1024
private const val MAX_PAGES = 48
private const val BACKUP_LIMIT = 20L * 1024 * 1024
private const val SEARCH_CHUNK = 1024 * 1024

/** Paged random access to a file, with a small page cache. Thread-safe. */
private class HexSource(val path: String) {
    private val pages = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = size > MAX_PAGES
    }

    @Synchronized fun clear() = pages.clear()

    @Synchronized private fun cachedPage(i: Long): ByteArray? = pages[i]

    /** Blocking. */
    fun page(i: Long): ByteArray? {
        cachedPage(i)?.let { return it }
        return try {
            RandomAccessFile(path, "r").use { raf ->
                val start = i * PAGE
                val len = (raf.length() - start).coerceIn(0L, PAGE.toLong()).toInt()
                val buf = ByteArray(len)
                raf.seek(start)
                raf.readFully(buf)
                synchronized(this) { pages[i] = buf }
                buf
            }
        } catch (t: Throwable) { null }
    }

    /** Bytes of [offset, offset+len) if their page is cached; never blocks on disk. */
    fun cachedRange(offset: Long, len: Int): ByteArray? {
        val p = cachedPage(offset / PAGE) ?: return null
        return slice(p, offset, len)
    }

    /** Blocking. Rows never cross a page because PAGE is a multiple of the row width. */
    fun range(offset: Long, len: Int): ByteArray? {
        val p = page(offset / PAGE) ?: return null
        return slice(p, offset, len)
    }

    private fun slice(p: ByteArray, offset: Long, len: Int): ByteArray {
        val s = (offset % PAGE).toInt()
        val e = minOf(p.size, s + len)
        return if (s >= e) ByteArray(0) else p.copyOfRange(s, e)
    }
}

private fun parseOffset(s: String): Long? {
    val t = s.trim().replace("_", "").replace(" ", "")
    if (t.isEmpty()) return null
    return try {
        when {
            t.startsWith("0x", true) -> t.substring(2).toLong(16)
            t.endsWith("h", true) -> t.dropLast(1).toLong(16)
            t.any { it in 'a'..'f' || it in 'A'..'F' } -> t.toLong(16)
            else -> t.toLong()
        }
    } catch (e: Throwable) { null }
}

/** "4A 6f00" -> bytes; null when not an even number of hex digits. */
private fun parseHexBytes(s: String): ByteArray? {
    val t = s.filter { !it.isWhitespace() }.removePrefix("0x")
    if (t.isEmpty() || t.length % 2 != 0) return null
    val out = ByteArray(t.length / 2)
    for (i in out.indices) {
        val v = t.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
        out[i] = v.toByte()
    }
    return out
}

private fun hexOf(b: ByteArray): String = b.joinToString(" ") { String.format(Locale.US, "%02X", it.toInt() and 0xff) }

private fun indexIn(hay: ByteArray, hayLen: Int, needle: ByteArray, from: Int): Int {
    val m = needle.size
    var i = from.coerceAtLeast(0)
    while (i + m <= hayLen) {
        var k = 0
        while (k < m && hay[i + k] == needle[k]) k++
        if (k == m) return i
        i++
    }
    return -1
}

/** Blocking. First match at or after `from`, or -1. */
private fun searchForward(path: String, needle: ByteArray, from: Long, active: () -> Boolean): Long {
    if (needle.isEmpty()) return -1
    RandomAccessFile(path, "r").use { raf ->
        val size = raf.length()
        val buf = ByteArray(SEARCH_CHUNK + needle.size)
        var pos = from.coerceAtLeast(0)
        while (pos < size && active()) {
            val len = minOf(buf.size.toLong(), size - pos).toInt()
            raf.seek(pos)
            raf.readFully(buf, 0, len)
            val i = indexIn(buf, len, needle, 0)
            if (i >= 0) return pos + i
            if (pos + len >= size) break
            pos += (len - needle.size + 1).coerceAtLeast(1)
        }
    }
    return -1
}

/** Blocking. Last match starting before `before`, or -1. */
private fun searchBackward(path: String, needle: ByteArray, before: Long, active: () -> Boolean): Long {
    if (needle.isEmpty()) return -1
    RandomAccessFile(path, "r").use { raf ->
        val size = raf.length()
        var end = minOf(size, before - 1 + needle.size)   // exclusive end of the window
        while (end > 0 && active()) {
            val start = (end - SEARCH_CHUNK).coerceAtLeast(0)
            val len = (end - start).toInt()
            if (len < needle.size) { if (start == 0L) break; end = start + needle.size - 1; continue }
            val buf = ByteArray(len)
            raf.seek(start)
            raf.readFully(buf)
            var last = -1
            var i = indexIn(buf, len, needle, 0)
            while (i >= 0) {
                if (start + i < before) last = i
                i = indexIn(buf, len, needle, i + 1)
            }
            if (last >= 0) return start + last
            if (start == 0L) break
            end = start + needle.size - 1
        }
    }
    return -1
}

@Composable
fun HexEditorScreen(path: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val scope = rememberCoroutineScope()
    val conf = LocalConfiguration.current
    val bpr = if (conf.screenWidthDp >= 600) 16 else 8
    val source = remember(path) { HexSource(path) }

    var size: Long by remember { mutableStateOf(-1L) }
    var readable by remember { mutableStateOf(true) }
    var writable by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var gotoOpen by remember { mutableStateOf(false) }
    var findOpen by remember { mutableStateOf(false) }
    var query: String by remember { mutableStateOf("") }
    var hexMode by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var matchAt: Long by remember { mutableStateOf(-1L) }
    var matchLen by remember { mutableIntStateOf(0) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var editRow: Long by remember { mutableStateOf(-1L) }
    var pendingWrite: Pair<Long, ByteArray>? by remember { mutableStateOf<Pair<Long, ByteArray>?>(null) }
    var backedUp by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    LaunchedEffect(path, version) {
        val r = withContext(Dispatchers.IO) {
            val f = File(path)
            Triple(if (f.isFile) f.length() else -1L, f.isFile && f.canRead(), f.isFile && f.canWrite())
        }
        size = r.first
        readable = r.second
        writable = r.third
    }

    val rows = if (size <= 0) 0 else ((size + bpr - 1) / bpr).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val digits = if (size > 0xFFFFFFFFL) 12 else 8
    val firstOffset by remember(bpr) { derivedStateOf { listState.firstVisibleItemIndex.toLong() * bpr } }

    fun scrollToOffset(off: Long) {
        val row = (off / bpr).coerceIn(0, (rows - 1).coerceAtLeast(0).toLong()).toInt()
        scope.launch { try { listState.scrollToItem((row - 2).coerceAtLeast(0)) } catch (t: Throwable) { } }
    }

    fun needle(): ByteArray? = if (hexMode) parseHexBytes(query) else query.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)

    fun search(forward: Boolean) {
        val n = needle()
        if (n == null) { toast(app, if (hexMode) "Enter hex bytes such as 4A 6F" else "Enter text to find"); return }
        searchJob?.cancel()
        searching = true
        val from = if (matchAt >= 0) (if (forward) matchAt + 1 else matchAt) else (if (forward) firstOffset else firstOffset + 1)
        searchJob = scope.launch {
            val found = withContext(Dispatchers.IO) {
                try {
                    if (forward) searchForward(path, n, from) { isActive }
                    else searchBackward(path, n, from) { isActive }
                } catch (t: Throwable) { -1L }
            }
            if (!isActive) return@launch
            searching = false
            if (found >= 0) {
                matchAt = found
                matchLen = n.size
                scrollToOffset(found)
            } else toast(app, if (forward) "No more matches below" else "No more matches above")
        }
    }

    fun write(offset: Long, bytes: ByteArray) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val f = File(path)
                    if (!f.canWrite()) return@withContext "This file is not writable"
                    var note = ""
                    if (!backedUp && f.length() < BACKUP_LIMIT) {
                        val dir = f.parent ?: return@withContext "Could not make a backup"
                        val name = Fs.uniqueName(dir, f.name + ".bak")
                        val bak = File(dir, name)
                        f.copyTo(bak, overwrite = false)
                        note = "Backup saved as $name. "
                    }
                    RandomAccessFile(f, "rw").use { raf ->
                        if (offset + bytes.size > raf.length()) return@withContext "Edit goes past the end of the file"
                        raf.seek(offset)
                        raf.write(bytes)
                        try { raf.fd.sync() } catch (t: Throwable) { }
                    }
                    "OK:" + note
                } catch (t: Throwable) { "Could not write: " + (t.message ?: "error") }
            }
            if (result.startsWith("OK:")) {
                backedUp = true
                source.clear()
                version++
                toast(app, result.substring(3) + "Saved ${bytes.size} bytes at 0x" + java.lang.Long.toHexString(offset).uppercase())
            } else toast(app, result)
        }
    }

    Scaffold(topBar = {
        UnicornTopBar(
            title = nameOf(path),
            onBack = onBack,
            subtitle = if (size < 0) null else formatSize(size) + "  ·  at 0x" + java.lang.Long.toHexString(firstOffset).uppercase().padStart(digits, '0'),
        ) {
            IconButton(onClick = { findOpen = !findOpen }) { Icon(Icons.Default.Search, contentDescription = "Search") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Go to offset") }, onClick = { menu = false; gotoOpen = true })
                    DropdownMenuItem(text = { Text("Go to start") }, onClick = { menu = false; scrollToOffset(0) })
                    DropdownMenuItem(text = { Text("Go to end") }, onClick = { menu = false; scrollToOffset((size - 1).coerceAtLeast(0L)) })
                }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).background(MaterialTheme.colorScheme.background)) {
            if (findOpen) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextField(
                            value = query, onValueChange = { query = it; matchAt = -1 }, singleLine = true,
                            placeholder = { Text(if (hexMode) "Hex bytes, e.g. 50 4B 03 04" else "Text to find") },
                            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent),
                            modifier = Modifier.weight(1f),
                        )
                        if (searching) CircularProgressIndicator(modifier = Modifier.padding(horizontal = 8.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp)
                        IconButton(onClick = { search(false) }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match") }
                        IconButton(onClick = { search(true) }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match") }
                        IconButton(onClick = { searchJob?.cancel(); searching = false; findOpen = false; matchAt = -1 }) {
                            Icon(Icons.Default.Close, contentDescription = "Close search")
                        }
                    }
                    Row(Modifier.padding(bottom = 6.dp)) {
                        FilterChip(selected = !hexMode, onClick = { hexMode = false; matchAt = -1 }, label = { Text("Text") })
                        Spacer(Modifier.width(8.dp))
                        FilterChip(selected = hexMode, onClick = { hexMode = true; matchAt = -1 }, label = { Text("Hex") })
                    }
                }
            }
            when {
                size < 0 && readable -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                !readable -> EmptyState(Ic.Hex, "This file cannot be read", "The hex editor needs direct read access to the file.")
                size == 0L -> EmptyState(Ic.Hex, "This file is empty")
                else -> {
                    val accent = LocalExtra.current.accent
                    val offColor = MaterialTheme.colorScheme.primary
                    val dim = MaterialTheme.colorScheme.onSurfaceVariant
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(rows) { row ->
                            val off = row.toLong() * bpr
                            val len = minOf(bpr.toLong(), size - off).toInt()
                            val data by produceState(initialValue = source.cachedRange(off, len), off, len, version) {
                                // produceState keeps its old value when the keys change (row width, after a write), so always reload.
                                value = source.cachedRange(off, len) ?: withContext(Dispatchers.IO) { source.range(off, len) }
                            }
                            val line = hexLine(off, data, bpr, digits, matchAt, matchLen, accent, offColor, dim)
                            Text(
                                line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                maxLines = 1,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.fillMaxWidth().clickable { editRow = off }.padding(horizontal = 12.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (gotoOpen) {
        TextInputDialog(
            title = "Go to offset",
            label = "Hex (0x1F0) or decimal",
            confirmLabel = "Go",
            validate = { s -> val o = parseOffset(s); if (o == null || o < 0 || o >= size.coerceAtLeast(1)) "Enter an offset inside the file" else null },
            onConfirm = { s -> gotoOpen = false; parseOffset(s)?.let { scrollToOffset(it) } },
            onDismiss = { gotoOpen = false },
        )
    }

    if (editRow >= 0) {
        val off = editRow
        val len = minOf(bpr.toLong(), size - off).toInt().coerceAtLeast(0)
        val original by produceState<ByteArray?>(initialValue = null, off, version) {
            value = withContext(Dispatchers.IO) { source.range(off, len) }
        }
        val orig = original
        var text by remember(off, orig) { mutableStateOf(if (orig != null) hexOf(orig) else "") }
        val parsed = parseHexBytes(text)
        val ok = parsed != null && orig != null && parsed.size == orig.size
        AlertDialog(
            onDismissRequest = { editRow = -1 },
            title = { Text("Edit bytes at 0x" + java.lang.Long.toHexString(off).uppercase()) },
            text = {
                Column {
                    if (!writable) {
                        Text("This file is not writable, so it can only be viewed.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                    } else {
                        Text("Overwrite only: keep exactly $len bytes.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                    }
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.uppercase() },
                        enabled = writable && orig != null,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        isError = text.isNotEmpty() && !ok,
                        supportingText = {
                            if (text.isNotEmpty() && !ok) Text("Enter $len bytes as hex pairs")
                            else if (parsed != null) Text(parsed.joinToString("") { b -> val c = b.toInt() and 0xff; if (c in 32..126) c.toChar().toString() else "." })
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = writable && ok && !parsed.contentEquals(orig), onClick = {
                    val p = parsed
                    editRow = -1
                    if (p != null) pendingWrite = off to p
                }) { Text("Write") }
            },
            dismissButton = { TextButton(onClick = { editRow = -1 }) { Text("Cancel") } },
        )
    }

    val pw = pendingWrite
    if (pw != null) {
        val bak = !backedUp && size < BACKUP_LIMIT
        ConfirmDialog(
            title = "Write changes?",
            text = "This overwrites ${pw.second.size} bytes at offset 0x" + java.lang.Long.toHexString(pw.first).uppercase() + " in " + nameOf(path) + "." +
                if (bak) " A backup copy (.bak) is made next to the file first." else "",
            confirmLabel = "Write",
            destructive = true,
            onConfirm = { pendingWrite = null; write(pw.first, pw.second) },
            onDismiss = { pendingWrite = null },
        )
    }
}

private fun hexLine(
    off: Long, data: ByteArray?, bpr: Int, digits: Int, matchAt: Long, matchLen: Int,
    accent: Color, offColor: Color, dim: Color,
): AnnotatedString {
    val sb = StringBuilder()
    val offText = java.lang.Long.toHexString(off).uppercase().padStart(digits, '0')
    sb.append(offText).append("  ")
    val hexStart = sb.length
    val b = data ?: ByteArray(0)
    for (i in 0 until bpr) {
        if (i < b.size) sb.append(String.format(Locale.US, "%02X", b[i].toInt() and 0xff)) else sb.append(if (data == null) "··" else "  ")
        sb.append(' ')
    }
    sb.append(' ')
    val asciiStart = sb.length
    for (i in b.indices) {
        val c = b[i].toInt() and 0xff
        sb.append(if (c in 32..126) c.toChar() else '.')
    }
    val builder = AnnotatedString.Builder(sb.toString())
    builder.addStyle(SpanStyle(color = offColor), 0, offText.length)
    builder.addStyle(SpanStyle(color = dim), asciiStart, sb.length)
    if (matchAt >= 0 && matchLen > 0 && matchAt < off + bpr && matchAt + matchLen > off) {
        val bg = SpanStyle(background = accent.copy(alpha = 0.45f))
        for (i in b.indices) {
            val p = off + i
            if (p >= matchAt && p < matchAt + matchLen) {
                builder.addStyle(bg, hexStart + i * 3, hexStart + i * 3 + 2)
                builder.addStyle(bg, asciiStart + i, asciiStart + i + 1)
            }
        }
    }
    return builder.toAnnotatedString()
}
