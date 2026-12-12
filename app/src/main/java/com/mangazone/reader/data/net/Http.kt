package com.mangazone.reader.data.net

import android.content.Context
import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.DEFAULT_USER_AGENT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HttpStatusException(val code: Int, val url: String) : IOException("HTTP $code from ${url.toHttpUrlOrNull()?.host ?: url}") {
    val host: String get() = url.toHttpUrlOrNull()?.host ?: url
}

/**
 * One OkHttp stack for the whole app: HTTP cache (ETag / If-None-Match handled by OkHttp),
 * a default mobile User-Agent and a small retry policy for flaky sites.
 */
class Http(context: Context) {
    val client: OkHttpClient
    val imageClient: OkHttpClient

    init {
        val dispatcher = Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 6
        }
        client = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .cache(Cache(File(context.cacheDir, "http_cache"), 20L * 1024 * 1024))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .writeTimeout(40, TimeUnit.SECONDS)
            .addInterceptor(DefaultHeadersInterceptor())
            .addInterceptor(RetryInterceptor(maxRetries = 2))
            .build()
        // Coil keeps its own disk cache, so images skip the HTTP cache.
        imageClient = client.newBuilder().cache(null).build()
    }

    suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        client.newCall(request(url, headers)).await().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            response.body?.string().orEmpty()
        }
    }

    /** Streams one image into [dir] as `<baseName>.<ext>` via a temp file. */
    suspend fun download(url: String, headers: Map<String, String>, dir: File, baseName: String): File =
        withContext(Dispatchers.IO) {
            imageClient.newCall(request(url, headers)).await().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code, url)
                val body = response.body ?: throw IOException("Empty response")
                val ext = extensionFor(body.contentType()?.subtype, url)
                val tmp = File(dir, "$baseName.tmp")
                body.byteStream().use { input -> FileOutputStream(tmp).use { output -> input.copyTo(output) } }
                if (tmp.length() == 0L) {
                    tmp.delete()
                    throw IOException("Empty image")
                }
                val out = File(dir, "$baseName.$ext")
                if (out.exists()) out.delete()
                if (!tmp.renameTo(out)) throw IOException("Couldn't save page")
                out
            }
        }

    private fun request(url: String, headers: Map<String, String>): Request {
        val builder = try {
            Request.Builder().url(url)
        } catch (e: IllegalArgumentException) {
            throw ConnectorException("Not a valid URL: $url")
        }
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    private fun extensionFor(subtype: String?, url: String): String {
        when (subtype?.lowercase()) {
            "jpeg", "jpg", "pjpeg" -> return "jpg"
            "png" -> return "png"
            "webp" -> return "webp"
            "gif" -> return "gif"
            "avif" -> return "avif"
            "bmp" -> return "bmp"
        }
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase()
        return if (ext in setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp")) ext else "img"
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

private class DefaultHeadersInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val builder = request.newBuilder()
        if (request.header("User-Agent") == null) builder.header("User-Agent", DEFAULT_USER_AGENT)
        if (request.header("Accept-Language") == null) builder.header("Accept-Language", "en-US,en;q=0.9")
        return chain.proceed(builder.build())
    }
}

private class RetryInterceptor(private val maxRetries: Int) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var attempt = 0
        while (true) {
            try {
                val response = chain.proceed(chain.request())
                val retryable = response.code in 500..599 && response.code != 501
                if (retryable && attempt < maxRetries && !chain.call().isCanceled()) {
                    response.close()
                    attempt++
                    Thread.sleep(500L * attempt)
                    continue
                }
                return response
            } catch (e: IOException) {
                if (chain.call().isCanceled() || attempt >= maxRetries || e is HttpStatusException) throw e
                attempt++
                Thread.sleep(500L * attempt)
            }
        }
    }
}

/** Turns network and parsing failures into a sentence a reader can act on. */
fun Throwable.friendlyMessage(): String = when (this) {
    is HttpStatusException -> when (code) {
        401, 403 -> "HTTP $code from $host: the site refused the request. It may need a Referer or cookies, or it blocks apps."
        404 -> "HTTP 404 from $host: page not found. Check the URL template."
        429 -> "HTTP 429 from $host: too many requests. Wait a moment and retry."
        in 500..599 -> "HTTP $code from $host: the site is having problems right now."
        else -> "HTTP $code from $host"
    }
    is UnknownHostException -> "Can't reach ${message ?: "the server"}. Check the address and your connection."
    is SocketTimeoutException -> "The site took too long to respond."
    is SSLException -> "Secure connection failed (${message ?: "TLS error"})."
    is ConnectException -> "Connection refused. Is the server running?"
    is SerializationException -> "The response isn't valid JSON."
    is ConnectorException -> message ?: "Source error"
    is IllegalArgumentException -> message ?: "Invalid input"
    else -> message ?: javaClass.simpleName
}
