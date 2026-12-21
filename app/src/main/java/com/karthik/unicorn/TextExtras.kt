package com.karthik.unicorn

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Reads text aloud with the phone's own voice. Works offline. Main thread only. */
class TextReader(private val ctx: Context) {
    var on: Boolean by mutableStateOf(false)
        private set
    /** The sentence being read. */
    var now: String by mutableStateOf("")
        private set
    /** Which of the texts handed to [start] is being read, or -1. */
    var at: Int by mutableStateOf(-1)
        private set
    private var tts: TextToSpeech? = null
    private var parts: List<String> = emptyList()
    private var owner: List<Int> = emptyList()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun start(text: String) = start(listOf(text), 0)

    /** Reads these one after the other, beginning with number `from`. */
    fun start(texts: List<String>, from: Int) {
        val p = ArrayList<String>()
        val o = ArrayList<Int>()
        var used = 0
        for (i in from.coerceAtLeast(0) until texts.size) {
            if (used > 400_000) break
            for (s in split(texts[i])) { p.add(s); o.add(i) }
            used += texts[i].length
        }
        parts = p
        owner = o
        if (parts.isEmpty()) { toast(ctx, "There is nothing to read"); return }
        on = true
        now = ""
        val t = tts
        if (t != null) { speak(t); return }
        tts = TextToSpeech(ctx) { status ->
            main.post {
                val e = tts
                if (status == TextToSpeech.SUCCESS && e != null && on) {
                    try { e.language = Locale.getDefault() } catch (x: Throwable) { }
                    e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) { main.post { val k = id?.toIntOrNull() ?: -1; if (on) { now = parts.getOrNull(k)?.trim()?.take(120) ?: ""; at = owner.getOrElse(k) { -1 } } } }
                        override fun onDone(id: String?) { main.post { if (id == (parts.size - 1).toString()) stop() } }
                        @Deprecated("Android still calls it") override fun onError(id: String?) { main.post { stop() } }
                    })
                    speak(e)
                } else if (status != TextToSpeech.SUCCESS) {
                    on = false
                    toast(ctx, "This phone has no reading voice set up")
                }
            }
        }
    }

    private fun speak(t: TextToSpeech) {
        parts.forEachIndexed { i, p -> t.speak(p, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), i.toString()) }
    }

    fun stop() {
        on = false
        now = ""
        at = -1
        try { tts?.stop() } catch (t: Throwable) { }
    }

    fun close() {
        stop()
        try { tts?.shutdown() } catch (t: Throwable) { }
        tts = null
    }

    companion object {
        /** Sentences, none longer than the engine accepts. At most 400,000 characters. */
        internal fun split(text: String): List<String> {
            val out = ArrayList<String>()
            for (para in text.take(400_000).split('\n')) {
                if (para.none { it.isLetterOrDigit() }) continue
                var rest = para.trim().replace(Regex("^(#{1,6}|[-*+•]|>)\\s+(\\[[ xX]]\\s+)?"), "").replace(Regex("[*_`~]{1,3}"), "")
                while (rest.isNotEmpty()) {
                    val stop = Regex("[.!?…](?=\\s)").find(rest)?.range?.last?.plus(1) ?: rest.length
                    var cut = minOf(stop, rest.length)
                    if (cut > 600) { val sp = rest.lastIndexOf(' ', 600); cut = if (sp > 100) sp else 600 }
                    out.add(rest.substring(0, cut))
                    rest = rest.substring(cut).trimStart()
                }
            }
            return out
        }
    }
}

/** Android's print dialog, which can also save as PDF. Markdown is laid out; other text keeps its line breaks. */
object PrintText {
    // The page has to stay alive until the print dialog has read it.
    private var page: WebView? = null

    fun print(a: ComponentActivity, title: String, text: String) {
        val ext = extOf(title)
        val body = if (ext == "md" || ext == "markdown") Markdown.toHtml(text)
        else "<pre" + (if (isProse(title)) " class=p" else "") + ">" + Markdown.escape(text) + "</pre>"
        val html = "<html><head><meta charset=utf-8><style>body{font:11pt/1.5 sans-serif;color:#000}pre{font:9.5pt/1.45 monospace;white-space:pre-wrap;overflow-wrap:anywhere;margin:0}pre.p{font:11pt/1.55 sans-serif}" +
            "h1{font-size:20pt}h2{font-size:15pt}h3{font-size:12.5pt}table{border-collapse:collapse}td,th{border:1px solid #bbb;padding:4px 8px}code{font-family:monospace}blockquote{margin-left:0;padding-left:12px;border-left:3px solid #bbb}img{max-width:100%}</style></head><body>" + body + "</body></html>"
        try {
            val w = WebView(a)
            page = w
            w.settings.javaScriptEnabled = false
            w.settings.blockNetworkLoads = true
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    try {
                        val pm = a.getSystemService(Context.PRINT_SERVICE) as PrintManager
                        val name = title.substringBeforeLast('.', title)
                        pm.print(name, view.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
                    } catch (t: Throwable) { toast(a, "Printing isn't available on this phone") }
                    page = null
                }
            }
            w.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        } catch (t: Throwable) { toast(a, "Printing isn't available on this phone") }
    }
}

/** Hands plain text to another app's share sheet. */
internal fun shareText(ctx: Context, text: String): Boolean = try {
    val i = Intent(Intent.ACTION_SEND)
    i.type = "text/plain"
    i.putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (t: Throwable) { false }
