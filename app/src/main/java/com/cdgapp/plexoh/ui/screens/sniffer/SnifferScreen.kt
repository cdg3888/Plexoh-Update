package com.cdgapp.plexoh.ui.screens.sniffer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.cdgapp.plexoh.domain.model.*
import com.cdgapp.plexoh.data.playback.MediaMimeResolver
import com.cdgapp.plexoh.ui.components.MediaPlayerDialog
import com.cdgapp.plexoh.ui.components.QualitySelectorSheet
import com.cdgapp.plexoh.ui.components.SnifferFilterSheet
import com.cdgapp.plexoh.ui.theme.PlexohColors
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnifferScreen(
    onBack: (() -> Unit)?,
    onOpenBrowser: () -> Unit,
    viewModel: SnifferViewModel = hiltViewModel()
) {
    val groupedStreams by viewModel.groupedStreams.collectAsStateWithLifecycle()
    val filterConfig by viewModel.filterConfig.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playlistNames by viewModel.playlistNames.collectAsStateWithLifecycle()

    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val activityCoordinator = LocalActivityCoordinator.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun requestCast(stream: DetectedStream) {
        if (stream.pairedAudioUrl != null) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    "Este video requiere combinar una pista de audio separada antes de transmitir."
                )
            }
            return
        }
        activityCoordinator?.requestScreencast(
            streamUrl = stream.url,
            title = stream.title,
            mimeType = MediaMimeResolver.inferMimeType(
                stream.url,
                stream.protocol.displayBadge
            ) ?: "video/mp4",
            headers = stream.headers
        )
    }
    
    var showShortsOnly by remember { mutableStateOf(false) }
    val visibleGroups = remember(groupedStreams, showShortsOnly) {
        (if (showShortsOnly) groupedStreams.filter { it.isYouTubeShort } else groupedStreams)
            .distinctBy { it.id }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportSelectedToUri(context, uri, asM3u8 = false)
    }

    val exportM3u8Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-mpegurl")
    ) { uri ->
        if (uri != null) viewModel.exportSelectedToUri(context, uri, asM3u8 = true)
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val msg = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeFeedback()
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Media Sniffer Dashboard",
                            color = PlexohColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${visibleGroups.size} recursos detectados",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Volver",
                                tint = PlexohColors.ElectricCyan
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.toggleFilterSheet(true) }) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Filtros",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                    if (visibleGroups.isNotEmpty()) {
                        IconButton(onClick = { viewModel.toggleSelectAll(visibleGroups) }) {
                            Icon(
                                imageVector = if (uiState.selectedIds.size == visibleGroups.size) Icons.Rounded.Deselect else Icons.Rounded.SelectAll,
                                contentDescription = "Seleccionar todos",
                                tint = PlexohColors.TextPrimary
                            )
                        }
                        IconButton(onClick = viewModel::clearStreams) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Limpiar lista",
                                tint = PlexohColors.TextSecondary
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PlexohColors.Background
                )
            )
        },
        bottomBar = {
            AnimatedVisibility(visible = uiState.selectedIds.isNotEmpty()) {
                Surface(
                    color = PlexohColors.SurfaceCard,
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${uiState.selectedIds.size} seleccionados",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.ElectricCyan,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        
                        Button(
                            onClick = viewModel::downloadSelectedGroups,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlexohColors.ElectricCyan,
                                contentColor = PlexohColors.OnCyan
                            )
                        ) {
                            Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Bajar", fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = viewModel::openPlaylistDialogForSelected,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlexohColors.SurfaceElevated,
                                contentColor = PlexohColors.TextPrimary
                            )
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Guardar")
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnifferMediaTypeFilter.entries.forEach { mediaType ->
                    FilterChip(
                        selected = !showShortsOnly && filterConfig.mediaType == mediaType,
                        onClick = {
                            showShortsOnly = false
                            viewModel.setMediaTypeFilter(mediaType)
                        },
                        label = { Text(mediaType.label) }
                    )
                }
                FilterChip(
                    selected = showShortsOnly,
                    onClick = {
                        showShortsOnly = true
                        viewModel.setMediaTypeFilter(SnifferMediaTypeFilter.ALL)
                    },
                    label = { Text("YouTube Shorts") }
                )
            }

            if (visibleGroups.isEmpty()) {
                EmptySnifferView(onOpenBrowser, onAdjustFilters = { viewModel.toggleFilterSheet(true) })
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isWide = maxWidth >= 600.dp
                    if (isWide) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(visibleGroups, key = { it.id }) { group ->
                                ResourceGroupCard(
                                    group = group,
                                    checked = group.id in uiState.selectedIds,
                                    onToggleCheck = { viewModel.toggleSelection(group.id) },
                                    onPreview = { viewModel.openPreview(group.variants.first()) },
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(group.primaryUrl))
                                        viewModel.notifyCopied()
                                    },
                                    onSaveWatchLater = { viewModel.openPlaylistDialogForSingle(group.variants.first()) },
                                    onCast = {
                                        requestCast(
                                            group.variants.firstOrNull { it.pairedAudioUrl == null }
                                                ?: group.variants.first()
                                        )
                                    },
                                    onDownload = { viewModel.downloadBestVariant(group) },
                                    onSelectQuality = { viewModel.openDownloadSheet(group.variants.first()) }
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(visibleGroups, key = { it.id }) { group ->
                                ResourceGroupCard(
                                    group = group,
                                    checked = group.id in uiState.selectedIds,
                                    onToggleCheck = { viewModel.toggleSelection(group.id) },
                                    onPreview = { viewModel.openPreview(group.variants.first()) },
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(group.primaryUrl))
                                        viewModel.notifyCopied()
                                    },
                                    onSaveWatchLater = { viewModel.openPlaylistDialogForSingle(group.variants.first()) },
                                    onCast = {
                                        requestCast(
                                            group.variants.firstOrNull { it.pairedAudioUrl == null }
                                                ?: group.variants.first()
                                        )
                                    },
                                    onDownload = { viewModel.downloadBestVariant(group) },
                                    onSelectQuality = { viewModel.openDownloadSheet(group.variants.first()) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // --- SHEETS & DIALOGS ---
    if (uiState.showFilterSheet) {
        SnifferFilterSheet(
            currentFilter = filterConfig,
            onSelectMediaType = viewModel::setMediaTypeFilter,
            onSelectAudioFormat = viewModel::setAudioFormatFilter,
            onSelectMinQuality = viewModel::setMinQualityFilter,
            onSelectMinDuration = viewModel::setMinDurationFilter,
            onToggleHideAudioHls = viewModel::setHideAudioOnlyHls,
            onDismiss = { viewModel.toggleFilterSheet(false) }
        )
    }

    uiState.previewStream?.let { preview ->
        MediaPlayerDialog(
            item = LibraryItem(
                id = preview.id,
                title = preview.title,
                category = if (preview.isAudioOnly) MediaCategory.AUDIO else MediaCategory.VIDEO,
                resolutionOrCodec = if (preview.isImage) "IMG" else (preview.resolutionHint ?: preview.protocol.displayBadge),
                sizeLabel = preview.protocol.displayBadge,
                sizeBytes = 0L,
                filePath = preview.url,
                createdAtMillis = preview.detectedAtMillis,
                sourceUrl = preview.url,
                thumbnailPath = preview.thumbnailUrl
            ),
            headers = preview.headers,
            allowExternalShare = false,
            onDismiss = viewModel::closePreview,
            onError = viewModel::notifyMessage
        )
    }

    uiState.qualityTargetStream?.let { target ->
        QualitySelectorSheet(
            title = target.title,
            subtitle = target.url,
            audioOptions = target.audioOptions,
            videoOptions = target.videoOptions,
            onSelectOption = { option -> viewModel.downloadStream(target, option) },
            onDismiss = viewModel::closeDownloadSheet
        )
    }

    if (uiState.showPlaylistDialog) {
        PlaylistSelectionDialog(
            playlistNames = playlistNames,
            onSave = viewModel::savePendingToWatchLater,
            onDismiss = viewModel::dismissPlaylistDialog
        )
    }
}

@Composable
private fun ResourceGroupCard(
    group: SnifferResourceGroup,
    checked: Boolean,
    onToggleCheck: () -> Unit,
    onPreview: () -> Unit,
    onCopy: () -> Unit,
    onSaveWatchLater: () -> Unit,
    onCast: () -> Unit,
    onDownload: () -> Unit,
    onSelectQuality: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(
            1.dp,
            if (checked) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = PlexohColors.ElectricCyanContainer
                    ) {
                        Text(
                            text = if (group.isYouTubeShort) "YouTube Shorts" else group.protocol.displayBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = PlexohColors.ElectricCyan,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (group.isMultiQuality) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = PlexohColors.SurfaceElevated
                        ) {
                            Text(
                                text = "HD +${group.variants.size - 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Checkbox(
                    checked = checked,
                    onCheckedChange = { onToggleCheck() },
                    colors = CheckboxDefaults.colors(checkedColor = PlexohColors.ElectricCyan)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 92.dp, height = 64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(PlexohColors.SurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    val thumb = group.thumbnailUrl
                    if (!thumb.isNullOrBlank()) {
                        AsyncImage(
                            model = thumb,
                            contentDescription = group.mainTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = when {
                                group.isImage -> Icons.Rounded.Image
                                group.isAudioOnly -> Icons.Rounded.MusicNote
                                else -> Icons.Rounded.OndemandVideo
                            },
                            contentDescription = null,
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    group.durationSeconds?.takeIf { it > 0L }?.let { secs ->
                        Surface(
                            color = MaterialTheme.colorScheme.inverseSurface,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                        ) {
                            Text(
                                text = formatDurationBadge(secs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = group.mainTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlexohColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(group.bestResolution)
                            if (group.isAudioOnly) append(" • Solo Audio")
                            else if (group.isImage) append(" • Alta resolución")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.ElectricCyan
                    )
                    Text(
                        text = group.primaryUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onPreview) {
                    Icon(Icons.Rounded.PlayArrow, "Previsualizar", tint = PlexohColors.ElectricCyan)
                }
                IconButton(onClick = onSaveWatchLater) {
                    Icon(Icons.Rounded.BookmarkAdd, "Guardar", tint = PlexohColors.TextPrimary)
                }
                if (!group.isAudioOnly && !group.isImage) {
                    IconButton(onClick = onCast) {
                        Icon(Icons.Rounded.Cast, "Transmitir a TV", tint = PlexohColors.ElectricCyan)
                    }
                }
                IconButton(onClick = onCopy) {
                    Icon(Icons.Rounded.ContentCopy, "Copiar enlace", tint = PlexohColors.TextSecondary, modifier = Modifier.size(20.dp))
                }
                
                Spacer(Modifier.weight(1f))
                
                if (group.isMultiQuality) {
                    OutlinedButton(
                        onClick = onSelectQuality,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                    ) {
                        Text(group.bestResolution, color = PlexohColors.TextPrimary)
                    }
                }
                
                Button(
                    onClick = onDownload,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Descargar", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun formatDurationBadge(seconds: Long): String {
    val hrs = seconds / 3600L
    val mins = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

@Composable
private fun EmptySnifferView(onOpenBrowser: () -> Unit, onAdjustFilters: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(Icons.Rounded.Radar, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(64.dp))
            Text(
                "Sin flujos interceptados",
                style = MaterialTheme.typography.titleLarge,
                color = PlexohColors.TextPrimary
            )
            Text(
                "Navega desde el Navegador Interno para detectar videos, música y streams de alta calidad automáticamente.",
                textAlign = TextAlign.Center,
                color = PlexohColors.TextSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onAdjustFilters) { Text("Ajustar filtros") }
                Button(
                    onClick = onOpenBrowser,
                    colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                ) {
                    Text("Abrir Navegador", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PlaylistSelectionDialog(
    playlistNames: List<String>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var isAddingNew by remember { mutableStateOf(false) }
    
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text("Guardar recurso", color = PlexohColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                playlistNames.forEach { name ->
                    TextButton(onClick = { onSave(name) }, modifier = Modifier.fillMaxWidth()) {
                        Text(name, textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (isAddingNew) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Nombre de lista") },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    TextButton(onClick = { isAddingNew = true }) {
                        Text("+ Nueva lista de reproducción")
                    }
                }
            }
        },
        confirmButton = {
            if (isAddingNew) {
                Button(onClick = { onSave(newName) }, enabled = newName.isNotBlank()) {
                    Text("Crear y guardar")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
