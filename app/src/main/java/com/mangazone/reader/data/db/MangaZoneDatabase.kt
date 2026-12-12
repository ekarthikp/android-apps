package com.mangazone.reader.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SourceEntity::class,
        MangaEntity::class,
        ChapterEntity::class,
        ReadingProgressEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class MangaZoneDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun mangaDao(): MangaDao
    abstract fun chapterDao(): ChapterDao
    abstract fun progressDao(): ProgressDao

    companion object {
        fun build(context: Context): MangaZoneDatabase =
            Room.databaseBuilder(context.applicationContext, MangaZoneDatabase::class.java, "mangazone.db").build()
    }
}
