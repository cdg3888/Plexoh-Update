package com.cdgapp.plexoh.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.playback.MediaMimeResolver
import com.cdgapp.plexoh.data.playback.MediaTechnicalInfo
import com.cdgapp.plexoh.data.playback.MediaTechnicalInfoExtractor
import com.cdgapp.plexoh.data.playback.PlexohAudioEffectsManager
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.data.playback.SmartPlayerStrategy
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.VideoPlayerEngine
import com.cdgapp.plexoh.ui.state.ActiveVideoRequest
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import com.cdgapp.plexoh.ui.state.PlexohActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohColors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MediaPlayerEngineEntryPoint {
    fun newPipeMediaEngine(): NewPipeMediaEngine
}

data class LiveVideoMetrics(
    val width: Int = 0,
    val height: Int = 0,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val fps: Float = 0f,
    val videoBitrateBps: Long = 0L,
    val audioBitrateBps: Long = 0L,
    val sampleRateHz: Int = 0,
    val channels: Int = 0
)

@Composable
fun MediaPlayerDialog(
    item: LibraryItem,
    headers: Map<String, String> = emptyMap(),
    playlist: List<LibraryItem> = emptyList(),
    allowExternalShare: Boolean = true,
    onDismiss: () -> Unit,
    onError: (String) -> Unit,
    onCastClick: ((LibraryItem) -> Unit)? = null
) {
    val coordinator = LocalActivityCoordinator.current ?: return
    val castAction: (LibraryItem) -> Unit = onCastClick ?: { selectedItem ->
        val streamUrl = selectedItem.filePath.trim().ifBlank { selectedItem.sourceUrl }
        coordinator.requestScreencast(
            streamUrl = streamUrl,
            title = selectedItem.title,
            mimeType = MediaMimeResolver.inferMimeType(
                streamUrl,
                selectedItem.resolutionOrCodec
            ) ?: "video/mp4",
            headers = headers
        )
    }
    val request = remember(item, headers, playlist, allowExternalShare, castAction) {
        ActiveVideoRequest(
            item = item,
            headers = headers,
            playlist = playlist,
            allowExternalShare = allowExternalShare,
            onDismiss = onDismiss,
            onError = onError,
            onCastClick = castAction
        )
    }

    LaunchedEffect(request) {
        coordinator.showVideoPlayer(request)
    }

    DisposableEffect(item.id) {
        onDispose {
            if (coordinator.activeVideoRequest.value?.item?.id == item.id) {
                coordinator.hideVideoPlayer()
            }
        }
    }
}

@Composable
fun PlexohVideoPlayerOverlay(
    request: ActiveVideoRequest,
    mediaCache: PlexohMediaCache,
    activityCoordinator: PlexohActivityCoordinator,
    audioEffectsManager: PlexohAudioEffectsManager = remember { PlexohAudioEffectsManager() },
    preferredEngine: VideoPlayerEngine = VideoPlayerEngine.AUTO
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val uiScope = rememberCoroutineScope()
    val isInPipMode by activityCoordinator.isInPipMode.collectAsStateWithLifecycle()
    val fallbackItemIds by activityCoordinator.libVlcFallbackItemIds.collectAsStateWithLifecycle()

    val items = remember(request.item, request.playlist) {
        if (request.playlist.isNotEmpty()) request.playlist else listOf(request.item)
    }
    val startIndex = remember(request.item, items) {
        items.indexOfFirst { it.id == request.item.id }.coerceAtLeast(0)
    }
    var activeItem by remember(request.item) { mutableStateOf(request.item) }
    var activeIndex by remember(request.item.id, startIndex) { mutableIntStateOf(startIndex) }
    var resumePositionMs by remember(request.item.id) { mutableLongStateOf(0L) }

    var isFullscreen by remember(request.item.id) { mutableStateOf(false) }
    var fillScreenZoom by remember(request.item.id) { mutableStateOf(false) }
    var forceLandscape by remember(request.item.id) { mutableStateOf(false) }
    var liveMetrics by remember(activeItem.id) { mutableStateOf(LiveVideoMetrics()) }
    var showTechInfo by remember { mutableStateOf(false) }
    var techInfo by remember { mutableStateOf<MediaTechnicalInfo?>(null) }

    val handleActiveItemChanged: (LibraryItem) -> Unit = { changed ->
        activeItem = changed
        val idx = items.indexOfFirst { it.id == changed.id }
        if (idx >= 0) activeIndex = idx
    }

    val isAudioOnly = remember(activeItem) {
        val path = activeItem.filePath.lowercase(Locale.US)
        activeItem.category == MediaCategory.AUDIO ||
            path.endsWith(".mp3") ||
            path.endsWith(".m4a") ||
            path.endsWith(".flac") ||
            path.endsWith(".wav") ||
            path.endsWith(".aac") ||
            path.endsWith(".ogg") ||
            path.endsWith(".opus") ||
            activeItem.platform.equals("MUSIC_HUB", ignoreCase = true)
    }

    val isImageOnly = remember(activeItem) {
        val path = activeItem.filePath.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        val codec = activeItem.resolutionOrCodec.uppercase(Locale.US)
        codec.startsWith("IMG") ||
            path.endsWith(".jpg") ||
            path.endsWith(".jpeg") ||
            path.endsWith(".png") ||
            path.endsWith(".webp") ||
            path.endsWith(".avif") ||
            path.endsWith(".gif")
    }

    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var showSpeedMenu by remember { mutableStateOf(false) }

    val useLibVlc = remember(activeItem, preferredEngine, fallbackItemIds) {
        SmartPlayerStrategy.decideEngine(
            item = activeItem,
            preference = preferredEngine,
            media3FallbackItemIds = fallbackItemIds
        ) == VideoPlayerEngine.LIBVLC
    }

    LaunchedEffect(liveMetrics.width, liveMetrics.height) {
        if (liveMetrics.width > 0 && liveMetrics.height > 0) {
            activityCoordinator.setPipAspectRatio(liveMetrics.width, liveMetrics.height)
        }
    }

    val originalOrientation = remember(activity) {
        activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    SideEffect {
        if (activity != null) {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            if (isFullscreen && !isInPipMode) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = if (forceLandscape) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    originalOrientation
                }
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = originalOrientation
            }
        }
    }

    DisposableEffect(activity, originalOrientation) {
        onDispose {
            if (activity != null) {
                WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = originalOrientation
            }
        }
    }

    BackHandler(enabled = !isInPipMode) {
        if (isFullscreen) {
            isFullscreen = false
            forceLandscape = false
        } else {
            request.onDismiss()
        }
    }

    fun openTechnicalInfoDialog() {
        uiScope.launch {
            techInfo = MediaTechnicalInfoExtractor.extract(
                context = context,
                item = activeItem,
                liveVideoWidth = liveMetrics.width,
                liveVideoHeight = liveMetrics.height,
                liveVideoCodec = liveMetrics.videoCodec,
                liveAudioCodec = liveMetrics.audioCodec,
                liveFps = liveMetrics.fps,
                liveVideoBitrateBps = liveMetrics.videoBitrateBps,
                liveAudioBitrateBps = liveMetrics.audioBitrateBps,
                liveSampleRateHz = liveMetrics.sampleRateHz,
                liveChannels = liveMetrics.channels
            )
            showTechInfo = true
        }
    }

    fun toggleFullscreen() {
        val next = !isFullscreen
        isFullscreen = next
        if (next) {
            val isLandscapeVideo = liveMetrics.width > liveMetrics.height && liveMetrics.width > 0
            forceLandscape = isLandscapeVideo
        } else {
            forceLandscape = false
        }
    }

    if (isInPipMode && !isAudioOnly && !isImageOnly) {
        if (useLibVlc) {
            LibVlcVideoPlayerPanel(
                items = items,
                initialIndex = activeIndex,
                headers = request.headers,
                playbackSpeed = playbackSpeed,
                isInPipMode = true,
                onActiveItemChanged = handleActiveItemChanged,
                onError = request.onError,
                resolveUri = ::resolvePlayableUri,
                initialPositionMs = resumePositionMs,
                onVideoMetricsUpdated = { liveMetrics = it }
            )
        } else {
            PlexohVideoPlayerPanel(
                items = items,
                initialIndex = activeIndex,
                headers = request.headers,
                playbackSpeed = playbackSpeed,
                isInPipMode = true,
                mediaCache = mediaCache,
                onActiveItemChanged = handleActiveItemChanged,
                onError = request.onError,
                resolveUri = ::resolvePlayableUri,
                onCodecFallbackToLibVlc = { posMs ->
                    resumePositionMs = posMs
                    activityCoordinator.markMedia3CodecFallback(activeItem.id)
                },
                onVideoMetricsUpdated = { liveMetrics = it }
            )
        }
        return
    }

    if (isFullscreen && !isAudioOnly && !isImageOnly) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            if (useLibVlc) {
                LibVlcVideoPlayerPanel(
                    items = items,
                    initialIndex = activeIndex,
                    headers = request.headers,
                    playbackSpeed = playbackSpeed,
                    isInPipMode = false,
                    onActiveItemChanged = handleActiveItemChanged,
                    onError = request.onError,
                    resolveUri = ::resolvePlayableUri,
                    initialPositionMs = resumePositionMs,
                    isFullscreen = true,
                    fillScreenZoom = fillScreenZoom,
                    onToggleFullscreen = ::toggleFullscreen,
                    onToggleResizeMode = { fillScreenZoom = !fillScreenZoom },
                    onToggleOrientation = { forceLandscape = !forceLandscape },
                    onRequestInfo = ::openTechnicalInfoDialog,
                    onVideoMetricsUpdated = { liveMetrics = it }
                )
            } else {
                PlexohVideoPlayerPanel(
                    items = items,
                    initialIndex = activeIndex,
                    headers = request.headers,
                    playbackSpeed = playbackSpeed,
                    isInPipMode = false,
                    mediaCache = mediaCache,
                    onActiveItemChanged = handleActiveItemChanged,
                    onError = request.onError,
                    resolveUri = ::resolvePlayableUri,
                    onCodecFallbackToLibVlc = { posMs ->
                        resumePositionMs = posMs
                        activityCoordinator.markMedia3CodecFallback(activeItem.id)
                    },
                    isFullscreen = true,
                    fillScreenZoom = fillScreenZoom,
                    onToggleFullscreen = ::toggleFullscreen,
                    onToggleResizeMode = { fillScreenZoom = !fillScreenZoom },
                    onToggleOrientation = { forceLandscape = !forceLandscape },
                    onRequestInfo = ::openTechnicalInfoDialog,
                    onVideoMetricsUpdated = { liveMetrics = it }
                )
            }
        }
        if (showTechInfo && techInfo != null) {
            MediaTechnicalInfoDialog(
                info = techInfo!!,
                engineLabel = if (useLibVlc) "LibVLC" else "Media3 / ExoPlayer",
                onDismiss = { showTechInfo = false }
            )
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            .statusBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(20.dp),
            color = PlexohColors.SurfaceCard,
            border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeItem.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = PlexohColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${activeItem.resolutionOrCodec} • ${activeItem.sizeLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = ::openTechnicalInfoDialog,
                            modifier = Modifier.testTag("player_tech_info_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = "Información técnica",
                                tint = PlexohColors.ElectricCyan
                            )
                        }
                        if (!isImageOnly) {
                            Box {
                                Surface(
                                    onClick = { showSpeedMenu = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = PlexohColors.SurfaceElevated,
                                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                    modifier = Modifier.testTag("player_speed_button")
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
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "${playbackSpeed}x",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = PlexohColors.TextPrimary
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = showSpeedMenu,
                                    onDismissRequest = { showSpeedMenu = false },
                                    modifier = Modifier.background(PlexohColors.SurfaceElevated)
                                ) {
                                    listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                                        DropdownMenuItem(
                                            text = { Text("${speed}x", color = PlexohColors.TextPrimary) },
                                            onClick = {
                                                playbackSpeed = speed
                                                showSpeedMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        if (!isAudioOnly && !isImageOnly) {
                            IconButton(
                                onClick = ::toggleFullscreen,
                                modifier = Modifier.testTag("player_header_fullscreen_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Fullscreen,
                                    contentDescription = "Pantalla completa",
                                    tint = PlexohColors.ElectricCyan
                                )
                            }
                            request.onCastClick?.let { onCast ->
                                IconButton(
                                    onClick = { onCast(activeItem) },
                                    modifier = Modifier.testTag("player_cast_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Cast,
                                        contentDescription = "Transmitir a TV",
                                        tint = PlexohColors.ElectricCyan
                                    )
                                }
                            }
                            IconButton(
                                onClick = { activityCoordinator.requestEnterPip() },
                                modifier = Modifier.testTag("player_pip_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PictureInPictureAlt,
                                    contentDescription = "Picture in Picture",
                                    tint = PlexohColors.ElectricCyan
                                )
                            }
                        }
                        IconButton(
                            onClick = request.onDismiss,
                            modifier = Modifier.testTag("player_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cerrar",
                                tint = PlexohColors.TextSecondary
                            )
                        }
                    }
                }

                if (isImageOnly) {
                    val imageUri = remember(activeItem) {
                        resolvePlayableUri(activeItem)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = imageUri,
                            contentDescription = activeItem.title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else if (isAudioOnly) {
                    AudioOnlyMedia3Panel(
                        items = items,
                        startIndex = startIndex,
                        headers = request.headers,
                        playbackSpeed = playbackSpeed,
                        mediaCache = mediaCache,
                        audioEffectsManager = audioEffectsManager,
                        onActiveItemChanged = handleActiveItemChanged,
                        onAudioMetricsUpdated = { liveMetrics = it },
                        onError = request.onError
                    )
                } else if (useLibVlc) {
                    LibVlcVideoPlayerPanel(
                        items = items,
                        initialIndex = activeIndex,
                        headers = request.headers,
                        playbackSpeed = playbackSpeed,
                        isInPipMode = false,
                        onActiveItemChanged = handleActiveItemChanged,
                        onError = request.onError,
                        resolveUri = ::resolvePlayableUri,
                        initialPositionMs = resumePositionMs,
                        isFullscreen = false,
                        fillScreenZoom = fillScreenZoom,
                        onToggleFullscreen = ::toggleFullscreen,
                        onToggleResizeMode = { fillScreenZoom = !fillScreenZoom },
                        onToggleOrientation = { forceLandscape = !forceLandscape },
                        onRequestInfo = ::openTechnicalInfoDialog,
                        onVideoMetricsUpdated = { liveMetrics = it }
                    )
                } else {
                    PlexohVideoPlayerPanel(
                        items = items,
                        initialIndex = activeIndex,
                        headers = request.headers,
                        playbackSpeed = playbackSpeed,
                        isInPipMode = false,
                        mediaCache = mediaCache,
                        onActiveItemChanged = handleActiveItemChanged,
                        onError = request.onError,
                        resolveUri = ::resolvePlayableUri,
                        onCodecFallbackToLibVlc = { posMs ->
                            resumePositionMs = posMs
                            activityCoordinator.markMedia3CodecFallback(activeItem.id)
                        },
                        isFullscreen = false,
                        fillScreenZoom = fillScreenZoom,
                        onToggleFullscreen = ::toggleFullscreen,
                        onToggleResizeMode = { fillScreenZoom = !fillScreenZoom },
                        onToggleOrientation = { forceLandscape = !forceLandscape },
                        onRequestInfo = ::openTechnicalInfoDialog,
                        onVideoMetricsUpdated = { liveMetrics = it }
                    )
                }

                if (request.allowExternalShare) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { openExternally(context, activeItem, request.onError) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.ElectricCyan
                            )
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Abrir externo")
                        }

                        OutlinedButton(
                            onClick = { shareFile(context, activeItem, request.onError) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.TextPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Compartir")
                        }
                    }
                }
            }
        }
    }

    if (showTechInfo && techInfo != null) {
        val engineLabel = when {
            isImageOnly -> "Visor de imagen"
            isAudioOnly -> "Media3 Audio + AudioFX"
            useLibVlc -> "LibVLC"
            else -> "Media3 / ExoPlayer"
        }
        MediaTechnicalInfoDialog(
            info = techInfo!!,
            engineLabel = engineLabel,
            onDismiss = { showTechInfo = false }
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun AudioOnlyMedia3Panel(
    items: List<LibraryItem>,
    startIndex: Int,
    headers: Map<String, String>,
    playbackSpeed: Float,
    mediaCache: PlexohMediaCache,
    audioEffectsManager: PlexohAudioEffectsManager,
    onActiveItemChanged: (LibraryItem) -> Unit,
    onAudioMetricsUpdated: (LiveVideoMetrics) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val panelScope = rememberCoroutineScope()
    val newPipeEngine = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            MediaPlayerEngineEntryPoint::class.java
        ).newPipeMediaEngine()
    }
    val retried403Ids = remember(items) { mutableSetOf<String>() }
    val eqState by audioEffectsManager.state.collectAsStateWithLifecycle()
    val mediaItems = remember(items) {
        items.mapNotNull { target ->
            val uri = resolvePlayableUri(target)
            if (uri == Uri.EMPTY) return@mapNotNull null
            val mime = MediaMimeResolver.inferMimeType(uri.toString(), target.resolutionOrCodec)
            MediaItem.Builder()
                .setUri(uri)
                .setMediaId(target.id)
                .apply {
                    if (!mime.isNullOrBlank()) setMimeType(mime)
                }
                .build()
        }
    }

    var currentIndex by remember(items, startIndex) {
        mutableIntStateOf(startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isUserSeeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }
    var showEqualizer by remember { mutableStateOf(true) }

    val exoPlayer = remember(mediaItems, headers) {
        val dataSourceFactory = mediaCache.buildCacheDataSourceFactory(headers)
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        val trackSelector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
        }

        ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    LaunchedEffect(exoPlayer, items, startIndex, headers) {
        val targetItemId = items.getOrNull(startIndex)?.id
        if (mediaItems.isEmpty() || (targetItemId != null && mediaItems.none { it.mediaId == targetItemId })) {
            onError("El archivo de audio ya no existe o no es reproducible.")
            return@LaunchedEffect
        }
        var targetFailureMessage: String? = null
        val resolvedMediaItems = withContext(Dispatchers.IO) {
            mediaItems.mapNotNull { item ->
                val uriStr = item.localConfiguration?.uri?.toString().orEmpty()
                val existingMime = item.localConfiguration?.mimeType
                if (item.mediaId == targetItemId && MediaMimeResolver.isHttpUri(uriStr) && existingMime == null) {
                    var activeUri = uriStr
                    var probe = MediaMimeResolver.probeRemoteStream(activeUri, headers)
                    if (probe.isHttpError && probe.statusCode == 403 && retried403Ids.add(item.mediaId)) {
                        mediaCache.removeCachedUrl(activeUri)
                        val matchingItem = items.firstOrNull { it.id == item.mediaId }
                        val freshUrl = matchingItem?.sourceUrl
                            ?.takeIf { newPipeEngine.supportsUrl(it) }
                            ?.let { newPipeEngine.resolveAudioUrl(it, forceRefresh = true).getOrNull() }
                        if (!freshUrl.isNullOrBlank()) {
                            activeUri = freshUrl
                            probe = MediaMimeResolver.probeRemoteStream(activeUri, headers)
                        }
                    }
                    when {
                        probe.isHttpError -> {
                            targetFailureMessage = "El enlace de audio devolvió HTTP ${probe.statusCode ?: 403}."
                            null
                        }
                        probe.isHtmlPage -> {
                            targetFailureMessage = "El enlace de audio expiró o devolvió una página web en lugar de audio."
                            null
                        }
                        else -> item.buildUpon()
                            .setUri(Uri.parse(activeUri))
                            .apply {
                                val resolvedMime = probe.mimeType ?: MediaMimeResolver.inferMimeType(activeUri)
                                if (!resolvedMime.isNullOrBlank()) setMimeType(resolvedMime)
                            }
                            .build()
                    }
                } else {
                    item
                }
            }
        }
        if (targetFailureMessage != null) {
            onError(targetFailureMessage!!)
            return@LaunchedEffect
        }
        if (resolvedMediaItems.isEmpty()) {
            onError("No hay pistas de audio reproducibles disponibles.")
            return@LaunchedEffect
        }
        val resolvedStartIndex = targetItemId
            ?.let { targetId -> resolvedMediaItems.indexOfFirst { it.mediaId == targetId }.takeIf { it >= 0 } }
            ?: 0
        exoPlayer.setMediaItems(resolvedMediaItems, resolvedStartIndex, 0L)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    val currentItem = items.getOrNull(currentIndex) ?: items.first()
    LaunchedEffect(currentItem) {
        onActiveItemChanged(currentItem)
    }

    DisposableEffect(exoPlayer) {
        var attachedSessionId = exoPlayer.audioSessionId
        if (attachedSessionId > 0) {
            audioEffectsManager.attachSession(attachedSessionId)
        }
        val listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (attachedSessionId > 0 && attachedSessionId != audioSessionId) {
                    audioEffectsManager.detachSession(attachedSessionId)
                    attachedSessionId = 0
                }
                if (audioSessionId > 0) {
                    attachedSessionId = audioSessionId
                    audioEffectsManager.attachSession(audioSessionId)
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) durationMs = dur
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isPlaying = exoPlayer.isPlaying
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) durationMs = dur
                if (playbackState == Player.STATE_READY) {
                    val aFmt = exoPlayer.audioFormat
                    onAudioMetricsUpdated(
                        LiveVideoMetrics(
                            audioCodec = aFmt?.sampleMimeType ?: aFmt?.codecs,
                            audioBitrateBps = aFmt?.bitrate?.takeIf { it > 0 }?.toLong() ?: 0L,
                            sampleRateHz = aFmt?.sampleRate?.takeIf { it > 0 } ?: 0,
                            channels = aFmt?.channelCount?.takeIf { it > 0 } ?: 0
                        )
                    )
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val matchedIdx = mediaItem?.mediaId
                    ?.let { id -> items.indexOfFirst { it.id == id } }
                    ?.takeIf { it >= 0 }
                    ?: exoPlayer.currentMediaItemIndex
                if (matchedIdx in items.indices) currentIndex = matchedIdx
            }

            override fun onPlayerError(error: PlaybackException) {
                val activeItem = items.getOrNull(currentIndex)
                if (mediaCache.isHttp403Error(error) &&
                    activeItem != null &&
                    retried403Ids.add(activeItem.id)
                ) {
                    val itemIdx = exoPlayer.currentMediaItemIndex.takeIf { it >= 0 } ?: currentIndex
                    val failingItem = exoPlayer.currentMediaItem
                    val failingUri = failingItem?.localConfiguration?.uri?.toString()
                    val resumePos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    DiagnosticLogger.record(
                        "AudioPlayer/Media3",
                        "HTTP 403 detectado; invalidando caché y reintentando (1 reintento)",
                        error
                    )
                    mediaCache.removeCachedUrl(failingUri)
                    panelScope.launch {
                        val freshUrl = if (newPipeEngine.supportsUrl(activeItem.sourceUrl)) {
                            newPipeEngine.resolveAudioUrl(activeItem.sourceUrl, forceRefresh = true).getOrNull()
                        } else {
                            null
                        }
                        if (!freshUrl.isNullOrBlank() && failingItem != null && itemIdx in 0 until exoPlayer.mediaItemCount) {
                            val freshMime = MediaMimeResolver.inferMimeType(freshUrl, activeItem.resolutionOrCodec)
                            val refreshedItem = failingItem.buildUpon()
                                .setUri(Uri.parse(freshUrl))
                                .apply {
                                    if (!freshMime.isNullOrBlank()) setMimeType(freshMime)
                                }
                                .build()
                            exoPlayer.replaceMediaItem(itemIdx, refreshedItem)
                            exoPlayer.seekTo(itemIdx, resumePos)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        } else if (!newPipeEngine.supportsUrl(activeItem.sourceUrl) && exoPlayer.mediaItemCount > 0) {
                            exoPlayer.seekTo(itemIdx.coerceIn(0, exoPlayer.mediaItemCount - 1), resumePos)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        } else {
                            onError("Error de audio (HTTP 403): ${error.localizedMessage}")
                        }
                    }
                    return
                }
                DiagnosticLogger.record("AudioPlayer/Media3", "Error de reproducción", error)
                onError("Error de audio: ${error.localizedMessage}")
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            val session = attachedSessionId.takeIf { it > 0 } ?: exoPlayer.audioSessionId
            if (session > 0) {
                audioEffectsManager.detachSession(session)
            }
            attachedSessionId = 0
            exoPlayer.stop()
            exoPlayer.release()
        }
    }

    LaunchedEffect(playbackSpeed) {
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }

    LaunchedEffect(exoPlayer, isPlaying, isUserSeeking) {
        if (!isUserSeeking) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            currentPosMs = pos
            durationMs = dur
            if (dur > 0L) seekFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        }
        if (isPlaying) {
            while (true) {
                delay(250L)
                if (!isUserSeeking) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    currentPosMs = pos
                    durationMs = dur
                    if (dur > 0L) seekFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Modern Artwork & Metadata Showcase
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            PlexohColors.ElectricCyanContainer.copy(alpha = 0.55f),
                            PlexohColors.SurfaceElevated
                        )
                    )
                )
                .border(1.dp, PlexohColors.BorderSubtle, RoundedCornerShape(18.dp))
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(136.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(PlexohColors.SurfaceCard)
                        .border(1.5.dp, PlexohColors.ElectricCyan.copy(alpha = 0.65f), RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!currentItem.thumbnailPath.isNullOrBlank()) {
                        AsyncImage(
                            model = currentItem.thumbnailPath,
                            contentDescription = currentItem.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(56.dp)
                        )
                    }
                    if (isBuffering) {
                        CircularProgressIndicator(
                            color = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = PlexohColors.ElectricCyanContainer
                    ) {
                        Text(
                            text = currentItem.resolutionOrCodec.ifBlank { "AUDIO" },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = PlexohColors.ElectricCyan,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (items.size > 1) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = PlexohColors.SurfaceCard
                        ) {
                            Text(
                                text = "Pista ${currentIndex + 1} / ${items.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Interactive Seek Bar
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Slider(
                value = seekFraction,
                onValueChange = { frac ->
                    isUserSeeking = true
                    seekFraction = frac
                },
                onValueChangeFinished = {
                    val target = (seekFraction * durationMs.coerceAtLeast(1L)).toLong()
                    exoPlayer.seekTo(target)
                    currentPosMs = target
                    isUserSeeking = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = PlexohColors.ElectricCyan,
                    activeTrackColor = PlexohColors.ElectricCyan,
                    inactiveTrackColor = PlexohColors.SurfaceElevated
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatAudioTime(currentPosMs), style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
                Text(formatAudioTime(durationMs), style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
            }
        }

        // Full Transport Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    shuffleEnabled = !shuffleEnabled
                    exoPlayer.shuffleModeEnabled = shuffleEnabled
                },
                modifier = Modifier.testTag("audio_shuffle_button")
            ) {
                Icon(
                    Icons.Rounded.Shuffle,
                    contentDescription = "Aleatorio",
                    tint = if (shuffleEnabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                )
            }
            IconButton(
                onClick = {
                    val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                    exoPlayer.seekTo(target)
                    currentPosMs = target
                }
            ) {
                Icon(Icons.Rounded.Replay10, contentDescription = "Retroceder 10 segundos", tint = PlexohColors.TextPrimary)
            }
            IconButton(
                onClick = { exoPlayer.seekToPreviousMediaItem() },
                enabled = exoPlayer.hasPreviousMediaItem()
            ) {
                Icon(
                    Icons.Rounded.SkipPrevious,
                    contentDescription = "Anterior",
                    tint = if (exoPlayer.hasPreviousMediaItem()) PlexohColors.TextPrimary else PlexohColors.TextSecondary.copy(alpha = 0.4f),
                    modifier = Modifier.size(30.dp)
                )
            }
            Surface(
                onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                shape = CircleShape,
                color = PlexohColors.ElectricCyan,
                modifier = Modifier
                    .size(58.dp)
                    .testTag("audio_play_pause_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                        tint = PlexohColors.OnCyan,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            IconButton(
                onClick = { exoPlayer.seekToNextMediaItem() },
                enabled = exoPlayer.hasNextMediaItem()
            ) {
                Icon(
                    Icons.Rounded.SkipNext,
                    contentDescription = "Siguiente",
                    tint = if (exoPlayer.hasNextMediaItem()) PlexohColors.TextPrimary else PlexohColors.TextSecondary.copy(alpha = 0.4f),
                    modifier = Modifier.size(30.dp)
                )
            }
            IconButton(
                onClick = {
                    val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                    val target = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                    exoPlayer.seekTo(target)
                    currentPosMs = target
                }
            ) {
                Icon(Icons.Rounded.Forward10, contentDescription = "Adelantar 10 segundos", tint = PlexohColors.TextPrimary)
            }
            IconButton(
                onClick = {
                    repeatMode = when (repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    exoPlayer.repeatMode = repeatMode
                },
                modifier = Modifier.testTag("audio_repeat_button")
            ) {
                Icon(
                    imageVector = if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repetir",
                    tint = if (repeatMode != Player.REPEAT_MODE_OFF) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                )
            }
        }

        // Toggle Equalizer Row
        Surface(
            onClick = { showEqualizer = !showEqualizer },
            shape = RoundedCornerShape(12.dp),
            color = if (showEqualizer || eqState.enabled) PlexohColors.ElectricCyanContainer else PlexohColors.SurfaceElevated,
            border = BorderStroke(
                1.dp,
                if (showEqualizer || eqState.enabled) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("audio_equalizer_toggle")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (showEqualizer) "Ocultar Ecualizador integrado" else "Abrir Ecualizador integrado",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = PlexohColors.TextPrimary
                    )
                }
                Text(
                    text = if (eqState.enabled) "Activo" else "Inactivo",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (eqState.enabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                )
            }
        }

        AnimatedVisibility(visible = showEqualizer) {
            PlexohEqualizerPanel(
                state = eqState,
                manager = audioEffectsManager
            )
        }
    }
}

private fun formatAudioTime(millis: Long): String {
    if (millis <= 0L) return "0:00"
    val totalSec = millis / 1000L
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

private fun resolvePlayableUri(item: LibraryItem): Uri {
    val path = item.filePath.trim()
    if (path.startsWith("content://", ignoreCase = true) ||
        path.startsWith("http://", ignoreCase = true) ||
        path.startsWith("https://", ignoreCase = true)
    ) {
        return Uri.parse(path)
    }
    if (path.isNotBlank()) {
        val file = File(path.removePrefix("file://"))
        return if (file.exists()) Uri.fromFile(file) else Uri.EMPTY
    }
    return item.sourceUrl.trim().takeIf { it.isNotBlank() }?.let(Uri::parse) ?: Uri.EMPTY
}

private fun shareUriForFile(context: Context, item: LibraryItem): Uri? {
    val path = item.filePath
    if (path.startsWith("content://", ignoreCase = true)) {
        return Uri.parse(path)
    }
    val file = File(path)
    if (!file.exists()) return null
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun mimeTypeFor(item: LibraryItem): String {
    val path = item.filePath.lowercase()
    val codec = item.resolutionOrCodec.uppercase()
    if (codec.startsWith("IMG") ||
        path.endsWith(".jpg") ||
        path.endsWith(".jpeg") ||
        path.endsWith(".png") ||
        path.endsWith(".webp") ||
        path.endsWith(".gif")
    ) {
        return "image/*"
    }
    return when (item.category) {
        MediaCategory.AUDIO -> "audio/*"
        MediaCategory.VIDEO -> "video/*"
        MediaCategory.IMAGE -> "image/*"
        MediaCategory.OTHERS -> "*/*"
        MediaCategory.BATCH -> "*/*"
    }
}

private fun openExternally(context: Context, item: LibraryItem, onError: (String) -> Unit) {
    val uri = shareUriForFile(context, item) ?: run {
        onError("Archivo local no encontrado en el dispositivo")
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeTypeFor(item))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Abrir con")) }
        .onFailure { onError("No hay una aplicación compatible para abrir el archivo") }
}

private fun shareFile(context: Context, item: LibraryItem, onError: (String) -> Unit) {
    val uri = shareUriForFile(context, item) ?: run {
        onError("Archivo local no encontrado para compartir")
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeTypeFor(item)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Compartir archivo")) }
        .onFailure { onError("No se pudo compartir el archivo") }
}
