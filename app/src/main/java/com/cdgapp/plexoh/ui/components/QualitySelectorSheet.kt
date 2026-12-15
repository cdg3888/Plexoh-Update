package com.cdgapp.plexoh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySelectorSheet(
    title: String,
    subtitle: String,
    audioOptions: List<MediaFormatOption>,
    videoOptions: List<MediaFormatOption>,
    onSelectOption: (MediaFormatOption) -> Unit,
    onDismiss: () -> Unit,
    headerContent: (@Composable () -> Unit)? = null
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
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = PlexohColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = PlexohColors.BorderSubtle)
            if (headerContent != null) {
                Spacer(modifier = Modifier.height(12.dp))
                headerContent()
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = PlexohColors.BorderSubtle)
            }
            Spacer(modifier = Modifier.height(16.dp))

            SectionHeader(
                icon = Icons.Rounded.VideoFile,
                title = "Video"
            )
            Spacer(modifier = Modifier.height(8.dp))
            videoOptions.forEach { option ->
                QualityOptionRow(
                    option = option,
                    onClick = { onSelectOption(option) }
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (audioOptions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                SectionHeader(title = "Audio")
                Spacer(modifier = Modifier.height(8.dp))
                audioOptions.forEach { option ->
                    QualityOptionRow(
                        option = option,
                        onClick = { onSelectOption(option) }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(icon: ImageVector? = Icons.Rounded.VideoFile, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = PlexohColors.ElectricCyan,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = PlexohColors.ElectricCyan
        )
    }
}

@Composable
private fun QualityOptionRow(option: MediaFormatOption, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = PlexohColors.SurfaceElevated,
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = PlexohColors.TextPrimary
                )
                Text(
                    text = "Peso estimado: ${option.estimatedSizeLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = PlexohColors.TextSecondary
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = PlexohColors.ElectricCyanContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Descargar",
                        tint = PlexohColors.ElectricCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = option.extension.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = PlexohColors.ElectricCyan
                    )
                }
            }
        }
    }
}
