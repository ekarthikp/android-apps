package com.mangazone.reader.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources_table ORDER BY sort_order, name COLLATE NOCASE")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources_table ORDER BY sort_order, name COLLATE NOCASE")
    suspend fun getAll(): List<SourceEntity>

    @Query("SELECT * FROM sources_table WHERE id = :id")
    suspend fun get(id: String): SourceEntity?

    @Query("SELECT COUNT(*) FROM sources_table")
    suspend fun count(): Int

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM sources_table")
    suspend fun maxSortOrder(): Int

    @Upsert
    suspend fun upsert(source: SourceEntity)

    @Query("UPDATE sources_table SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM sources_table WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface MangaDao {
    @Query("SELECT * FROM manga_table WHERE id = :id")
    suspend fun get(id: String): MangaEntity?

    @Query("SELECT * FROM manga_table WHERE id = :id")
    fun observe(id: String): Flow<MangaEntity?>

    @Upsert
    suspend fun upsert(manga: MangaEntity)

    @Query("UPDATE manga_table SET is_bookmarked = :bookmarked, bookmarked_at = :at WHERE id = :id")
    suspend fun setBookmarked(id: String, bookmarked: Boolean, at: Long)

    @Query("UPDATE manga_table SET reader_mode = :mode WHERE id = :id")
    suspend fun setReaderMode(id: String, mode: String?)

    @Query("SELECT id FROM manga_table WHERE source_id = :sourceId")
    suspend fun idsForSource(sourceId: String): List<String>

    @Query("DELETE FROM manga_table WHERE source_id = :sourceId")
    suspend fun deleteForSource(sourceId: String)

    @Query(
        """SELECT m.*, s.name AS source_name FROM manga_table m
           JOIN sources_table s ON s.id = m.source_id
           WHERE m.is_bookmarked = 1
           ORDER BY m.bookmarked_at DESC""",
    )
    fun observeBookmarked(): Flow<List<MangaWithSource>>

    @Query(
        """SELECT m.*, s.name AS source_name FROM manga_table m
           JOIN sources_table s ON s.id = m.source_id
           WHERE EXISTS (SELECT 1 FROM chapters_table c WHERE c.manga_id = m.id AND c.is_downloaded = 1)
           ORDER BY m.title COLLATE NOCASE""",
    )
    fun observeDownloaded(): Flow<List<MangaWithSource>>

    @Query(
        """SELECT m.*, s.name AS source_name, p.last_chapter_id, p.last_page_index, p.updated_at,
                  c.title AS chapter_title
           FROM reading_progress_table p
           JOIN manga_table m ON m.id = p.manga_id
           JOIN sources_table s ON s.id = m.source_id
           LEFT JOIN chapters_table c ON c.id = p.last_chapter_id
           ORDER BY p.updated_at DESC
           LIMIT :limit""",
    )
    fun observeHistory(limit: Int): Flow<List<HistoryItem>>
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters_table WHERE manga_id = :mangaId ORDER BY sort_key DESC")
    fun observeForManga(mangaId: String): Flow<List<ChapterEntity>>

    @Query("SELECT * FROM chapters_table WHERE manga_id = :mangaId ORDER BY sort_key ASC")
    suspend fun getForMangaAsc(mangaId: String): List<ChapterEntity>

    @Query("SELECT * FROM chapters_table WHERE id = :id")
    suspend fun get(id: String): ChapterEntity?

    @Upsert
    suspend fun upsertAll(chapters: List<ChapterEntity>)

    @Query("UPDATE chapters_table SET page_urls_json = :json WHERE id = :id")
    suspend fun setPages(id: String, json: String?)

    @Query("UPDATE chapters_table SET is_downloaded = :downloaded WHERE id = :id")
    suspend fun setDownloaded(id: String, downloaded: Boolean)

    @Query("UPDATE chapters_table SET is_read = :read WHERE id = :id")
    suspend fun setRead(id: String, read: Boolean)

    @Query("UPDATE chapters_table SET is_read = :read WHERE manga_id = :mangaId")
    suspend fun setAllRead(mangaId: String, read: Boolean)

    @Query("DELETE FROM chapters_table WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM chapters_table WHERE manga_id = :mangaId")
    suspend fun deleteForManga(mangaId: String)

    @Query("SELECT * FROM chapters_table WHERE is_downloaded = 1")
    suspend fun getAllDownloaded(): List<ChapterEntity>

    @Query("UPDATE chapters_table SET is_downloaded = 0 WHERE is_downloaded = 1")
    suspend fun clearAllDownloaded()
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM reading_progress_table WHERE manga_id = :mangaId")
    suspend fun get(mangaId: String): ReadingProgressEntity?

    @Query("SELECT * FROM reading_progress_table WHERE manga_id = :mangaId")
    fun observe(mangaId: String): Flow<ReadingProgressEntity?>

    @Upsert
    suspend fun upsert(progress: ReadingProgressEntity)

    @Query("DELETE FROM reading_progress_table WHERE manga_id = :mangaId")
    suspend fun delete(mangaId: String)

    @Query("DELETE FROM reading_progress_table")
    suspend fun clearAll()
}
