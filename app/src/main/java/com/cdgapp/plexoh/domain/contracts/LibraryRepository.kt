package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.BulkBatchMediaType
import com.cdgapp.plexoh.domain.model.BulkBatchSummary
import com.cdgapp.plexoh.domain.model.BulkEnqueueResult
import com.cdgapp.plexoh.domain.model.BulkQualityOption
import com.cdgapp.plexoh.domain.model.DownloadProgress
import com.cdgapp.plexoh.domain.model.DuplicateMediaMatch
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.StorageSyncResult
import com.cdgapp.plexoh.domain.model.ThumbnailRegenerationResult
import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for coordinating persistent downloads, pauses/retries, bulk batches, and library items.
 */
interface LibraryRepository {
    val activeDownloads: StateFlow<List<DownloadProgress>>
    val completedItems: StateFlow<List<LibraryItem>>
    val bulkBatches: StateFlow<List<BulkBatchSummary>>
    val needsDownloadsFolderAccess: StateFlow<Boolean>

    fun enqueueDownload(
        sourceUrl: String,
        title: String,
        format: MediaFormatOption,
        isBatch: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        secondarySourceUrl: String? = null,
        thumbnailUrl: String? = null
    )

    suspend fun saveLocalDownloadBytes(
        bytes: ByteArray,
        fileName: String,
        mimeType: String? = null,
        sourceUrl: String = ""
    ): Result<LibraryItem>

    suspend fun enqueueBulkBatch(
        folderName: String,
        rawUrls: List<String>,
        quality: BulkQualityOption,
        mediaType: BulkBatchMediaType = BulkBatchMediaType.VIDEO,
        audioFormat: AudioQualityFormat = AudioQualityFormat.MP3,
        itemTitles: Map<String, String> = emptyMap(),
        itemThumbnails: Map<String, String?> = emptyMap()
    ): BulkEnqueueResult

    suspend fun findAlreadyDownloadedUrls(urls: List<String>): Set<String>
    suspend fun findExistingDownloadOrQueueMatch(rawUrl: String): DuplicateMediaMatch?

    fun retryBatchFailed(batchId: String)
    fun pauseDownload(downloadId: String)
    fun retryDownload(downloadId: String)
    fun retryDownloadWithAlternateEngine(downloadId: String)
    fun cancelDownload(downloadId: String)
    suspend fun deleteCompletedItems(itemIds: List<String>): Int
    suspend fun verifyAndSyncLocalStorage(pruneMissing: Boolean = false): StorageSyncResult
    suspend fun scanAndImportDownloadsFolder(treeUriString: String? = null): StorageSyncResult
    suspend fun regenerateThumbnails(onlyMissingOrBlack: Boolean = true): ThumbnailRegenerationResult
}
