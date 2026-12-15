package com.cdgapp.plexoh.ui.components

import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.playback.MediaMimeResolver
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.ui.theme.PlexohColors
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
@Composable
internal fun PlexohVideoPlayerPanel(
    items: List<LibraryItem>,
    initialIndex: Int,
    headers: Map<String, String>,
    playbackSpeed: Float,
    isInPipMode: Boolean,
    mediaCache: PlexohMediaCache,
    onActiveItemChanged: (LibraryItem) -> Unit,
    onError: (String) -> Unit,
    resolveUri: (LibraryItem) -> Uri,
    onCodecFallbackToLibVlc: (Long) -> Unit = {},
    isFullscreen: Boolean = false,
    fillScreenZoom: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onToggleResizeMode: () -> Unit = {},
    onToggleOrientation: () -> Unit = {},
    onRequestInfo: () -> Unit = {},
    onVideoMetricsUpdated: (LiveVideoMetrics) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var currentIndex by remember(items, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    }
    val currentItem = items.getOrNull(currentIndex) ?: return
    val latestItems by rememberUpdatedState(items)
    val latestOnCodecFallback by rememberUpdatedState(onCodecFallbackToLibVlc)
    val latestOnError by rememberUpdatedState(onError)
    val latestOnMetrics by rememberUpdatedState(onVideoMetricsUpdated)

    LaunchedEffect(currentItem) { onActiveItemChanged(currentItem) }

    val exoPlayer = remember(headers) {
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        val trackSelector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setPreferredVideoMimeType("video/avc")
                .build()
        }

        val dataSourceFactory = mediaCache.buildCacheDataSourceFactory(headers)
        ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                playWhenReady = true
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        val isCodecOrContainerError =
                            error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                                hasUnrecognizedInputFormatCause(error)
                        DiagnosticLogger.record("VideoPlayer/Media3", "Error Playback (${error.errorCodeName})", error)
                        if (isCodecOrContainerError) {
                            val resumePosMs = currentPosition.coerceAtLeast(0L)
                            runCatching { stop() }
                            latestOnCodecFallback(resumePosMs)
                        } else {
                            latestOnError("Error de reproducción: ${error.localizedMessage}")
                        }
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val matchedIdx = mediaItem?.mediaId
                            ?.let { id -> latestItems.indexOfFirst { it.id == id } }
                            ?.takeIf { it >= 0 }
                            ?: currentMediaItemIndex
                        if (matchedIdx in latestItems.indices) currentIndex = matchedIdx
                    }
                })
            }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var totalDurationMs by remember { mutableLongStateOf(0L) }
    var isUserSeeking by remember { mutableStateOf(false) }
    var seekSliderValue by remember { mutableFloatStateOf(0f) }
    var controlsVisible by remember { mutableStateOf(true) }
    var videoBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }

    fun publishMetrics(player: ExoPlayer, w: Int = videoWidth, h: Int = videoHeight) {
        val vFmt = player.videoFormat
        val aFmt = player.audioFormat
        val resolvedW = if (w > 0) w else (vFmt?.width?.coerceAtLeast(0) ?: 0)
        val resolvedH = if (h > 0) h else (vFmt?.height?.coerceAtLeast(0) ?: 0)
        latestOnMetrics(
            LiveVideoMetrics(
                width = resolvedW,
                height = resolvedH,
                videoCodec = vFmt?.sampleMimeType ?: vFmt?.codecs,
                audioCodec = aFmt?.sampleMimeType ?: aFmt?.codecs,
                fps = vFmt?.frameRate?.takeIf { it > 0f } ?: 0f,
                videoBitrateBps = vFmt?.bitrate?.takeIf { it > 0 }?.toLong() ?: 0L,
                audioBitrateBps = aFmt?.bitrate?.takeIf { it > 0 }?.toLong() ?: 0L,
                sampleRateHz = aFmt?.sampleRate?.takeIf { it > 0 } ?: 0,
                channels = aFmt?.channelCount?.takeIf { it > 0 } ?: 0
            )
        )
    }

    DisposableEffect(exoPlayer) {
        val stateListener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) totalDurationMs = dur
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isPlaying = exoPlayer.isPlaying
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) totalDurationMs = dur
                if (playbackState == Player.STATE_READY) {
                    publishMetrics(exoPlayer)
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoWidth = videoSize.width
                    videoHeight = videoSize.height
                    publishMetrics(exoPlayer, videoSize.width, videoSize.height)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                publishMetrics(exoPlayer)
            }
        }
        isPlaying = exoPlayer.isPlaying
        isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
        exoPlayer.addListener(stateListener)
        onDispose { exoPlayer.removeListener(stateListener) }
    }

    LaunchedEffect(exoPlayer, isPlaying, controlsVisible, isInPipMode, isUserSeeking) {
        if (!isUserSeeking) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            currentTimeMs = pos
            totalDurationMs = dur
            if (dur > 0L) seekSliderValue = pos.toFloat() / dur.toFloat()
        }
        if (isPlaying && !isInPipMode && (controlsVisible || isUserSeeking)) {
            while (true) {
                delay(500L)
                if (!isUserSeeking) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    currentTimeMs = pos
                    totalDurationMs = dur
                    if (dur > 0L) seekSliderValue = pos.toFloat() / dur.toFloat()
                }
            }
        }
    }

    LaunchedEffect(items, initialIndex) {
        videoWidth = 0
        videoHeight = 0
        val resolvedResult = withContext(Dispatchers.IO) {
            val builtItems = mutableListOf<MediaItem>()
            val targetIdx = initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
            var dashFallbackRequired = false
            var probeFailureMessage: String? = null
            for ((idx, item) in items.withIndex()) {
                val uri = resolveUri(item)
                val uriStr = uri.toString()
                if (uriStr.isBlank()) {
                    if (idx == targetIdx) {
                        probeFailureMessage = "El archivo local ya no existe en el almacenamiento."
                        break
                    }
                    continue
                }
                var resolvedMime = MediaMimeResolver.inferMimeType(uriStr, item.resolutionOrCodec)
                if (idx == targetIdx && MediaMimeResolver.isHttpUri(uriStr) && resolvedMime == null) {
                    val probe = MediaMimeResolver.probeRemoteStream(uriStr, headers)
                    if (probe.isHttpError) {
                        probeFailureMessage = "El enlace de reproducción devolvió HTTP ${probe.statusCode ?: 403}."
                        break
                    } else if (probe.isHtmlPage) {
                        probeFailureMessage = "El enlace de video expiró o devolvió una página web en lugar de un stream."
                        break
                    } else {
                        resolvedMime = probe.mimeType
                        if (probe.isDashManifest) {
                            dashFallbackRequired = true
                            break
                        }
                    }
                } else if (idx == targetIdx && resolvedMime == androidx.media3.common.MimeTypes.APPLICATION_MPD) {
                    dashFallbackRequired = true
                    break
                }
                val builder = MediaItem.Builder()
                    .setUri(uri)
                    .setMediaId(item.id)
                if (!resolvedMime.isNullOrBlank()) {
                    builder.setMimeType(resolvedMime)
                }
                builtItems += builder.build()
            }
            Triple(builtItems, dashFallbackRequired, probeFailureMessage)
        }
        val (mediaItems, dashFallbackRequired, probeFailureMessage) = resolvedResult
        if (probeFailureMessage != null) {
            latestOnError(probeFailureMessage)
            return@LaunchedEffect
        }
        if (dashFallbackRequired) {
            latestOnCodecFallback(0L)
            return@LaunchedEffect
        }
        if (mediaItems.isEmpty()) {
            latestOnError("No hay elementos reproducibles disponibles.")
            return@LaunchedEffect
        }
        val targetItemId = items.getOrNull(initialIndex)?.id
        val safeStartIndex = targetItemId
            ?.let { targetId -> mediaItems.indexOfFirst { it.mediaId == targetId }.takeIf { it >= 0 } }
            ?: initialIndex.coerceIn(0, (mediaItems.size - 1).coerceAtLeast(0))
        exoPlayer.setMediaItems(mediaItems, safeStartIndex, 0L)
        exoPlayer.prepare()
    }

    LaunchedEffect(playbackSpeed) { exoPlayer.setPlaybackSpeed(playbackSpeed) }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (!isInPipMode) exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> if (!isInPipMode) exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    val isPortraitVideo = videoWidth > 0 && videoHeight > 0 && videoHeight > videoWidth
    val baseContainerModifier = when {
        isInPipMode -> Modifier.fillMaxSize().background(Color.Black)
        isFullscreen -> Modifier.fillMaxSize().background(Color.Black)
        isPortraitVideo -> Modifier.fillMaxWidth().height(380.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)
        else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.Black)
    }

    val containerModifier = if (isInPipMode) {
        baseContainerModifier
    } else {
        baseContainerModifier
            .onSizeChanged { videoBoxSize = it }
            .pointerInput(videoBoxSize) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = { offset ->
                        val isRight = offset.x > videoBoxSize.width / 2f
                        val delta = if (isRight) 10_000L else -10_000L
                        val maxDuration = exoPlayer.duration
                        val target = if (maxDuration > 0L) {
                            (exoPlayer.currentPosition + delta).coerceIn(0L, maxDuration)
                        } else {
                            (exoPlayer.currentPosition + delta).coerceAtLeast(0L)
                        }
                        exoPlayer.seekTo(target)
                    }
                )
            }
    }

    val targetResizeMode = if (fillScreenZoom) {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    } else {
        AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    Box(modifier = containerModifier) {
        key(exoPlayer) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = false
                        resizeMode = targetResizeMode
                        player = exoPlayer
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) view.player = exoPlayer
                    if (view.resizeMode != targetResizeMode) view.resizeMode = targetResizeMode
                },
                onRelease = { view -> view.player = null }
            )
        }
        if (isBuffering && !isInPipMode) {
            CircularProgressIndicator(
                color = PlexohColors.ElectricCyan,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        if (!isInPipMode) {
            AnimatedVisibility(
                visible = controlsVisible || !isPlaying,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(0.45f), Color.Transparent, Color.Black.copy(0.82f))
                            )
                        )
                        .let { mod ->
                            if (isFullscreen) mod.statusBarsPadding().navigationBarsPadding() else mod
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isFullscreen) {
                            IconButton(
                                onClick = onRequestInfo,
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                            ) {
                                Icon(Icons.Rounded.Info, contentDescription = "Información técnica", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = onToggleOrientation,
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                            ) {
                                Icon(Icons.Rounded.ScreenRotation, contentDescription = "Rotar pantalla", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(
                            onClick = onToggleResizeMode,
                            modifier = Modifier
                                .size(38.dp)
                                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                        ) {
                            Icon(
                                Icons.Rounded.AspectRatio,
                                contentDescription = if (fillScreenZoom) "Ajustar pantalla" else "Rellenar pantalla",
                                tint = if (fillScreenZoom) PlexohColors.ElectricCyan else Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = onToggleFullscreen,
                            modifier = Modifier
                                .size(38.dp)
                                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                                .testTag("video_fullscreen_btn")
                        ) {
                            Icon(
                                imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                contentDescription = if (isFullscreen) "Salir de pantalla completa" else "Pantalla completa",
                                tint = PlexohColors.ElectricCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { exoPlayer.seekToPreviousMediaItem() },
                            enabled = exoPlayer.hasPreviousMediaItem()
                        ) {
                            Icon(Icons.Rounded.SkipPrevious, null, tint = Color.White)
                        }
                        IconButton(
                            onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                            modifier = Modifier
                                .size(64.dp)
                                .background(PlexohColors.ElectricCyan, CircleShape)
                        ) {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                null,
                                tint = PlexohColors.OnCyan,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        IconButton(
                            onClick = { exoPlayer.seekToNextMediaItem() },
                            enabled = exoPlayer.hasNextMediaItem()
                        ) {
                            Icon(Icons.Rounded.SkipNext, null, tint = Color.White)
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(12.dp)
                    ) {
                        Slider(
                            value = seekSliderValue,
                            onValueChange = { seekSliderValue = it; isUserSeeking = true },
                            onValueChangeFinished = {
                                exoPlayer.seekTo((seekSliderValue * totalDurationMs).toLong())
                                isUserSeeking = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = PlexohColors.ElectricCyan,
                                activeTrackColor = PlexohColors.ElectricCyan
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(formatPlayerTime(currentTimeMs), style = MaterialTheme.typography.labelSmall, color = Color.White)
                            val dimText = if (videoWidth > 0 && videoHeight > 0) " • ${videoWidth}x${videoHeight}" else ""
                            Text(
                                "Media3$dimText • ${formatPlayerTime(totalDurationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.ElectricCyan
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun hasUnrecognizedInputFormatCause(error: PlaybackException): Boolean {
    var cursor: Throwable? = error.cause
    var depth = 0
    while (cursor != null && depth < 8) {
        if (cursor is androidx.media3.exoplayer.source.UnrecognizedInputFormatException) {
            return true
        }
        cursor = cursor.cause
        depth++
    }
    return false
}

private fun formatPlayerTime(m: Long): String = String.format(Locale.US, "%02d:%02d", (m / 60000), (m % 60000 / 1000))
