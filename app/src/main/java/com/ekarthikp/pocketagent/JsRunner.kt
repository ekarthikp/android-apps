package com.ekarthikp.pocketagent

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Runs JavaScript in an invisible browser engine and returns what it printed and returned. */
object JsRunner {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun run(context: Context, code: String, timeoutMs: Long = 10_000L): String =
        withContext(Dispatchers.Main) {
            val logs = StringBuilder()
            val webView = try {
                WebView(context.applicationContext)
            } catch (e: Exception) {
                return@withContext "JavaScript cannot run: the system browser engine is not available."
            }
            try {
                webView.settings.javaScriptEnabled = true
                webView.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                        val message = consoleMessage?.message()
                        if (message != null && logs.length < 6000) logs.append(message).append('\n')
                        return true
                    }
                }
                val loaded = CompletableDeferred<Unit>()
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        loaded.complete(Unit)
                    }
                }
                webView.loadDataWithBaseURL(
                    "https://pocket-agent.local/",
                    "<!DOCTYPE html><html><body></body></html>",
                    "text/html",
                    "utf-8",
                    null,
                )
                withTimeoutOrNull(5_000L) { loaded.await() }

                val script = "(function(){try{var r=(0,eval)(" + JSONObject.quote(code) +
                    ");if(r===undefined)return '';if(typeof r==='object'){try{return JSON.stringify(r);}catch(e){}}" +
                    "return String(r);}catch(e){return 'Error: '+(e&&e.stack?e.stack:e);}})()"

                val raw = withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine<String> { cont ->
                        webView.evaluateJavascript(script) { value ->
                            if (cont.isActive) cont.resume(value ?: "")
                        }
                    }
                }
                // Give timers and promises a moment to print.
                delay(300L)

                val out = StringBuilder()
                if (logs.isNotEmpty()) out.append(logs.toString().trim()).append('\n')
                if (raw == null) {
                    out.append("Stopped: the code ran longer than ${timeoutMs / 1000} seconds.")
                } else {
                    val value = decode(raw)
                    if (value.isNotEmpty()) out.append("Result: ").append(value)
                }
                val text = out.toString().trim()
                if (text.isEmpty()) "Ran with no output. Use console.log to print values." else text
            } finally {
                try {
                    webView.stopLoading()
                    webView.destroy()
                } catch (_: Exception) {
                }
            }
        }

    /** evaluateJavascript hands back a JSON literal; turn it into plain text. */
    private fun decode(raw: String): String {
        if (raw == "null" || raw.isEmpty()) return ""
        return try {
            val value = JSONTokener(raw).nextValue()
            value?.toString() ?: ""
        } catch (_: Exception) {
            raw
        }
    }
}
