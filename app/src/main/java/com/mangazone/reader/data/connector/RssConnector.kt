package com.mangazone.reader.data.connector

import com.mangazone.reader.data.model.ChapterInfo
import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.MangaDetails
import com.mangazone.reader.data.model.MangaSummary
import com.mangazone.reader.data.model.PageResult
import com.mangazone.reader.data.model.RssSpec
import com.mangazone.reader.data.model.SourceConfig
import com.mangazone.reader.data.model.feedUrl
import com.mangazone.reader.data.model.requestHeaders
import com.mangazone.reader.data.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/** RSS / Atom parser: the feed is a series, each item a chapter, the images inside an item its pages. */
class RssConnector(override val config: SourceConfig, private val http: Http) : Connector {
    private val spec: RssSpec = config.rss ?: RssSpec()
    private val headers = config.requestHeaders()
    private val feedUrl = config.feedUrl()

    private suspend fun feed(): Document {
        val xml = http.getText(feedUrl, headers)
        val doc = Jsoup.parse(xml, feedUrl, Parser.xmlParser())
        if (doc.selectFirst("rss, feed, channel, item, entry") == null) {
            throw ConnectorException("That address didn't return an RSS or Atom feed")
        }
        return doc
    }

    override suspend fun latest(page: Int): PageResult = withContext(Dispatchers.IO) {
        if (page > 1) return@withContext PageResult(emptyList(), false)
        val doc = feed()
        PageResult(listOf(summaryOf(doc)), false)
    }

    override suspend fun search(query: String, page: Int): PageResult = withContext(Dispatchers.IO) {
        if (page > 1) return@withContext PageResult(emptyList(), false)
        val doc = feed()
        val summary = summaryOf(doc)
        val matches = summary.title.contains(query, ignoreCase = true) ||
            doc.select("item > title, entry > title").any { it.text().contains(query, ignoreCase = true) }
        PageResult(if (matches) listOf(summary) else emptyList(), false)
    }

    override suspend fun details(mangaKey: String): MangaDetails = withContext(Dispatchers.IO) {
        val doc = feed()
        val items = doc.select("item, entry")
        val chapters = items.mapIndexed { index, item ->
            val title = item.selectFirst("title")?.text()?.trim().orEmpty().ifBlank { "Item ${items.size - index}" }
            val date = Dates.parse(item.selectFirst("pubDate, published, updated, dc|date")?.text())
            ChapterInfo(
                key = keyOf(item, index),
                title = title,
                number = parseChapterNumber(title),
                date = date,
                pages = imagesIn(item).takeIf { it.isNotEmpty() },
            )
        }.distinctBy { it.key }
        val channelDesc = doc.selectFirst("channel > description, feed > subtitle")?.text()
        MangaDetails(
            title = channelTitle(doc),
            coverUrl = coverOf(doc),
            synopsis = channelDesc?.let { Jsoup.parse(it).text() }?.takeIf { it.isNotBlank() },
            status = "Ongoing feed",
            webUrl = channelLink(doc) ?: config.baseUrl,
            chapters = chapters,
            oldestFirst = false,
        )
    }

    override suspend fun pages(mangaKey: String, chapterKey: String): List<String> = withContext(Dispatchers.IO) {
        // 1) the item is still in the feed and carries images
        val doc = feed()
        val items = doc.select("item, entry")
        val item = items.withIndex().firstOrNull { (i, el) -> keyOf(el, i) == chapterKey }?.value
        val fromFeed = item?.let { imagesIn(it) }.orEmpty()
        if (fromFeed.isNotEmpty()) return@withContext fromFeed
        // 2) fall back to scraping the item's own page
        if (chapterKey.startsWith("http")) {
            val html = http.getText(chapterKey, headers)
            val page = Jsoup.parse(html, chapterKey)
            val expr = parseExpr(spec.pageImage.ifBlank { "article img, main img, .entry-content img, #comic img, .comic img" })
            val urls = page.selectSafe(expr.css.ifBlank { "img" })
                .mapNotNull { it.valueOf(expr.attrs.ifEmpty { IMAGE_ATTRS }, asUrl = true) }
                .distinct()
            if (urls.isNotEmpty()) return@withContext urls
        }
        throw ConnectorException("This feed item has no images. Set a page image selector to read its web page.")
    }

    private fun channelTitle(doc: Document): String =
        doc.selectFirst("channel > title, feed > title")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: config.name

    private fun channelLink(doc: Document): String? {
        doc.selectFirst("channel > link")?.text()?.trim()?.takeIf { it.startsWith("http") }?.let { return it }
        return doc.selectFirst("feed > link[rel=alternate], feed > link[href]")?.attr("href")?.trim()?.takeIf { it.startsWith("http") }
    }

    private fun summaryOf(doc: Document) = MangaSummary(
        sourceId = config.id,
        key = feedUrl,
        title = channelTitle(doc),
        coverUrl = coverOf(doc),
    )

    private fun coverOf(doc: Document): String? {
        spec.coverUrl.trim().takeIf { it.startsWith("http") }?.let { return it }
        doc.selectFirst("channel > image > url")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.let { return resolveUrl(feedUrl, it) }
        doc.selectFirst("itunes|image")?.attr("href")?.trim()?.takeIf { it.isNotEmpty() }?.let { return resolveUrl(feedUrl, it) }
        doc.selectFirst("feed > logo, feed > icon")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.let { return resolveUrl(feedUrl, it) }
        return doc.select("item, entry").firstNotNullOfOrNull { imagesIn(it).firstOrNull() }
    }

    private fun keyOf(item: Element, index: Int): String {
        item.selectFirst("link[rel=alternate][href]")?.attr("href")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        for (l in item.select("link")) {
            val h = l.attr("href").ifBlank { l.text() }.trim()
            if (h.isNotEmpty()) return h
        }
        item.selectFirst("guid, id")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return "item-$index"
    }

    private fun imagesIn(item: Element): List<String> {
        val base = keyOf(item, 0).takeIf { it.startsWith("http") } ?: feedUrl
        val urls = mutableListOf<String>()
        val htmlParts = listOfNotNull(
            item.selectFirst("content|encoded")?.wholeText(),
            item.selectFirst("description")?.wholeText(),
            item.selectFirst("content")?.wholeText(),
            item.selectFirst("summary")?.wholeText(),
        )
        for (part in htmlParts) {
            if (!part.contains("<img", ignoreCase = true)) continue
            Jsoup.parse(part, base).select("img").forEach { img ->
                img.valueOf(IMAGE_ATTRS, asUrl = true)?.let { urls += it }
            }
        }
        item.select("enclosure").forEach { e ->
            val type = e.attr("type")
            val u = e.attr("url")
            if (type.startsWith("image") || looksLikeImage(u)) resolveUrl(base, u)?.let { urls += it }
        }
        item.select("media|content").forEach { m ->
            val u = m.attr("url")
            if (m.attr("medium") == "image" || m.attr("type").startsWith("image") || looksLikeImage(u)) {
                resolveUrl(base, u)?.let { urls += it }
            }
        }
        return urls.distinct()
    }

    private fun looksLikeImage(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif").any { path.endsWith(it) }
    }
}
