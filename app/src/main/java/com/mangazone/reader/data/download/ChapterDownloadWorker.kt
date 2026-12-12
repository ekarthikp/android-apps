package com.mangazone.reader.data.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.data.connector.Connectors
import com.mangazone.reader.data.model.requestHeaders
import com.mangazone.reader.data.net.friendlyMessage
import com.mangazone.reader.data.repo.decodePages
import com.mangazone.reader.data.repo.encodePages
import kotlinx.coroutines.CancellationException

/** Streams every page of one chapter into app-private storage, then flips is_downloaded = 1. */
class ChapterDownloadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as MangaZoneApp).container
        val db = container.db
        val mangaId = inputData.getString(Downloads.KEY_MANGA) ?: return Result.failure()
        val chapterId = inputData.getString(Downloads.KEY_CHAPTER) ?: return Result.failure()
        val manga = db.mangaDao().get(mangaId) ?: return fail("This title is no longer in the library")
        val chapter = db.chapterDao().get(chapterId) ?: return fail("This chapter no longer exists")
        val config = container.sources.config(manga.sourceId) ?: return fail("The source was removed")

        return try {
            val urls = chapter.pageUrlsJson?.let { decodePages(it) }?.takeIf { it.isNotEmpty() }
                ?: Connectors.create(config, container.http).pages(manga.url, chapter.url).also {
                    db.chapterDao().setPages(chapterId, encodePages(it))
                }
            val dir = Downloads.chapterDir(applicationContext, mangaId, chapterId)
            dir.mkdirs()
            val headers = config.requestHeaders()
            setProgress(workDataOf(Downloads.KEY_DONE to 0, Downloads.KEY_TOTAL to urls.size))
            for ((index, url) in urls.withIndex()) {
                if (isStopped) return Result.failure()
                val baseName = index.toString().padStart(4, '0')
                val existing = dir.listFiles()?.firstOrNull {
                    it.name.startsWith("$baseName.") && !it.name.endsWith(".tmp") && it.length() > 0
                }
                if (existing == null) container.http.download(url, headers, dir, baseName)
                setProgress(workDataOf(Downloads.KEY_DONE to index + 1, Downloads.KEY_TOTAL to urls.size))
            }
            db.chapterDao().setDownloaded(chapterId, true)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < 2) Result.retry() else fail(e.friendlyMessage())
        }
    }

    private fun fail(message: String): Result = Result.failure(workDataOf(Downloads.KEY_ERROR to message))
}
