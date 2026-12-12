package com.mangazone.reader.data.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.concurrent.TimeUnit

sealed interface DownloadState {
    data object Queued : DownloadState
    data class Running(val done: Int, val total: Int) : DownloadState
    data class Failed(val message: String) : DownloadState
}

/** Offline chapter queue: one unique WorkManager job per chapter, stored under filesDir/chapters/{mangaId}/{chapterId}/. */
object Downloads {
    const val TAG = "chapter-download"
    const val KEY_MANGA = "manga_id"
    const val KEY_CHAPTER = "chapter_id"
    const val KEY_DONE = "done"
    const val KEY_TOTAL = "total"
    const val KEY_ERROR = "error"

    fun root(context: Context) = File(context.filesDir, "chapters")
    fun mangaDir(context: Context, mangaId: String) = File(root(context), mangaId)
    fun chapterDir(context: Context, mangaId: String, chapterId: String) = File(mangaDir(context, mangaId), chapterId)

    private fun workName(chapterId: String) = "download-$chapterId"
    private fun chapterTag(chapterId: String) = "chapter-$chapterId"
    private fun mangaTag(mangaId: String) = "manga-$mangaId"

    fun enqueue(context: Context, mangaId: String, chapterId: String, wifiOnly: Boolean) {
        val request = OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
            .setInputData(workDataOf(KEY_MANGA to mangaId, KEY_CHAPTER to chapterId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag(mangaTag(mangaId))
            .addTag(chapterTag(chapterId))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(chapterId), ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context, chapterId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(chapterId))
    }

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
    }

    /** Download state per chapter id for one manga (finished-successfully chapters are read from the database). */
    fun observeManga(context: Context, mangaId: String): Flow<Map<String, DownloadState>> =
        WorkManager.getInstance(context).getWorkInfosByTagFlow(mangaTag(mangaId)).map { infos -> toStates(infos) }

    fun observeAll(context: Context): Flow<Map<String, DownloadState>> =
        WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG).map { infos -> toStates(infos) }

    private fun toStates(infos: List<WorkInfo>): Map<String, DownloadState> {
        val result = mutableMapOf<String, DownloadState>()
        for (info in infos) {
            val chapterId = info.tags.firstOrNull { it.startsWith("chapter-") }?.removePrefix("chapter-") ?: continue
            val state: DownloadState? = when (info.state) {
                WorkInfo.State.RUNNING -> DownloadState.Running(
                    info.progress.getInt(KEY_DONE, 0),
                    info.progress.getInt(KEY_TOTAL, 0),
                )
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> DownloadState.Queued
                WorkInfo.State.FAILED -> DownloadState.Failed(info.outputData.getString(KEY_ERROR) ?: "Download failed")
                else -> null
            }
            if (state == null) continue
            val current = result[chapterId]
            // An active job beats an old failure for the same chapter.
            if (current == null || current is DownloadState.Failed) result[chapterId] = state
        }
        return result
    }

    fun sizeBytes(context: Context): Long = root(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun localPages(context: Context, mangaId: String, chapterId: String): List<File> =
        chapterDir(context, mangaId, chapterId).listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") && it.length() > 0 }
            ?.sortedBy { it.name }
            .orEmpty()
}
