package com.cdgapp.plexoh.data.engines

import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.engines.ytdlp.YoutubeDLMediaEngine
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.model.DownloadProgress
import com.cdgapp.plexoh.domain.model.DownloadStatus
import com.cdgapp.plexoh.domain.model.EngineStatus
import com.cdgapp.plexoh.domain.model.MediaDownloadRequest
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.domain.model.MediaSearchPage
import com.cdgapp.plexoh.domain.model.YouTubeEnginePreference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

/**
 * Tries [NewPipeMediaEngine] first for YouTube extraction, then falls back to yt-dlp.
 * Supports automatic engine fallback on download failure and explicit [MediaDownloadRequest.engineOverride].
 */
@Singleton
class CompositeMediaExtractorEngine @Inject constructor(
    private val newPipeEngine: NewPipeMediaEngine,
    private val youtubeDlEngine: YoutubeDLMediaEngine,
    private val preferences: PlexohPreferences
) : MediaExtractorEngine {

    override val engineStatus: StateFlow<EngineStatus> = youtubeDlEngine.engineStatus

    override suspend fun extractMetadata(url: String): Result<MediaMetadata> {
        return extractMetadata(url, emptyMap())
    }

    override suspend fun extractMetadata(
        url: String,
        requestHeaders: Map<String, String>
    ): Result<MediaMetadata> {
        return if (newPipeEngine.supportsUrl(url)) {
            newPipeEngine.extractMetadata(url).recoverCatching {
                youtubeDlEngine.extractMetadata(url, requestHeaders).getOrThrow()
            }
        } else {
            youtubeDlEngine.extractMetadata(url, requestHeaders)
        }
    }

    override suspend fun search(
        query: String,
        filterAudioOnly: Boolean
    ): Result<List<MediaMetadata>> {
        return newPipeEngine.search(query, filterAudioOnly).recoverCatching {
            youtubeDlEngine.search(query, filterAudioOnly).getOrThrow()
        }
    }

    override suspend fun searchPage(
        query: String,
        filterAudioOnly: Boolean,
        pageToken: String?
    ): Result<MediaSearchPage> {
        if (pageToken != null) {
            return newPipeEngine.searchPage(query, filterAudioOnly, pageToken)
        }
        return newPipeEngine.searchPage(query, filterAudioOnly).recoverCatching {
            MediaSearchPage(youtubeDlEngine.search(query, filterAudioOnly).getOrThrow(), null)
        }
    }

    override fun downloadMedia(request: MediaDownloadRequest): Flow<DownloadProgress> = flow {
        val supportsNewPipe = newPipeEngine.supportsUrl(request.sourceUrl) && request.secondarySourceUrl.isNullOrBlank()
        val chosenEngine = request.engineOverride ?: preferences.state.value.youtubeEngine

        if (!supportsNewPipe) {
            youtubeDlEngine.downloadMedia(request).collect { emit(it) }
            return@flow
        }

        val primaryIsNewPipe = chosenEngine == YouTubeEnginePreference.NEWPIPE
        val primaryFlow = if (primaryIsNewPipe) {
            newPipeEngine.downloadMedia(request)
        } else {
            youtubeDlEngine.downloadMedia(request)
        }

        var primaryCompleted = false
        var primaryFailedMsg: String? = null

        primaryFlow
            .catch { err ->
                if (err is CancellationException) throw err
                primaryFailedMsg = err.message ?: "Error en motor primario"
            }
            .collect { progress ->
                when (progress.status) {
                    DownloadStatus.COMPLETED -> {
                        if (!progress.outputFilePath.isNullOrBlank()) {
                            primaryCompleted = true
                            emit(progress)
                        } else {
                            primaryFailedMsg = "El motor primario terminó sin archivo de salida"
                        }
                    }
                    DownloadStatus.FAILED -> {
                        primaryFailedMsg = progress.errorMessage ?: "Fallo de descarga"
                    }
                    else -> emit(progress)
                }
            }

        if (!primaryCompleted) {
            if (primaryFailedMsg == null) {
                primaryFailedMsg = "El motor primario terminó sin producir una descarga"
            }

            val fallbackEngineName = if (primaryIsNewPipe) "yt-dlp" else "NewPipe"
            emit(
                DownloadProgress(
                    downloadId = request.id,
                    title = request.title,
                    sourceUrl = request.sourceUrl,
                    category = request.selectedFormat.category,
                    resolutionOrCodec = request.selectedFormat.resolution
                        ?: request.selectedFormat.extension.uppercase(),
                    totalBytes = request.selectedFormat.estimatedSizeBytes,
                    downloadedBytes = 0L,
                    progress = 0f,
                    status = DownloadStatus.DOWNLOADING,
                    speedLabel = "Fallback automático a $fallbackEngineName..."
                )
            )
            val fallbackFlow = if (primaryIsNewPipe) {
                youtubeDlEngine.downloadMedia(request)
            } else {
                newPipeEngine.downloadMedia(request)
            }
            var fallbackCompleted = false
            var fallbackFailedMsg: String? = null

            fallbackFlow
                .catch { err ->
                    if (err is CancellationException) throw err
                    fallbackFailedMsg = err.message ?: "Error en motor alternativo"
                }
                .collect { progress ->
                    when (progress.status) {
                        DownloadStatus.COMPLETED -> {
                            if (!progress.outputFilePath.isNullOrBlank()) {
                                fallbackCompleted = true
                                emit(progress)
                            } else {
                                fallbackFailedMsg = "El motor alternativo terminó sin archivo de salida"
                            }
                        }
                        DownloadStatus.FAILED -> {
                            fallbackFailedMsg = progress.errorMessage ?: "Fallo del motor alternativo"
                        }
                        else -> emit(progress)
                    }
                }

            if (!fallbackCompleted) {
                emit(
                    DownloadProgress(
                        downloadId = request.id,
                        title = request.title,
                        sourceUrl = request.sourceUrl,
                        category = request.selectedFormat.category,
                        resolutionOrCodec = request.selectedFormat.resolution
                            ?: request.selectedFormat.extension.uppercase(),
                        totalBytes = request.selectedFormat.estimatedSizeBytes,
                        downloadedBytes = 0L,
                        progress = 0f,
                        status = DownloadStatus.FAILED,
                        errorMessage = fallbackFailedMsg ?: primaryFailedMsg
                    )
                )
            }
        }
    }

    override suspend fun updateEngine(): Result<String> = youtubeDlEngine.updateEngine()
}
