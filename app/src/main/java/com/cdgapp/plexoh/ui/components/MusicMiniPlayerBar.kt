package com.cdgapp.plexoh.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.data.playback.MusicPlaybackState
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun MusicMiniPlayerBar(
    state: MusicPlaybackState,
    controller: MusicPlaybackController,
    onExpand: () -> Unit = {}
) {
    val track = state.currentTrack ?: return

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand)
            .testTag("music_mini_player_bar"),
        color = PlexohColors.SurfaceCard,
        tonalElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "Expandir reproductor",
                    tint = PlexohColors.TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(4.dp))
                AsyncImage(
                    model = track.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = PlexohColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val miniSubtitle = buildString {
                        append(track.authorOrSite)
                        when {
                            state.isLossless -> append(" · Lossless")
                            state.sourceKind == com.cdgapp.plexoh.data.playback.MusicPlaybackSourceKind.YOUTUBE_HUB_AUDIO ->
                                append(" · Solo audio")
                            state.sourceKind == com.cdgapp.plexoh.data.playback.MusicPlaybackSourceKind.LOCAL_LIBRARY ->
                                append(" · Biblioteca")
                        }
                    }
                    Text(
                        miniSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = controller::togglePlayback) {
                    Icon(
                        if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
                        tint = PlexohColors.ElectricCyan
                    )
                }
                IconButton(onClick = controller::playNext) {
                    Icon(Icons.Rounded.SkipNext, "Siguiente", tint = PlexohColors.ElectricCyan)
                }
                IconButton(onClick = controller::stopAndClear) {
                    Icon(Icons.Rounded.Close, "Detener música", tint = PlexohColors.TextSecondary)
                }
            }
            MusicMiniSeekBar(
                controller = controller,
                trackUrl = track.sourceUrl
            )
            state.errorMessage?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.labelSmall,
                    color = PlexohColors.Error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun MusicMiniSeekBar(
    controller: MusicPlaybackController,
    trackUrl: String
) {
    val progressTriple by remember(controller) {
        controller.state
            .map { Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = controller.state.value.let {
            Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis)
        }
    )
    val (positionMillis, durationMillis, bufferedMillis) = progressTriple
    var pendingSeek by remember(trackUrl) { mutableFloatStateOf(-1f) }
    val total = durationMillis.coerceAtLeast(1L)
    val seekValue = if (pendingSeek >= 0f) pendingSeek else positionMillis.toFloat() / total
    val bufferedFraction = if (durationMillis > 0L) {
        (bufferedMillis.toFloat() / durationMillis).coerceIn(0f, 1f)
    } else {
        0f
    }
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    val bufferedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatTime(positionMillis),
            style = MaterialTheme.typography.labelSmall,
            color = PlexohColors.TextSecondary
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(22.dp)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(3.dp)
            ) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(
                    color = trackColor,
                    cornerRadius = radius
                )
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = bufferedTrackColor,
                        size = Size(width = size.width * bufferedFraction, height = size.height),
                        cornerRadius = radius
                    )
                }
            }
            Slider(
                value = seekValue.coerceIn(0f, 1f),
                onValueChange = { pendingSeek = it },
                onValueChangeFinished = {
                    controller.seekTo((pendingSeek * total).toLong())
                    pendingSeek = -1f
                },
                colors = SliderDefaults.colors(
                    thumbColor = PlexohColors.ElectricCyan,
                    activeTrackColor = PlexohColors.ElectricCyan,
                    inactiveTrackColor = Color.Transparent,
                    disabledInactiveTrackColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
            )
        }
        Text(
            text = formatTime(durationMillis),
            style = MaterialTheme.typography.labelSmall,
            color = PlexohColors.TextSecondary
        )
    }
}

private fun formatTime(millis: Long): String {
    val seconds = (millis.coerceAtLeast(0L) / 1000L).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
