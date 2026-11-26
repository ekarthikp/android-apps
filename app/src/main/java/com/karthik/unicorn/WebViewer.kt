@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val WEB_MAX_BYTES = 8 * 1024 * 1024

private fun cssColor(c: Color): String = String.format(Locale.US, "#%06X", 0xFFFFFF and c.toArgb())

private class PageColors(val bg: String, val fg: String, val muted: String, val code: String, val border: String, val link: String)

private const val CSP = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src file: data:; style-src 'unsafe-inline'; media-src file:\">"

private fun markdownPage(title: String, body: String, c: PageColors, dark: Boolean): String = """
<!DOCTYPE html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
$CSP
<meta name="color-scheme" content="${if (dark) "dark" else "light"}">
<title>${Markdown.escape(title)}</title>
<style>
html { -webkit-text-size-adjust: 100%; }
body { background: ${c.bg}; color: ${c.fg}; font-family: sans-serif; line-height: 1.6; margin: 0; padding: 16px; word-wrap: break-word; overflow-wrap: anywhere; }
a { color: ${c.link}; }
h1, h2 { border-bottom: 1px solid ${c.border}; padding-bottom: .25em; }
h1, h2, h3, h4, h5, h6 { line-height: 1.25; margin: 1.2em 0 .5em; }
p, ul, ol, blockquote, pre, table { margin: 0 0 1em; }
code { font-family: monospace; background: ${c.code}; padding: .15em .35em; border-radius: 4px; font-size: .9em; }
pre { background: ${c.code}; padding: 12px; border-radius: 8px; overflow-x: auto; }
pre code { background: none; padding: 0; font-size: .85em; }
blockquote { border-left: 4px solid ${c.link}; margin-left: 0; padding: 0 0 0 12px; color: ${c.muted}; }
img { max-width: 100%; height: auto; }
hr { border: none; border-top: 1px solid ${c.border}; margin: 1.5em 0; }
table { border-collapse: collapse; display: block; overflow-x: auto; }
th, td { border: 1px solid ${c.border}; padding: 6px 12px; }
th { background: ${c.code}; }
li.task { list-style: none; }
li.task input { margin: 0 .4em 0 -1.3em; }
.img-blocked { color: ${c.muted}; font-style: italic; }
</style></head>
<body>
$body
</body></html>
""".trimIndent()

private fun sourcePage(text: String, c: PageColors): String = """
<!DOCTYPE html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
$CSP
<style>
body { background: ${c.bg}; color: ${c.fg}; margin: 0; padding: 12px; }
pre { font-family: monospace; font-size: 13px; white-space: pre-wrap; word-wrap: break-word; margin: 0; }
</style></head>
<body><pre>${Markdown.escape(text)}</pre></body></html>
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewerScreen(path: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val extra = LocalExtra.current
    val scheme = MaterialTheme.colorScheme
    val colors = PageColors(
        bg = cssColor(scheme.background), fg = cssColor(scheme.onBackground), muted = cssColor(scheme.onSurfaceVariant),
        code = cssColor(scheme.surfaceContainerHigh), border = cssColor(scheme.outlineVariant), link = cssColor(extra.accent),
    )
    val ext = extOf(path)
    val isMarkdown = ext == "md" || ext == "markdown"

    var js by remember { mutableStateOf(false) }
    var showSource by remember { mutableStateOf(false) }
    var textZoom by remember { mutableIntStateOf(100) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matchInfo by remember { mutableStateOf("") }

    val needsText = isMarkdown || showSource
    val text by produceState<String?>(initialValue = null, path, needsText) {
        if (needsText && value == null) value = withContext(Dispatchers.IO) { Fs.readText(path, WEB_MAX_BYTES) } ?: ""
    }
    val markdownHtml by produceState<String?>(initialValue = null, text, isMarkdown) {
        val t = text
        value = if (isMarkdown && t != null) withContext(Dispatchers.Default) { try { Markdown.toHtml(t) } catch (e: Throwable) { "<pre>" + Markdown.escape(t) + "</pre>" } } else null
    }

    // load or reload whenever what we show changes
    LaunchedEffect(webView, showSource, js, text, markdownHtml, colors.bg, colors.link) {
        val w = webView ?: return@LaunchedEffect
        try {
            w.settings.javaScriptEnabled = js
            val dirUrl = Uri.fromFile(File(parentOf(path))).toString().trimEnd('/') + "/"
            when {
                showSource -> {
                    val t = text ?: return@LaunchedEffect
                    w.loadDataWithBaseURL(dirUrl, sourcePage(t, colors), "text/html", "utf-8", null)
                }
                isMarkdown -> {
                    val body = markdownHtml ?: return@LaunchedEffect
                    w.loadDataWithBaseURL(dirUrl, markdownPage(nameOf(path), body, colors, extra.dark), "text/html", "utf-8", null)
                }
                else -> {
                    val url = Uri.fromFile(File(path)).toString()
                    if (w.url == url) w.reload() else w.loadUrl(url)
                }
            }
        } catch (t: Throwable) {
            toast(ctx, "Can't show this page")
        }
    }
    LaunchedEffect(webView, textZoom) { webView?.settings?.textZoom = textZoom }

    DisposableEffect(Unit) {
        onDispose {
            val w = webView
            webView = null
            if (w != null) {
                try {
                    w.stopLoading()
                    w.setFindListener(null)
                    w.destroy()
                } catch (t: Throwable) { }
            }
        }
    }

    BackHandler {
        val w = webView
        when {
            finding -> { finding = false; query = ""; matchInfo = ""; w?.clearMatches() }
            w != null && !showSource && w.canGoBack() -> w.goBack()
            else -> onBack()
        }
    }

    Scaffold(topBar = {
        UnicornTopBar(nameOf(path), onBack, subtitle = if (showSource) "Source" else if (js) "JavaScript on" else null) {
            IconButton(onClick = { finding = !finding; if (!finding) { query = ""; matchInfo = ""; webView?.clearMatches() } }) {
                Icon(Icons.Default.Search, contentDescription = "Find in page")
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("JavaScript for this page") },
                        trailingIcon = { if (js) Icon(Icons.Default.Check, contentDescription = "On") },
                        onClick = { menu = false; js = !js },
                    )
                    DropdownMenuItem(
                        text = { Text(if (showSource) "View page" else "View source") },
                        onClick = { menu = false; showSource = !showSource },
                    )
                    DropdownMenuItem(
                        text = { Text("Larger text") },
                        enabled = textZoom < 300,
                        onClick = { textZoom = (textZoom + 15).coerceAtMost(300) },
                    )
                    DropdownMenuItem(
                        text = { Text("Smaller text") },
                        enabled = textZoom > 50,
                        onClick = { textZoom = (textZoom - 15).coerceAtLeast(50) },
                    )
                    if (textZoom != 100) DropdownMenuItem(text = { Text("Reset text size ($textZoom%)") }, onClick = { textZoom = 100 })
                    DropdownMenuItem(text = { Text("Open with") }, onClick = {
                        menu = false
                        if (!Opener.openWith(ctx, path)) toast(ctx, "No app can open this file")
                    })
                }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (finding) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { q ->
                                query = q
                                val w = webView
                                if (w != null) { if (q.isEmpty()) { w.clearMatches(); matchInfo = "" } else w.findAllAsync(q) }
                            },
                            singleLine = true,
                            placeholder = { Text("Find in page") },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(matchInfo, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { webView?.findNext(false) }, enabled = query.isNotEmpty()) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match")
                        }
                        IconButton(onClick = { webView?.findNext(true) }, enabled = query.isNotEmpty()) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match")
                        }
                        IconButton(onClick = { finding = false; query = ""; matchInfo = ""; webView?.clearMatches() }) {
                            Icon(Icons.Default.Close, contentDescription = "Close find")
                        }
                    }
                }
                HorizontalDivider()
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c ->
                        val w = WebView(c)
                        val s = w.settings
                        s.javaScriptEnabled = false
                        s.blockNetworkLoads = true
                        s.allowFileAccess = true
                        s.allowContentAccess = false
                        s.builtInZoomControls = true
                        s.displayZoomControls = false
                        s.loadWithOverviewMode = true
                        s.useWideViewPort = !isMarkdown
                        s.domStorageEnabled = false
                        s.setGeolocationEnabled(false)
                        s.setSafeBrowsingEnabled(false)
                        s.textZoom = textZoom
                        w.setBackgroundColor(scheme.background.toArgb())
                        w.webViewClient = OfflineWebClient(
                            onBlocked = { toast(c, "This app is offline") },
                            onLoading = { busy -> loading = busy },
                        )
                        w.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
                            if (isDoneCounting) {
                                matchInfo = if (numberOfMatches == 0) "No matches" else "${activeMatchOrdinal + 1} of $numberOfMatches"
                            }
                        }
                        webView = w
                        w
                    },
                )
                if (loading || (needsText && text == null)) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
            }
        }
    }
}

/** Refuses every navigation that is not a local file and answers web requests with nothing. */
private class OfflineWebClient(
    private val onBlocked: () -> Unit,
    private val onLoading: (Boolean) -> Unit,
) : WebViewClient() {
    private fun allowed(url: String): Boolean {
        val u = url.lowercase(Locale.ROOT)
        return u.startsWith("file://") || u.startsWith("about:") || u.startsWith("data:")
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString() ?: return true
        if (allowed(url)) return false
        onBlocked()
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val scheme = request.url?.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme == "http" || scheme == "https" || scheme == "ws" || scheme == "wss" || scheme == "ftp") {
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
        return null
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        onLoading(true)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        onLoading(false)
    }
}
