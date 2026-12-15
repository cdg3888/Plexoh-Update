package com.cdgapp.plexoh.ui.screens.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cdgapp.plexoh.domain.model.DownloadProgress
import com.cdgapp.plexoh.domain.model.DownloadStatus
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.StorageSyncResult
import com.cdgapp.plexoh.domain.model.ThumbnailRegenerationResult
import com.cdgapp.plexoh.domain.model.WatchLaterItem
import com.cdgapp.plexoh.ui.theme.PlexohColors

@Composable
fun BiometricLockGate(
    title: String,
    subtitle: String,
    onUnlock: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PlexohColors.Background)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
            border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .background(PlexohColors.ElectricCyanContainer, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = null,
                        tint = PlexohColors.ElectricCyan,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = PlexohColors.TextPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlexohColors.TextSecondary,
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = onUnlock,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("biometric_unlock_btn"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Icon(Icons.Rounded.Lock, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Desbloquear", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
internal fun StorageSyncBanner(
    result: StorageSyncResult,
    onPruneMissing: () -> Unit,
    onPickDownloadsFolder: () -> Unit = {},
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = PlexohColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (result.missingItemsCount > 0 || result.needsFolderAccessGrant) {
                PlexohColors.CyberViolet
            } else {
                PlexohColors.ElectricCyan
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_storage_sync_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        result.importedCount > 0 ->
                            "Importados ${result.importedCount} archivo(s) de Plexoh • ${result.verifiedCount} verificados"
                        result.prunedCount > 0 ->
                            "Limpiados ${result.prunedCount} registros sin archivo."
                        result.missingItemsCount > 0 ->
                            "Verificados ${result.verifiedCount} • ${result.missingItemsCount} sin archivo físico"
                        result.needsFolderAccessGrant ->
                            "Autoriza la carpeta Download/Plexoh para recuperar descargas previas tras reinstalar."
                        else ->
                            "Almacenamiento sincronizado (${result.verifiedCount} archivos OK)"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = PlexohColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, "Cerrar", tint = PlexohColors.TextSecondary, modifier = Modifier.size(16.dp))
                }
            }
            if (result.missingItemsCount > 0) {
                TextButton(
                    onClick = onPruneMissing,
                    modifier = Modifier.testTag("library_prune_missing_btn")
                ) {
                    Text(
                        text = "Eliminar registros faltantes",
                        color = PlexohColors.ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (result.needsFolderAccessGrant) {
                TextButton(
                    onClick = onPickDownloadsFolder,
                    modifier = Modifier.testTag("library_banner_pick_folder_btn")
                ) {
                    Icon(Icons.Rounded.FolderOpen, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Elegir carpeta Plexoh",
                        color = PlexohColors.ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadsFolderAccessBanner(
    subfolderName: String,
    isScanning: Boolean,
    onPickFolder: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = PlexohColors.SurfaceElevated,
        border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_reinstall_recovery_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "¿Reinstalaste Plexoh? Analiza tu carpeta Download/$subfolderName para recuperar tus descargas previas en la Biblioteca.",
                style = MaterialTheme.typography.bodySmall,
                color = PlexohColors.TextPrimary
            )
            OutlinedButton(
                onClick = onPickFolder,
                enabled = !isScanning,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("library_pick_plexoh_folder_btn"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = PlexohColors.ElectricCyan)
            ) {
                if (isScanning) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.FolderOpen, null, modifier = Modifier.size(18.dp))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text("Elegir carpeta $subfolderName", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun ThumbnailRegenBanner(
    result: ThumbnailRegenerationResult,
    onForceRegenerateAll: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = PlexohColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (result.failedCount > 0 && result.regeneratedCount == 0) {
                PlexohColors.Warning
            } else {
                PlexohColors.ElectricCyan
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_thumbnail_regen_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        result.scannedCount == 0 ->
                            "No hay videos locales para revisar."
                        result.regeneratedCount > 0 ->
                            "Miniaturas regeneradas: ${result.regeneratedCount} de ${result.scannedCount} videos (${result.skippedValidCount} válidas)."
                        result.failedCount > 0 ->
                            "Revisados ${result.scannedCount} videos • ${result.failedCount} sin regenerar."
                        else ->
                            "Todas las miniaturas (${result.skippedValidCount}) están correctas."
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = PlexohColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, "Cerrar", tint = PlexohColors.TextSecondary, modifier = Modifier.size(16.dp))
                }
            }
            if (result.scannedCount > 0 && result.regeneratedCount == 0) {
                TextButton(
                    onClick = onForceRegenerateAll,
                    modifier = Modifier.testTag("library_force_regen_thumbs_btn")
                ) {
                    Text(
                        text = "Forzar regeneración de todas",
                        color = PlexohColors.ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
internal fun WatchLaterCard(
    item: WatchLaterItem,
    playLabel: String = "Ver",
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${item.platform} • ${item.protocol}${item.resolution?.let { " • $it" } ?: ""}",
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(playLabel, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onDownload,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Descargar")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, "Eliminar", tint = PlexohColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
internal fun ActiveDownloadCard(
    download: DownloadProgress,
    onPause: () -> Unit,
    onRetry: () -> Unit,
    onRetryAlternateEngine: () -> Unit,
    onOpenLogin: (String) -> Unit,
    onCancel: () -> Unit
) {
    val isFailed = download.status == DownloadStatus.FAILED
    val isPaused = download.status == DownloadStatus.PAUSED
    val isDownloading = download.status == DownloadStatus.DOWNLOADING ||
        download.status == DownloadStatus.PROCESSING ||
        download.status == DownloadStatus.QUEUED
    val pct = (download.progress * 100).toInt().coerceIn(0, 100)
    val isPreparing = pct == 0 && download.downloadedBytes == 0L && isDownloading && download.status != DownloadStatus.PAUSED
    val progressDisplay = if (isPreparing) "Preparando..." else "($pct%)"
    val statusText = if (isPreparing) "Preparando descarga" else statusLabel(download.status)
    val speedPart = download.speedLabel?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
    val rawError = download.errorMessage.orEmpty()
    val requiresAuth = rawError.startsWith("AUTH_REQUIRED:")
    val displayError = rawError.removePrefix("AUTH_REQUIRED:").trim()

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(
            width = 1.dp,
            color = if (isFailed) PlexohColors.Error.copy(alpha = 0.55f) else PlexohColors.BorderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = download.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlexohColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${download.platform} • ${download.resolutionOrCodec} • $statusText $progressDisplay$speedPart",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isFailed) PlexohColors.Error else PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isDownloading) {
                        IconButton(onClick = onPause) {
                            Icon(
                                imageVector = Icons.Rounded.Pause,
                                contentDescription = "Pausar",
                                tint = PlexohColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (isFailed || isPaused) {
                        TextButton(
                            onClick = onRetry,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = PlexohColors.ElectricCyan
                            )
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reintentar", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = if (isPaused) "Reanudar" else "Reintentar", fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = onCancel) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancelar",
                            tint = PlexohColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { download.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = if (isFailed) PlexohColors.Error else PlexohColors.ElectricCyan,
                trackColor = PlexohColors.SurfaceElevated
            )

            if (download.totalBytes > 0L || download.downloadedBytes > 0L) {
                Text(
                    text = if (download.totalBytes > 0L) {
                        "${formatDownloadBytes(download.downloadedBytes)} / ${formatDownloadBytes(download.totalBytes)}"
                    } else {
                        "${formatDownloadBytes(download.downloadedBytes)} descargados"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = PlexohColors.TextSecondary
                )
            }

            if (isFailed) {
                if (displayError.isNotBlank()) {
                    Text(
                        text = displayError,
                        style = MaterialTheme.typography.labelMedium,
                        color = PlexohColors.Error
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRetryAlternateEngine,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("retry_alt_engine_${download.downloadId}"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Otro motor", maxLines = 1)
                    }
                    if (requiresAuth) {
                        OutlinedButton(
                            onClick = { onOpenLogin(download.sourceUrl) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PlexohColors.CyberViolet)
                        ) {
                            Icon(Icons.Rounded.Lock, null, tint = PlexohColors.CyberViolet, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Iniciar sesión", color = PlexohColors.CyberViolet, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private fun formatDownloadBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kib = bytes / 1024.0
    if (kib < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kib)
    val mib = kib / 1024.0
    if (mib < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mib)
    return String.format(java.util.Locale.US, "%.1f GB", mib / 1024.0)
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun LibraryItemCard(
    item: LibraryItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit = onClick,
    onCast: () -> Unit = {},
    selectionMode: Boolean = false,
    selected: Boolean = false
) {
    val icon = when {
        LibraryFilterHelpers.isImageItem(item) -> Icons.Rounded.Image
        LibraryFilterHelpers.isAudioItem(item) -> Icons.Rounded.AudioFile
        item.category == MediaCategory.BATCH -> Icons.Rounded.FolderZip
        else -> Icons.Rounded.VideoFile
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(
            1.dp,
            when {
                selected -> PlexohColors.ElectricCyan
                item.isFileAvailable -> PlexohColors.BorderSubtle
                else -> PlexohColors.Error.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Thumbnail / Icon
            Box(
                modifier = Modifier
                    .size(width = 100.dp, height = 64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(PlexohColors.SurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                if (!item.thumbnailPath.isNullOrBlank()) {
                    AsyncImage(
                        model = item.thumbnailPath,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = PlexohColors.ElectricCyan.copy(alpha = 0.5f),
                        modifier = Modifier.size(32.dp)
                    )
                }
                
                // Duration Badge
                if (item.durationSeconds > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = formatDuration(item.durationSeconds),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = PlexohColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = PlexohColors.SurfaceElevated
                    ) {
                        Text(
                            text = item.resolutionOrCodec,
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.ElectricCyan,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = item.platform,
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.TextSecondary
                    )
                    Text(
                        text = "• ${item.sizeLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.TextSecondary
                    )
                }
                if (!item.isFileAvailable) {
                    Text(
                        text = "Archivo no encontrado",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.Error
                    )
                }
            }

            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    colors = CheckboxDefaults.colors(checkedColor = PlexohColors.ElectricCyan)
                )
            } else {
                IconButton(
                    onClick = onCast,
                    enabled = item.isFileAvailable && LibraryFilterHelpers.isVideoItem(item),
                    modifier = Modifier.testTag("library_item_cast_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cast,
                        contentDescription = "Transmitir a TV",
                        tint = if (item.isFileAvailable) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.PlayCircleFilled,
                    contentDescription = "Reproducir",
                    tint = PlexohColors.ElectricCyan,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

private fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) {
        String.format("%d:%02d:%02d", h, m, s)
    } else {
        String.format("%02d:%02d", m, s)
    }
}

private fun statusLabel(status: DownloadStatus): String = when (status) {
    DownloadStatus.QUEUED -> "En cola"
    DownloadStatus.DOWNLOADING -> "Descargando"
    DownloadStatus.PROCESSING -> "Procesando"
    DownloadStatus.COMPLETED -> "Completado"
    DownloadStatus.FAILED -> "Error"
    DownloadStatus.PAUSED -> "Pausado"
}
