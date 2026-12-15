package com.cdgapp.plexoh.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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
import com.cdgapp.plexoh.data.playback.PlexohRepeatMode
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullMusicPlayerSheet(
    state: MusicPlaybackState,
    controller: MusicPlaybackController,
    onDismiss: () -> Unit,
    onDownloadTrack: (MediaMetadata, AudioQualityFormat) -> Unit = { _, _ -> }
) {
    val track = state.currentTrack ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val eqState by controller.audioEffectsManager.state.collectAsStateWithLifecycle()
    var showTimerMenu by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showEqualizer by remember { mutableStateOf(false) }
    var downloadNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(downloadNotice) {
        if (downloadNotice != null) {
            delay(2500L)
            downloadNotice = null
        }
    }

    val isHiRes = state.sampleRateHz >= 48_000 && (state.isLossless || state.sampleRateHz >= 88_200)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlexohColors.Background,
        contentColor = PlexohColors.TextPrimary
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            PlexohColors.ElectricCyanContainer.copy(alpha = if (state.isLossless) 0.36f else 0.20f),
                            PlexohColors.Background,
                            PlexohColors.Background
                        )
                    )
                )
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("full_player_collapse_button")
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Minimizar")
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (state.sourceKind == com.cdgapp.plexoh.data.playback.MusicPlaybackSourceKind.YOUTUBE_HUB_AUDIO) {
                                "Plexoh Audio · ${state.sourceKind.label}"
                            } else {
                                "Plexoh Music · ${state.sourceKind.label}"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Pista ${state.currentIndex + 1} de ${state.queue.size.coerceAtLeast(1)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.TextSecondary
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box {
                            Surface(
                                onClick = { showSpeedMenu = true },
                                shape = RoundedCornerShape(10.dp),
                                color = PlexohColors.SurfaceCard,
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Speed,
                                        contentDescription = "Velocidad",
                                        tint = PlexohColors.ElectricCyan,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "${state.playbackSpeed}x",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexohColors.TextPrimary
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showSpeedMenu,
                                onDismissRequest = { showSpeedMenu = false }
                            ) {
                                listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f).forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text("${speed}x") },
                                        onClick = {
                                            controller.setPlaybackSpeed(speed)
                                            showSpeedMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        Box {
                            Surface(
                                onClick = { showTimerMenu = true },
                                shape = RoundedCornerShape(12.dp),
                                color = if (state.sleepTimerRemainingSeconds != null) {
                                    PlexohColors.ElectricCyanContainer
                                } else {
                                    PlexohColors.SurfaceCard
                                },
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                modifier = Modifier.testTag("full_player_sleep_timer_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Timer,
                                        contentDescription = "Temporizador",
                                        tint = if (state.sleepTimerRemainingSeconds != null) {
                                            PlexohColors.ElectricCyan
                                        } else {
                                            PlexohColors.TextSecondary
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    val label = state.sleepTimerRemainingSeconds?.let { sec ->
                                        "%d:%02d".format(sec / 60, sec % 60)
                                    } ?: "Temporizador"
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexohColors.TextPrimary
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showTimerMenu,
                                onDismissRequest = { showTimerMenu = false }
                            ) {
                                listOf(0 to "Desactivar", 15 to "15 min", 30 to "30 min", 45 to "45 min", 60 to "60 min").forEach { (mins, text) ->
                                    DropdownMenuItem(
                                        text = { Text(text) },
                                        onClick = {
                                            controller.setSleepTimer(mins)
                                            showTimerMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    PlexohColors.ElectricCyanContainer.copy(alpha = 0.58f),
                                    PlexohColors.SurfaceCard
                                )
                            )
                        )
                        .border(
                            1.dp,
                            if (state.isLossless) PlexohColors.ElectricCyan.copy(alpha = 0.45f) else PlexohColors.BorderSubtle,
                            RoundedCornerShape(26.dp)
                        )
                        .padding(vertical = 20.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(PlexohColors.SurfaceElevated)
                            .border(
                                1.5.dp,
                                if (state.isPlaying || state.isLossless) {
                                    PlexohColors.ElectricCyan.copy(alpha = 0.65f)
                                } else {
                                    PlexohColors.BorderSubtle
                                },
                                RoundedCornerShape(22.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!track.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = track.thumbnailUrl,
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = PlexohColors.ElectricCyan,
                                modifier = Modifier.size(68.dp)
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isHiRes) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = PlexohColors.CyberViolet.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, PlexohColors.CyberViolet),
                                modifier = Modifier.testTag("full_player_hires_badge")
                            ) {
                                Text(
                                    text = "HI-RES",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = PlexohColors.CyberViolet,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (state.isLossless) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = PlexohColors.ElectricCyanContainer,
                                border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                                modifier = Modifier.testTag("full_player_lossless_badge")
                            ) {
                                Text(
                                    text = "LOSSLESS",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = PlexohColors.ElectricCyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        val specLabel = state.technicalSummaryLabel
                            ?: track.codecOrFormatHint?.takeIf { it.isNotBlank() }
                            ?: state.sourceKind.label
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = PlexohColors.SurfaceElevated,
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            modifier = Modifier.testTag("full_player_tech_badge")
                        ) {
                            Text(
                                text = specLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (state.isLossless) PlexohColors.ElectricCyan else PlexohColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = track.authorOrSite,
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlexohColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        state.technicalSummaryLabel?.let { techSummary ->
                            Text(
                                text = techSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.ElectricCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = { showEqualizer = !showEqualizer },
                        shape = RoundedCornerShape(12.dp),
                        color = if (showEqualizer || eqState.enabled) {
                            PlexohColors.ElectricCyanContainer
                        } else {
                            PlexohColors.SurfaceCard
                        },
                        border = BorderStroke(
                            1.dp,
                            if (showEqualizer || eqState.enabled) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
                        ),
                        modifier = Modifier.testTag("full_player_equalizer_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Equalizer,
                                contentDescription = "Ecualizador",
                                tint = if (showEqualizer || eqState.enabled) {
                                    PlexohColors.ElectricCyan
                                } else {
                                    PlexohColors.TextSecondary
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "EQ",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (showEqualizer || eqState.enabled) {
                                    PlexohColors.ElectricCyan
                                } else {
                                    PlexohColors.TextPrimary
                                }
                            )
                        }
                    }
                }
            }

            if (!track.isLocalFile) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = PlexohColors.SurfaceCard,
                        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        tint = PlexohColors.ElectricCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Descargar con carátula y metadatos",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = PlexohColors.TextPrimary
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    AudioQualityFormat.FLAC,
                                    AudioQualityFormat.WAV,
                                    AudioQualityFormat.MP3
                                ).forEach { format ->
                                    val isLosslessFormat = format != AudioQualityFormat.MP3
                                    Surface(
                                        onClick = {
                                            onDownloadTrack(track, format)
                                            downloadNotice = "Descargando en ${format.label} (${format.bitrateHint})"
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isLosslessFormat) {
                                            PlexohColors.ElectricCyanContainer.copy(alpha = 0.7f)
                                        } else {
                                            PlexohColors.SurfaceElevated
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (isLosslessFormat) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .testTag("full_player_download_${format.extension}")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = format.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isLosslessFormat) PlexohColors.ElectricCyan else PlexohColors.TextPrimary
                                            )
                                        }
                                    }
                                }
                            }
                            AnimatedVisibility(visible = downloadNotice != null) {
                                Text(
                                    text = downloadNotice.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PlexohColors.ElectricCyan
                                )
                            }
                        }
                    }
                }
            }

            item {
                FullMusicSeekBar(
                    controller = controller,
                    trackUrl = track.sourceUrl
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = controller::toggleShuffle,
                        modifier = Modifier.testTag("full_player_shuffle_button")
                    ) {
                        Icon(
                            Icons.Rounded.Shuffle,
                            contentDescription = "Aleatorio",
                            tint = if (state.shuffleEnabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                        )
                    }
                    IconButton(onClick = { controller.seekRelative(-10_000L) }) {
                        Icon(
                            Icons.Rounded.Replay10,
                            contentDescription = "Retroceder 10 segundos",
                            tint = PlexohColors.TextPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    IconButton(
                        onClick = controller::playPrevious,
                        modifier = Modifier.testTag("full_player_prev_button")
                    ) {
                        Icon(
                            Icons.Rounded.SkipPrevious,
                            contentDescription = "Anterior",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Surface(
                        onClick = controller::togglePlayback,
                        shape = CircleShape,
                        color = PlexohColors.ElectricCyan,
                        modifier = Modifier
                            .size(64.dp)
                            .testTag("full_player_play_pause_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
                                tint = PlexohColors.OnCyan,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = controller::playNext,
                        modifier = Modifier.testTag("full_player_next_button")
                    ) {
                        Icon(
                            Icons.Rounded.SkipNext,
                            contentDescription = "Siguiente",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    IconButton(onClick = { controller.seekRelative(10_000L) }) {
                        Icon(
                            Icons.Rounded.Forward10,
                            contentDescription = "Adelantar 10 segundos",
                            tint = PlexohColors.TextPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    IconButton(
                        onClick = controller::cycleRepeatMode,
                        modifier = Modifier.testTag("full_player_repeat_button")
                    ) {
                        Icon(
                            imageVector = if (state.repeatMode == PlexohRepeatMode.ONE) {
                                Icons.Rounded.RepeatOne
                            } else {
                                Icons.Rounded.Repeat
                            },
                            contentDescription = state.repeatMode.label,
                            tint = if (state.repeatMode != PlexohRepeatMode.OFF) {
                                PlexohColors.ElectricCyan
                            } else {
                                PlexohColors.TextSecondary
                            }
                        )
                    }
                }
            }

            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AnimatedVisibility(visible = showEqualizer) {
                        PlexohEqualizerPanel(
                            state = eqState,
                            manager = controller.audioEffectsManager
                        )
                    }
                }
            }

            item {
                HorizontalDivider(color = PlexohColors.BorderSubtle)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "A continuación (${state.queue.size} pistas)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = PlexohColors.ElectricCyan
                )
            }

            itemsIndexed(
                items = state.queue,
                key = { idx, item -> "${idx}_${item.sourceUrl}" }
            ) { index, queueItem ->
                val isCurrent = index == state.currentIndex
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isCurrent) PlexohColors.ElectricCyanContainer else PlexohColors.SurfaceCard,
                    border = BorderStroke(
                        1.dp,
                        if (isCurrent) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { controller.playIndexFromQueue(index) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = queueItem.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = queueItem.title,
                                color = PlexohColors.TextPrimary,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = queueItem.authorOrSite,
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (index > 0) {
                            IconButton(
                                onClick = { controller.moveQueueItem(index, index - 1) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowUpward,
                                    contentDescription = "Subir en cola",
                                    tint = PlexohColors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (index < state.queue.lastIndex) {
                            IconButton(
                                onClick = { controller.moveQueueItem(index, index + 1) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowDownward,
                                    contentDescription = "Bajar en cola",
                                    tint = PlexohColors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { controller.removeFromQueue(index) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Quitar de cola",
                                tint = PlexohColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun FullMusicSeekBar(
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
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f)
    val bufferedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f)

    Column {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(4.dp)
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
                modifier = Modifier.fillMaxWidth()
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                formatPlaybackTime(positionMillis),
                style = MaterialTheme.typography.labelSmall,
                color = PlexohColors.TextSecondary
            )
            Text(
                formatPlaybackTime(durationMillis),
                style = MaterialTheme.typography.labelSmall,
                color = PlexohColors.TextSecondary
            )
        }
    }
}

private fun formatPlaybackTime(millis: Long): String {
    val seconds = (millis.coerceAtLeast(0L) / 1000L).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
