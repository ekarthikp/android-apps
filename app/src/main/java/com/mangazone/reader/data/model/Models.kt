package com.mangazone.reader.data.model

import java.io.File
import java.security.MessageDigest

/** A manga as it appears in a listing. [key] is the URL (HTML/RSS) or id (JSON) the connector understands. */
data class MangaSummary(
    val sourceId: String,
    val key: String,
    val title: String,
    val coverUrl: String?,
)

data class ChapterInfo(
    val key: String,
    val title: String,
    /** Display number, or -1 when the title has none. */
    val number: Double,
    val date: Long?,
    /** Some connectors (RSS) already know the page images. */
    val pages: List<String>? = null,
)

data class MangaDetails(
    val title: String?,
    val coverUrl: String?,
    val synopsis: String?,
    val status: String?,
    val webUrl: String?,
    /** Chapters in the order the source lists them. */
    val chapters: List<ChapterInfo>,
    val oldestFirst: Boolean,
)

data class PageResult(val items: List<MangaSummary>, val hasMore: Boolean)

class ConnectorException(message: String) : Exception(message)

/** A page the reader can show: a downloaded file or a remote URL. */
sealed interface PageRef {
    data class Local(val file: File) : PageRef
    data class Remote(val url: String) : PageRef
}

object Ids {
    /** Short stable hex id, safe to put in navigation routes. */
    fun of(vararg parts: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    fun manga(sourceId: String, key: String): String = of("m", sourceId, key)
    fun chapter(mangaId: String, key: String): String = of("c", mangaId, key)

    fun slug(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "source" }
}
