package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.DownloadProgress
import com.cdgapp.plexoh.domain.model.EngineStatus
import com.cdgapp.plexoh.domain.model.MediaDownloadRequest
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.domain.model.MediaSearchPage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure contract for extracting media metadata, available qualities, downloading streams,
 * searching for content, and hot-updating the underlying extractor engine binary.
 */
interface MediaExtractorEngine {
    val engineStatus: StateFlow<EngineStatus>

    suspend fun extractMetadata(url: String): Result<MediaMetadata>

    suspend fun extractMetadata(
        url: String,
        requestHeaders: Map<String, String>
    ): Result<MediaMetadata> = extractMetadata(url)

    /**
     * Searches for media content (primarily for YouTube Music functionality).
     */
    suspend fun search(query: String, filterAudioOnly: Boolean = false): Result<List<MediaMetadata>>

    suspend fun searchPage(
        query: String,
        filterAudioOnly: Boolean = false,
        pageToken: String? = null
    ): Result<MediaSearchPage> {
        if (pageToken != null) {
            return Result.failure(IllegalArgumentException("La búsqueda no admite paginación."))
        }
        return search(query, filterAudioOnly).map { MediaSearchPage(it, null) }
    }

    fun downloadMedia(request: MediaDownloadRequest): Flow<DownloadProgress>

    suspend fun updateEngine(): Result<String>
}
