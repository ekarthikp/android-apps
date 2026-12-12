package com.mangazone.reader.data.connector

import com.mangazone.reader.data.model.AppJson
import com.mangazone.reader.data.model.ChapterInfo
import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.JsonSpec
import com.mangazone.reader.data.model.MangaDetails
import com.mangazone.reader.data.model.MangaSummary
import com.mangazone.reader.data.model.PageResult
import com.mangazone.reader.data.model.SourceConfig
import com.mangazone.reader.data.model.requestHeaders
import com.mangazone.reader.data.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** JSON adapter: maps any JSON API onto manga / chapters / pages with dot paths and URL templates. */
class JsonConnector(override val config: SourceConfig, private val http: Http) : Connector {
    private val spec: JsonSpec = config.json ?: JsonSpec()
    private val headers = config.requestHeaders() + ("Accept" to "application/json")
    private val base = config.baseUrl.trimEnd('/')

    private fun vars(extra: Map<String, String> = emptyMap()): Map<String, String> =
        mapOf("base" to base) + extra

    private suspend fun getJson(url: String): JsonElement = AppJson.instance.parseToJsonElement(http.getText(url, headers))

    override suspend fun latest(page: Int): PageResult = withContext(Dispatchers.IO) {
        list(spec.latestUrl, page, "")
    }

    override suspend fun search(query: String, page: Int): PageResult = withContext(Dispatchers.IO) {
        if (spec.searchUrl.isBlank()) {
            if (page > 1) return@withContext PageResult(emptyList(), false)
            val all = list(spec.latestUrl, 1, "")
            return@withContext PageResult(all.items.filter { it.title.contains(query, ignoreCase = true) }, false)
        }
        list(spec.searchUrl, page, query)
    }

    private suspend fun list(template: String, page: Int, query: String): PageResult {
        if (template.isBlank()) throw ConnectorException("Set a listing URL for this source")
        val paged = template.contains("{page}")
        if (page > 1 && !paged) return PageResult(emptyList(), false)
        val url = Template.fill(template, vars(mapOf("page" to page.toString(), "query" to encodeQuery(query))))
        val root = getJson(url)
        val array = arrayAt(root, spec.listPath, "list path")
        val items = array.mapNotNull { item ->
            val id = item.at(spec.itemId).asText()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = item.at(spec.itemTitle).asText()?.takeIf { it.isNotBlank() } ?: id
            val rawCover = if (spec.itemCover.isBlank()) null else item.at(spec.itemCover).asText()
            val cover = if (spec.coverTemplate.isNotBlank()) {
                Template.fill(spec.coverTemplate, vars(mapOf("id" to id, "value" to rawCover.orEmpty())), root, item)
                    .takeIf { it.startsWith("http") }
            } else {
                rawCover?.let { resolveUrl(url, it) }
            }
            MangaSummary(config.id, id, title.trim(), cover)
        }.distinctBy { it.key }
        val hasMore = spec.hasMorePath.takeIf { it.isNotBlank() }?.let { root.at(it).asBool() }
            ?: (paged && items.isNotEmpty())
        return PageResult(items, hasMore && paged)
    }

    override suspend fun details(mangaKey: String): MangaDetails = withContext(Dispatchers.IO) {
        val detailsUrl = Template.fill(spec.detailsUrl, vars(mapOf("id" to mangaKey)))
        val root = getJson(detailsUrl)
        val title = root.at(spec.detailsTitle).asText()
        val rawCover = if (spec.detailsCover.isBlank()) null else root.at(spec.detailsCover).asText()
        val cover = if (spec.coverTemplate.isNotBlank() && rawCover != null) {
            Template.fill(spec.coverTemplate, vars(mapOf("id" to mangaKey, "value" to rawCover)), root, root)
                .takeIf { it.startsWith("http") }
        } else {
            rawCover?.let { resolveUrl(detailsUrl, it) }
        }
        val synopsis = if (spec.detailsSynopsis.isBlank()) null else root.at(spec.detailsSynopsis).asText()
        val status = if (spec.detailsStatus.isBlank()) null else root.at(spec.detailsStatus).asText()

        val chaptersRoot = if (spec.chaptersUrl.isBlank()) {
            root
        } else {
            getJson(Template.fill(spec.chaptersUrl, vars(mapOf("id" to mangaKey)), root))
        }
        val chapters = arrayAt(chaptersRoot, spec.chaptersPath, "chapters path").mapNotNull { c ->
            val id = c.at(spec.chapterId).asText()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val chTitle = (if (spec.chapterTitle.isBlank()) null else c.at(spec.chapterTitle).asText())
                ?.takeIf { it.isNotBlank() }
            val number = (if (spec.chapterNumber.isBlank()) null else c.at(spec.chapterNumber).asDouble())
                ?: chTitle?.let { parseChapterNumber(it) }
                ?: -1.0
            val displayTitle = chTitle ?: if (number >= 0) "Chapter ${formatNumber(number)}" else "Chapter"
            val date = if (spec.chapterDate.isBlank()) null else Dates.parse(c.at(spec.chapterDate).asText())
            ChapterInfo(id, displayTitle, number, date)
        }.distinctBy { it.key }

        MangaDetails(
            title = title?.trim(),
            coverUrl = cover,
            synopsis = synopsis?.trim(),
            status = status?.trim(),
            webUrl = null,
            chapters = chapters,
            oldestFirst = spec.chaptersOldestFirst,
        )
    }

    override suspend fun pages(mangaKey: String, chapterKey: String): List<String> = withContext(Dispatchers.IO) {
        val pagesUrl = Template.fill(spec.pagesUrl, vars(mapOf("id" to mangaKey, "chapterId" to chapterKey)))
        val root = getJson(pagesUrl)
        val urls = arrayAt(root, spec.pagesPath, "pages path").mapNotNull { item ->
            val value = if (item is JsonObject) {
                if (spec.pageUrl.isBlank()) null else item.at(spec.pageUrl).asText()
            } else {
                item.asText()
            }
            if (value.isNullOrBlank()) return@mapNotNull null
            if (spec.pageTemplate.isNotBlank()) {
                Template.fill(
                    spec.pageTemplate,
                    vars(mapOf("id" to mangaKey, "chapterId" to chapterKey, "value" to value)),
                    root,
                    item,
                ).takeIf { it.startsWith("http") }
            } else {
                resolveUrl(pagesUrl, value)
            }
        }.distinct()
        if (urls.isEmpty()) throw ConnectorException("No page URLs at “${spec.pagesPath}” in the pages response")
        urls
    }

    private fun arrayAt(root: JsonElement, path: String, label: String): JsonArray {
        val found = if (path.isBlank()) root else root.at(path)
        return found as? JsonArray
            ?: throw ConnectorException("The $label “${path.ifBlank { "(root)" }}” is not a list in the response")
    }
}

internal fun formatNumber(n: Double): String =
    if (n == Math.floor(n) && !n.isInfinite()) n.toLong().toString() else n.toString()
