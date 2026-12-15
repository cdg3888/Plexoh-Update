package com.cdgapp.plexoh.ui.screens.sniffer

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.data.local.HeaderJsonCodec
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.sniffer.RealStreamSnifferEngine
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import com.cdgapp.plexoh.domain.model.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SnifferUiState(
    val previewStream: DetectedStream? = null,
    val qualityTargetStream: DetectedStream? = null,
    val pendingPlaylistStreams: List<DetectedStream> = emptyList(),
    val showPlaylistDialog: Boolean = false,
    val showFilterSheet: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val feedbackMessage: String? = null
)

@HiltViewModel
class SnifferViewModel @Inject constructor(
    private val streamSnifferEngine: StreamSnifferEngine,
    private val libraryRepository: LibraryRepository,
    private val preferences: PlexohPreferences,
    private val watchLaterDao: WatchLaterDao
) : ViewModel() {

    val filterConfig: StateFlow<SnifferFilterConfig> = preferences.state
        .map { it.snifferFilter }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SnifferFilterConfig())

    /**
     * Fuente de datos principal refactorizada: 
     * Filtra y agrupa los flujos para evitar duplicados en la UI.
     */
    val groupedStreams: StateFlow<List<SnifferResourceGroup>> = combine(
        streamSnifferEngine.detectedStreams,
        filterConfig
    ) { streams, filter ->
        val filtered = RealStreamSnifferEngine.filterStreams(streams, filter)
        groupAndSanitizeStreams(filtered)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val playlistNames: StateFlow<List<String>> = watchLaterDao.observePlaylistNames()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(SnifferUiState())
    val uiState: StateFlow<SnifferUiState> = _uiState.asStateFlow()

    private fun groupAndSanitizeStreams(streams: List<DetectedStream>): List<SnifferResourceGroup> {
        if (streams.isEmpty()) return emptyList()
        return filterVisibleStreams(streams)
            .groupBy { stream ->
                val baseTitle = stream.title.substringBeforeLast(" (").substringBeforeLast(" - ").trim()
                val baseUrl = stream.url.substringBefore("?")
                "$baseTitle|$baseUrl|${stream.protocol}"
            }
            .map { (key, variants) ->
                val sorted = variants.sortedByDescending { 
                    it.resolutionHint?.filter { c -> c.isDigit() }?.toIntOrNull() ?: 0 
                }
                val best = sorted.first()
                SnifferResourceGroup(
                    id = best.id,
                    mainTitle = best.title.substringBeforeLast(" (").trim(),
                    bestResolution = best.resolutionHint ?: "Auto",
                    protocol = best.protocol,
                    variants = sorted,
                    primaryUrl = best.url,
                    thumbnailUrl = sorted.firstNotNullOfOrNull { it.thumbnailUrl },
                    durationSeconds = sorted.firstNotNullOfOrNull { it.durationSeconds },
                    isAudioOnly = sorted.all { it.isAudioOnly },
                    detectedAtMillis = best.detectedAtMillis
                )
            }
            .sortedByDescending { it.detectedAtMillis }
            .distinctBy { it.id }
    }

    internal companion object {
        fun filterVisibleStreams(streams: List<DetectedStream>): List<DetectedStream> =
            streams.filter { stream ->
                stream.isPageSource ||
                    stream.isYouTubeShort ||
                    stream.isImage ||
                    stream.durationSeconds == null ||
                    stream.durationSeconds > 2L
            }
    }

    fun downloadBestVariant(group: SnifferResourceGroup) {
        val best = group.variants.first()
        val option = best.videoOptions.firstOrNull() ?: best.audioOptions.firstOrNull() ?: return
        downloadStream(best, option)
    }

    fun toggleFilterSheet(visible: Boolean) {
        _uiState.update { it.copy(showFilterSheet = visible) }
    }

    fun setMediaTypeFilter(type: SnifferMediaTypeFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(mediaType = type))
    }

    fun setAudioFormatFilter(format: SnifferAudioFormatFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(audioFormat = format))
    }

    fun setMinQualityFilter(quality: SnifferQualityFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(minQuality = quality))
    }

    fun setMinDurationFilter(duration: SnifferDurationFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(minDuration = duration))
    }

    fun setHideAudioOnlyHls(hide: Boolean) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(hideAudioOnlyHls = hide))
    }

    fun toggleSelection(streamId: String) {
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            if (!next.add(streamId)) next.remove(streamId)
            state.copy(selectedIds = next)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    fun toggleSelectAll(visibleGroups: List<SnifferResourceGroup>) {
        val visibleIds = visibleGroups.map { it.id }.toSet()
        _uiState.update { state ->
            val allSelected = visibleIds.isNotEmpty() && state.selectedIds.containsAll(visibleIds)
            state.copy(selectedIds = if (allSelected) emptySet() else visibleIds)
        }
    }

    fun openPreview(stream: DetectedStream) {
        _uiState.update { it.copy(previewStream = stream) }
    }

    fun closePreview() {
        _uiState.update { it.copy(previewStream = null) }
    }

    fun openDownloadSheet(stream: DetectedStream) {
        if (stream.videoOptions.size > 1 || (stream.videoOptions.isNotEmpty() && stream.audioOptions.isNotEmpty())) {
            _uiState.update { it.copy(qualityTargetStream = stream) }
            return
        }
        val option = stream.videoOptions.firstOrNull() ?: stream.audioOptions.firstOrNull()
        if (option == null) {
            _uiState.update { it.copy(feedbackMessage = "No hay una resolución disponible") }
            return
        }
        downloadStream(stream, option)
    }

    fun closeDownloadSheet() {
        _uiState.update { it.copy(qualityTargetStream = null) }
    }

    fun downloadStream(stream: DetectedStream, option: MediaFormatOption) {
        libraryRepository.enqueueDownload(
            sourceUrl = stream.preferredDownloadUrl ?: stream.url,
            title = stream.title,
            format = option,
            isBatch = false,
            headers = stream.headers,
            secondarySourceUrl = stream.pairedAudioUrl
        )
        _uiState.update {
            it.copy(
                qualityTargetStream = null,
                feedbackMessage = "Descarga iniciada: ${stream.title} (${option.label})"
            )
        }
    }

    fun downloadSelectedGroups() {
        val selectedIds = _uiState.value.selectedIds
        val targets = groupedStreams.value.filter { it.id in selectedIds }
        
        targets.forEach { group ->
            val best = group.variants.first()
            val option = best.videoOptions.firstOrNull() ?: best.audioOptions.firstOrNull()
            if (option != null) {
                libraryRepository.enqueueDownload(
                    sourceUrl = best.preferredDownloadUrl ?: best.url,
                    title = best.title,
                    format = option,
                    isBatch = targets.size > 1,
                    headers = best.headers,
                    secondarySourceUrl = best.pairedAudioUrl
                )
            }
        }
        _uiState.update {
            it.copy(
                selectedIds = emptySet(),
                feedbackMessage = "${targets.size} recurso(s) encolado(s)"
            )
        }
    }

    fun openPlaylistDialogForSelected() {
        val selectedIds = _uiState.value.selectedIds
        val targets = groupedStreams.value.filter { it.id in selectedIds }.flatMap { it.variants.take(1) }
        if (targets.isEmpty()) return
        _uiState.update { it.copy(pendingPlaylistStreams = targets, showPlaylistDialog = true) }
    }

    fun openPlaylistDialogForSingle(stream: DetectedStream) {
        _uiState.update { it.copy(pendingPlaylistStreams = listOf(stream), showPlaylistDialog = true) }
    }

    fun dismissPlaylistDialog() {
        _uiState.update { it.copy(pendingPlaylistStreams = emptyList(), showPlaylistDialog = false) }
    }

    fun savePendingToWatchLater(playlistName: String = "Ver Después") {
        val targets = _uiState.value.pendingPlaylistStreams
        if (targets.isEmpty()) return
        val cleanPlaylist = playlistName.trim().ifBlank { "Ver Después" }
        viewModelScope.launch {
            val entities = targets.map { stream ->
                WatchLaterEntity(
                    id = UUID.randomUUID().toString(),
                    title = stream.title,
                    streamUrl = stream.preferredDownloadUrl ?: stream.url,
                    pageUrl = stream.headers["Referer"] ?: stream.url,
                    headersJson = HeaderJsonCodec.encode(stream.headers),
                    protocol = if (stream.isYouTubeShort) "YouTube Shorts" else stream.protocol.displayBadge,
                    resolution = stream.resolutionHint ?: stream.videoOptions.firstOrNull()?.resolution,
                    playlistName = cleanPlaylist,
                    platform = SocialUrlNormalizer.detectPlatform(stream.preferredDownloadUrl ?: stream.url),
                    durationSeconds = stream.durationSeconds ?: 0L
                )
            }
            watchLaterDao.upsertAll(entities)
            _uiState.update {
                it.copy(
                    selectedIds = emptySet(),
                    pendingPlaylistStreams = emptyList(),
                    showPlaylistDialog = false,
                    feedbackMessage = "${entities.size} recurso(s) guardado(s) en $cleanPlaylist"
                )
            }
        }
    }

    fun exportSelectedToUri(context: Context, uri: Uri, asM3u8: Boolean) {
        val selectedIds = _uiState.value.selectedIds
        val targets = groupedStreams.value.filter { it.id in selectedIds }.flatMap { it.variants.take(1) }
        if (targets.isEmpty()) {
            _uiState.update { it.copy(feedbackMessage = "No hay enlaces seleccionados") }
            return
        }
        viewModelScope.launch {
            val content = if (asM3u8) {
                buildString {
                    appendLine("#EXTM3U")
                    targets.forEach { stream ->
                        appendLine("#EXTINF:-1,${stream.title}")
                        appendLine(stream.url)
                    }
                }
            } else {
                targets.joinToString("\n") { it.url }
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
                }.isSuccess
            }
            _uiState.update {
                it.copy(
                    selectedIds = emptySet(),
                    feedbackMessage = if (ok) "Exportado correctamente" else "Error al exportar"
                )
            }
        }
    }

    fun clearStreams() {
        streamSnifferEngine.clearDetectedStreams()
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    fun notifyCopied() {
        _uiState.update { it.copy(feedbackMessage = "Enlace copiado") }
    }

    fun notifyMessage(msg: String) {
        _uiState.update { it.copy(feedbackMessage = msg) }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}
