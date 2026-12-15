package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.DetectedStream
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure contract for intercepting network requests and detecting multimedia streams
 * (.m3u8, .mpd, .mp4, .webm, .mp3).
 */
interface StreamSnifferEngine {
    val detectedStreams: StateFlow<List<DetectedStream>>

    fun inspectNetworkRequest(
        url: String,
        mimeType: String? = null,
        headers: Map<String, String> = emptyMap(),
        sourceTitle: String? = null
    ): DetectedStream?

    suspend fun scanPageStreams(pageUrl: String): Result<List<DetectedStream>>

    fun recordYouTubeShortVisit(pageUrl: String, title: String, headers: Map<String, String> = emptyMap())

    fun recordSocialPost(
        postUrl: String,
        title: String,
        author: String?,
        platform: String,
        headers: Map<String, String> = emptyMap()
    )

    fun recordPassiveMedia(
        url: String,
        mediaKind: String,
        title: String? = null,
        mimeType: String? = null,
        headers: Map<String, String> = emptyMap(),
        thumbnailUrl: String? = null,
        width: Int? = null,
        height: Int? = null,
        durationSeconds: Long? = null
    ): DetectedStream? = null

    fun attachPageThumbnail(pageUrl: String, thumbnailUrl: String) {}

    fun clearDetectedStreams(preserveYouTubeShorts: Boolean = false)
}
