package com.cdgapp.plexoh.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DownloadItemEntity::class,
        BulkBatchEntity::class,
        FavoriteSiteEntity::class,
        WatchLaterEntity::class,
        CapturedLinkEntity::class,
        BrowserTabEntity::class,
        ShieldAllowlistEntity::class,
        YouTubeHistoryEntity::class
    ],
    version = 8,
    exportSchema = false
)
abstract class PlexohDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun bulkBatchDao(): BulkBatchDao
    abstract fun favoriteSiteDao(): FavoriteSiteDao
    abstract fun watchLaterDao(): WatchLaterDao
    abstract fun capturedLinkDao(): CapturedLinkDao
    abstract fun browserTabDao(): BrowserTabDao
    abstract fun shieldAllowlistDao(): ShieldAllowlistDao
    abstract fun youtubeHistoryDao(): YouTubeHistoryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN headersJson TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS favorite_sites (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        url TEXT NOT NULL,
                        showOnHome INTEGER NOT NULL DEFAULT 1,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_favorite_sites_url ON favorite_sites(url)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS watch_later_items (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        streamUrl TEXT NOT NULL,
                        pageUrl TEXT NOT NULL,
                        headersJson TEXT,
                        protocol TEXT NOT NULL,
                        resolution TEXT,
                        playlistName TEXT NOT NULL,
                        addedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_watch_later_items_streamUrl ON watch_later_items(streamUrl)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_watch_later_items_playlistName ON watch_later_items(playlistName)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN secondarySourceUrl TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN platform TEXT NOT NULL DEFAULT 'WEB'")
                db.execSQL("ALTER TABLE download_items ADD COLUMN durationSeconds INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_items ADD COLUMN downloadedBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_items ADD COLUMN enginePreference TEXT")
                db.execSQL("ALTER TABLE download_items ADD COLUMN subtitlePath TEXT")
                db.execSQL("ALTER TABLE watch_later_items ADD COLUMN platform TEXT NOT NULL DEFAULT 'WEB'")
                db.execSQL("ALTER TABLE watch_later_items ADD COLUMN durationSeconds INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS captured_links (
                        id TEXT NOT NULL PRIMARY KEY,
                        rawUrl TEXT NOT NULL,
                        normalizedUrl TEXT NOT NULL,
                        platform TEXT NOT NULL,
                        titleHint TEXT,
                        source TEXT NOT NULL DEFAULT 'CLIPBOARD',
                        status TEXT NOT NULL DEFAULT 'PENDING',
                        capturedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_captured_links_normalizedUrl ON captured_links(normalizedUrl)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS browser_tabs (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        url TEXT NOT NULL,
                        sortOrder INTEGER NOT NULL,
                        isActive INTEGER NOT NULL DEFAULT 0,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS shield_allowlist (
                        host TEXT NOT NULL PRIMARY KEY,
                        addedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }
        
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN thumbnailPath TEXT")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE captured_links ADD COLUMN thumbnailUrl TEXT")
                db.execSQL("ALTER TABLE captured_links ADD COLUMN author TEXT")
                db.execSQL("ALTER TABLE captured_links ADD COLUMN durationSeconds INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE captured_links ADD COLUMN maxQualityLabel TEXT")
                db.execSQL("ALTER TABLE captured_links ADD COLUMN availableQualitiesJson TEXT")
                db.execSQL("ALTER TABLE captured_links ADD COLUMN analysisStatus TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("ALTER TABLE captured_links ADD COLUMN analysisError TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS youtube_history (
                        sourceUrl TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        author TEXT NOT NULL,
                        thumbnailUrl TEXT,
                        durationSeconds INTEGER NOT NULL DEFAULT 0,
                        isShort INTEGER NOT NULL DEFAULT 0,
                        positionMillis INTEGER NOT NULL DEFAULT 0,
                        watchedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_download_items_status_createdAtMillis ON download_items(status, createdAtMillis)"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN canonicalMediaKey TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_download_items_canonicalMediaKey ON download_items(canonicalMediaKey)")
                db.execSQL("ALTER TABLE captured_links ADD COLUMN canonicalMediaKey TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_captured_links_canonicalMediaKey ON captured_links(canonicalMediaKey)")
            }
        }
    }
}
