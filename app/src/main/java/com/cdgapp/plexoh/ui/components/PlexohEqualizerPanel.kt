package com.cdgapp.plexoh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cdgapp.plexoh.data.playback.AudioEqualizerState
import com.cdgapp.plexoh.data.playback.MediaTechnicalInfo
import com.cdgapp.plexoh.data.playback.MediaTechnicalInfoExtractor
import com.cdgapp.plexoh.data.playback.PlexohAudioEffectsManager
import com.cdgapp.plexoh.ui.theme.PlexohColors
import java.util.Locale

@Composable
fun PlexohEqualizerPanel(
    state: AudioEqualizerState,
    manager: PlexohAudioEffectsManager,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = PlexohColors.SurfaceCard,
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Equalizer,
                        contentDescription = null,
                        tint = PlexohColors.ElectricCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Ecualizador",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = PlexohColors.TextPrimary
                        )
                        Text(
                            text = when {
                                !state.enabled -> "Desactivado"
                                !state.isHardwareSupported -> "Esperando sesión de audio DSP"
                                state.isCustomPreset -> "Ajuste personalizado"
                                else -> "Preset: ${state.presetNames.getOrElse(state.selectedPresetIndex) { "Normal" }}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.TextSecondary
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = manager::resetFlat,
                        modifier = Modifier.testTag("equalizer_reset_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "Restablecer",
                            modifier = Modifier.size(16.dp),
                            tint = PlexohColors.TextSecondary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Plano", style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
                    }
                    Switch(
                        checked = state.enabled,
                        onCheckedChange = manager::setEnabled,
                        modifier = Modifier.testTag("equalizer_enable_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = PlexohColors.ElectricCyan,
                            checkedTrackColor = PlexohColors.ElectricCyanContainer
                        )
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.presetNames.forEachIndexed { idx, presetName ->
                    val selected = state.enabled && !state.isCustomPreset && state.selectedPresetIndex == idx
                    FilterChip(
                        selected = selected,
                        onClick = { manager.selectPreset(idx) },
                        label = { Text(presetName, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.bands.forEach { band ->
                    val span = (band.maxMb - band.minMb).coerceAtLeast(1)
                    val dbText = String.format(Locale.US, "%+.1f dB", band.levelMb / 100f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = band.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = PlexohColors.TextSecondary,
                            modifier = Modifier.width(56.dp)
                        )
                        Slider(
                            value = ((band.levelMb - band.minMb).toFloat() / span.toFloat()).coerceIn(0f, 1f),
                            onValueChange = { frac ->
                                val targetMb = (band.minMb + frac * span).toInt()
                                manager.setBandLevel(band.index, targetMb)
                            },
                            enabled = state.enabled,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = PlexohColors.ElectricCyan,
                                activeTrackColor = PlexohColors.ElectricCyan,
                                inactiveTrackColor = PlexohColors.SurfaceElevated
                            )
                        )
                        Text(
                            text = dbText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.enabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary,
                            modifier = Modifier.width(58.dp)
                        )
                    }
                }
            }

            if (state.isBassBoostSupported || !state.isHardwareSupported) {
                HorizontalDivider(color = PlexohColors.BorderSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = PlexohColors.CyberViolet,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Graves",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PlexohColors.TextSecondary,
                        modifier = Modifier.width(46.dp)
                    )
                    Slider(
                        value = (state.bassBoostStrength / 1000f).coerceIn(0f, 1f),
                        onValueChange = { frac -> manager.setBassBoostStrength((frac * 1000f).toInt()) },
                        enabled = state.enabled,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = PlexohColors.CyberViolet,
                            activeTrackColor = PlexohColors.CyberViolet,
                            inactiveTrackColor = PlexohColors.SurfaceElevated
                        )
                    )
                    Text(
                        text = "${(state.bassBoostStrength / 10).coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.enabled) PlexohColors.CyberViolet else PlexohColors.TextSecondary,
                        modifier = Modifier.width(38.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun MediaTechnicalInfoDialog(
    info: MediaTechnicalInfo,
    engineLabel: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        titleContentColor = PlexohColors.TextPrimary,
        textContentColor = PlexohColors.TextSecondary,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = PlexohColors.ElectricCyan
            )
        },
        title = {
            Text(
                text = "Información técnica",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TechInfoRow("Archivo", info.fileName)
                TechInfoRow("Contenedor", info.containerFormat)
                TechInfoRow("Tamaño", info.fileSizeLabel)
                if (info.durationSeconds > 0L) {
                    TechInfoRow("Duración", formatTechDuration(info.durationSeconds))
                }
                if (info.videoWidth > 0 && info.videoHeight > 0) {
                    TechInfoRow("Resolución", info.resolutionLabel)
                }
                if (info.frameRateFps > 0f) {
                    TechInfoRow("FPS", String.format(Locale.US, "%.2f fps", info.frameRateFps))
                }
                info.videoCodec?.takeIf { it.isNotBlank() }?.let {
                    TechInfoRow("Códec de video", it)
                }
                if (info.videoBitrateBps > 0L) {
                    TechInfoRow("Bitrate video", MediaTechnicalInfoExtractor.formatBitrate(info.videoBitrateBps))
                }
                info.audioCodec?.takeIf { it.isNotBlank() }?.let {
                    TechInfoRow("Códec de audio", it)
                }
                if (info.audioBitrateBps > 0L) {
                    TechInfoRow("Bitrate audio", MediaTechnicalInfoExtractor.formatBitrate(info.audioBitrateBps))
                }
                if (info.audioSampleRateHz > 0) {
                    val chLabel = when (info.audioChannelCount) {
                        1 -> "Mono"
                        2 -> "Estéreo"
                        in 3..16 -> "${info.audioChannelCount} canales"
                        else -> ""
                    }
                    val freqText = if (chLabel.isNotBlank()) "${info.audioSampleRateHz} Hz • $chLabel" else "${info.audioSampleRateHz} Hz"
                    TechInfoRow("Muestreo audio", freqText)
                }
                if (info.overallBitrateBps > 0L) {
                    TechInfoRow("Bitrate total", MediaTechnicalInfoExtractor.formatBitrate(info.overallBitrateBps))
                }
                TechInfoRow("Motor activo", engineLabel)
                TechInfoRow("Origen", info.platform)
                TechInfoRow("Ruta / URI", info.filePathOrUri)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar", color = PlexohColors.ElectricCyan, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun TechInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = PlexohColors.TextSecondary,
            modifier = Modifier.width(114.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = PlexohColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun formatTechDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
