package com.cdgapp.plexoh.ui.screens.capture

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.capture.CaptureQueueRepository
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.model.BulkQualityOption
import com.cdgapp.plexoh.domain.model.CapturedLinkItem
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CaptureQueueUiState(
    val selectedIds: Set<String> = emptySet(),
    val showPlaylistDialog: Boolean = false,
    val feedbackMessage: String? = null,
    val isSmartProcessing: Boolean = false
)

@HiltViewModel
class CaptureQueueViewModel @Inject constructor(
    private val captureQueueRepository: CaptureQueueRepository,
    private val preferences: PlexohPreferences,
    watchLaterDao: WatchLaterDao
) : ViewModel() {

    val items: StateFlow<List<CapturedLinkItem>> = captureQueueRepository.items
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingCount: StateFlow<Int> = captureQueueRepository.pendingCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val captureModeEnabled: StateFlow<Boolean> = preferences.state
        .map { it.captureModeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val defaultVideoQualityLabel: StateFlow<String> = preferences.state
        .map { pref ->
            if (pref.defaultBulkQuality == BulkQualityOption.BEST) "Máx. MP4" else "${pref.defaultBulkQuality.tag} MP4"
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "Máx. MP4")

    val playlistNames: StateFlow<List<String>> = watchLaterDao.observePlaylistNames()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(CaptureQueueUiState())
    val uiState: StateFlow<CaptureQueueUiState> = _uiState.asStateFlow()

    fun setCaptureModeEnabled(enabled: Boolean) {
        preferences.setCaptureModeEnabled(enabled)
    }

    fun reanalyzeItem(id: String) {
        captureQueueRepository.reanalyzeItem(id)
    }

    fun downloadSingleItem(
        item: CapturedLinkItem,
        audioOnly: Boolean,
        selectedFormat: MediaFormatOption? = null
    ) {
        viewModelScope.launch {
            val ok = captureQueueRepository.enqueueSingleItem(item.id, audioOnly, selectedFormat)
            if (ok) {
                val label = selectedFormat?.label ?: if (audioOnly) "Audio" else (item.maxQualityLabel ?: "Máxima")
                val name = item.titleHint?.takeIf { it.isNotBlank() } ?: item.platform
                notifyMessage("Descargando \"$name\" ($label)")
            }
        }
    }

    fun toggleSelection(id: String) {
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            if (!next.add(id)) next.remove(id)
            state.copy(selectedIds = next)
        }
    }

    fun toggleSelectAll() {
        val visibleIds = items.value.map { it.id }.toSet()
        if (visibleIds.isEmpty()) return
        _uiState.update { state ->
            val allSelected = state.selectedIds.containsAll(visibleIds)
            state.copy(selectedIds = if (allSelected) emptySet() else visibleIds)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    /**
     * PRO FEATURE: Smart Batch Download All.
     * Identifies all pending links, enqueues them for download, and clears the capture queue.
     */
    fun smartBatchDownloadAll(audioOnly: Boolean) {
        val allPendingItems = items.value.filter { it.status == "PENDING" }
        if (allPendingItems.isEmpty()) {
            notifyMessage("No hay enlaces pendientes para procesar")
            return
        }

        val allIds = allPendingItems.map { it.id }
        
        viewModelScope.launch {
            _uiState.update { it.copy(isSmartProcessing = true) }
            
            // 1. Enqueue everything
            val queuedCount = captureQueueRepository.enqueueSelectedForDownload(
                ids = allIds,
                audioOnly = audioOnly
            )
            
            // 2. Clear successfully enqueued from the capture list (optional, based on "Clean" request)
            // If the user wants to "Clean", we remove them from this view as they are now in the Library
            captureQueueRepository.removeIds(allIds)

            _uiState.update {
                it.copy(
                    isSmartProcessing = false,
                    selectedIds = emptySet(),
                    feedbackMessage = "Smart Batch: $queuedCount enlaces enviados a descargas y cola limpiada."
                )
            }
        }
    }

    fun downloadSelected(audioOnly: Boolean) {
        val ids = effectiveSelectedIds()
        if (ids.isEmpty()) {
            notifyMessage("Selecciona al menos un enlace")
            return
        }
        viewModelScope.launch {
            val queued = captureQueueRepository.enqueueSelectedForDownload(
                ids = ids,
                audioOnly = audioOnly
            )
            _uiState.update {
                it.copy(
                    selectedIds = emptySet(),
                    feedbackMessage = if (queued > 0) {
                        val modeLabel = if (audioOnly) "audio" else "video"
                        "$queued descarga(s) de $modeLabel enviadas a la Biblioteca"
                    } else {
                        "No se encolaron elementos nuevos"
                    }
                )
            }
        }
    }

    fun openPlaylistDialog() {
        if (effectiveSelectedIds().isEmpty()) {
            notifyMessage("Selecciona enlaces para guardar")
            return
        }
        _uiState.update { it.copy(showPlaylistDialog = true) }
    }

    fun dismissPlaylistDialog() {
        _uiState.update { it.copy(showPlaylistDialog = false) }
    }

    fun saveSelectedToPlaylist(playlistName: String) {
        val ids = effectiveSelectedIds()
        if (ids.isEmpty()) return
        val cleanName = playlistName.trim().ifBlank { "Ver Después" }
        viewModelScope.launch {
            val saved = captureQueueRepository.saveSelectedToWatchLater(ids, cleanName)
            _uiState.update {
                it.copy(
                    selectedIds = emptySet(),
                    showPlaylistDialog = false,
                    feedbackMessage = "$saved enlace(s) guardado(s) en $cleanName"
                )
            }
        }
    }

    fun exportTxtToUri(context: Context, uri: Uri) {
        val ids = effectiveSelectedIds()
        if (items.value.isEmpty()) {
            notifyMessage("No hay enlaces en la cola para exportar")
            return
        }
        viewModelScope.launch {
            val text = captureQueueRepository.buildTxtExport(ids)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(text)
                    }
                }.isSuccess
            }
            _uiState.update {
                it.copy(
                    selectedIds = emptySet(),
                    feedbackMessage = if (ok) "Enlaces exportados a .txt" else "No se pudo guardar el archivo .txt"
                )
            }
        }
    }

    fun deleteSelected() {
        val ids = _uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            captureQueueRepository.removeIds(ids)
            _uiState.update {
                it.copy(
                    selectedIds = emptySet(),
                    feedbackMessage = "${ids.size} enlace(s) eliminado(s)"
                )
            }
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            captureQueueRepository.clearAll()
            _uiState.update {
                it.copy(selectedIds = emptySet(), feedbackMessage = "Cola de captura limpiada")
            }
        }
    }

    fun notifyMessage(msg: String) {
        _uiState.update { it.copy(feedbackMessage = msg) }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun effectiveSelectedIds(): List<String> {
        val currentIds = items.value.map { it.id }.toSet()
        return _uiState.value.selectedIds.filter { it in currentIds }
    }
}
