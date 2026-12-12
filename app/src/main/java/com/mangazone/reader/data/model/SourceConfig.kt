package com.mangazone.reader.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val MODE_HTML = "html"
const val MODE_JSON = "json"
const val MODE_RSS = "rss"
val SOURCE_MODES = listOf(MODE_HTML, MODE_JSON, MODE_RSS)

const val ORIGIN_LOCAL = "local"
const val ORIGIN_BACKEND = "backend"
const val ORIGIN_BUILTIN = "builtin"

const val DEFAULT_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/** Shared JSON settings: tolerant when reading, compact defaults when writing. */
object AppJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        prettyPrint = true
    }
}

/**
 * One website the connector engine can read. This is also the wire format of the backend
 * registry (GET /api/v1/sources) and of JSON import/export, so field names are snake_case.
 */
@Serializable
data class SourceConfig(
    val id: String = "",
    val name: String = "",
    @SerialName("base_url") val baseUrl: String = "",
    val mode: String = MODE_HTML,
    val lang: String = "en",
    val enabled: Boolean = true,
    val referer: String? = null,
    @SerialName("user_agent") val userAgent: String? = null,
    val html: HtmlSpec? = null,
    val json: JsonSpec? = null,
    val rss: RssSpec? = null,
)

/**
 * HTML selector parser. Every selector is CSS, optionally followed by @attribute
 * (for example `a.title@href` or `img@data-src|src`). `@text` takes the element text.
 */
@Serializable
data class HtmlSpec(
    @SerialName("latest_url") val latestUrl: String = "",
    @SerialName("search_url") val searchUrl: String = "",
    @SerialName("list_item") val listItem: String = "",
    @SerialName("list_title") val listTitle: String = "",
    @SerialName("list_url") val listUrl: String = "",
    @SerialName("list_cover") val listCover: String = "",
    @SerialName("detail_title") val detailTitle: String = "",
    @SerialName("detail_cover") val detailCover: String = "",
    @SerialName("detail_synopsis") val detailSynopsis: String = "",
    @SerialName("detail_status") val detailStatus: String = "",
    @SerialName("chapter_item") val chapterItem: String = "",
    @SerialName("chapter_title") val chapterTitle: String = "",
    @SerialName("chapter_url") val chapterUrl: String = "",
    @SerialName("chapter_date") val chapterDate: String = "",
    @SerialName("chapters_oldest_first") val chaptersOldestFirst: Boolean = false,
    @SerialName("page_image") val pageImage: String = "",
    @SerialName("page_regex") val pageRegex: String = "",
)

/**
 * JSON API adapter. Paths are dot separated (`data.items.0.title`). URL templates accept
 * {base}, {page}, {query}, {id}, {chapterId}, {value}, {$.path} (response root) and
 * {@.path} (current item). Defaults match the normalized MangaZone backend contract.
 */
@Serializable
data class JsonSpec(
    @SerialName("latest_url") val latestUrl: String = "{base}/latest?page={page}",
    @SerialName("search_url") val searchUrl: String = "{base}/search?q={query}&page={page}",
    @SerialName("list_path") val listPath: String = "results",
    @SerialName("has_more_path") val hasMorePath: String = "has_more",
    @SerialName("item_id") val itemId: String = "id",
    @SerialName("item_title") val itemTitle: String = "title",
    @SerialName("item_cover") val itemCover: String = "cover",
    @SerialName("cover_template") val coverTemplate: String = "",
    @SerialName("details_url") val detailsUrl: String = "{base}/manga/{id}",
    @SerialName("details_title") val detailsTitle: String = "title",
    @SerialName("details_cover") val detailsCover: String = "cover",
    @SerialName("details_synopsis") val detailsSynopsis: String = "synopsis",
    @SerialName("details_status") val detailsStatus: String = "status",
    @SerialName("chapters_url") val chaptersUrl: String = "",
    @SerialName("chapters_path") val chaptersPath: String = "chapters",
    @SerialName("chapter_id") val chapterId: String = "id",
    @SerialName("chapter_title") val chapterTitle: String = "title",
    @SerialName("chapter_number") val chapterNumber: String = "number",
    @SerialName("chapter_date") val chapterDate: String = "date",
    @SerialName("chapters_oldest_first") val chaptersOldestFirst: Boolean = false,
    @SerialName("pages_url") val pagesUrl: String = "{base}/chapters/{chapterId}/pages",
    @SerialName("pages_path") val pagesPath: String = "pages",
    @SerialName("page_url") val pageUrl: String = "",
    @SerialName("page_template") val pageTemplate: String = "",
)

/** RSS / Atom feed: the feed is one series, each item is a chapter, images in an item are its pages. */
@Serializable
data class RssSpec(
    @SerialName("feed_url") val feedUrl: String = "",
    @SerialName("cover_url") val coverUrl: String = "",
    @SerialName("page_image") val pageImage: String = "",
)

fun hostOf(url: String): String? = url.trim().toHttpUrlOrNull()?.host

fun SourceConfig.normalized(): SourceConfig {
    val base = baseUrl.trim().trimEnd('/')
    val m = mode.trim().lowercase().takeIf { it in SOURCE_MODES } ?: MODE_HTML
    val n = name.trim().ifBlank { hostOf(base) ?: "Source" }
    return copy(
        id = Ids.slug(id.ifBlank { n }),
        name = n,
        baseUrl = base,
        mode = m,
        lang = lang.trim().ifBlank { "en" },
        referer = referer?.trim()?.ifBlank { null },
        userAgent = userAgent?.trim()?.ifBlank { null },
        html = if (m == MODE_HTML) (html ?: HtmlSpec()) else html,
        json = if (m == MODE_JSON) (json ?: JsonSpec()) else json,
        rss = if (m == MODE_RSS) (rss ?: RssSpec()) else rss,
    )
}

fun SourceConfig.effectiveReferer(): String = referer?.takeIf { it.isNotBlank() } ?: "${baseUrl.trimEnd('/')}/"

fun SourceConfig.requestHeaders(): Map<String, String> = buildMap {
    put("Referer", effectiveReferer())
    userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
}

fun SourceConfig.feedUrl(): String = rss?.feedUrl?.trim()?.takeIf { it.isNotEmpty() } ?: baseUrl

/** Returns a message describing what is missing, or null when the source can be saved. */
fun SourceConfig.validationError(): String? {
    if (name.isBlank()) return "Give the source a name"
    if (baseUrl.isBlank()) return "Base URL is required"
    if (!(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) || hostOf(baseUrl) == null) {
        return "Base URL must start with http:// or https://"
    }
    return when (mode) {
        MODE_HTML -> when {
            html?.listItem.isNullOrBlank() -> "HTML sources need a list item selector"
            html?.chapterItem.isNullOrBlank() -> "HTML sources need a chapter item selector"
            else -> null
        }
        MODE_JSON -> when {
            json?.latestUrl.isNullOrBlank() -> "JSON sources need a latest URL"
            json?.detailsUrl.isNullOrBlank() -> "JSON sources need a details URL"
            json?.pagesUrl.isNullOrBlank() -> "JSON sources need a pages URL"
            else -> null
        }
        else -> null
    }
}

/** The source the app ships with: a public webcomic feed, so Discover has something on first launch. */
val STARTER_SOURCES = listOf(
    SourceConfig(
        id = "xkcd",
        name = "xkcd",
        baseUrl = "https://xkcd.com",
        mode = MODE_RSS,
        lang = "en",
        rss = RssSpec(feedUrl = "https://xkcd.com/rss.xml"),
    ),
)
