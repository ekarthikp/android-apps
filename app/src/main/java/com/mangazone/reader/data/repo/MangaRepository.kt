package com.mangazone.reader.data.repo

import android.content.Context
import androidx.room.withTransaction
import com.mangazone.reader.data.connector.Connector
import com.mangazone.reader.data.connector.Connectors
import com.mangazone.reader.data.db.ChapterEntity
import com.mangazone.reader.data.db.MangaEntity
import com.mangazone.reader.data.db.MangaZoneDatabase
import com.mangazone.reader.data.db.ReadingProgressEntity
import com.mangazone.reader.data.download.Downloads
import com.mangazone.reader.data.model.AppJson
import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.Ids
import com.mangazone.reader.data.model.MODE_RSS
import com.mangazone.reader.data.model.MangaSummary
import com.mangazone.reader.data.model.PageRef
import com.mangazone.reader.data.model.PageResult
import com.mangazone.reader.data.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

private val pageListSerializer = ListSerializer(String.serializer())

fun encodePages(pages: List<String>): String = AppJson.instance.encodeToString(pageListSerializer, pages)

fun decodePages(json: String): List<String>? =
    runCatching { AppJson.instance.decodeFromString(pageListSerializer, json) }.getOrNull()

class MangaRepository(
    private val context: Context,
    private val db: MangaZoneDatabase,
    private val http: Http,
    private val sources: SourceRepository,
    private val settings: SettingsRepository,
) {
    private val mangaDao = db.mangaDao()
    private val chapterDao = db.chapterDao()
    private val progressDao = db.progressDao()

    suspend fun connectorFor(sourceId: String): Connector {
        val config = sources.config(sourceId) ?: throw ConnectorException("This source was removed")
        return Connectors.create(config, http)
    }

    suspend fun browse(sourceId: String, query: String, page: Int): PageResult {
        val connector = connectorFor(sourceId)
        return if (query.isBlank()) connector.latest(page) else connector.search(query.trim(), page)
    }

    /** Makes sure a row exists for a listing item so the detail screen can open instantly. Returns the manga id. */
    suspend fun ensureManga(summary: MangaSummary): String {
        val id = Ids.manga(summary.sourceId, summary.key)
        val existing = mangaDao.get(id)
        if (existing == null) {
            mangaDao.upsert(
                MangaEntity(
                    id = id,
                    sourceId = summary.sourceId,
                    url = summary.key,
                    title = summary.title,
                    coverUrl = summary.coverUrl,
                    synopsis = null,
                    status = null,
                ),
            )
        } else if (existing.coverUrl.isNullOrBlank() && !summary.coverUrl.isNullOrBlank()) {
            mangaDao.upsert(existing.copy(coverUrl = summary.coverUrl))
        }
        return id
    }

    /** Fetches details + chapter list and merges them into Room, keeping read/download flags. */
    suspend fun refreshDetails(mangaId: String) {
        val manga = mangaDao.get(mangaId) ?: throw ConnectorException("This title is no longer in the library")
        val connector = connectorFor(manga.sourceId)
        val details = connector.details(manga.url)
        val isRss = connector.config.mode == MODE_RSS
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = mangaDao.get(mangaId) ?: manga
            mangaDao.upsert(
                current.copy(
                    title = details.title?.takeIf { it.isNotBlank() } ?: current.title,
                    coverUrl = details.coverUrl ?: current.coverUrl,
                    synopsis = details.synopsis ?: current.synopsis,
                    status = details.status ?: current.status,
                    webUrl = details.webUrl ?: current.webUrl,
                    detailsFetchedAt = now,
                ),
            )
            val existing = chapterDao.getForMangaAsc(mangaId).associateBy { it.id }
            val count = details.chapters.size
            val entities = details.chapters.mapIndexed { index, info ->
                val id = Ids.chapter(mangaId, info.key)
                val old = existing[id]
                val sortKey = when {
                    isRss -> info.date?.toDouble() ?: old?.sortKey ?: (now - index).toDouble()
                    details.oldestFirst -> (index + 1).toDouble()
                    else -> (count - index).toDouble()
                }
                ChapterEntity(
                    id = id,
                    mangaId = mangaId,
                    url = info.key,
                    chapterNum = info.number,
                    title = info.title,
                    sortKey = sortKey,
                    uploadDate = info.date ?: old?.uploadDate,
                    pageUrlsJson = info.pages?.let { encodePages(it) } ?: old?.pageUrlsJson,
                    isDownloaded = old?.isDownloaded ?: false,
                    isRead = old?.isRead ?: false,
                )
            }.distinctBy { it.id }
            chapterDao.upsertAll(entities)
            if (!isRss) {
                // HTML/JSON sources list every chapter, so anything missing was removed upstream.
                val keep = entities.map { it.id }.toHashSet()
                val stale = existing.values.filter { it.id !in keep && !it.isDownloaded }.map { it.id }
                stale.chunked(500).forEach { chapterDao.deleteByIds(it) }
            }
        }
    }

    /** Pages for the reader: downloaded files first, then cached URLs, then the source. */
    suspend fun pagesFor(manga: MangaEntity, chapter: ChapterEntity, forceRefresh: Boolean): List<PageRef> {
        if (chapter.isDownloaded && !forceRefresh) {
            val files = withContext(Dispatchers.IO) { Downloads.localPages(context, manga.id, chapter.id) }
            if (files.isNotEmpty()) return files.map { PageRef.Local(it) }
        }
        val cached = if (forceRefresh) null else chapter.pageUrlsJson?.let { decodePages(it) }?.takeIf { it.isNotEmpty() }
        val urls = cached ?: connectorFor(manga.sourceId).pages(manga.url, chapter.url).also {
            chapterDao.setPages(chapter.id, encodePages(it))
        }
        return urls.map { PageRef.Remote(it) }
    }

    suspend fun saveProgress(mangaId: String, chapterId: String, pageIndex: Int, offsetPx: Int) {
        progressDao.upsert(
            ReadingProgressEntity(
                mangaId = mangaId,
                lastChapterId = chapterId,
                lastPageIndex = pageIndex.coerceAtLeast(0),
                scrollOffsetPx = offsetPx.coerceAtLeast(0),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun setBookmarked(mangaId: String, bookmarked: Boolean) =
        mangaDao.setBookmarked(mangaId, bookmarked, if (bookmarked) System.currentTimeMillis() else 0L)

    suspend fun setRead(chapterId: String, read: Boolean) = chapterDao.setRead(chapterId, read)

    suspend fun setAllRead(mangaId: String, read: Boolean) = chapterDao.setAllRead(mangaId, read)

    suspend fun setReaderMode(mangaId: String, mode: ReaderMode?) = mangaDao.setReaderMode(mangaId, mode?.name)

    /** Where "Continue" should take the reader: the unfinished chapter, else the next unread one. */
    fun continueTarget(chaptersAsc: List<ChapterEntity>, progress: ReadingProgressEntity?): ChapterEntity? {
        if (chaptersAsc.isEmpty()) return null
        val lastIndex = progress?.let { p -> chaptersAsc.indexOfFirst { it.id == p.lastChapterId } } ?: -1
        if (lastIndex >= 0) {
            val last = chaptersAsc[lastIndex]
            if (!last.isRead) return last
            chaptersAsc.drop(lastIndex + 1).firstOrNull { !it.isRead }?.let { return it }
            return chaptersAsc.getOrNull(lastIndex + 1) ?: last
        }
        return chaptersAsc.firstOrNull { !it.isRead } ?: chaptersAsc.first()
    }

    suspend fun chaptersAsc(mangaId: String): List<ChapterEntity> = chapterDao.getForMangaAsc(mangaId)

    // ----- downloads -----

    suspend fun download(mangaId: String, chapterIds: List<String>) {
        val wifiOnly = settings.current().wifiOnlyDownloads
        chapterIds.forEach { Downloads.enqueue(context, mangaId, it, wifiOnly) }
    }

    suspend fun deleteDownload(mangaId: String, chapterId: String) {
        Downloads.cancel(context, chapterId)
        withContext(Dispatchers.IO) { Downloads.chapterDir(context, mangaId, chapterId).deleteRecursively() }
        chapterDao.setDownloaded(chapterId, false)
    }

    suspend fun deleteAllDownloads(mangaId: String) {
        chapterDao.getForMangaAsc(mangaId).filter { it.isDownloaded }.forEach { deleteDownload(mangaId, it.id) }
        withContext(Dispatchers.IO) { Downloads.mangaDir(context, mangaId).deleteRecursively() }
    }

    suspend fun deleteEveryDownload() {
        Downloads.cancelAll(context)
        withContext(Dispatchers.IO) { Downloads.root(context).deleteRecursively() }
        chapterDao.clearAllDownloaded()
    }

    suspend fun clearHistory() = progressDao.clearAll()
}
