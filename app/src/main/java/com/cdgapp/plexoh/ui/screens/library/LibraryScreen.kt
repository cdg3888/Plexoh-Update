package com.cdgapp.plexoh.ui.screens.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cdgapp.plexoh.domain.model.BiometricLockMode
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.LibrarySortOrder
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.PlatformFilter
import com.cdgapp.plexoh.domain.model.WatchLaterItem
import com.cdgapp.plexoh.data.playback.MediaMimeResolver
import com.cdgapp.plexoh.data.repository.PlexohDownloadsFolderScanner
import com.cdgapp.plexoh.ui.components.MediaPlayerDialog
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    initialTab: LibraryFilterTab = LibraryFilterTab.ALL,
    onOpenBulkDownload: () -> Unit = {},
    onOpenBrowserForAuth: (String) -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val completedItems by viewModel.completedItems.collectAsStateWithLifecycle()
    val watchLaterItems by viewModel.watchLaterItems.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val selectedPlatform by viewModel.selectedPlatform.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val biometricLockMode by viewModel.biometricLockMode.collectAsStateWithLifecycle()
    val biometricUnlocked by viewModel.biometricUnlocked.collectAsStateWithLifecycle()
    val storageSyncResult by viewModel.storageSyncResult.collectAsStateWithLifecycle()
    val isVerifyingStorage by viewModel.isVerifyingStorage.collectAsStateWithLifecycle()
    val isScanningDownloadsFolder by viewModel.isScanningDownloadsFolder.collectAsStateWithLifecycle()
    val needsDownloadsFolderAccess by viewModel.needsDownloadsFolderAccess.collectAsStateWithLifecycle()
    val downloadSubfolder by viewModel.downloadSubfolder.collectAsStateWithLifecycle()
    val thumbnailRegenResult by viewModel.thumbnailRegenResult.collectAsStateWithLifecycle()
    val isRegeneratingThumbnails by viewModel.isRegeneratingThumbnails.collectAsStateWithLifecycle()
    val selectedItemIds by viewModel.selectedItemIds.collectAsStateWithLifecycle()
    val isSelectionMode by viewModel.isSelectionMode.collectAsStateWithLifecycle()
    val libraryFeedback by viewModel.libraryFeedback.collectAsStateWithLifecycle()

    var playingItem by remember { mutableStateOf<LibraryItem?>(null) }
    var playingHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var playingPlaylist by remember { mutableStateOf<List<LibraryItem>>(emptyList()) }
    var playingIsRemoteStream by remember { mutableStateOf(false) }
    var selectedPlaylistFilter by remember { mutableStateOf("Todas") }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var playlistNameInput by remember { mutableStateOf("") }
    var exportName by remember { mutableStateOf("Plexoh") }
    var exportAsM3u8 by remember { mutableStateOf(true) }

    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val activityCoordinator = LocalActivityCoordinator.current

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportSelectedToUri(context, uri, exportName, asM3u8 = false)
    }
    val exportM3u8Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-mpegurl")
    ) { uri ->
        if (uri != null) viewModel.exportSelectedToUri(context, uri, exportName, asM3u8 = true)
    }
    val openDownloadsTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.scanDownloadsFolder(treeUri = uri, context = context)
        }
    }
    val launchPlexohFolderPicker: () -> Unit = {
        openDownloadsTreeLauncher.launch(
            PlexohDownloadsFolderScanner.buildInitialDownloadsPlexohUri(downloadSubfolder)
        )
    }

    LaunchedEffect(initialTab) {
        if (initialTab != LibraryFilterTab.ALL) {
            viewModel.selectTab(initialTab)
        }
    }

    val isLocked = biometricLockMode == BiometricLockMode.LIBRARY_ONLY && !biometricUnlocked
    LaunchedEffect(isLocked) {
        if (isLocked && activity != null) {
            viewModel.unlockWithBiometric(activity) { err ->
                uiScope.launch { snackbarHostState.showSnackbar(err) }
            }
        }
    }

    LaunchedEffect(thumbnailRegenResult) {
        val res = thumbnailRegenResult ?: return@LaunchedEffect
        val message = when {
            res.scannedCount == 0 -> "No hay videos locales para revisar miniaturas."
            res.regeneratedCount > 0 -> "Se regeneraron ${res.regeneratedCount} miniatura(s)."
            res.failedCount > 0 -> "Revisados ${res.scannedCount} videos; ${res.failedCount} sin regenerar."
            else -> "Todas las miniaturas (${res.skippedValidCount}) están correctas."
        }

        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(libraryFeedback) {
        val message = libraryFeedback ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearLibraryFeedback()
    }

    if (isLocked) {
        BiometricLockGate(
            title = "Biblioteca protegida",
            subtitle = "Usa tu huella, rostro o PIN para acceder a tus descargas.",
            onUnlock = {
                activity?.let {
                    viewModel.unlockWithBiometric(it) { err ->
                        uiScope.launch { snackbarHostState.showSnackbar(err) }
                    }
                }
            }
        )
        return
    }

    val queryLower = searchQuery.trim().lowercase()
    val filteredActiveDownloads = remember(activeDownloads, selectedPlatform, queryLower) {
        activeDownloads.filter { dl ->
            val matchesPlatform = selectedPlatform.key == null ||
                dl.platform.equals(selectedPlatform.key, ignoreCase = true)
            val matchesSearch = queryLower.isEmpty() ||
                dl.title.lowercase().contains(queryLower) ||
                dl.resolutionOrCodec.lowercase().contains(queryLower) ||
                dl.platform.lowercase().contains(queryLower)
            matchesPlatform && matchesSearch
        }
    }

    val filteredCompleted = remember(completedItems, selectedTab, selectedPlatform, sortOrder, queryLower) {
        val list = completedItems.filter { item ->
            val matchesTab = when (selectedTab) {
                LibraryFilterTab.ALL -> true
                LibraryFilterTab.DOWNLOADING -> false
                LibraryFilterTab.VIDEO -> LibraryFilterHelpers.isVideoItem(item)
                LibraryFilterTab.MUSIC -> LibraryFilterHelpers.isAudioItem(item)
                LibraryFilterTab.IMAGES -> LibraryFilterHelpers.isImageItem(item)
                LibraryFilterTab.OTHERS -> LibraryFilterHelpers.isOtherItem(item)
                LibraryFilterTab.BATCHES -> item.isBatchItem || item.category == MediaCategory.BATCH
                LibraryFilterTab.WATCH_LATER -> false
            }
            val matchesPlatform = selectedPlatform.key == null ||
                item.platform.equals(selectedPlatform.key, ignoreCase = true)
            val matchesSearch = queryLower.isEmpty() ||
                item.title.lowercase().contains(queryLower) ||
                item.resolutionOrCodec.lowercase().contains(queryLower) ||
                item.platform.lowercase().contains(queryLower)
            matchesTab && matchesPlatform && matchesSearch
        }
        when (sortOrder) {
            LibrarySortOrder.RECENT -> list.sortedByDescending { it.createdAtMillis }
            LibrarySortOrder.SIZE_DESC -> list.sortedByDescending { it.sizeBytes }
            LibrarySortOrder.DURATION_DESC -> list.sortedByDescending { it.durationSeconds }
        }
    }

    val selectableVideoIds = remember(filteredCompleted) {
        filteredCompleted.filter(LibraryFilterHelpers::isVideoItem).map { it.id }
    }

    fun requestCast(item: LibraryItem) {
        val url = item.filePath.trim().ifBlank { item.sourceUrl }
        activityCoordinator?.requestScreencast(
            streamUrl = url,
            title = item.title,
            mimeType = MediaMimeResolver.inferMimeType(url, item.resolutionOrCodec) ?: "video/mp4"
        )
    }

    val distinctPlaylists = remember(watchLaterItems) {
        listOf("Todas") + watchLaterItems.map { it.playlistName }.distinct()
    }

    val filteredWatchLater = remember(watchLaterItems, selectedPlaylistFilter, selectedPlatform, queryLower) {
        watchLaterItems.filter { item ->
            val matchesPlaylist = selectedPlaylistFilter == "Todas" || item.playlistName == selectedPlaylistFilter
            val matchesPlatform = selectedPlatform.key == null ||
                item.platform.equals(selectedPlatform.key, ignoreCase = true)
            val matchesQuery = queryLower.isEmpty() ||
                item.title.lowercase().contains(queryLower) ||
                item.protocol.lowercase().contains(queryLower) ||
                item.playlistName.lowercase().contains(queryLower)
            matchesPlaylist && matchesPlatform && matchesQuery
        }
    }

    fun isMusicWatchLaterItem(item: WatchLaterItem): Boolean {
        val protocol = item.protocol
        val playlist = item.playlistName
        val url = (item.pageUrl ?: item.streamUrl).lowercase()
        return protocol.contains("YouTube Music", ignoreCase = true) ||
            playlist.contains("Music Hub", ignoreCase = true) ||
            playlist.contains("Música", ignoreCase = true) ||
            url.contains("music.youtube.com") ||
            (protocol.contains("M4A", ignoreCase = true) && protocol.contains("Music", ignoreCase = true))
    }

    fun isYouTubeUrl(raw: String?): Boolean {
        val lower = raw.orEmpty().lowercase()
        return lower.contains("youtube.com/") || lower.contains("youtu.be/") || lower.contains("googlevideo.com/")
    }

    fun isYouTubeWatchLaterItem(item: WatchLaterItem): Boolean {
        if (isMusicWatchLaterItem(item)) return false
        return item.platform.equals("YOUTUBE", ignoreCase = true) ||
            item.protocol.contains("YouTube Hub", ignoreCase = true) ||
            item.playlistName.contains("YouTube Hub", ignoreCase = true) ||
            isYouTubeUrl(item.pageUrl) ||
            isYouTubeUrl(item.streamUrl)
    }

    fun watchLaterToLibraryItem(item: WatchLaterItem): LibraryItem {
        val isAudio = item.protocol.contains("MP3", true) ||
            item.protocol.contains("M4A", true) ||
            item.protocol.contains("AAC", true)
        return LibraryItem(
            id = item.id,
            title = item.title,
            category = if (isAudio) MediaCategory.AUDIO else MediaCategory.VIDEO,
            resolutionOrCodec = item.resolution ?: item.protocol,
            sizeLabel = item.protocol,
            sizeBytes = 0L,
            filePath = item.streamUrl,
            createdAtMillis = item.addedAtMillis,
            sourceUrl = item.streamUrl,
            platform = item.platform,
            durationSeconds = item.durationSeconds
        )
    }

    val launchCompletedPlayback: (LibraryItem) -> Unit = { clickedItem ->
        if (LibraryFilterHelpers.isAudioItem(clickedItem)) {
            val audioQueue = filteredCompleted.filter(LibraryFilterHelpers::isAudioItem)
                .ifEmpty { listOf(clickedItem) }
            val audioIdx = audioQueue.indexOfFirst { it.id == clickedItem.id }.coerceAtLeast(0)
            viewModel.playLocalAudioItems(audioQueue, audioIdx)
        } else {
            playingPlaylist = filteredCompleted
            playingHeaders = emptyMap()
            playingIsRemoteStream = false
            playingItem = clickedItem
        }
    }

    val launchPlayAllCompleted: () -> Unit = {
        val firstItem = filteredCompleted.firstOrNull()
        if (firstItem != null) {
            if (selectedTab == LibraryFilterTab.MUSIC || filteredCompleted.all(LibraryFilterHelpers::isAudioItem)) {
                val audioQueue = filteredCompleted.filter(LibraryFilterHelpers::isAudioItem)
                if (audioQueue.isNotEmpty()) {
                    viewModel.playLocalAudioItems(audioQueue, 0)
                }
            } else {
                playingPlaylist = filteredCompleted
                playingHeaders = emptyMap()
                playingIsRemoteStream = false
                playingItem = firstItem
            }
        }
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (isSelectionMode && selectedItemIds.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PlexohColors.SurfaceCard)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${selectedItemIds.size} seleccionados",
                        color = PlexohColors.ElectricCyan,
                        style = MaterialTheme.typography.labelMedium
                    )
                    OutlinedButton(
                        onClick = { showDeleteConfirmation = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Delete, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Eliminar")
                    }
                    OutlinedButton(
                        onClick = {
                            playlistNameInput = "Ver Después"
                            showAddToPlaylistDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Lista")
                    }
                    OutlinedButton(
                        onClick = { showExportDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Exportar")
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(PlexohColors.Background)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Biblioteca",
                        style = MaterialTheme.typography.headlineMedium,
                        color = PlexohColors.TextPrimary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (selectedTab != LibraryFilterTab.WATCH_LATER &&
                            selectedTab != LibraryFilterTab.DOWNLOADING &&
                            selectableVideoIds.isNotEmpty()
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.setSelectionMode(!isSelectionMode) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(if (isSelectionMode) "Cancelar selección" else "Seleccionar")
                            }
                            if (isSelectionMode) {
                                OutlinedButton(
                                    onClick = { viewModel.toggleSelectAll(selectableVideoIds) },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.SelectAll, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Todo")
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.verifyStorage(pruneMissing = false) },
                            enabled = !isVerifyingStorage,
                            modifier = Modifier.testTag("library_verify_storage_btn"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            if (isVerifyingStorage) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Storage, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Verificar disco", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.scanDownloadsFolder(onNeedsFolderPicker = launchPlexohFolderPicker)
                            },
                            enabled = !isScanningDownloadsFolder,
                            modifier = Modifier.testTag("library_scan_folder_btn"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            if (isScanningDownloadsFolder) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.FolderOpen, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Analizar carpeta", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { viewModel.regenerateThumbnails(onlyMissingOrBlack = true) },
                            enabled = !isRegeneratingThumbnails,
                            modifier = Modifier.testTag("library_regenerate_thumbs_btn"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            if (isRegeneratingThumbnails) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Image, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Regenerar miniaturas", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                storageSyncResult?.let { syncResult ->
                    StorageSyncBanner(
                        result = syncResult,
                        onPruneMissing = { viewModel.verifyStorage(pruneMissing = true) },
                        onPickDownloadsFolder = launchPlexohFolderPicker,
                        onDismiss = viewModel::dismissStorageSyncResult
                    )
                }

                if (needsDownloadsFolderAccess && storageSyncResult?.needsFolderAccessGrant != true) {
                    DownloadsFolderAccessBanner(
                        subfolderName = downloadSubfolder,
                        isScanning = isScanningDownloadsFolder,
                        onPickFolder = launchPlexohFolderPicker
                    )
                }

                thumbnailRegenResult?.let { regenResult ->
                    ThumbnailRegenBanner(
                        result = regenResult,
                        onForceRegenerateAll = { viewModel.regenerateThumbnails(onlyMissingOrBlack = false) },
                        onDismiss = viewModel::dismissThumbnailRegenResult
                    )
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = viewModel::onSearchQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_search_input"),
                    singleLine = true,
                    placeholder = { Text("Buscar archivos, plataforma o listas...", color = PlexohColors.TextSecondary) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = PlexohColors.ElectricCyan) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                                Icon(Icons.Rounded.Close, "Limpiar búsqueda", tint = PlexohColors.TextSecondary)
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PlexohColors.ElectricCyan,
                        unfocusedBorderColor = PlexohColors.BorderSubtle,
                        focusedContainerColor = PlexohColors.SurfaceCard,
                        unfocusedContainerColor = PlexohColors.SurfaceCard,
                        focusedTextColor = PlexohColors.TextPrimary,
                        unfocusedTextColor = PlexohColors.TextPrimary
                    )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlatformFilter.entries.forEach { platform ->
                        FilterChip(
                            selected = selectedPlatform == platform,
                            onClick = { viewModel.selectPlatform(platform) },
                            label = { Text(platform.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = PlexohColors.ElectricCyanContainer,
                                selectedLabelColor = PlexohColors.ElectricCyan,
                                containerColor = PlexohColors.SurfaceElevated,
                                labelColor = PlexohColors.TextSecondary
                            )
                        )
                    }
                }
            }

            val tabs = LibraryFilterTab.entries
            val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)

            ScrollableTabRow(
                selectedTabIndex = selectedIndex,
                containerColor = PlexohColors.Background,
                contentColor = PlexohColors.ElectricCyan,
                edgePadding = 16.dp,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedIndex]),
                        color = PlexohColors.ElectricCyan
                    )
                }
            ) {
                tabs.forEach { tab ->
                    val labelText = when {
                        tab == LibraryFilterTab.DOWNLOADING && activeDownloads.isNotEmpty() ->
                            "${tab.label} (${activeDownloads.size})"
                        tab == LibraryFilterTab.WATCH_LATER && watchLaterItems.isNotEmpty() ->
                            "${tab.label} (${watchLaterItems.size})"
                        else -> tab.label
                    }
                    Tab(
                        selected = tab == selectedTab,
                        onClick = { viewModel.selectTab(tab) },
                        modifier = Modifier.testTag("library_tab_${tab.name.lowercase()}"),
                        text = {
                            Text(
                                text = labelText,
                                fontWeight = if (tab == selectedTab) FontWeight.Bold else FontWeight.Medium,
                                color = if (tab == selectedTab) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                            )
                        }
                    )
                }
            }

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val isWide = maxWidth >= 600.dp

                if (selectedTab == LibraryFilterTab.DOWNLOADING) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "downloading_header") {
                            Text(
                                text = "En cola y descargando (${filteredActiveDownloads.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = PlexohColors.ElectricCyan
                            )
                        }
                        if (filteredActiveDownloads.isEmpty()) {
                            item(key = "empty_downloading") {
                                EmptyLibraryCard("No hay archivos en cola ni descargándose actualmente.")
                            }
                        } else {
                            items(filteredActiveDownloads, key = { "active_only_${it.downloadId}" }) { download ->
                                ActiveDownloadCard(
                                    download = download,
                                    onPause = { viewModel.pauseDownload(download.downloadId) },
                                    onRetry = { viewModel.retryDownload(download.downloadId) },
                                    onRetryAlternateEngine = { viewModel.retryWithAlternateEngine(download.downloadId) },
                                    onOpenLogin = onOpenBrowserForAuth,
                                    onCancel = { viewModel.cancelDownload(download.downloadId) }
                                )
                            }
                        }
                    }
                } else if (selectedTab == LibraryFilterTab.WATCH_LATER) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (distinctPlaylists.size > 2) {
                            item(key = "wl_playlists") {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    distinctPlaylists.forEach { playlistName ->
                                        FilterChip(
                                            selected = selectedPlaylistFilter == playlistName,
                                            onClick = { selectedPlaylistFilter = playlistName },
                                            label = { Text(playlistName) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = PlexohColors.ElectricCyanContainer,
                                                selectedLabelColor = PlexohColors.ElectricCyan,
                                                containerColor = PlexohColors.SurfaceElevated,
                                                labelColor = PlexohColors.TextSecondary
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        if (filteredWatchLater.isNotEmpty()) {
                            item(key = "play_all_wl") {
                                Button(
                                    onClick = {
                                        val firstItem = filteredWatchLater.first()
                                        val musicItems = filteredWatchLater.filter(::isMusicWatchLaterItem)
                                        val ytItems = filteredWatchLater.filter(::isYouTubeWatchLaterItem)
                                        when {
                                            isMusicWatchLaterItem(firstItem) || (musicItems.isNotEmpty() && musicItems.size == filteredWatchLater.size) -> {
                                                viewModel.playWatchLaterMusicQueue(musicItems.ifEmpty { filteredWatchLater }, 0)
                                            }
                                            isYouTubeWatchLaterItem(firstItem) || (ytItems.isNotEmpty() && ytItems.size == filteredWatchLater.size) -> {
                                                viewModel.openWatchLaterInYouTubeHub(ytItems.ifEmpty { filteredWatchLater }, 0)
                                            }
                                            else -> {
                                                val asPlaylist = filteredWatchLater.map(::watchLaterToLibraryItem)
                                                playingPlaylist = asPlaylist
                                                playingHeaders = firstItem.headers
                                                playingIsRemoteStream = true
                                                playingItem = asPlaylist.first()
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = PlexohColors.ElectricCyan,
                                        contentColor = PlexohColors.OnCyan
                                    )
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Reproducir lista (${filteredWatchLater.size})", fontWeight = FontWeight.Bold)
                                }
                            }

                            items(filteredWatchLater, key = { "wl_${it.id}" }) { wlItem ->
                                val isMusic = isMusicWatchLaterItem(wlItem)
                                WatchLaterCard(
                                    item = wlItem,
                                    playLabel = if (isMusic) "Escuchar" else "Ver",
                                    onPlay = {
                                        when {
                                            isMusic -> {
                                                val musicQueue = filteredWatchLater.filter(::isMusicWatchLaterItem)
                                                val idx = musicQueue.indexOfFirst { it.id == wlItem.id }.coerceAtLeast(0)
                                                viewModel.playWatchLaterMusicQueue(musicQueue.ifEmpty { listOf(wlItem) }, idx)
                                            }
                                            isYouTubeWatchLaterItem(wlItem) -> {
                                                val ytQueue = filteredWatchLater.filter(::isYouTubeWatchLaterItem)
                                                val idx = ytQueue.indexOfFirst { it.id == wlItem.id }.coerceAtLeast(0)
                                                viewModel.openWatchLaterInYouTubeHub(ytQueue.ifEmpty { listOf(wlItem) }, idx)
                                            }
                                            else -> {
                                                val wlLibraryItem = watchLaterToLibraryItem(wlItem)
                                                if (wlLibraryItem.category == MediaCategory.AUDIO) {
                                                    viewModel.playLocalAudioItems(
                                                        items = listOf(wlLibraryItem),
                                                        startIndex = 0,
                                                        headers = wlItem.headers
                                                    )
                                                } else {
                                                    playingPlaylist = emptyList()
                                                    playingHeaders = wlItem.headers
                                                    playingIsRemoteStream = true
                                                    playingItem = wlLibraryItem
                                                }
                                            }
                                        }
                                    },
                                    onDownload = {
                                        viewModel.downloadWatchLaterItem(wlItem)
                                        uiScope.launch { snackbarHostState.showSnackbar("Descarga iniciada: ${wlItem.title}") }
                                    },
                                    onDelete = { viewModel.deleteWatchLaterItem(wlItem.id) }
                                )
                            }
                        } else {
                            item(key = "empty_wl") {
                                EmptyLibraryCard("Tu lista de Ver Después está vacía. Guarda flujos desde el Navegador o Cola de Captura para verlos sin descargar.")
                            }
                        }
                    }
                } else if (isWide && selectedTab == LibraryFilterTab.ALL && filteredActiveDownloads.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        LazyColumn(
                            modifier = Modifier.weight(0.42f).fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "active_header_wide") {
                                Text(
                                    text = "Descargando (${filteredActiveDownloads.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PlexohColors.ElectricCyan
                                )
                            }
                            items(filteredActiveDownloads, key = { "active_wide_${it.downloadId}" }) { download ->
                                ActiveDownloadCard(
                                    download = download,
                                    onPause = { viewModel.pauseDownload(download.downloadId) },
                                    onRetry = { viewModel.retryDownload(download.downloadId) },
                                    onRetryAlternateEngine = { viewModel.retryWithAlternateEngine(download.downloadId) },
                                    onOpenLogin = onOpenBrowserForAuth,
                                    onCancel = { viewModel.cancelDownload(download.downloadId) }
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(0.58f).fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "sort_row_wide") {
                                CompletedHeaderAndSortRow(
                                    count = filteredCompleted.size,
                                    sortOrder = sortOrder,
                                    onSelectSort = viewModel::setSortOrder,
                                    canPlayAll = filteredCompleted.size > 1,
                                    onPlayAll = launchPlayAllCompleted
                                )
                            }
                            if (filteredCompleted.isEmpty()) {
                                item(key = "empty_completed_wide") {
                                    EmptyLibraryCard("No hay archivos descargados en esta vista.")
                                }
                            } else {
                                items(filteredCompleted, key = { "completed_wide_${it.id}" }) { item ->
                                    LibraryItemCard(
                                        item = item,
                                        onClick = {
                                            if (isSelectionMode && LibraryFilterHelpers.isVideoItem(item)) {
                                                viewModel.toggleItemSelection(item.id)
                                            } else {
                                                launchCompletedPlayback(item)
                                            }
                                        },
                                        onLongClick = {
                                            if (LibraryFilterHelpers.isVideoItem(item)) {
                                                viewModel.toggleItemSelection(item.id)
                                            }
                                        },
                                        onCast = { requestCast(item) },
                                        selectionMode = isSelectionMode && LibraryFilterHelpers.isVideoItem(item),
                                        selected = item.id in selectedItemIds
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (selectedTab == LibraryFilterTab.BATCHES) {
                            item(key = "bulk_shortcut") {
                                OutlinedButton(
                                    onClick = onOpenBulkDownload,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PlexohColors.ElectricCyan)
                                ) {
                                    Icon(Icons.Rounded.DownloadForOffline, null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Abrir Descarga Masiva (.txt y lotes)", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (selectedTab == LibraryFilterTab.ALL && filteredActiveDownloads.isNotEmpty()) {
                            item(key = "active_banner_all") {
                                OutlinedButton(
                                    onClick = { viewModel.selectTab(LibraryFilterTab.DOWNLOADING) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.6f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PlexohColors.ElectricCyan)
                                ) {
                                    Icon(Icons.Rounded.DownloadForOffline, null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        "Descargando (${filteredActiveDownloads.size}) • Toca para gestionar cola",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        item(key = "completed_header") {
                            Spacer(modifier = Modifier.height(4.dp))
                            CompletedHeaderAndSortRow(
                                count = filteredCompleted.size,
                                sortOrder = sortOrder,
                                onSelectSort = viewModel::setSortOrder,
                                canPlayAll = filteredCompleted.size > 1 && selectedTab != LibraryFilterTab.IMAGES,
                                onPlayAll = launchPlayAllCompleted
                            )
                        }

                        if (filteredCompleted.isEmpty()) {
                            item(key = "empty_completed_narrow") {
                                val emptyMsg = when (selectedTab) {
                                    LibraryFilterTab.VIDEO -> "No hay videos descargados que coincidan con el filtro."
                                    LibraryFilterTab.MUSIC -> "No hay archivos de audio o música descargados."
                                    LibraryFilterTab.IMAGES -> "No hay imágenes descargadas."
                                    LibraryFilterTab.BATCHES -> "No hay descargas por lotes todavía."
                                    else -> "No hay archivos descargados en esta vista."
                                }
                                EmptyLibraryCard(emptyMsg)
                            }
                        } else {
                            items(filteredCompleted, key = { "completed_${it.id}" }) { item ->
                                LibraryItemCard(
                                    item = item,
                                    onClick = {
                                        if (isSelectionMode && LibraryFilterHelpers.isVideoItem(item)) {
                                            viewModel.toggleItemSelection(item.id)
                                        } else {
                                            launchCompletedPlayback(item)
                                        }
                                    },
                                    onLongClick = {
                                        if (LibraryFilterHelpers.isVideoItem(item)) {
                                            viewModel.toggleItemSelection(item.id)
                                        }
                                    },
                                    onCast = { requestCast(item) },
                                    selectionMode = isSelectionMode && LibraryFilterHelpers.isVideoItem(item),
                                    selected = item.id in selectedItemIds
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val itemToPlay = playingItem
    if (itemToPlay != null) {
        MediaPlayerDialog(
            item = itemToPlay,
            headers = playingHeaders,
            playlist = playingPlaylist,
            allowExternalShare = !playingIsRemoteStream,
            onDismiss = { playingItem = null },
            onError = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } }
        )
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text("Eliminar archivos") },
            text = {
                Text("Se eliminarán ${selectedItemIds.size} archivo(s) y sus entradas de la Biblioteca. Esta acción no se puede deshacer.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        viewModel.deleteSelectedItems()
                    }
                ) {
                    Text("Eliminar", color = PlexohColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showAddToPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showAddToPlaylistDialog = false },
            title = { Text("Agregar a lista") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Los videos seguirán en la Biblioteca.")
                    OutlinedTextField(
                        value = playlistNameInput,
                        onValueChange = { playlistNameInput = it },
                        singleLine = true,
                        label = { Text("Nombre de la lista") }
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        distinctPlaylists.drop(1).forEach { name ->
                            FilterChip(
                                selected = playlistNameInput == name,
                                onClick = { playlistNameInput = name },
                                label = { Text(name) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = playlistNameInput.isNotBlank(),
                    onClick = {
                        viewModel.saveSelectedToPlaylist(playlistNameInput)
                        showAddToPlaylistDialog = false
                    }
                ) {
                    Text("Agregar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddToPlaylistDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Exportar lista") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = exportName,
                        onValueChange = { exportName = it },
                        singleLine = true,
                        label = { Text("Nombre del archivo") }
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(
                            selected = exportAsM3u8,
                            onClick = { exportAsM3u8 = true },
                            label = { Text(".m3u8") }
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = !exportAsM3u8,
                            onClick = { exportAsM3u8 = false },
                            label = { Text(".txt") }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = exportName.isNotBlank(),
                    onClick = {
                        val fileName = exportName.trim().replace(Regex("""[\\/:*?"<>|]"""), "_")
                        showExportDialog = false
                        if (exportAsM3u8) {
                            exportM3u8Launcher.launch("$fileName.m3u8")
                        } else {
                            exportTxtLauncher.launch("$fileName.txt")
                        }
                    }
                ) {
                    Text("Elegir ubicación")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun CompletedHeaderAndSortRow(
    count: Int,
    sortOrder: LibrarySortOrder,
    onSelectSort: (LibrarySortOrder) -> Unit,
    canPlayAll: Boolean,
    onPlayAll: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Archivos descargados ($count)",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.TextPrimary
            )
            if (canPlayAll) {
                OutlinedButton(
                    onClick = onPlayAll,
                    modifier = Modifier.testTag("library_play_all_btn"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reproducir todo", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LibrarySortOrder.entries.forEach { order ->
                FilterChip(
                    selected = sortOrder == order,
                    onClick = { onSelectSort(order) },
                    label = { Text(order.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = PlexohColors.ElectricCyanContainer,
                        selectedLabelColor = PlexohColors.ElectricCyan,
                        containerColor = PlexohColors.SurfaceElevated,
                        labelColor = PlexohColors.TextSecondary
                    )
                )
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(message: String) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = PlexohColors.TextSecondary,
            modifier = Modifier.padding(20.dp)
        )
    }
}
