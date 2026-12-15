package com.cdgapp.plexoh.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "download_items",
    indices = [
        Index(value = ["sourceUrl"]),
        Index(value = ["batchId"]),
        Index(value = ["status", "createdAtMillis"]),
        Index(value = ["canonicalMediaKey"])
    ]
)
data class DownloadItemEntity(
    @PrimaryKey val id: String,
    val sourceUrl: String,
    val title: String,
    val localFilePath: String?,
    val format: String,
    val resolution: String,
    val sizeBytes: Long,
    val category: String, // VIDEO, MUSIC, OTHER
    val status: String, // QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED
    val progress: Int, // 0-100
    val speedLabel: String? = null,
    val errorMessage: String? = null,
    val batchId: String? = null,
    val outputDirectory: String? = null,
    val headersJson: String? = null,
    val secondarySourceUrl: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val platform: String = "WEB",
    val durationSeconds: Long = 0L,
    val downloadedBytes: Long = 0L,
    val enginePreference: String? = null,
    val subtitlePath: String? = null,
    val thumbnailPath: String? = null,
    val canonicalMediaKey: String? = null
)

@Entity(tableName = "bulk_batches")
data class BulkBatchEntity(
    @PrimaryKey val id: String,
    val folderName: String,
    val quality: String, // 720p, 1080p, BEST
    val totalLinks: Int,
    val downloadedCount: Int,
    val skippedDuplicateCount: Int,
    val failedCount: Int,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "favorite_sites",
    indices = [Index(value = ["url"], unique = true)]
)
data class FavoriteSiteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val showOnHome: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "watch_later_items",
    indices = [Index(value = ["streamUrl"]), Index(value = ["playlistName"])]
)
data class WatchLaterEntity(
    @PrimaryKey val id: String,
    val title: String,
    val streamUrl: String,
    val pageUrl: String = "",
    val headersJson: String? = null,
    val protocol: String = "MP4",
    val resolution: String? = null,
    val playlistName: String = "Ver Después",
    val addedAtMillis: Long = System.currentTimeMillis(),
    val platform: String = "WEB",
    val durationSeconds: Long = 0L
)

@Entity(
    tableName = "captured_links",
    indices = [
        Index(value = ["normalizedUrl"], unique = true),
        Index(value = ["canonicalMediaKey"])
    ]
)
data class CapturedLinkEntity(
    @PrimaryKey val id: String,
    val rawUrl: String,
    val normalizedUrl: String,
    val platform: String,
    val titleHint: String? = null,
    val source: String = "CLIPBOARD", // CLIPBOARD, SHARE, SNIFFER
    val status: String = "PENDING", // PENDING, QUEUED, SAVED
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val thumbnailUrl: String? = null,
    val author: String? = null,
    val durationSeconds: Long = 0L,
    val maxQualityLabel: String? = null,
    val availableQualitiesJson: String? = null,
    val analysisStatus: String = "PENDING", // PENDING, ANALYZING, READY, FAILED
    val analysisError: String? = null,
    val canonicalMediaKey: String? = null
)

@Entity(tableName = "browser_tabs")
data class BrowserTabEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val sortOrder: Int,
    val isActive: Boolean = false,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "shield_allowlist")
data class ShieldAllowlistEntity(
    @PrimaryKey val host: String,
    val addedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "youtube_history")
data class YouTubeHistoryEntity(
    @PrimaryKey val sourceUrl: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long = 0L,
    val isShort: Boolean = false,
    val positionMillis: Long = 0L,
    val watchedAtMillis: Long = System.currentTimeMillis()
)
