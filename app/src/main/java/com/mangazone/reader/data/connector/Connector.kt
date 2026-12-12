package com.mangazone.reader.data.connector

import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.MODE_JSON
import com.mangazone.reader.data.model.MODE_RSS
import com.mangazone.reader.data.model.MangaDetails
import com.mangazone.reader.data.model.PageResult
import com.mangazone.reader.data.model.SourceConfig
import com.mangazone.reader.data.net.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The universal connector contract: every source mode answers these four questions. */
interface Connector {
    val config: SourceConfig
    suspend fun latest(page: Int): PageResult
    suspend fun search(query: String, page: Int): PageResult
    suspend fun details(mangaKey: String): MangaDetails
    suspend fun pages(mangaKey: String, chapterKey: String): List<String>
}

object Connectors {
    fun create(config: SourceConfig, http: Http): Connector = when (config.mode) {
        MODE_JSON -> JsonConnector(config, http)
        MODE_RSS -> RssConnector(config, http)
        else -> HtmlConnector(config, http)
    }
}

internal val IMAGE_ATTRS = listOf(
    "data-src", "data-lazy-src", "data-original", "data-lazy", "data-url", "data-srcset", "srcset", "src",
)
internal val TEXT_ATTRS = listOf("text", "title", "alt")
internal val LINK_ATTRS = listOf("href")

// ---------- URL templates ----------

internal object Template {
    private val token = Regex("\\{([^{}]+)\\}")

    fun fill(
        template: String,
        vars: Map<String, String>,
        root: JsonElement? = null,
        item: JsonElement? = null,
    ): String = token.replace(template) { m ->
        val key = m.groupValues[1].trim()
        when {
            key == "$" || key.startsWith("$.") -> root?.at(key.removePrefix("$").removePrefix(".")).asText().orEmpty()
            key == "@" || key.startsWith("@.") -> item?.at(key.removePrefix("@").removePrefix(".")).asText().orEmpty()
            else -> vars[key] ?: m.value
        }
    }
}

internal fun encodeQuery(q: String): String = URLEncoder.encode(q, "UTF-8")

/** Absolute http(s) URL for [raw] relative to [base], or null for blanks and data: URIs. */
internal fun resolveUrl(base: String, raw: String): String? {
    val t = raw.trim()
    if (t.isEmpty() || t.startsWith("data:") || t.startsWith("javascript:")) return null
    if (t.startsWith("http://") || t.startsWith("https://")) return t
    if (t.startsWith("//")) return "https:$t"
    return base.toHttpUrlOrNull()?.resolve(t)?.toString()
}

// ---------- CSS selector expressions: "css@attr1|attr2" ----------

internal data class SelectorExpr(val css: String, val attrs: List<String>)

internal fun parseExpr(raw: String): SelectorExpr {
    val s = raw.trim()
    val at = s.lastIndexOf('@')
    if (at >= 0) {
        val tail = s.substring(at + 1)
        if (tail.isNotEmpty() && tail.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '|' || it == ':' }) {
            return SelectorExpr(s.substring(0, at).trim(), tail.split('|').map { it.trim() }.filter { it.isNotEmpty() })
        }
    }
    return SelectorExpr(s, emptyList())
}

internal fun Element.selectSafe(css: String): Elements = try {
    select(css)
} catch (e: Exception) {
    throw ConnectorException("Invalid CSS selector “$css”")
}

private fun Element.selectFirstSafe(css: String): Element? = try {
    selectFirst(css)
} catch (e: Exception) {
    throw ConnectorException("Invalid CSS selector “$css”")
}

/** Applies a selector expression inside this element; blank css means the element itself. */
internal fun Element.pick(expr: String, asUrl: Boolean, defaultAttrs: List<String>): String? {
    if (expr.isBlank()) return null
    val e = parseExpr(expr)
    val target = if (e.css.isEmpty()) this else selectFirstSafe(e.css) ?: return null
    return target.valueOf(e.attrs.ifEmpty { defaultAttrs }, asUrl)
}

internal fun Element.valueOf(attrs: List<String>, asUrl: Boolean): String? {
    for (a in attrs) {
        val raw = when (a.lowercase()) {
            "text" -> text()
            "own", "owntext" -> ownText()
            "html" -> html()
            else -> attr(a)
        }.trim()
        if (raw.isEmpty()) continue
        if (!asUrl) return raw
        val candidate = if (a.endsWith("srcset", ignoreCase = true)) bestFromSrcset(raw) else raw
        val abs = candidate?.let { resolveUrl(baseUri(), it) }
        if (!abs.isNullOrBlank()) return abs
    }
    return null
}

internal fun bestFromSrcset(srcset: String): String? =
    srcset.split(',').map { it.trim() }.filter { it.isNotEmpty() }.lastOrNull()?.substringBefore(' ')?.trim()

internal fun Element.meta(property: String): String? =
    selectFirst("meta[property=\"$property\"], meta[name=\"$property\"]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }

// ---------- JSON paths ----------

internal fun JsonElement.at(path: String): JsonElement? {
    val p = path.trim().removePrefix("$").removePrefix(".")
    if (p.isEmpty()) return this
    var cur: JsonElement = this
    for (seg in p.split('.')) {
        if (seg.isEmpty()) continue
        val next: JsonElement? = when (val c = cur) {
            is JsonObject -> c[seg]
            is JsonArray -> {
                val i = seg.toIntOrNull()
                if (i != null) c.getOrNull(i) else null
            }
            else -> null
        }
        cur = next ?: return null
    }
    return cur
}

internal fun JsonElement?.asText(): String? = when (this) {
    null -> null
    is JsonNull -> null
    is JsonPrimitive -> content
    else -> toString()
}

internal fun JsonElement?.asDouble(): Double? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()

internal fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.lowercase()?.let {
    when (it) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> null
    }
}

// ---------- chapter numbers and dates ----------

private val CHAPTER_RE = Regex("""(?:\b(?:chapter|chap|ch|episode|ep)\.?|#)\s*(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
private val NUMBER_RE = Regex("""\d+(?:\.\d+)?""")

internal fun parseChapterNumber(title: String): Double {
    CHAPTER_RE.find(title)?.groupValues?.get(1)?.toDoubleOrNull()?.let { return it }
    return NUMBER_RE.findAll(title).lastOrNull()?.value?.toDoubleOrNull() ?: -1.0
}

internal object Dates {
    private val patterns = listOf(
        "yyyy-MM-dd", "yyyy/MM/dd", "dd/MM/yyyy", "MM/dd/yyyy", "dd.MM.yyyy",
        "MMM d, yyyy", "MMMM d, yyyy", "MMM dd, yyyy", "MMMM dd, yyyy",
        "d MMM yyyy", "d MMMM yyyy", "dd MMM yyyy", "dd MMMM yyyy", "MMM d yyyy",
    )
    private val relativeRe = Regex("""(\d+|an?|one)\s*(second|sec|minute|min|hour|hr|day|week|month|year)s?\s*ago""")

    fun parse(input: String?): Long? {
        val s = input?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        s.toLongOrNull()?.let { n -> return if (n > 100_000_000_000L) n else n * 1000 }
        runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(s).toEpochMilli() }
        runCatching { return LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        relative(s)?.let { return it }
        val cleaned = s.replace(Regex("""(\d)(st|nd|rd|th)\b"""), "$1").replace(Regex("\\s+"), " ")
        for (p in patterns) {
            runCatching {
                return LocalDate.parse(cleaned, DateTimeFormatter.ofPattern(p, Locale.ENGLISH))
                    .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        }
        return null
    }

    private fun relative(s: String): Long? {
        val t = s.lowercase()
        val now = System.currentTimeMillis()
        if (t == "today" || t == "just now" || t == "new") return now
        if (t == "yesterday") return now - 86_400_000L
        val m = relativeRe.find(t) ?: return null
        val n = m.groupValues[1].toLongOrNull() ?: 1L
        val unit = when (m.groupValues[2]) {
            "second", "sec" -> 1_000L
            "minute", "min" -> 60_000L
            "hour", "hr" -> 3_600_000L
            "day" -> 86_400_000L
            "week" -> 604_800_000L
            "month" -> 2_592_000_000L
            else -> 31_536_000_000L
        }
        return now - n * unit
    }
}
