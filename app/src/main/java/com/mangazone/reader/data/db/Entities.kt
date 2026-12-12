package com.mangazone.reader.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "sources_table")
data class SourceEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "base_url") val baseUrl: String,
    /** html | json | rss */
    val mode: String,
    val enabled: Boolean,
    val lang: String,
    @ColumnInfo(name = "synced_at") val syncedAt: Long,
    /** local | backend | builtin */
    val origin: String,
    @ColumnInfo(name = "config_json") val configJson: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)

@Entity(
    tableName = "manga_table",
    foreignKeys = [
        ForeignKey(
            entity = SourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["source_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("source_id")],
)
data class MangaEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "source_id") val sourceId: String,
    /** Connector key: URL for HTML/RSS sources, id for JSON sources. */
    val url: String,
    val title: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String?,
    val synopsis: String?,
    val status: String?,
    @ColumnInfo(name = "web_url") val webUrl: String? = null,
    @ColumnInfo(name = "is_bookmarked") val isBookmarked: Boolean = false,
    @ColumnInfo(name = "bookmarked_at") val bookmarkedAt: Long = 0,
    @ColumnInfo(name = "details_fetched_at") val detailsFetchedAt: Long = 0,
    /** Per-title reader mode override; null means the app default. */
    @ColumnInfo(name = "reader_mode") val readerMode: String? = null,
)

@Entity(
    tableName = "chapters_table",
    foreignKeys = [
        ForeignKey(
            entity = MangaEntity::class,
            parentColumns = ["id"],
            childColumns = ["manga_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("manga_id")],
)
data class ChapterEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "manga_id") val mangaId: String,
    val url: String,
    @ColumnInfo(name = "chapter_num") val chapterNum: Double,
    val title: String,
    /** Reading order: larger is newer. */
    @ColumnInfo(name = "sort_key") val sortKey: Double,
    @ColumnInfo(name = "upload_date") val uploadDate: Long?,
    @ColumnInfo(name = "page_urls_json") val pageUrlsJson: String?,
    @ColumnInfo(name = "is_downloaded") val isDownloaded: Boolean = false,
    @ColumnInfo(name = "is_read") val isRead: Boolean = false,
)

@Entity(
    tableName = "reading_progress_table",
    foreignKeys = [
        ForeignKey(
            entity = MangaEntity::class,
            parentColumns = ["id"],
            childColumns = ["manga_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ReadingProgressEntity(
    @PrimaryKey @ColumnInfo(name = "manga_id") val mangaId: String,
    @ColumnInfo(name = "last_chapter_id") val lastChapterId: String,
    @ColumnInfo(name = "last_page_index") val lastPageIndex: Int,
    @ColumnInfo(name = "scroll_offset_px") val scrollOffsetPx: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

data class MangaWithSource(
    @Embedded val manga: MangaEntity,
    @ColumnInfo(name = "source_name") val sourceName: String,
)

data class HistoryItem(
    @Embedded val manga: MangaEntity,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "last_chapter_id") val lastChapterId: String,
    @ColumnInfo(name = "last_page_index") val lastPageIndex: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "chapter_title") val chapterTitle: String?,
)
