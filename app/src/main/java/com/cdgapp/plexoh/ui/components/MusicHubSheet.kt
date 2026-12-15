package com.cdgapp.plexoh.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PauseCircleFilled
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleFilled
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.data.playback.MusicPlaybackState
import com.cdgapp.plexoh.data.playback.PlexohRepeatMode
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.ui.theme.PlexohColors
import java.util.Locale

private enum class MusicHubTab(
    val label: String,
    val icon: ImageVector,
    val tag: String
) {
    EXPLORE("Explorar", Icons.Rounded.Explore, "music_hub_tab_explore"),
    LOCAL("Tu Música", Icons.Rounded.LibraryMusic, "music_hub_tab_local"),
    NOW_PLAYING("Cola", Icons.Rounded.GraphicEq, "music_hub_tab_queue")
}

private data class SuggestedGenre(
    val label: String,
    val query: String
)

private val MUSIC_HUB_GENRES = listOf(
    SuggestedGenre("Rock", "rock hits music"),
    SuggestedGenre("EDM", "edm electronic dance music"),
    SuggestedGenre("Pop", "pop top hits music"),
    SuggestedGenre("Lo-Fi", "lofi hip hop beats"),
    SuggestedGenre("Hip-Hop", "hip hop rap music"),
    SuggestedGenre("Reggaeton", "reggaeton hits"),
    SuggestedGenre("Synthwave", "synthwave retrowave music"),
    SuggestedGenre("Jazz", "smooth jazz instrumental")
)

private val QUICK_AUDIO_FORMATS = listOf(
    AudioQualityFormat.FLAC,
    AudioQualityFormat.WAV,
    AudioQualityFormat.MP3
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MusicHubSheet(
    query: String,
    results: List<MediaMetadata>,
    isSearching: Boolean,
    isLoadingMore: Boolean,
    hasMoreResults: Boolean,
    history: List<String>,
    selectedIds: Set<String>,
    selectionMode: Boolean,
    playbackState: MusicPlaybackState,
    playbackController: MusicPlaybackController,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onLoadMore: () -> Unit,
    onSelectSuggestedQuery: (String) -> Unit,
    onClearQuery: () -> Unit,
    onDownload: (MediaMetadata, AudioQualityFormat) -> Unit,
    onToggleSelection: (MediaMetadata) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onPlayTrack: (List<MediaMetadata>, Int) -> Unit,
    onTogglePlayback: () -> Unit,
    onAddToPlaylist: (MediaMetadata) -> Unit,
    onDownloadSelected: (AudioQualityFormat) -> Unit,
    onAddSelectedToPlaylist: () -> Unit,
    onDismiss: () -> Unit,
    localAudioItems: List<LibraryItem> = emptyList(),
    onPlayLocalAudio: (List<LibraryItem>, Int) -> Unit = { _, _ -> },
    onExpandFullPlayer: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current
    var activeTab by rememberSaveable { mutableStateOf(MusicHubTab.EXPLORE) }
    var localFilterQuery by rememberSaveable { mutableStateOf("") }
    var downloadTarget by remember { mutableStateOf<MediaMetadata?>(null) }
    var showBulkDownloadSelector by remember { mutableStateOf(false) }

    fun submitSearch() {
        val search = query.trim()
        if (search.isNotBlank()) {
            focusManager.clearFocus()
            onSearch()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlexohColors.Background,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .background(PlexohColors.BorderSubtle, CircleShape)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(PlexohColors.ElectricCyanContainer, PlexohColors.SurfaceElevated)
                                )
                            )
                            .border(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Plexoh Music Hub",
                            style = MaterialTheme.typography.titleLarge,
                            color = PlexohColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Descubrir · Lossless local · Cola",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.ElectricCyan
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (activeTab == MusicHubTab.EXPLORE && results.isNotEmpty()) {
                        IconButton(
                            onClick = onToggleSelectionMode,
                            modifier = Modifier.testTag("music_hub_toggle_selection")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Checklist,
                                contentDescription = "Selección múltiple",
                                tint = if (selectionMode || selectedIds.isNotEmpty()) {
                                    PlexohColors.ElectricCyan
                                } else {
                                    PlexohColors.TextSecondary
                                }
                            )
                        }
                        IconButton(
                            onClick = onToggleSelectAll,
                            modifier = Modifier.testTag("music_hub_select_all")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SelectAll,
                                contentDescription = "Seleccionar todo",
                                tint = PlexohColors.TextPrimary
                            )
                        }
                    }
                    if (playbackState.currentTrack != null) {
                        IconButton(
                            onClick = onExpandFullPlayer,
                            modifier = Modifier.testTag("music_hub_header_expand_player")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInFull,
                                contentDescription = "Abrir reproductor completo",
                                tint = PlexohColors.ElectricCyan
                            )
                        }
                    }
                }
            }

            // Internal Hub Tabs
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlexohColors.SurfaceCard,
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MusicHubTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        val badgeSuffix = when (tab) {
                            MusicHubTab.EXPLORE -> ""
                            MusicHubTab.LOCAL -> if (localAudioItems.isNotEmpty()) " (${localAudioItems.size})" else ""
                            MusicHubTab.NOW_PLAYING -> if (playbackState.queue.isNotEmpty()) " (${playbackState.queue.size})" else ""
                        }
                        Surface(
                            onClick = { activeTab = tab },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) PlexohColors.ElectricCyanContainer else PlexohColors.SurfaceCard,
                            border = if (selected) {
                                BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.7f))
                            } else {
                                null
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag(tab.tag)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = if (selected) PlexohColors.ElectricCyan else PlexohColors.TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "${tab.label}$badgeSuffix",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) PlexohColors.ElectricCyan else PlexohColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            when (activeTab) {
                MusicHubTab.EXPLORE -> {
                    // Search Bar
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("music_hub_search_input"),
                        singleLine = true,
                        placeholder = { Text("Busca una canción, álbum o artista...") },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = onClearQuery) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Limpiar búsqueda",
                                            tint = PlexohColors.TextSecondary
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = ::submitSearch,
                                    modifier = Modifier.testTag("music_hub_search_submit")
                                ) {
                                    Icon(
                                        Icons.Rounded.Search,
                                        contentDescription = "Buscar",
                                        tint = PlexohColors.ElectricCyan
                                    )
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PlexohColors.ElectricCyan,
                            unfocusedBorderColor = PlexohColors.BorderSubtle,
                            focusedTextColor = PlexohColors.TextPrimary,
                            unfocusedTextColor = PlexohColors.TextPrimary,
                            cursorColor = PlexohColors.ElectricCyan
                        )
                    )

                    // Selection Bar
                    AnimatedVisibility(visible = selectedIds.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = PlexohColors.SurfaceCard,
                            border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${selectedIds.size} seleccionados",
                                    color = PlexohColors.ElectricCyan,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = onAddSelectedToPlaylist,
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier.testTag("music_hub_bulk_playlist")
                                ) {
                                    Text("A playlist", fontSize = 12.sp)
                                }
                                Button(
                                    onClick = { showBulkDownloadSelector = true },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = PlexohColors.ElectricCyan,
                                        contentColor = PlexohColors.OnCyan
                                    ),
                                    modifier = Modifier.testTag("music_hub_bulk_download")
                                ) {
                                    Text("Descargar", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // Explore Main Content
                    if (isSearching) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = PlexohColors.ElectricCyan)
                        }
                    } else if (results.isEmpty()) {
                        Box(modifier = Modifier.weight(1f)) {
                            GenresAndHistoryView(history, onSelectSuggestedQuery)
                        }
                    } else {
                        ResultsListView(
                            results = results,
                            isLoadingMore = isLoadingMore,
                            hasMoreResults = hasMoreResults,
                            playbackState = playbackState,
                            selectionMode = selectionMode || selectedIds.isNotEmpty(),
                            selectedIds = selectedIds,
                            onToggleSelection = onToggleSelection,
                            onPlayTrack = { onPlayTrack(results, it) },
                            onPlayPause = onTogglePlayback,
                            onQuickDownload = onDownload,
                            onOpenFormatDialog = { downloadTarget = it },
                            onAddToPlaylist = onAddToPlaylist,
                            onLoadMore = onLoadMore
                        )
                    }
                }

                MusicHubTab.LOCAL -> {
                    LocalMusicLibraryTab(
                        items = localAudioItems,
                        filterQuery = localFilterQuery,
                        onFilterQueryChange = { localFilterQuery = it },
                        playbackState = playbackState,
                        onPlayLocalQueue = onPlayLocalAudio,
                        onTogglePlayback = onTogglePlayback
                    )
                }

                MusicHubTab.NOW_PLAYING -> {
                    NowPlayingQueueTab(
                        state = playbackState,
                        controller = playbackController,
                        onQuickDownload = onDownload,
                        onExpandFullPlayer = onExpandFullPlayer,
                        onSwitchToExplore = { activeTab = MusicHubTab.EXPLORE }
                    )
                }
            }

            if (playbackState.currentTrack != null && activeTab != MusicHubTab.NOW_PLAYING) {
                MusicMiniPlayerBar(
                    state = playbackState,
                    controller = playbackController,
                    onExpand = onExpandFullPlayer
                )
            }
        }
    }

    // Format Selector Dialog for Single Track
    downloadTarget?.let { metadata ->
        MusicFormatSelectorDialog(
            title = metadata.title,
            onSelect = { format ->
                onDownload(metadata, format)
                downloadTarget = null
            },
            onDismiss = { downloadTarget = null }
        )
    }

    // Format Selector Dialog for Bulk
    if (showBulkDownloadSelector) {
        MusicFormatSelectorDialog(
            title = "Descarga en lote (${selectedIds.size})",
            onSelect = { format ->
                onDownloadSelected(format)
                showBulkDownloadSelector = false
            },
            onDismiss = { showBulkDownloadSelector = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenresAndHistoryView(history: List<String>, onSelect: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Explora géneros", style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MUSIC_HUB_GENRES.forEach { genre ->
                FilterChip(
                    selected = false,
                    onClick = { onSelect(genre.query) },
                    label = { Text(genre.label) },
                    leadingIcon = { Icon(Icons.Rounded.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = PlexohColors.SurfaceCard,
                        labelColor = PlexohColors.TextPrimary,
                        iconColor = PlexohColors.ElectricCyan
                    )
                )
            }
        }

        if (history.isNotEmpty()) {
            Text("Búsquedas recientes", style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                history.take(8).forEach { item ->
                    AssistChip(
                        onClick = { onSelect(item) },
                        label = { Text(item) },
                        leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnScope.ResultsListView(
    results: List<MediaMetadata>,
    isLoadingMore: Boolean,
    hasMoreResults: Boolean,
    playbackState: MusicPlaybackState,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelection: (MediaMetadata) -> Unit,
    onPlayTrack: (Int) -> Unit,
    onPlayPause: () -> Unit,
    onQuickDownload: (MediaMetadata, AudioQualityFormat) -> Unit,
    onOpenFormatDialog: (MediaMetadata) -> Unit,
    onAddToPlaylist: (MediaMetadata) -> Unit,
    onLoadMore: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(results, key = { index, item -> "${item.sourceUrl}_$index" }) { index, item ->
            val isCurrent = playbackState.currentTrack?.sourceUrl == item.sourceUrl
            val isPlaying = isCurrent && playbackState.isPlaying
            val isSelected = item.sourceUrl in selectedIds

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isCurrent) PlexohColors.ElectricCyanContainer.copy(alpha = 0.5f) else PlexohColors.SurfaceCard,
                border = BorderStroke(
                    1.dp,
                    when {
                        isSelected || isCurrent -> PlexohColors.ElectricCyan
                        else -> PlexohColors.BorderSubtle
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { if (selectionMode) onToggleSelection(item) else onPlayTrack(index) },
                        onLongClick = { onToggleSelection(item) }
                    )
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (selectionMode) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { onToggleSelection(item) },
                                colors = CheckboxDefaults.colors(checkedColor = PlexohColors.ElectricCyan)
                            )
                        }
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(PlexohColors.SurfaceElevated)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PlexohColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subtitle = if (item.durationSeconds > 0L) {
                                "${item.authorOrSite} · ${formatHubDuration(item.durationSeconds)}"
                            } else {
                                item.authorOrSite
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { if (isCurrent) onPlayPause() else onPlayTrack(index) }
                        ) {
                            Icon(
                                if (isPlaying) Icons.Rounded.PauseCircleFilled else Icons.Rounded.PlayCircleFilled,
                                contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                                tint = PlexohColors.ElectricCyan,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        IconButton(onClick = { onOpenFormatDialog(item) }) {
                            Icon(
                                Icons.Rounded.DownloadForOffline,
                                contentDescription = "Más formatos de descarga",
                                tint = PlexohColors.TextSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        IconButton(onClick = { onAddToPlaylist(item) }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.PlaylistAdd,
                                contentDescription = "Agregar a playlist",
                                tint = PlexohColors.TextSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    // Quick 1-tap audio format pills (FLAC / WAV / MP3)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            tint = PlexohColors.TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Descarga rápida:",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.TextSecondary
                        )
                        QUICK_AUDIO_FORMATS.forEach { format ->
                            val isLosslessFormat = format == AudioQualityFormat.FLAC || format == AudioQualityFormat.WAV
                            Surface(
                                onClick = { onQuickDownload(item, format) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isLosslessFormat) {
                                    PlexohColors.ElectricCyanContainer.copy(alpha = 0.65f)
                                } else {
                                    PlexohColors.SurfaceElevated
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isLosslessFormat) {
                                        PlexohColors.ElectricCyan.copy(alpha = 0.5f)
                                    } else {
                                        PlexohColors.BorderSubtle
                                    }
                                ),
                                modifier = Modifier.testTag("music_hub_quick_dl_${format.extension}_$index")
                            ) {
                                Text(
                                    text = format.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isLosslessFormat) PlexohColors.ElectricCyan else PlexohColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        if (hasMoreResults) {
            item {
                TextButton(
                    onClick = onLoadMore,
                    enabled = !isLoadingMore,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLoadingMore) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = PlexohColors.ElectricCyan,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (isLoadingMore) "Cargando..." else "Mostrar más")
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.LocalMusicLibraryTab(
    items: List<LibraryItem>,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    playbackState: MusicPlaybackState,
    onPlayLocalQueue: (List<LibraryItem>, Int) -> Unit,
    onTogglePlayback: () -> Unit
) {
    val filteredItems = remember(items, filterQuery) {
        val q = filterQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) {
            items
        } else {
            items.filter { item ->
                item.title.lowercase(Locale.US).contains(q) ||
                    item.resolutionOrCodec.lowercase(Locale.US).contains(q) ||
                    item.platform.lowercase(Locale.US).contains(q)
            }
        }
    }

    OutlinedTextField(
        value = filterQuery,
        onValueChange = onFilterQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("music_hub_local_search"),
        singleLine = true,
        placeholder = { Text("Filtrar tu música descargada (FLAC, MP3, artista...)") },
        leadingIcon = {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = PlexohColors.ElectricCyan)
        },
        trailingIcon = {
            if (filterQuery.isNotEmpty()) {
                IconButton(onClick = { onFilterQueryChange("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Limpiar filtro", tint = PlexohColors.TextSecondary)
                }
            }
        },
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = PlexohColors.ElectricCyan,
            unfocusedBorderColor = PlexohColors.BorderSubtle,
            focusedTextColor = PlexohColors.TextPrimary,
            unfocusedTextColor = PlexohColors.TextPrimary,
            cursorColor = PlexohColors.ElectricCyan
        )
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "${filteredItems.size} pista(s) en tu dispositivo",
            style = MaterialTheme.typography.labelLarge,
            color = PlexohColors.TextSecondary
        )
        if (filteredItems.isNotEmpty()) {
            Button(
                onClick = { onPlayLocalQueue(filteredItems, 0) },
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PlexohColors.ElectricCyan,
                    contentColor = PlexohColors.OnCyan
                ),
                modifier = Modifier.testTag("music_hub_local_play_all")
            ) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Reproducir todo", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
    }

    if (filteredItems.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.LibraryMusic,
                    contentDescription = null,
                    tint = PlexohColors.ElectricCyan.copy(alpha = 0.7f),
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = if (items.isEmpty()) "Aún no tienes música descargada" else "Sin coincidencias en Tu Música",
                    style = MaterialTheme.typography.titleMedium,
                    color = PlexohColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (items.isEmpty()) {
                        "Descarga canciones en FLAC, WAV o MP3 desde Explorar para escucharlas sin conexión."
                    } else {
                        "Prueba con otro término o limpia el filtro."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = PlexohColors.TextSecondary
                )
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(filteredItems, key = { _, item -> "local_music_${item.id}" }) { index, item ->
                val badge = resolveAudioFormatBadge(item)
                val isLosslessBadge = badge == "FLAC" || badge == "WAV" || badge == "ALAC" || badge == "LOSSLESS"
                val isCurrent = playbackState.currentTrack?.let { cur ->
                    cur.title == item.title &&
                        (cur.sourceUrl == item.sourceUrl || cur.directStreamUrl?.contains(item.filePath) == true)
                } == true
                val isPlaying = isCurrent && playbackState.isPlaying

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isCurrent) PlexohColors.ElectricCyanContainer.copy(alpha = 0.55f) else PlexohColors.SurfaceCard,
                    border = BorderStroke(
                        1.dp,
                        when {
                            !item.isFileAvailable -> PlexohColors.Error.copy(alpha = 0.5f)
                            isCurrent -> PlexohColors.ElectricCyan
                            else -> PlexohColors.BorderSubtle
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (isCurrent) onTogglePlayback() else onPlayLocalQueue(filteredItems, index)
                        }
                        .testTag("music_hub_local_item_${item.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(PlexohColors.SurfaceElevated),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!item.thumbnailPath.isNullOrBlank()) {
                                AsyncImage(
                                    model = item.thumbnailPath,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.AudioFile,
                                    contentDescription = null,
                                    tint = PlexohColors.ElectricCyan,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PlexohColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isLosslessBadge) {
                                        PlexohColors.ElectricCyanContainer
                                    } else {
                                        PlexohColors.SurfaceElevated
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (isLosslessBadge) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
                                    )
                                ) {
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isLosslessBadge) PlexohColors.ElectricCyan else PlexohColors.CyberViolet,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                val metaLine = buildString {
                                    if (item.durationSeconds > 0L) {
                                        append(formatHubDuration(item.durationSeconds))
                                        append(" · ")
                                    }
                                    append(item.sizeLabel.ifBlank { item.platform })
                                }
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlexohColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!item.isFileAvailable) {
                                Text(
                                    text = "Archivo no disponible en almacenamiento",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlexohColors.Error
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                if (isCurrent) onTogglePlayback() else onPlayLocalQueue(filteredItems, index)
                            }
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.PauseCircleFilled else Icons.Rounded.PlayCircleFilled,
                                contentDescription = if (isPlaying) "Pausar" else "Reproducir pista local",
                                tint = PlexohColors.ElectricCyan,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.NowPlayingQueueTab(
    state: MusicPlaybackState,
    controller: MusicPlaybackController,
    onQuickDownload: (MediaMetadata, AudioQualityFormat) -> Unit,
    onExpandFullPlayer: () -> Unit,
    onSwitchToExplore: () -> Unit
) {
    val track = state.currentTrack
    if (track == null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Headphones,
                    contentDescription = null,
                    tint = PlexohColors.ElectricCyan,
                    modifier = Modifier.size(52.dp)
                )
                Text(
                    text = "Nada en reproducción ahora",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = PlexohColors.TextPrimary
                )
                Text(
                    text = "Elige una pista en Explorar o en Tu Música para iniciar la reproducción continua.",
                    style = MaterialTheme.typography.bodySmall,
                    color = PlexohColors.TextSecondary
                )
                Button(
                    onClick = onSwitchToExplore,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Text("Explorar música", fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

    val isHiRes = state.sampleRateHz >= 48_000 && (state.isLossless || state.sampleRateHz >= 88_200)

    LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = PlexohColors.SurfaceCard,
                border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    PlexohColors.ElectricCyanContainer.copy(alpha = 0.45f),
                                    PlexohColors.SurfaceCard
                                )
                            )
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(PlexohColors.SurfaceElevated),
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
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = PlexohColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${track.authorOrSite} · ${state.sourceKind.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isHiRes) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = PlexohColors.CyberViolet.copy(alpha = 0.22f),
                                        border = BorderStroke(1.dp, PlexohColors.CyberViolet)
                                    ) {
                                        Text(
                                            text = "HI-RES",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = PlexohColors.CyberViolet,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (state.isLossless) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = PlexohColors.ElectricCyanContainer,
                                        border = BorderStroke(1.dp, PlexohColors.ElectricCyan)
                                    ) {
                                        Text(
                                            text = "LOSSLESS",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = PlexohColors.ElectricCyan,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                state.technicalSummaryLabel?.let { tech ->
                                    Text(
                                        text = tech,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexohColors.ElectricCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Transport strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = controller::toggleShuffle) {
                            Icon(
                                Icons.Rounded.Shuffle,
                                contentDescription = "Aleatorio",
                                tint = if (state.shuffleEnabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                            )
                        }
                        IconButton(onClick = { controller.seekRelative(-10_000L) }) {
                            Icon(Icons.Rounded.Replay10, contentDescription = "Retroceder 10 segundos", tint = PlexohColors.TextPrimary)
                        }
                        IconButton(onClick = controller::playPrevious) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Anterior", tint = PlexohColors.TextPrimary)
                        }
                        Surface(
                            onClick = controller::togglePlayback,
                            shape = CircleShape,
                            color = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
                                    tint = PlexohColors.OnCyan
                                )
                            }
                        }
                        IconButton(onClick = controller::playNext) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Siguiente", tint = PlexohColors.TextPrimary)
                        }
                        IconButton(onClick = { controller.seekRelative(10_000L) }) {
                            Icon(Icons.Rounded.Forward10, contentDescription = "Adelantar 10 segundos", tint = PlexohColors.TextPrimary)
                        }
                        IconButton(onClick = controller::cycleRepeatMode) {
                            Icon(
                                if (state.repeatMode == PlexohRepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                contentDescription = state.repeatMode.label,
                                tint = if (state.repeatMode != PlexohRepeatMode.OFF) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                            )
                        }
                    }

                    if (!track.isLocalFile) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Guardar:",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextSecondary
                            )
                            QUICK_AUDIO_FORMATS.forEach { format ->
                                OutlinedButton(
                                    onClick = { onQuickDownload(track, format) },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.55f))
                                ) {
                                    Text(
                                        text = format.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = PlexohColors.ElectricCyan
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = onExpandFullPlayer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("music_hub_open_full_player"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PlexohColors.ElectricCyan,
                            contentColor = PlexohColors.OnCyan
                        )
                    ) {
                        Icon(Icons.Rounded.Equalizer, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Abrir reproductor completo + Ecualizador", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Text(
                text = "Cola de reproducción (${state.queue.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = PlexohColors.ElectricCyan
            )
        }

        itemsIndexed(
            items = state.queue,
            key = { idx, item -> "hub_q_${idx}_${item.sourceUrl}" }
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
                            .background(PlexohColors.SurfaceElevated)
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

private fun resolveAudioFormatBadge(item: LibraryItem): String {
    val path = item.filePath.trim().lowercase(Locale.US)
    val codec = item.resolutionOrCodec.trim().uppercase(Locale.US)
    return when {
        codec.contains("FLAC") || path.endsWith(".flac") -> "FLAC"
        codec.contains("WAV") || codec.contains("PCM") || path.endsWith(".wav") -> "WAV"
        codec.contains("ALAC") -> "ALAC"
        codec.contains("MP3") || path.endsWith(".mp3") -> "MP3"
        codec.contains("M4A") || path.endsWith(".m4a") -> "M4A"
        codec.contains("AAC") || path.endsWith(".aac") -> "AAC"
        codec.contains("OPUS") || path.endsWith(".opus") -> "OPUS"
        codec.contains("OGG") || path.endsWith(".ogg") -> "OGG"
        codec.isNotBlank() -> codec.take(8)
        else -> "AUDIO"
    }
}

private fun formatHubDuration(seconds: Long): String {
    val total = seconds.coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

@Composable
private fun MusicFormatSelectorDialog(
    title: String,
    onSelect: (AudioQualityFormat) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Selecciona el formato de audio (con metadatos y carátula):",
                    style = MaterialTheme.typography.labelMedium,
                    color = PlexohColors.TextSecondary
                )
                AudioQualityFormat.entries
                    .filter { it != AudioQualityFormat.AAC && it != AudioQualityFormat.M4A }
                    .forEach { format ->
                        Button(
                            onClick = { onSelect(format) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("music_format_option_${format.extension}"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlexohColors.SurfaceElevated,
                                contentColor = PlexohColors.TextPrimary
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(format.label, fontWeight = FontWeight.Bold)
                                Text(format.bitrateHint, style = MaterialTheme.typography.labelSmall, color = PlexohColors.ElectricCyan)
                            }
                        }
                    }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
