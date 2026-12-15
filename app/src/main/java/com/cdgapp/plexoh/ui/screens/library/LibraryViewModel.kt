package com.cdgapp.plexoh.ui.screens.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.cdgapp.plexoh.data.local.HeaderJsonCodec
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.data.playback.MusicPlaybackSourceKind
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.model.BiometricLockMode
import com.cdgapp.plexoh.domain.model.DownloadProgress
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.LibrarySortOrder
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.domain.model.PlatformFilter
import com.cdgapp.plexoh.domain.model.StorageSyncResult
import com.cdgapp.plexoh.domain.model.ThumbnailRegenerationResult
import com.cdgapp.plexoh.domain.model.WatchLaterItem
import com.cdgapp.plexoh.domain.model.toPlaybackMediaMetadata
import com.cdgapp.plexoh.security.BiometricAuthHelper
import com.cdgapp.plexoh.ui.state.PlexohActivityCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibraryFilterTab(val label: String, val category: MediaCategory?) {
    ALL("Todo", null),
    DOWNLOADING("Descargando", null),
    VIDEO("Video", MediaCategory.VIDEO),
    MUSIC("Música", MediaCategory.AUDIO),
    IMAGES("Imágenes", MediaCategory.IMAGE),
    OTHERS("Otros", MediaCategory.OTHERS),
    BATCHES("Lotes", MediaCategory.BATCH),
    WATCH_LATER("Ver Después", null)
}

object LibraryFilterHelpers {
    private val IMAGE_EXTENSIONS = setOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".svg")
    private val AUDIO_EXTENSIONS = setOf(".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".opus", ".weba")

    fun isImageItem(item: LibraryItem): Boolean {
        if (item.category == MediaCategory.IMAGE) return true
        val codec = item.resolutionOrCodec.trim().uppercase()
        val path = item.filePath.trim().lowercase()
        return codec == "IMG" ||
            codec.startsWith("IMG ") ||
            IMAGE_EXTENSIONS.any { path.endsWith(it) }
    }

    fun isAudioItem(item: LibraryItem): Boolean {
        if (item.category == MediaCategory.AUDIO) return true
        if (isImageItem(item)) return false
        val path = item.filePath.trim().lowercase()
        val codec = item.resolutionOrCodec.trim().uppercase()
        return AUDIO_EXTENSIONS.any { path.endsWith(it) } ||
            codec.contains("MP3") ||
            codec.contains("FLAC") ||
            codec.contains("WAV") ||
            codec.contains("AAC") ||
            codec.contains("M4A") ||
            codec.contains("LOSSLESS") ||
            codec.contains("KBPS")
    }

    fun isVideoItem(item: LibraryItem): Boolean =
        !isAudioItem(item) && !isImageItem(item) && item.category != MediaCategory.OTHERS &&
            (item.category == MediaCategory.VIDEO || item.category == MediaCategory.BATCH)

    fun isOtherItem(item: LibraryItem): Boolean =
        item.category == MediaCategory.OTHERS || (!isAudioItem(item) && !isImageItem(item) && !isVideoItem(item))
}

@HiltViewModel
class LibraryViewModel @OptIn(UnstableApi::class) @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val watchLaterDao: WatchLaterDao,
    private val preferences: PlexohPreferences,
    private val activityCoordinator: PlexohActivityCoordinator,
    private val biometricAuthHelper: BiometricAuthHelper,
    private val musicPlaybackController: MusicPlaybackController
) : ViewModel() {

    val activeDownloads: StateFlow<List<DownloadProgress>> = libraryRepository.activeDownloads
    val completedItems: StateFlow<List<LibraryItem>> = libraryRepository.completedItems
    val needsDownloadsFolderAccess: StateFlow<Boolean> = libraryRepository.needsDownloadsFolderAccess
    val downloadSubfolder: StateFlow<String> = preferences.state
        .map { it.downloadSubfolder.ifBlank { "Plexoh" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "Plexoh")

    val watchLaterItems: StateFlow<List<WatchLaterItem>> = watchLaterDao.observeAll()
        .map { entities ->
            entities.map { entity ->
                WatchLaterItem(
                    id = entity.id,
                    title = entity.title,
                    streamUrl = entity.streamUrl,
                    pageUrl = entity.pageUrl,
                    headers = HeaderJsonCodec.decode(entity.headersJson),
                    protocol = entity.protocol,
                    resolution = entity.resolution,
                    playlistName = entity.playlistName,
                    addedAtMillis = entity.addedAtMillis,
                    platform = entity.platform,
                    durationSeconds = entity.durationSeconds
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val sortOrder: StateFlow<LibrarySortOrder> = preferences.state
        .map { it.librarySortOrder }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibrarySortOrder.RECENT)

    val biometricLockMode: StateFlow<BiometricLockMode> = preferences.state
        .map { it.biometricLockMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BiometricLockMode.OFF)

    val biometricUnlocked: StateFlow<Boolean> = activityCoordinator.biometricUnlocked

    private val _selectedTab = MutableStateFlow(LibraryFilterTab.ALL)
    val selectedTab: StateFlow<LibraryFilterTab> = _selectedTab.asStateFlow()

    private val _selectedPlatform = MutableStateFlow(PlatformFilter.ALL)
    val selectedPlatform: StateFlow<PlatformFilter> = _selectedPlatform.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedItemIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedItemIds: StateFlow<Set<String>> = _selectedItemIds.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    private val _libraryFeedback = MutableStateFlow<String?>(null)
    val libraryFeedback: StateFlow<String?> = _libraryFeedback.asStateFlow()

    private val _storageSyncResult = MutableStateFlow<StorageSyncResult?>(null)
    val storageSyncResult: StateFlow<StorageSyncResult?> = _storageSyncResult.asStateFlow()

    private val _isVerifyingStorage = MutableStateFlow(false)
    val isVerifyingStorage: StateFlow<Boolean> = _isVerifyingStorage.asStateFlow()

    private val _isScanningDownloadsFolder = MutableStateFlow(false)
    val isScanningDownloadsFolder: StateFlow<Boolean> = _isScanningDownloadsFolder.asStateFlow()

    private val _thumbnailRegenResult = MutableStateFlow<ThumbnailRegenerationResult?>(null)
    val thumbnailRegenResult: StateFlow<ThumbnailRegenerationResult?> = _thumbnailRegenResult.asStateFlow()

    private val _isRegeneratingThumbnails = MutableStateFlow(false)
    val isRegeneratingThumbnails: StateFlow<Boolean> = _isRegeneratingThumbnails.asStateFlow()

    fun selectTab(tab: LibraryFilterTab) {
        _selectedTab.value = tab
    }

    fun selectPlatform(platform: PlatformFilter) {
        _selectedPlatform.value = platform
    }

    fun setSortOrder(order: LibrarySortOrder) {
        preferences.setLibrarySortOrder(order)
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun setSelectionMode(enabled: Boolean) {
        _isSelectionMode.value = enabled
        if (!enabled) _selectedItemIds.value = emptySet()
    }

    fun toggleItemSelection(itemId: String) {
        _isSelectionMode.value = true
        _selectedItemIds.value = _selectedItemIds.value.toMutableSet().apply {
            if (!add(itemId)) remove(itemId)
        }
    }

    fun toggleSelectAll(itemIds: List<String>) {
        val visibleIds = itemIds.toSet()
        val selected = _selectedItemIds.value
        _selectedItemIds.value = if (visibleIds.isNotEmpty() && selected.containsAll(visibleIds)) {
            selected - visibleIds
        } else {
            selected + visibleIds
        }
        _isSelectionMode.value = _selectedItemIds.value.isNotEmpty()
    }

    fun clearLibraryFeedback() {
        _libraryFeedback.value = null
    }

    fun deleteSelectedItems() {
        val ids = _selectedItemIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                val count = libraryRepository.deleteCompletedItems(ids)
                _selectedItemIds.value = emptySet()
                _isSelectionMode.value = false
                _libraryFeedback.value = "Se eliminaron $count archivo(s) de la biblioteca."
            } catch (error: Exception) {
                _libraryFeedback.value = error.message ?: "No se pudieron eliminar los archivos seleccionados."
            }
        }
    }

    fun saveSelectedToPlaylist(playlistName: String) {
        val cleanName = playlistName.trim()
        val selected = completedItems.value.filter {
            it.id in _selectedItemIds.value && LibraryFilterHelpers.isVideoItem(it)
        }
        if (cleanName.isBlank() || selected.isEmpty()) return
        viewModelScope.launch {
            try {
                watchLaterDao.upsertAll(
                    selected.map { item ->
                        WatchLaterEntity(
                            id = UUID.randomUUID().toString(),
                            title = item.title,
                            streamUrl = item.filePath.ifBlank { item.sourceUrl },
                            pageUrl = "",
                            protocol = item.resolutionOrCodec,
                            resolution = item.resolutionOrCodec,
                            playlistName = cleanName,
                            platform = "LOCAL_LIBRARY",
                            durationSeconds = item.durationSeconds
                        )
                    }
                )
                _selectedItemIds.value = emptySet()
                _isSelectionMode.value = false
                _libraryFeedback.value = "${selected.size} video(s) agregados a «$cleanName»."
            } catch (error: Exception) {
                _libraryFeedback.value = error.message ?: "No se pudieron agregar los videos a la lista."
            }
        }
    }

    fun exportSelectedToUri(context: Context, uri: Uri, playlistName: String, asM3u8: Boolean) {
        val selected = completedItems.value.filter {
            it.id in _selectedItemIds.value && LibraryFilterHelpers.isVideoItem(it)
        }
        if (selected.isEmpty()) {
            _libraryFeedback.value = "Selecciona al menos un video para exportar."
            return
        }
        viewModelScope.launch {
            try {
                val safeName = playlistName
                    .replace("\r", " ")
                    .replace("\n", " ")
                    .trim()
                val content = buildString {
                    if (asM3u8) appendLine("#EXTM3U")
                    selected.forEach { item ->
                        val cleanTitle = item.title.replace("\r", " ").replace("\n", " ").trim()
                        val cleanPath = item.filePath.ifBlank { item.sourceUrl }
                            .replace("\r", "")
                            .replace("\n", "")
                            .trim()
                        if (asM3u8) {
                            appendLine("#EXTINF:${item.durationSeconds.takeIf { it > 0L } ?: -1},$cleanTitle")
                        }
                        appendLine(cleanPath)
                    }
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: error("No se pudo abrir el destino de exportación")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
                }
                _selectedItemIds.value = emptySet()
                _isSelectionMode.value = false
                _libraryFeedback.value = "Lista «$safeName» exportada correctamente."
            } catch (error: Exception) {
                _libraryFeedback.value = error.message ?: "No se pudo exportar la lista."
            }
        }
    }

    fun pauseDownload(downloadId: String) {
        libraryRepository.pauseDownload(downloadId)
    }

    fun pauseAllDownloads(downloadIds: List<String>) {
        downloadIds.forEach { id -> libraryRepository.pauseDownload(id) }
        _libraryFeedback.value = "Descargas pausadas."
    }

    fun retryDownload(downloadId: String) {
        libraryRepository.retryDownload(downloadId)
    }

    fun resumeAllDownloads(downloadIds: List<String>) {
        downloadIds.forEach { id -> libraryRepository.retryDownload(id) }
        _libraryFeedback.value = "Descargas reanudadas."
    }

    fun retryWithAlternateEngine(downloadId: String) {
        libraryRepository.retryDownloadWithAlternateEngine(downloadId)
    }

    fun cancelDownload(downloadId: String) {
        libraryRepository.cancelDownload(downloadId)
    }

    fun cancelAllDownloads(downloadIds: List<String>) {
        downloadIds.forEach { id -> libraryRepository.cancelDownload(id) }
        _libraryFeedback.value = "Descargas canceladas y temporales eliminados."
    }

    fun verifyStorage(pruneMissing: Boolean = false) {
        if (_isVerifyingStorage.value) return
        viewModelScope.launch {
            _isVerifyingStorage.value = true
            try {
                _storageSyncResult.value = libraryRepository.verifyAndSyncLocalStorage(pruneMissing)
            } finally {
                _isVerifyingStorage.value = false
            }
        }
    }

    fun scanDownloadsFolder(
        treeUri: Uri? = null,
        context: Context? = null,
        onNeedsFolderPicker: (() -> Unit)? = null
    ) {
        if (_isScanningDownloadsFolder.value) return
        viewModelScope.launch {
            _isScanningDownloadsFolder.value = true
            try {
                if (treeUri != null && context != null) {
                    val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(treeUri, rwFlags)
                    }.onFailure {
                        runCatching {
                            context.contentResolver.takePersistableUriPermission(
                                treeUri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                    }
                }
                val result = libraryRepository.scanAndImportDownloadsFolder(treeUri?.toString())
                _storageSyncResult.value = result
                when {
                    treeUri == null && result.needsFolderAccessGrant && result.importedCount == 0 && onNeedsFolderPicker != null -> {
                        onNeedsFolderPicker()
                    }
                    result.importedCount > 0 -> {
                        _libraryFeedback.value = "Se importaron ${result.importedCount} descarga(s) desde la carpeta Plexoh."
                    }
                    result.scannedFolderCount > 0 -> {
                        _libraryFeedback.value = "Carpeta Plexoh analizada (${result.scannedFolderCount} archivos al día)."
                    }
                    else -> {
                        _libraryFeedback.value = "No se encontraron archivos nuevos en la carpeta Plexoh."
                    }
                }
            } catch (error: Exception) {
                _libraryFeedback.value = error.message ?: "No se pudo analizar la carpeta de descargas."
            } finally {
                _isScanningDownloadsFolder.value = false
            }
        }
    }

    fun dismissStorageSyncResult() {
        _storageSyncResult.value = null
    }

    fun regenerateThumbnails(onlyMissingOrBlack: Boolean = true) {
        if (_isRegeneratingThumbnails.value) return
        viewModelScope.launch {
            _isRegeneratingThumbnails.value = true
            try {
                _thumbnailRegenResult.value = libraryRepository.regenerateThumbnails(onlyMissingOrBlack)
            } finally {
                _isRegeneratingThumbnails.value = false
            }
        }
    }

    fun dismissThumbnailRegenResult() {
        _thumbnailRegenResult.value = null
    }

    fun unlockWithBiometric(activity: FragmentActivity, onError: (String) -> Unit) {
        if (!biometricAuthHelper.isAuthenticationAvailable()) {
            activityCoordinator.setBiometricUnlocked(true)
            onError("Sin PIN/biometría configurada: acceso concedido")
            return
        }
        biometricAuthHelper.authenticate(
            activity = activity,
            title = "Biblioteca Plexoh",
            subtitle = "Confirma tu identidad para ver tus descargas",
            onSuccess = { activityCoordinator.setBiometricUnlocked(true) },
            onError = onError
        )
    }

    fun downloadWatchLaterItem(item: WatchLaterItem) {
        val isAudio = item.protocol.contains("MP3", true) ||
            item.protocol.contains("M4A", true) ||
            item.protocol.contains("AAC", true)
        val format = MediaFormatOption(
            id = "wl_${item.id}",
            label = item.resolution ?: item.protocol,
            extension = if (isAudio) "mp3" else "mp4",
            category = if (isAudio) MediaCategory.AUDIO else MediaCategory.VIDEO,
            resolution = item.resolution ?: item.protocol,
            estimatedSizeBytes = 0L,
            estimatedSizeLabel = "",
            requiresMuxing = true
        )
        libraryRepository.enqueueDownload(
            sourceUrl = item.streamUrl,
            title = item.title,
            format = format,
            isBatch = false,
            headers = item.headers
        )
    }

    fun deleteWatchLaterItem(id: String) {
        viewModelScope.launch {
            watchLaterDao.deleteById(id)
        }
    }

    @OptIn(UnstableApi::class)
    fun playWatchLaterMusicQueue(items: List<WatchLaterItem>, startIndex: Int = 0) {
        if (items.isEmpty()) return
        val tracks = items.map { item ->
            MediaMetadata(
                sourceUrl = item.pageUrl?.takeIf { it.isNotBlank() } ?: item.streamUrl,
                title = item.title,
                authorOrSite = item.playlistName.ifBlank { item.platform },
                durationSeconds = item.durationSeconds
            )
        }
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        musicPlaybackController.playQueue(tracks, safeIndex)
        activityCoordinator.requestOpenFullMusicPlayer()
    }

    @OptIn(UnstableApi::class)
    fun playLocalAudioItems(
        items: List<LibraryItem>,
        startIndex: Int = 0,
        headers: Map<String, String> = emptyMap()
    ) {
        if (items.isEmpty()) return
        val tracks = items.map { it.toPlaybackMediaMetadata(headers) }
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val sourceKind = if (tracks[safeIndex].isLocalFile) {
            MusicPlaybackSourceKind.LOCAL_LIBRARY
        } else {
            MusicPlaybackSourceKind.ONLINE_STREAM
        }
        musicPlaybackController.playDirectQueue(
            tracks = tracks,
            index = safeIndex,
            startPositionMillis = 0L,
            sourceKind = sourceKind
        )
        activityCoordinator.requestOpenFullMusicPlayer()
    }

    fun openWatchLaterInYouTubeHub(items: List<WatchLaterItem>, startIndex: Int = 0) {
        if (items.isEmpty()) return
        activityCoordinator.requestOpenYouTubeHub(items, startIndex)
        activityCoordinator.requestNavigateToRoute("shorts")
    }
}
