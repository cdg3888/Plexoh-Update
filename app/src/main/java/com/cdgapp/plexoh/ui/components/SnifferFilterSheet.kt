package com.cdgapp.plexoh.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cdgapp.plexoh.domain.model.SnifferDurationFilter
import com.cdgapp.plexoh.domain.model.SnifferAudioFormatFilter
import com.cdgapp.plexoh.domain.model.SnifferFilterConfig
import com.cdgapp.plexoh.domain.model.SnifferMediaTypeFilter
import com.cdgapp.plexoh.domain.model.SnifferQualityFilter
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SnifferFilterSheet(
    currentFilter: SnifferFilterConfig,
    onSelectMediaType: (SnifferMediaTypeFilter) -> Unit,
    onSelectAudioFormat: (SnifferAudioFormatFilter) -> Unit = {},
    onSelectMinQuality: (SnifferQualityFilter) -> Unit,
    onSelectMinDuration: (SnifferDurationFilter) -> Unit = {},
    onToggleHideAudioHls: (Boolean) -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlexohColors.SurfaceCard,
        contentColor = PlexohColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Filtros de Media Sniffer",
                style = MaterialTheme.typography.titleLarge,
                color = PlexohColors.TextPrimary
            )
            Text(
                text = "Filtra videos, audios o imágenes HD por resolución mínima y duración.",
                style = MaterialTheme.typography.bodyMedium,
                color = PlexohColors.TextSecondary
            )

            Text(
                text = "Tipo de recurso",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.ElectricCyan
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnifferMediaTypeFilter.entries.forEach { type ->
                    FilterChip(
                        selected = currentFilter.mediaType == type,
                        onClick = { onSelectMediaType(type) },
                        label = { Text(type.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Formato de audio",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.ElectricCyan
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnifferAudioFormatFilter.entries.forEach { format ->
                    FilterChip(
                        selected = currentFilter.audioFormat == format,
                        onClick = { onSelectAudioFormat(format) },
                        label = { Text(format.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Calidad / Resolución mínima",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.ElectricCyan
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnifferQualityFilter.entries.forEach { quality ->
                    FilterChip(
                        selected = currentFilter.minQuality == quality,
                        onClick = { onSelectMinQuality(quality) },
                        label = { Text(quality.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Duración mínima",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.ElectricCyan
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnifferDurationFilter.entries.forEach { duration ->
                    FilterChip(
                        selected = currentFilter.minDuration == duration,
                        onClick = { onSelectMinDuration(duration) },
                        label = { Text(duration.label) },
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
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Ocultar .m3u8 de solo audio",
                        style = MaterialTheme.typography.titleSmall,
                        color = PlexohColors.TextPrimary
                    )
                    Text(
                        text = "Evita pistas HLS de audio sueltas cuando buscas video o todos los flujos.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlexohColors.TextSecondary
                    )
                }
                Switch(
                    checked = currentFilter.hideAudioOnlyHls,
                    onCheckedChange = onToggleHideAudioHls,
                    modifier = Modifier.testTag("sniffer_hide_audio_hls_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = PlexohColors.OnCyan,
                        checkedTrackColor = PlexohColors.ElectricCyan
                    )
                )
            }
        }
    }
}
