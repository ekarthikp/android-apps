package com.mangazone.reader.data.connector

import com.mangazone.reader.data.model.ChapterInfo
import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.HtmlSpec
import com.mangazone.reader.data.model.MangaDetails
import com.mangazone.reader.data.model.MangaSummary
import com.mangazone.reader.data.model.PageResult
import com.mangazone.reader.data.model.SourceConfig
import com.mangazone.reader.data.model.requestHeaders
import com.mangazone.reader.data.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

/** HTML selector parser: scrapes listing, detail and chapter pages with CSS selectors. */
class HtmlConnector(override val config: SourceConfig, private val http: Http) : Connector {
    private val spec: HtmlSpec = config.html ?: HtmlSpec()
    private val headers = config.requestHeaders()
    private val base = config.baseUrl.trimEnd('/')

    private fun vars(page: Int, query: String) = mapOf(
        "base" to base,
        "page" to page.toString(),
        "query" to encodeQuery(query),
    )

    override suspend fun latest(page: Int): PageResult = withContext(Dispatchers.IO) {
        val tpl = spec.latestUrl.ifBlank { base }
        val paged = tpl.contains("{page}")
        if (page > 1 && !paged) return@withContext PageResult(emptyList(), false)
        listing(Template.fill(tpl, vars(page, "")), paged)
    }

    override suspend fun search(query: String, page: Int): PageResult = withContext(Dispatchers.IO) {
        if (spec.searchUrl.isBlank()) {
            // No search endpoint: filter the first listing page locally.
            if (page > 1) return@withContext PageResult(emptyList(), false)
            val all = listing(Template.fill(spec.latestUrl.ifBlank { base }, vars(1, "")), false)
            return@withContext PageResult(all.items.filter { it.title.contains(query, ignoreCase = true) }, false)
        }
        val paged = spec.searchUrl.contains("{page}")
        if (page > 1 && !paged) return@withContext PageResult(emptyList(), false)
        listing(Template.fill(spec.searchUrl, vars(page, query)), paged)
    }

    private suspend fun listing(url: String, paged: Boolean): PageResult {
        if (spec.listItem.isBlank()) throw ConnectorException("Set a list item selector for this source")
        val doc = Jsoup.parse(http.getText(url, headers), url)
        val items = doc.selectSafe(spec.listItem).mapNotNull { el ->
            val link = el.pick(spec.listUrl.ifBlank { "a@href" }, asUrl = true, defaultAttrs = LINK_ATTRS)
                ?: return@mapNotNull null
            val title = (if (spec.listTitle.isNotBlank()) el.pick(spec.listTitle, false, TEXT_ATTRS) else null)
                ?: el.pick("a@title", false, TEXT_ATTRS)
                ?: el.pick("img@alt", false, TEXT_ATTRS)
                ?: el.text().takeIf { it.isNotBlank() }
                ?: link
            val cover = el.pick(spec.listCover.ifBlank { "img" }, asUrl = true, defaultAttrs = IMAGE_ATTRS)
            MangaSummary(config.id, link, title.trim().take(300), cover)
        }.distinctBy { it.key }
        return PageResult(items, paged && items.isNotEmpty())
    }

    override suspend fun details(mangaKey: String): MangaDetails = withContext(Dispatchers.IO) {
        if (spec.chapterItem.isBlank()) throw ConnectorException("Set a chapter item selector for this source")
        val doc = Jsoup.parse(http.getText(mangaKey, headers), mangaKey)
        val title = doc.pick(spec.detailTitle, false, TEXT_ATTRS)
            ?: doc.meta("og:title")
            ?: doc.title().takeIf { it.isNotBlank() }
        val cover = doc.pick(spec.detailCover, true, IMAGE_ATTRS)
            ?: doc.meta("og:image")?.let { resolveUrl(mangaKey, it) }
        val synopsis = doc.pick(spec.detailSynopsis, false, TEXT_ATTRS)
            ?: doc.meta("og:description")
            ?: doc.meta("description")
        val status = doc.pick(spec.detailStatus, false, TEXT_ATTRS)
        val chapters = doc.selectSafe(spec.chapterItem).mapNotNull { el ->
            val url = el.pick(spec.chapterUrl.ifBlank { "a@href" }, true, LINK_ATTRS) ?: return@mapNotNull null
            val chTitle = (if (spec.chapterTitle.isNotBlank()) el.pick(spec.chapterTitle, false, TEXT_ATTRS) else null)
                ?: el.pick("a", false, TEXT_ATTRS)
                ?: el.text()
            val date = if (spec.chapterDate.isNotBlank()) Dates.parse(el.pick(spec.chapterDate, false, TEXT_ATTRS)) else null
            val cleanTitle = chTitle.trim().ifBlank { url }
            ChapterInfo(url, cleanTitle, parseChapterNumber(cleanTitle), date)
        }.distinctBy { it.key }
        MangaDetails(
            title = title?.trim(),
            coverUrl = cover,
            synopsis = synopsis?.trim(),
            status = status?.trim(),
            webUrl = mangaKey,
            chapters = chapters,
            oldestFirst = spec.chaptersOldestFirst,
        )
    }

    override suspend fun pages(mangaKey: String, chapterKey: String): List<String> = withContext(Dispatchers.IO) {
        val html = http.getText(chapterKey, headers)
        if (spec.pageRegex.isNotBlank()) {
            val re = try {
                Regex(spec.pageRegex)
            } catch (e: Exception) {
                throw ConnectorException("Invalid page regex: ${e.message}")
            }
            val urls = re.findAll(html)
                .map { m -> (m.groups[1]?.value ?: m.value).replace("\\/", "/") }
                .mapNotNull { resolveUrl(chapterKey, it) }
                .distinct()
                .toList()
            if (urls.isNotEmpty()) return@withContext urls
        }
        val doc = Jsoup.parse(html, chapterKey)
        val expr = parseExpr(spec.pageImage.ifBlank { "img" })
        val attrs = expr.attrs.ifEmpty { IMAGE_ATTRS }
        val urls = doc.selectSafe(expr.css.ifBlank { "img" })
            .mapNotNull { it.valueOf(attrs, asUrl = true) }
            .distinct()
        if (urls.isEmpty()) {
            throw ConnectorException("No page images matched “${spec.pageImage.ifBlank { "img" }}” on the chapter page")
        }
        urls
    }
}
