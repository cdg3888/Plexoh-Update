package com.cdgapp.plexoh.ui.screens.capture

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SmartButton
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.cdgapp.plexoh.capture.CaptureModeService
import com.cdgapp.plexoh.domain.model.CapturedLinkItem
import com.cdgapp.plexoh.ui.components.QualitySelectorSheet
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureQueueScreen(
    onBack: () -> Unit,
    viewModel: CaptureQueueViewModel = hiltViewModel()
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val pendingCount by viewModel.pendingCount.collectAsStateWithLifecycle()
    val captureModeEnabled by viewModel.captureModeEnabled.collectAsStateWithLifecycle()
    val defaultVideoQualityLabel by viewModel.defaultVideoQualityLabel.collectAsStateWithLifecycle()
    val playlistNames by viewModel.playlistNames.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var qualityPickerItem by remember { mutableStateOf<CapturedLinkItem?>(null) }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.setCaptureModeEnabled(true)
            CaptureModeService.start(context)
            viewModel.notifyMessage("Notificación fija de captura activada")
        } else {
            viewModel.setCaptureModeEnabled(false)
            viewModel.notifyMessage("Activa el permiso de notificaciones para el Modo Captura")
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportTxtToUri(context, uri)
    }

    fun toggleCaptureMode(enable: Boolean) {
        if (!enable) {
            viewModel.setCaptureModeEnabled(false)
            CaptureModeService.stop(context)
            return
        }
        val needsPerm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPerm) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.setCaptureModeEnabled(true)
            CaptureModeService.start(context)
        }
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
                            text = "Cola de Captura (${items.size})",
                            color = PlexohColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$pendingCount pendiente(s) por procesar",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("capture_back_btn")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Volver",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                },
                actions = {
                    if (items.isNotEmpty()) {
                        IconButton(
                            onClick = viewModel::toggleSelectAll,
                            modifier = Modifier.testTag("capture_select_all_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SelectAll,
                                contentDescription = "Seleccionar todo",
                                tint = PlexohColors.TextPrimary
                            )
                        }
                        if (uiState.selectedIds.isNotEmpty()) {
                            IconButton(
                                onClick = viewModel::deleteSelected,
                                modifier = Modifier.testTag("capture_delete_selected_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Eliminar seleccionados",
                                    tint = PlexohColors.Error
                                )
                            }
                        }
                        IconButton(
                            onClick = viewModel::clearAll,
                            modifier = Modifier.testTag("capture_clear_all_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Vaciar cola",
                                tint = PlexohColors.TextSecondary
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PlexohColors.Background)
            )
        },
        bottomBar = {
            AnimatedVisibility(visible = uiState.selectedIds.isNotEmpty()) {
                CaptureBatchBar(
                    selectedCount = uiState.selectedIds.size,
                    videoButtonLabel = defaultVideoQualityLabel,
                    onDownloadVideo = { viewModel.downloadSelected(audioOnly = false) },
                    onDownloadAudio = { viewModel.downloadSelected(audioOnly = true) },
                    onSaveWatchLater = viewModel::openPlaylistDialog,
                    onExportTxt = { exportTxtLauncher.launch("plexoh_capturados.txt") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                val isWide = maxWidth >= 600.dp
                if (isWide) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(0.38f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CaptureModeBannerCard(
                                captureModeEnabled = captureModeEnabled,
                                onToggle = ::toggleCaptureMode
                            )
                            SmartBatchCard(
                                hasPending = pendingCount > 0,
                                onSmartBatchVideo = { viewModel.smartBatchDownloadAll(audioOnly = false) },
                                onSmartBatchAudio = { viewModel.smartBatchDownloadAll(audioOnly = true) }
                            )
                            CaptureGuideCard(
                                hasItems = items.isNotEmpty(),
                                onExportAllTxt = { exportTxtLauncher.launch("plexoh_capturados.txt") }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(0.62f)
                                .fillMaxHeight()
                        ) {
                            CaptureLinksListOrEmpty(
                                items = items,
                                selectedIds = uiState.selectedIds,
                                onToggleCheck = viewModel::toggleSelection,
                                onReanalyze = viewModel::reanalyzeItem,
                                onQuickDownloadVideo = { viewModel.downloadSingleItem(it, audioOnly = false) },
                                onQuickDownloadAudio = { viewModel.downloadSingleItem(it, audioOnly = true) },
                                onPickQuality = { qualityPickerItem = it }
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CaptureModeBannerCard(
                            captureModeEnabled = captureModeEnabled,
                            onToggle = ::toggleCaptureMode
                        )
                        SmartBatchCard(
                            hasPending = pendingCount > 0,
                            onSmartBatchVideo = { viewModel.smartBatchDownloadAll(audioOnly = false) },
                            onSmartBatchAudio = { viewModel.smartBatchDownloadAll(audioOnly = true) }
                        )
                        CaptureLinksListOrEmpty(
                            items = items,
                            selectedIds = uiState.selectedIds,
                            onToggleCheck = viewModel::toggleSelection,
                            onReanalyze = viewModel::reanalyzeItem,
                            onQuickDownloadVideo = { viewModel.downloadSingleItem(it, audioOnly = false) },
                            onQuickDownloadAudio = { viewModel.downloadSingleItem(it, audioOnly = true) },
                            onPickQuality = { qualityPickerItem = it },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            
            if (uiState.isSmartProcessing) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color.Black.copy(alpha = 0.5f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = PlexohColors.ElectricCyan)
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                "Procesando Smart Batch...",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    if (uiState.showPlaylistDialog) {
        CapturePlaylistDialog(
            playlistNames = playlistNames,
            onDismiss = viewModel::dismissPlaylistDialog,
            onSelectPlaylist = viewModel::saveSelectedToPlaylist
        )
    }

    qualityPickerItem?.let { item ->
        QualitySelectorSheet(
            title = item.titleHint ?: item.platform,
            subtitle = item.normalizedUrl,
            audioOptions = emptyList(),
            videoOptions = item.availableQualities,
            onSelectOption = { opt ->
                viewModel.downloadSingleItem(item, audioOnly = false, selectedFormat = opt)
                qualityPickerItem = null
            },
            onDismiss = { qualityPickerItem = null }
        )
    }
}

@Composable
private fun SmartBatchCard(
    hasPending: Boolean,
    onSmartBatchVideo: () -> Unit,
    onSmartBatchAudio: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = PlexohColors.ElectricCyanContainer.copy(alpha = 0.3f)
        ),
        border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoFixHigh,
                    contentDescription = null,
                    tint = PlexohColors.ElectricCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Smart Batch Processing",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = PlexohColors.TextPrimary
                )
            }
            Text(
                text = "Descarga y limpia automáticamente todos los enlaces pendientes de hoy en un solo toque.",
                style = MaterialTheme.typography.bodySmall,
                color = PlexohColors.TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onSmartBatchVideo,
                    enabled = hasPending,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Vídeos", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onSmartBatchAudio,
                    enabled = hasPending,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan)
                ) {
                    Icon(Icons.Rounded.MusicNote, null, modifier = Modifier.size(16.dp), tint = PlexohColors.ElectricCyan)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Solo Audio", maxLines = 1, color = PlexohColors.ElectricCyan)
                }
            }
        }
    }
}

@Composable
private fun CaptureModeBannerCard(
    captureModeEnabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(
            1.dp,
            if (captureModeEnabled) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = if (captureModeEnabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary,
                    modifier = Modifier.size(22.dp)
                )
                Column {
                    Text(
                        text = "Modo Captura en Notificación",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = PlexohColors.TextPrimary
                    )
                    Text(
                        text = "Fija un botón rápido en la barra para capturar enlaces copiados de IG, FB o YouTube.",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.TextSecondary
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = captureModeEnabled,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("capture_mode_toggle"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = PlexohColors.OnCyan,
                    checkedTrackColor = PlexohColors.ElectricCyan,
                    uncheckedThumbColor = PlexohColors.TextSecondary,
                    uncheckedTrackColor = PlexohColors.SurfaceElevated
                )
            )
        }
    }
}

@Composable
private fun CaptureGuideCard(
    hasItems: Boolean,
    onExportAllTxt: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Dos formas de capturar sin abrir la app",
                style = MaterialTheme.typography.titleSmall,
                color = PlexohColors.ElectricCyan,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "1. Toca Compartir en Instagram, Facebook, YouTube o TikTok y elige \"Guardar en cola Plexoh\".",
                style = MaterialTheme.typography.bodySmall,
                color = PlexohColors.TextSecondary
            )
            Text(
                text = "2. Copia cualquier URL y pulsa \"Capturar enlace\" en la notificación fija de Plexoh.",
                style = MaterialTheme.typography.bodySmall,
                color = PlexohColors.TextSecondary
            )
            if (hasItems) {
                HorizontalDivider(color = PlexohColors.BorderSubtle)
                OutlinedButton(
                    onClick = onExportAllTxt,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Description, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Exportar lista completa (.txt)")
                }
            }
        }
    }
}

@Composable
private fun CaptureLinksListOrEmpty(
    items: List<CapturedLinkItem>,
    selectedIds: Set<String>,
    onToggleCheck: (String) -> Unit,
    onReanalyze: (String) -> Unit,
    onQuickDownloadVideo: (CapturedLinkItem) -> Unit,
    onQuickDownloadAudio: (CapturedLinkItem) -> Unit,
    onPickQuality: (CapturedLinkItem) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize().padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = PlexohColors.ElectricCyan,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = "Tu cola de captura está vacía",
                    style = MaterialTheme.typography.titleMedium,
                    color = PlexohColors.TextPrimary
                )
                Text(
                    text = "Activa el Modo Captura arriba para obtener enlaces desde la notificación, o usa Compartir -> \"Guardar en cola Plexoh\" desde otra app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlexohColors.TextSecondary,
                    textAlign = TextAlign.Center
                )
            }
        }
    } else {
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(items, key = { it.id }) { item ->
                CapturedLinkCard(
                    item = item,
                    checked = item.id in selectedIds,
                    onToggle = { onToggleCheck(item.id) },
                    onReanalyze = { onReanalyze(item.id) },
                    onQuickDownloadVideo = { onQuickDownloadVideo(item) },
                    onQuickDownloadAudio = { onQuickDownloadAudio(item) },
                    onPickQuality = { onPickQuality(item) }
                )
            }
        }
    }
}

@Composable
private fun CapturedLinkCard(
    item: CapturedLinkItem,
    checked: Boolean,
    onToggle: () -> Unit,
    onReanalyze: () -> Unit,
    onQuickDownloadVideo: () -> Unit,
    onQuickDownloadAudio: () -> Unit,
    onPickQuality: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(
            1.dp,
            if (checked) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = { onToggle() },
                    colors = CheckboxDefaults.colors(checkedColor = PlexohColors.ElectricCyan)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(width = 76.dp, height = 54.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(PlexohColors.SurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    if (!item.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = item.titleHint ?: item.platform,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (item.analysisStatus == "ANALYZING") {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = PlexohColors.ElectricCyan
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = null,
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BadgePill(text = item.platform, highlighted = true)
                        when {
                            item.analysisStatus == "ANALYZING" -> {
                                BadgePill(text = "Analizando…", highlighted = false)
                            }
                            !item.maxQualityLabel.isNullOrBlank() -> {
                                BadgePill(text = "Máx ${item.maxQualityLabel}", highlighted = true)
                            }
                            item.analysisStatus == "FAILED" -> {
                                BadgePill(text = "Sin análisis", highlighted = false)
                            }
                        }
                        if (item.status != "PENDING") {
                            BadgePill(
                                text = if (item.status == "QUEUED") "En cola" else "Guardado",
                                highlighted = false
                            )
                        }
                        if (item.isDuplicateInLibrary) {
                            BadgePill(text = "En biblioteca", highlighted = false)
                        }
                    }
                    Text(
                        text = item.titleHint?.takeIf { it.isNotBlank() }
                            ?: if (item.analysisStatus == "ANALYZING") "Obteniendo título y calidades…" else item.normalizedUrl,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PlexohColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaLine = buildString {
                        item.author?.takeIf { it.isNotBlank() }?.let { append(it) }
                        if (item.durationSeconds > 0L) {
                            if (isNotEmpty()) append(" • ")
                            append(String.format(java.util.Locale.US, "%d:%02d", item.durationSeconds / 60L, item.durationSeconds % 60L))
                        }
                        if (isEmpty()) append(item.normalizedUrl)
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val failedReason = if (item.analysisStatus == "FAILED") {
                        item.analysisError?.removePrefix("AUTH_REQUIRED:")?.trim().orEmpty()
                    } else {
                        ""
                    }
                    if (failedReason.isNotBlank()) {
                        Text(
                            text = failedReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.Error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (item.analysisStatus == "FAILED" || item.analysisStatus == "PENDING") {
                    IconButton(
                        onClick = onReanalyze,
                        modifier = Modifier.testTag("capture_retry_analyze_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reanalizar enlace",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onQuickDownloadVideo,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("capture_quick_video_${item.id}"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Bajar ${item.maxQualityLabel ?: "Máx."}",
                        maxLines = 1,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onQuickDownloadAudio,
                    modifier = Modifier.testTag("capture_quick_audio_${item.id}"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.MusicNote, null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Audio", maxLines = 1)
                }
                if (item.availableQualities.isNotEmpty()) {
                    IconButton(
                        onClick = onPickQuality,
                        modifier = Modifier.testTag("capture_pick_quality_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Elegir calidad",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgePill(text: String, highlighted: Boolean) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (highlighted) PlexohColors.ElectricCyanContainer else PlexohColors.SurfaceElevated
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
            color = if (highlighted) PlexohColors.ElectricCyan else PlexohColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun CaptureBatchBar(
    selectedCount: Int,
    videoButtonLabel: String,
    onDownloadVideo: () -> Unit,
    onDownloadAudio: () -> Unit,
    onSaveWatchLater: () -> Unit,
    onExportTxt: () -> Unit
) {
    Surface(
        color = PlexohColors.SurfaceCard,
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$selectedCount enlace(s) seleccionado(s)",
                    style = MaterialTheme.typography.labelMedium,
                    color = PlexohColors.ElectricCyan,
                    fontWeight = FontWeight.Bold
                )
                OutlinedButton(
                    onClick = onExportTxt,
                    modifier = Modifier.testTag("capture_export_txt_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Rounded.Description, null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Exportar .txt")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onDownloadVideo,
                    modifier = Modifier
                        .weight(1.2f)
                        .testTag("capture_download_video_btn"),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(videoButtonLabel, maxLines = 1, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onDownloadAudio,
                    modifier = Modifier
                        .weight(0.95f)
                        .testTag("capture_download_audio_btn"),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Rounded.MusicNote, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Audio", maxLines = 1)
                }
                Button(
                    onClick = onSaveWatchLater,
                    modifier = Modifier
                        .weight(1.1f)
                        .testTag("capture_save_watch_later_btn"),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyanContainer,
                        contentColor = PlexohColors.ElectricCyan
                    )
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Ver después", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun CapturePlaylistDialog(
    playlistNames: List<String>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (String) -> Unit
) {
    var createMode by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text("Guardar selección en lista", color = PlexohColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { onSelectPlaylist("Ver Después") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Ver más tarde (Ver Después)", color = PlexohColors.ElectricCyan)
                }
                OutlinedButton(
                    onClick = { createMode = !createMode },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("+ Nueva Playlist")
                }
                if (createMode) {
                    OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = { newPlaylistName = it },
                        singleLine = true,
                        label = { Text("Nombre de la playlist") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                playlistNames.filterNot { it.equals("Ver Después", ignoreCase = true) }.forEach { name ->
                    TextButton(
                        onClick = { onSelectPlaylist(name) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(name, color = PlexohColors.TextPrimary)
                    }
                }
            }
        },
        confirmButton = {
            if (createMode) {
                Button(
                    onClick = { onSelectPlaylist(newPlaylistName) },
                    enabled = newPlaylistName.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Text("Crear y guardar", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = PlexohColors.TextSecondary)
            }
        }
    )
}
