package com.cdgapp.plexoh.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.cdgapp.plexoh.capture.CaptureModeService
import com.cdgapp.plexoh.data.preferences.PlexohSettingsState
import com.cdgapp.plexoh.domain.model.BiometricLockMode
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TurboAndCaptureSettingsCard(
    settings: PlexohSettingsState,
    onTurboThreadsChange: (Int) -> Unit,
    onDownloadSubtitlesChange: (Boolean) -> Unit,
    onSubtitleLanguageChange: (String) -> Unit,
    onEmbedTagsChange: (Boolean) -> Unit,
    onCaptureModeChange: (Boolean) -> Unit,
    onSimpleCacheMaxMbChange: (Int) -> Unit,
    cacheUsageLabel: String = "0.0 MB",
    isClearingCache: Boolean = false,
    onClearCacheClick: () -> Unit = {},
    onFeedback: (String) -> Unit
) {
    val context = LocalContext.current

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onCaptureModeChange(true)
            CaptureModeService.start(context)
            onFeedback("Modo Captura activo en la barra de notificaciones")
        } else {
            onCaptureModeChange(false)
            onFeedback("Activa el permiso de notificaciones para mostrar la barra de captura")
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Bolt, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Motor Turbo y Captura", style = MaterialTheme.typography.titleMedium, color = PlexohColors.ElectricCyan)
    }
    Spacer(modifier = Modifier.height(8.dp))
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Hilos paralelos por descarga (Motor Turbo):",
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4, 6, 8).forEach { threads ->
                    FilterChip(
                        selected = settings.turboThreadsPerDownload == threads,
                        onClick = { onTurboThreadsChange(threads) },
                        modifier = Modifier.testTag("settings_turbo_threads_$threads"),
                        label = { Text("$threads hilos") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            HorizontalDivider(color = PlexohColors.BorderSubtle)

            SwitchSettingRow(
                title = "Modo Captura en notificaciones",
                subtitle = "Notificación fija para capturar enlaces copiados con 1 toque sin cambiar de app",
                checked = settings.captureModeEnabled,
                modifier = Modifier.testTag("settings_capture_mode_switch"),
                onCheckedChange = { enabled ->
                    if (!enabled) {
                        onCaptureModeChange(false)
                        CaptureModeService.stop(context)
                        onFeedback("Modo Captura desactivado")
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onCaptureModeChange(true)
                        CaptureModeService.start(context)
                        onFeedback("Modo Captura activo en notificaciones")
                    }
                }
            )

            HorizontalDivider(color = PlexohColors.BorderSubtle)

            SwitchSettingRow(
                title = "Descargar subtítulos (.srt/.vtt)",
                subtitle = "Descarga subtítulos cuando estén disponibles",
                checked = settings.downloadSubtitles,
                modifier = Modifier.testTag("settings_subtitles_switch"),
                onCheckedChange = onDownloadSubtitlesChange
            )

            if (settings.downloadSubtitles) {
                OutlinedTextField(
                    value = settings.subtitleLanguage,
                    onValueChange = onSubtitleLanguageChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Idiomas de subtítulos (ej. es,en)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PlexohColors.ElectricCyan,
                        unfocusedBorderColor = PlexohColors.BorderSubtle,
                        focusedLabelColor = PlexohColors.ElectricCyan,
                        unfocusedLabelColor = PlexohColors.TextSecondary,
                        focusedTextColor = PlexohColors.TextPrimary,
                        unfocusedTextColor = PlexohColors.TextPrimary
                    )
                )
            }

            SwitchSettingRow(
                title = "Incrustar etiquetas ID3 y carátula",
                subtitle = "Agrega artista, título y portada en MP3/M4A/MP4",
                checked = settings.embedMediaTags,
                modifier = Modifier.testTag("settings_embed_tags_switch"),
                onCheckedChange = onEmbedTagsChange
            )

            HorizontalDivider(color = PlexohColors.BorderSubtle)

            Text(
                text = "Caché exclusiva de audio Media3 (Plexoh Music Hub · requiere reinicio):",
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextSecondary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(128, 256, 512).forEach { mb ->
                    FilterChip(
                        selected = settings.simpleCacheMaxMb == mb,
                        onClick = { onSimpleCacheMaxMbChange(mb) },
                        label = { Text("$mb MB") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Uso actual (Media3 / Miniaturas / Red): $cacheUsageLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = PlexohColors.TextSecondary,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                OutlinedButton(
                    onClick = onClearCacheClick,
                    enabled = !isClearingCache,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan)
                ) {
                    Text(
                        text = if (isClearingCache) "Limpiando..." else "Limpiar caché",
                        color = PlexohColors.ElectricCyan
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SecurityAndBackupSettingsCard(
    settings: PlexohSettingsState,
    onBiometricLockModeChange: (BiometricLockMode) -> Unit,
    onExportBackupClick: () -> Unit,
    onImportBackupClick: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Fingerprint, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Privacidad, Biometría y Respaldo", style = MaterialTheme.typography.titleMedium, color = PlexohColors.ElectricCyan)
    }
    Spacer(modifier = Modifier.height(8.dp))
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Bloqueo biométrico / PIN del dispositivo:",
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextSecondary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BiometricLockMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.biometricLockMode == mode,
                        onClick = { onBiometricLockModeChange(mode) },
                        modifier = Modifier.testTag("settings_biometric_${mode.name.lowercase()}"),
                        label = { Text(mode.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            HorizontalDivider(color = PlexohColors.BorderSubtle)

            Text(
                text = "Respaldo local JSON (Favoritos, Ver Después, Cola de Captura, Escudo global, Lista Blanca, Reglas por Página y Ajustes):",
                style = MaterialTheme.typography.bodySmall,
                color = PlexohColors.TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onExportBackupClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_export_backup_btn"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Icon(Icons.Rounded.Backup, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Exportar JSON", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onImportBackupClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_import_backup_btn"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan)
                ) {
                    Icon(Icons.Rounded.Restore, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Restaurar JSON", color = PlexohColors.ElectricCyan)
                }
            }
        }
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = PlexohColors.TextPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.labelMedium, color = PlexohColors.TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PlexohColors.OnCyan,
                checkedTrackColor = PlexohColors.ElectricCyan,
                uncheckedThumbColor = PlexohColors.TextSecondary,
                uncheckedTrackColor = PlexohColors.SurfaceElevated
            )
        )
    }
}
