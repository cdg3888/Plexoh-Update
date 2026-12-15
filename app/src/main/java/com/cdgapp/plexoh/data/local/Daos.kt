package com.cdgapp.plexoh.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query(
        "SELECT * FROM download_items ORDER BY createdAtMillis DESC"
    )
    fun observeAllDownloads(): Flow<List<DownloadItemEntity>>

    @Query(
        "SELECT * FROM download_items WHERE status != 'COMPLETED' ORDER BY createdAtMillis DESC"
    )
    fun observeActiveDownloads(): Flow<List<DownloadItemEntity>>

    @Query(
        "SELECT * FROM download_items WHERE status = 'COMPLETED' ORDER BY createdAtMillis DESC"
    )
    fun observeCompletedDownloads(): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadItemEntity?

    @Query("SELECT * FROM download_items WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<DownloadItemEntity>

    @Query(
        "SELECT DISTINCT sourceUrl FROM download_items WHERE status IN ('COMPLETED', 'QUEUED', 'DOWNLOADING') AND sourceUrl IN (:urls)"
    )
    suspend fun findExistingOrQueuedUrls(urls: List<String>): List<String>

    @Query(
        "SELECT DISTINCT canonicalMediaKey FROM download_items WHERE status IN ('COMPLETED', 'QUEUED', 'DOWNLOADING') AND canonicalMediaKey IN (:keys)"
    )
    suspend fun findExistingOrQueuedCanonicalKeys(keys: List<String>): List<String>

    @Query(
        "SELECT * FROM download_items WHERE status IN ('COMPLETED', 'QUEUED', 'DOWNLOADING', 'PROCESSING') AND (sourceUrl = :normalizedUrl OR (:canonicalKey IS NOT NULL AND canonicalMediaKey = :canonicalKey)) LIMIT 1"
    )
    suspend fun findActiveOrCompletedMatch(normalizedUrl: String, canonicalKey: String?): DownloadItemEntity?

    @Query(
        "SELECT * FROM download_items WHERE status IN ('COMPLETED', 'QUEUED', 'DOWNLOADING', 'PROCESSING')"
    )
    suspend fun getActiveOrCompletedSnapshot(): List<DownloadItemEntity>

    @Query("SELECT * FROM download_items WHERE batchId = :batchId AND status = 'FAILED'")
    suspend fun getFailedItemsForBatch(batchId: String): List<DownloadItemEntity>

    @Query("SELECT COUNT(*) FROM download_items WHERE batchId = :batchId AND status = 'COMPLETED'")
    suspend fun countCompletedForBatch(batchId: String): Int

    @Query("SELECT COUNT(*) FROM download_items WHERE batchId = :batchId AND status = 'FAILED'")
    suspend fun countFailedForBatch(batchId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: DownloadItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<DownloadItemEntity>)

    @Query(
        "UPDATE download_items SET progress = :progress, sizeBytes = :sizeBytes, downloadedBytes = :downloadedBytes, status = :status, speedLabel = :speedLabel, errorMessage = :errorMessage WHERE id = :id"
    )
    suspend fun updateProgress(
        id: String,
        progress: Int,
        sizeBytes: Long,
        downloadedBytes: Long,
        status: String,
        speedLabel: String?,
        errorMessage: String?
    )

    @Query(
        "UPDATE download_items SET status = 'COMPLETED', progress = 100, localFilePath = :filePath, title = :title, sizeBytes = :sizeBytes, downloadedBytes = :sizeBytes, durationSeconds = :duration, thumbnailPath = :thumbnailPath, speedLabel = 'Completado', errorMessage = NULL WHERE id = :id"
    )
    suspend fun markCompleted(id: String, filePath: String, title: String, sizeBytes: Long, duration: Long, thumbnailPath: String?)

    @Query("UPDATE download_items SET status = :status, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, errorMessage: String? = null)

    @Query("UPDATE download_items SET enginePreference = :enginePreference WHERE id = :id")
    suspend fun updateEnginePreference(id: String, enginePreference: String?)

    @Query("UPDATE download_items SET subtitlePath = :subtitlePath WHERE id = :id")
    suspend fun updateSubtitlePath(id: String, subtitlePath: String?)

    @Query("UPDATE download_items SET thumbnailPath = :thumbnailPath WHERE id = :id")
    suspend fun updateThumbnailPath(id: String, thumbnailPath: String?)

    @Query("SELECT * FROM download_items WHERE status = 'COMPLETED'")
    suspend fun getCompletedDownloadsSnapshot(): List<DownloadItemEntity>

    @Query("SELECT DISTINCT sourceUrl FROM download_items WHERE status = 'COMPLETED'")
    suspend fun getAllCompletedUrls(): List<String>

    @Query("DELETE FROM download_items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM download_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface BulkBatchDao {

    @Query("SELECT * FROM bulk_batches ORDER BY createdAtMillis DESC")
    fun observeAllBatches(): Flow<List<BulkBatchEntity>>

    @Query("SELECT * FROM bulk_batches WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BulkBatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(batch: BulkBatchEntity)

    @Query(
        "UPDATE bulk_batches SET downloadedCount = :downloadedCount, failedCount = :failedCount WHERE id = :batchId"
    )
    suspend fun updateCounts(batchId: String, downloadedCount: Int, failedCount: Int)
}

@Dao
interface FavoriteSiteDao {

    @Query("SELECT * FROM favorite_sites ORDER BY createdAtMillis DESC")
    fun observeAllFavorites(): Flow<List<FavoriteSiteEntity>>

    @Query("SELECT * FROM favorite_sites WHERE showOnHome = 1 ORDER BY createdAtMillis DESC")
    fun observeHomeShortcuts(): Flow<List<FavoriteSiteEntity>>

    @Query("SELECT * FROM favorite_sites ORDER BY createdAtMillis DESC")
    suspend fun getAllFavoritesSnapshot(): List<FavoriteSiteEntity>

    @Query("SELECT * FROM favorite_sites WHERE url = :url LIMIT 1")
    suspend fun findByUrl(url: String): FavoriteSiteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(site: FavoriteSiteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sites: List<FavoriteSiteEntity>)

    @Query("DELETE FROM favorite_sites WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM favorite_sites WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}

@Dao
interface WatchLaterDao {

    @Query("SELECT * FROM watch_later_items ORDER BY addedAtMillis DESC")
    fun observeAll(): Flow<List<WatchLaterEntity>>

    @Query("SELECT DISTINCT playlistName FROM watch_later_items ORDER BY playlistName ASC")
    fun observePlaylistNames(): Flow<List<String>>

    @Query("SELECT * FROM watch_later_items ORDER BY addedAtMillis DESC")
    suspend fun getAllSnapshot(): List<WatchLaterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: WatchLaterEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<WatchLaterEntity>)

    @Query("DELETE FROM watch_later_items WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface CapturedLinkDao {

    @Query("SELECT * FROM captured_links ORDER BY capturedAtMillis DESC")
    fun observeAll(): Flow<List<CapturedLinkEntity>>

    @Query("SELECT COUNT(*) FROM captured_links WHERE status = 'PENDING'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_links WHERE status = 'PENDING'")
    suspend fun countPending(): Int

    @Query("SELECT * FROM captured_links ORDER BY capturedAtMillis DESC")
    suspend fun getAllSnapshot(): List<CapturedLinkEntity>

    @Query("SELECT * FROM captured_links WHERE normalizedUrl = :normalizedUrl LIMIT 1")
    suspend fun findByNormalizedUrl(normalizedUrl: String): CapturedLinkEntity?

    @Query(
        "SELECT * FROM captured_links WHERE normalizedUrl = :normalizedUrl OR (:canonicalKey IS NOT NULL AND canonicalMediaKey = :canonicalKey) LIMIT 1"
    )
    suspend fun findByUrlOrCanonicalKey(normalizedUrl: String, canonicalKey: String?): CapturedLinkEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(item: CapturedLinkEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CapturedLinkEntity>)

    @Query("SELECT * FROM captured_links WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CapturedLinkEntity?

    @Query("UPDATE captured_links SET status = :status WHERE id IN (:ids)")
    suspend fun updateStatusForIds(ids: List<String>, status: String)

    @Query("UPDATE captured_links SET titleHint = :title WHERE id = :id")
    suspend fun updateTitleHint(id: String, title: String)

    @Query("UPDATE captured_links SET analysisStatus = 'ANALYZING', analysisError = NULL WHERE id = :id")
    suspend fun markAnalyzing(id: String)

    @Query(
        """
        UPDATE captured_links
        SET titleHint = :title,
            thumbnailUrl = :thumbnailUrl,
            author = :author,
            durationSeconds = :durationSeconds,
            maxQualityLabel = :maxQualityLabel,
            availableQualitiesJson = :availableQualitiesJson,
            analysisStatus = 'READY',
            analysisError = NULL
        WHERE id = :id
        """
    )
    suspend fun updateAnalysisResult(
        id: String,
        title: String,
        thumbnailUrl: String?,
        author: String?,
        durationSeconds: Long,
        maxQualityLabel: String?,
        availableQualitiesJson: String?
    )

    @Query("UPDATE captured_links SET analysisStatus = 'FAILED', analysisError = :error WHERE id = :id")
    suspend fun updateAnalysisFailure(id: String, error: String?)

    @Query("DELETE FROM captured_links WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM captured_links WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM captured_links")
    suspend fun clearAll()
}

@Dao
interface BrowserTabDao {

    @Query("SELECT * FROM browser_tabs ORDER BY sortOrder ASC")
    suspend fun getAllSnapshot(): List<BrowserTabEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceAll(tabs: List<BrowserTabEntity>)

    @Query("DELETE FROM browser_tabs")
    suspend fun clearAll()

    @Transaction
    suspend fun replaceTabs(tabs: List<BrowserTabEntity>) {
        clearAll()
        if (tabs.isNotEmpty()) {
            replaceAll(tabs)
        }
    }
}

@Dao
interface ShieldAllowlistDao {

    @Query("SELECT host FROM shield_allowlist ORDER BY addedAtMillis DESC")
    fun observeHosts(): Flow<List<String>>

    @Query("SELECT host FROM shield_allowlist ORDER BY addedAtMillis DESC")
    suspend fun getAllHostsSnapshot(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertHost(item: ShieldAllowlistEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<ShieldAllowlistEntity>)

    @Query("DELETE FROM shield_allowlist WHERE host = :host")
    suspend fun deleteHost(host: String)
}

@Dao
interface YouTubeHistoryDao {

    @Query("SELECT * FROM youtube_history ORDER BY watchedAtMillis DESC LIMIT 60")
    fun observeRecentHistory(): Flow<List<YouTubeHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: YouTubeHistoryEntity)

    @Query("UPDATE youtube_history SET positionMillis = :positionMillis, watchedAtMillis = :watchedAtMillis WHERE sourceUrl = :sourceUrl")
    suspend fun updatePosition(sourceUrl: String, positionMillis: Long, watchedAtMillis: Long = System.currentTimeMillis())

    @Query("DELETE FROM youtube_history")
    suspend fun clearHistory()
}
