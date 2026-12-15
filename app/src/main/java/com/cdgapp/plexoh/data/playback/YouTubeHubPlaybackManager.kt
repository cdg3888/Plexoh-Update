package com.cdgapp.plexoh.data.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.TargetPreloadStatusControl
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.TrackSelector
import androidx.core.content.ContextCompat
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeSubtitleTrack
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import com.cdgapp.plexoh.domain.model.SponsorSegment
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class YouTubePreloadRequest(
    val sourceUrl: String,
    val videoUrl: String,
    val title: String = "",
    val author: String = "",
    val thumbnailUrl: String? = null,
    val index: Int,
    val subtitles: List<YouTubeSubtitleTrack> = emptyList(),
    val enableSubtitles: Boolean = false,
    val preferredSubtitleLanguage: String? = null,
    val httpHeaders: Map<String, String> = emptyMap()
)

data class YouTubeHubNowPlaying(
    val sourceUrl: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val isShort: Boolean,
    val isMusicContent: Boolean = false
)

data class YouTubeHubPlaybackState(
    val nowPlaying: YouTubeHubNowPlaying? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackState: Int = Player.STATE_IDLE,
    val positionMillis: Long = 0L,
    val bufferedPositionMillis: Long = 0L,
    val durationMillis: Long = 0L,
    val errorMessage: String? = null,
    val isMuted: Boolean = false,
    val subtitlesEnabled: Boolean = false,
    val activeAudioTrackId: String? = null,
    val activeAudioTrackLabel: String? = null,
    val activeSubtitleLanguage: String? = null,
    val playbackSpeed: Float = 1f,
    val firstFrameRenderedForUrl: String? = null,
    val videoAspectRatio: Float? = null
)

@Singleton
@UnstableApi
class YouTubeHubPlaybackManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaCache: PlexohMediaCache,
    private val coordinationBus: PlaybackCoordinationBus,
    private val preferences: PlexohPreferences,
    private val newPipeMediaEngine: NewPipeMediaEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val streamHeadersByUrl = ConcurrentHashMap<String, Map<String, String>>()

    @Volatile
    private var activePlaybackHeaders: Map<String, String> = emptyMap()

    private fun registerStreamHeaders(url: String?, headers: Map<String, String>) {
        val clean = url?.trim()?.takeIf { it.isNotBlank() } ?: return
        if (streamHeadersByUrl.size >= 160 && !streamHeadersByUrl.containsKey(clean)) {
            streamHeadersByUrl.keys.firstOrNull()?.let { streamHeadersByUrl.remove(it) }
        }
        streamHeadersByUrl[clean] = headers.takeIf { it.isNotEmpty() }
            ?: PlexohMediaCache.YOUTUBE_PLAYBACK_HEADERS
    }

    private fun resolveHeadersForUri(uri: Uri): Map<String, String> {
        val uriString = uri.toString()
        streamHeadersByUrl[uriString]?.takeIf { it.isNotEmpty() }?.let { return it }
        activePlaybackHeaders.takeIf { it.isNotEmpty() }?.let { return it }
        return PlexohMediaCache.YOUTUBE_PLAYBACK_HEADERS
    }

    private val mediaSourceFactory = DefaultMediaSourceFactory(
        mediaCache.buildDynamicCacheDataSourceFactory(::resolveHeadersForUri)
    )
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(8_000, 30_000, 150, 500)
        .setBackBuffer(12_000, true)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    @Volatile
    private var subtitlesEnabledDesired: Boolean = false

    @Volatile
    private var preferredSubtitleLanguagesDesired: List<String> = emptyList()

    @Volatile
    private var currentPreloadIndex: Int = 0

    private val _forceAvcInSession = MutableStateFlow(false)
    val forceAvcInSession: StateFlow<Boolean> = _forceAvcInSession.asStateFlow()

    fun shouldPreferAvc(): Boolean =
        _forceAvcInSession.value || preferences.state.value.preferAvcCompatibility

    private data class TrackedPreloadEntry(
        val key: String,
        val sourceUrl: String,
        val mediaItem: MediaItem,
        val index: Int
    )

    private val trackedPreloadEntries = LinkedHashMap<String, TrackedPreloadEntry>()

    private inner class PreloadHolder {
        val renderersFactory: DefaultRenderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        val trackSelectorFactory: TrackSelector.Factory = TrackSelector.Factory { ctx ->
            DefaultTrackSelector(ctx).apply {
                parameters = configureTrackParameters(
                    builder = buildUponParameters(),
                    enabled = subtitlesEnabledDesired,
                    preferredLanguages = preferredSubtitleLanguagesDesired,
                    preferAvc = shouldPreferAvc()
                ).build()
            }
        }

        val targetPreloadStatusControl: TargetPreloadStatusControl<Int> = TargetPreloadStatusControl { rankingData ->
            val delta = rankingData - currentPreloadIndex
            when (delta) {
                0 -> DefaultPreloadManager.Status(
                    DefaultPreloadManager.Status.STAGE_LOADED_FOR_DURATION_MS,
                    2_200L
                )
                1 -> DefaultPreloadManager.Status(
                    DefaultPreloadManager.Status.STAGE_LOADED_FOR_DURATION_MS,
                    1_500L
                )
                2 -> DefaultPreloadManager.Status(
                    DefaultPreloadManager.Status.STAGE_SOURCE_PREPARED
                )
                else -> null
            }
        }

        val builder: DefaultPreloadManager.Builder = DefaultPreloadManager.Builder(
            context,
            targetPreloadStatusControl
        )
            .setMediaSourceFactory(mediaSourceFactory)
            .setRenderersFactory(renderersFactory)
            .setTrackSelectorFactory(trackSelectorFactory)
            .setLoadControl(loadControl)

        val manager: DefaultPreloadManager = builder.build()
    }

    @Volatile
    private var preloadHolder: PreloadHolder? = null

    private fun ensurePreloadHolderLocked(): PreloadHolder =
        preloadHolder ?: PreloadHolder().also { preloadHolder = it }

    fun warmUpPreloader() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            synchronized(playerLock) { ensurePreloadHolderLocked() }
        } else {
            scope.launch(Dispatchers.Main.immediate) {
                synchronized(playerLock) { ensurePreloadHolderLocked() }
            }
        }
    }

    private val _state = MutableStateFlow(YouTubeHubPlaybackState())
    val state: StateFlow<YouTubeHubPlaybackState> = _state.asStateFlow()
    private val sponsorSegments = ConcurrentHashMap<String, List<SponsorSegment>>()
    private val playerLock = Any()

    @Volatile
    private var playerInstance: ExoPlayer? = null

    @Volatile
    private var lastPlaybackItem: ShortVideoItem? = null

    @Volatile
    private var lastVideoUrl: String? = null

    @Volatile
    private var lastAudioUrl: String? = null

    @Volatile
    private var lastVideoHeaders: Map<String, String> = emptyMap()

    @Volatile
    private var lastAudioHeaders: Map<String, String> = emptyMap()

    @Volatile
    private var lastRepeatOne: Boolean = false

    @Volatile
    private var lastSubtitles: List<YouTubeSubtitleTrack> = emptyList()

    @Volatile
    private var lastAudioTrackId: String? = null

    @Volatile
    private var lastAudioTrackLabel: String? = null

    @Volatile
    private var fallbackAvcUrl: String? = null

    @Volatile
    private var fallbackAvcIsVideoOnly: Boolean = false

    @Volatile
    private var fallbackAvcAudioUrl: String? = null

    @Volatile
    private var fallbackAvcHeaders: Map<String, String> = emptyMap()

    @Volatile
    private var attemptedAvcFallbackForUrl: String? = null

    @Volatile
    private var networkRetryCountForUrl: Int = 0

    @Volatile
    private var networkRetryJob: Job? = null

    @Volatile
    private var surfaceRetryCountForUrl: Int = 0

    @Volatile
    private var surfaceRetryJob: Job? = null

    @Volatile
    private var http403RetriedUrl: String? = null

    @Volatile
    private var http403RetryCountForUrl: Int = 0

    @Volatile
    private var http403RetryJob: Job? = null

    val player: ExoPlayer
        get() = synchronized(playerLock) {
            playerInstance ?: createPlayer().also { playerInstance = it }
        }

    @Volatile
    private var sponsorBlockEnabled = true

    @Volatile
    private var backgroundPlaybackEnabled = false

    @Volatile
    private var transportQueue: List<ShortVideoItem> = emptyList()

    @Volatile
    private var backgroundSkipJob: Job? = null

    fun updateTransportQueue(items: List<ShortVideoItem>) {
        transportQueue = items
    }

    private fun createPlayer(): ExoPlayer {
        val holder = ensurePreloadHolderLocked()
        return holder.builder.buildExoPlayer(ExoPlayer.Builder(context))
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.update { it.copy(isPlaying = isPlaying) }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        _state.update {
                            it.copy(
                                playbackState = playbackState,
                                isBuffering = playbackState == Player.STATE_BUFFERING
                            )
                        }
                        updateDuration()
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        updateDuration()
                    }

                    override fun onRenderedFirstFrame() {
                        networkRetryCountForUrl = 0
                        surfaceRetryCountForUrl = 0
                        http403RetriedUrl = null
                        http403RetryCountForUrl = 0
                        _state.update { it.copy(firstFrameRenderedForUrl = it.nowPlaying?.sourceUrl) }
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) /
                                videoSize.height.toFloat()
                            if (ratio > 0f && ratio.isFinite()) {
                                _state.update { it.copy(videoAspectRatio = ratio) }
                            }
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val isCodecError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                        if (isCodecError) {
                            markSessionAvcFallbackActive()
                        }
                        val item = lastPlaybackItem
                        val fallbackUrl = fallbackAvcUrl
                        if (isCodecError && item != null && !fallbackUrl.isNullOrBlank() &&
                            attemptedAvcFallbackForUrl != item.sourceUrl
                        ) {
                            attemptedAvcFallbackForUrl = item.sourceUrl
                            DiagnosticLogger.record(
                                "YouTubeHub/Media3",
                                "Fallo de decodificador (${error.errorCodeName}); cambiando automáticamente a H.264/AVC",
                                error
                            )
                            val resumeMs = player.currentPosition.coerceAtLeast(0L)
                            val fallbackAudio = if (fallbackAvcIsVideoOnly) {
                                fallbackAvcAudioUrl ?: lastAudioUrl
                            } else {
                                null
                            }
                            val targetFallbackAudioHeaders = if (fallbackAudio != null) lastAudioHeaders else emptyMap()
                            playInternal(
                                item = item,
                                videoUrl = fallbackUrl,
                                audioUrl = fallbackAudio,
                                positionMillis = resumeMs,
                                repeatOne = lastRepeatOne,
                                subtitles = lastSubtitles,
                                enableSubtitles = _state.value.subtitlesEnabled,
                                preferredSubtitleLanguage = _state.value.activeSubtitleLanguage,
                                activeAudioTrackId = if (fallbackAudio != null) lastAudioTrackId else null,
                                activeAudioTrackLabel = if (fallbackAudio != null) lastAudioTrackLabel else null,
                                playbackSpeed = _state.value.playbackSpeed,
                                fallbackAvcVideoUrl = null,
                                fallbackAvcIsVideoOnly = false,
                                fallbackAvcAudioUrl = null,
                                videoHeaders = fallbackAvcHeaders,
                                audioHeaders = targetFallbackAudioHeaders,
                                fallbackAvcHeaders = emptyMap(),
                                resetNetworkRetry = true,
                                resetHttp403Retry = false
                            )
                            return
                        }
                        val currentVideoUrl = lastVideoUrl
                        if (isSurfaceOrTransientCodecStateError(error) &&
                            item != null &&
                            !currentVideoUrl.isNullOrBlank() &&
                            surfaceRetryCountForUrl < 2
                        ) {
                            val attempt = ++surfaceRetryCountForUrl
                            val resumeMs = player.currentPosition.coerceAtLeast(0L)
                            val useAvcFallback = !fallbackUrl.isNullOrBlank() &&
                                attemptedAvcFallbackForUrl != item.sourceUrl
                            if (useAvcFallback) {
                                attemptedAvcFallbackForUrl = item.sourceUrl
                                markSessionAvcFallbackActive()
                            }
                            val targetVideoUrl = if (useAvcFallback) requireNotNull(fallbackUrl) else currentVideoUrl
                            val targetAudioUrl = if (useAvcFallback) {
                                if (fallbackAvcIsVideoOnly) fallbackAvcAudioUrl ?: lastAudioUrl else null
                            } else {
                                lastAudioUrl
                            }
                            val targetVideoHeaders = if (useAvcFallback) fallbackAvcHeaders else lastVideoHeaders
                            val targetAudioHeaders = if (targetAudioUrl != null) lastAudioHeaders else emptyMap()
                            DiagnosticLogger.record(
                                "YouTubeHub/Media3",
                                "Fallo transitorio de superficie/codec (${error.errorCodeName}); recuperando intento $attempt/2",
                                error
                            )
                            _state.update { it.copy(isBuffering = true, errorMessage = null) }
                            surfaceRetryJob?.cancel()
                            surfaceRetryJob = scope.launch {
                                delay(120L * attempt)
                                if (lastPlaybackItem?.sourceUrl == item.sourceUrl) {
                                    playInternal(
                                        item = item,
                                        videoUrl = targetVideoUrl,
                                        audioUrl = targetAudioUrl,
                                        positionMillis = resumeMs,
                                        repeatOne = lastRepeatOne,
                                        subtitles = lastSubtitles,
                                        enableSubtitles = _state.value.subtitlesEnabled,
                                        preferredSubtitleLanguage = _state.value.activeSubtitleLanguage,
                                        activeAudioTrackId = if (targetAudioUrl != null) lastAudioTrackId else null,
                                        activeAudioTrackLabel = if (targetAudioUrl != null) lastAudioTrackLabel else null,
                                        playbackSpeed = _state.value.playbackSpeed,
                                        fallbackAvcVideoUrl = if (useAvcFallback) null else fallbackAvcUrl,
                                        fallbackAvcIsVideoOnly = if (useAvcFallback) false else fallbackAvcIsVideoOnly,
                                        fallbackAvcAudioUrl = if (useAvcFallback) null else fallbackAvcAudioUrl,
                                        videoHeaders = targetVideoHeaders,
                                        audioHeaders = targetAudioHeaders,
                                        fallbackAvcHeaders = if (useAvcFallback) emptyMap() else fallbackAvcHeaders,
                                        resetNetworkRetry = false,
                                        resetHttp403Retry = false
                                    )
                                }
                            }
                            return
                        }
                        val isNetworkTimeoutError = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
                            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                        if (isNetworkTimeoutError && item != null && !currentVideoUrl.isNullOrBlank() &&
                            networkRetryCountForUrl < 2
                        ) {
                            val attempt = ++networkRetryCountForUrl
                            val resumeMs = player.currentPosition.coerceAtLeast(0L)
                            DiagnosticLogger.record(
                                "YouTubeHub/Media3",
                                "Timeout/red en reproducción (${error.errorCodeName}); reintento $attempt/2",
                                error
                            )
                            _state.update { it.copy(isBuffering = true, errorMessage = null) }
                            networkRetryJob?.cancel()
                            networkRetryJob = scope.launch {
                                delay(900L * attempt)
                                if (lastPlaybackItem?.sourceUrl == item.sourceUrl) {
                                    playInternal(
                                        item = item,
                                        videoUrl = currentVideoUrl,
                                        audioUrl = lastAudioUrl,
                                        positionMillis = resumeMs,
                                        repeatOne = lastRepeatOne,
                                        subtitles = lastSubtitles,
                                        enableSubtitles = _state.value.subtitlesEnabled,
                                        preferredSubtitleLanguage = _state.value.activeSubtitleLanguage,
                                        activeAudioTrackId = lastAudioTrackId,
                                        activeAudioTrackLabel = lastAudioTrackLabel,
                                        playbackSpeed = _state.value.playbackSpeed,
                                        fallbackAvcVideoUrl = fallbackAvcUrl,
                                        fallbackAvcIsVideoOnly = fallbackAvcIsVideoOnly,
                                        fallbackAvcAudioUrl = fallbackAvcAudioUrl,
                                        videoHeaders = lastVideoHeaders,
                                        audioHeaders = lastAudioHeaders,
                                        fallbackAvcHeaders = fallbackAvcHeaders,
                                        resetNetworkRetry = false,
                                        resetHttp403Retry = false
                                    )
                                }
                            }
                            return
                        }
                        if (mediaCache.isHttp403Error(error) &&
                            item != null &&
                            (http403RetriedUrl != item.sourceUrl || http403RetryCountForUrl < 2)
                        ) {
                            val attempt = if (http403RetriedUrl == item.sourceUrl) {
                                http403RetryCountForUrl + 1
                            } else {
                                1
                            }
                            http403RetriedUrl = item.sourceUrl
                            http403RetryCountForUrl = attempt
                            val resumeMs = player.currentPosition.coerceAtLeast(0L)
                            DiagnosticLogger.record(
                                "YouTubeHub/Media3",
                                "HTTP 403 detectado (intento $attempt/2); invalidando caché/preload y re-resolviendo stream fresco",
                                error
                            )
                            mediaCache.removeCachedUrl(lastVideoUrl)
                            mediaCache.removeCachedUrl(lastAudioUrl)
                            lastVideoUrl?.let { streamHeadersByUrl.remove(it) }
                            lastAudioUrl?.let { streamHeadersByUrl.remove(it) }
                            evictPreloadEntriesForSourceUrl(item.sourceUrl)
                            _state.update { it.copy(isBuffering = true, errorMessage = null) }
                            http403RetryJob?.cancel()
                            http403RetryJob = scope.launch {
                                val refreshResult = if (attempt == 1) {
                                    newPipeMediaEngine.resolveShortPlaybackSources(item.sourceUrl, forceRefresh = true)
                                } else {
                                    newPipeMediaEngine.enrichPlaybackSourcesWithYtDlp(item.sourceUrl, null)
                                        .recoverCatching {
                                            newPipeMediaEngine.resolveShortPlaybackSources(item.sourceUrl, forceRefresh = true)
                                                .getOrThrow()
                                        }
                                }
                                refreshResult
                                    .onSuccess { fresh ->
                                        if (lastPlaybackItem?.sourceUrl == item.sourceUrl) {
                                            val preferAvc = shouldPreferAvc()
                                            val selectedVariant = fresh.availableVariants
                                                .filter { !preferAvc || it.isAvc }
                                                .ifEmpty { fresh.availableVariants }
                                                .firstOrNull()
                                            val targetVideoUrl = selectedVariant?.videoUrl ?: fresh.videoUrl
                                            val targetVideoOnly = selectedVariant?.videoOnly ?: fresh.videoOnly
                                            val targetAudioUrl = if (targetVideoOnly) fresh.audioUrl else null
                                            val targetVideoHeaders = selectedVariant?.httpHeaders?.takeIf { it.isNotEmpty() }
                                                ?: fresh.httpHeaders
                                            val targetAudioHeaders = if (targetVideoOnly) {
                                                fresh.availableAudioTracks
                                                    .firstOrNull { it.audioUrl == targetAudioUrl }
                                                    ?.httpHeaders
                                                    ?.takeIf { it.isNotEmpty() }
                                                    ?: fresh.httpHeaders
                                            } else {
                                                emptyMap()
                                            }
                                            playInternal(
                                                item = item,
                                                videoUrl = targetVideoUrl,
                                                audioUrl = targetAudioUrl,
                                                positionMillis = resumeMs,
                                                repeatOne = lastRepeatOne,
                                                subtitles = fresh.subtitles,
                                                enableSubtitles = _state.value.subtitlesEnabled,
                                                preferredSubtitleLanguage = _state.value.activeSubtitleLanguage,
                                                activeAudioTrackId = lastAudioTrackId,
                                                activeAudioTrackLabel = lastAudioTrackLabel,
                                                playbackSpeed = _state.value.playbackSpeed,
                                                fallbackAvcVideoUrl = null,
                                                fallbackAvcIsVideoOnly = false,
                                                fallbackAvcAudioUrl = null,
                                                videoHeaders = targetVideoHeaders,
                                                audioHeaders = targetAudioHeaders,
                                                fallbackAvcHeaders = emptyMap(),
                                                resetNetworkRetry = true,
                                                resetHttp403Retry = false
                                            )
                                        }
                                    }
                                    .onFailure { refreshErr ->
                                        DiagnosticLogger.record("YouTubeHub/Media3", "Fallo al re-resolver tras HTTP 403", refreshErr)
                                        _state.update {
                                            it.copy(
                                                isPlaying = false,
                                                isBuffering = false,
                                                playbackState = Player.STATE_IDLE,
                                                errorMessage = error.localizedMessage ?: "Error HTTP 403 al reproducir el video"
                                            )
                                        }
                                    }
                            }
                            return
                        }
                        DiagnosticLogger.record("YouTubeHub/Media3", "Error de reproducción", error)
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                playbackState = Player.STATE_IDLE,
                                errorMessage = error.localizedMessage ?: "Error al reproducir el video"
                            )
                        }
                    }
                })
            }
    }

    init {
        coordinationBus.registerYouTubePauser {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                clearNowPlaying()
            } else {
                scope.launch(Dispatchers.Main.immediate) {
                    clearNowPlaying()
                }
            }
        }
        scope.launch {
            _state
                .map { it.isPlaying || it.isBuffering }
                .distinctUntilChanged()
                .collectLatest { isActive ->
                    if (!isActive) return@collectLatest
                    while (true) {
                        val activePlayer = playerInstance ?: break
                        val pos = activePlayer.currentPosition.coerceAtLeast(0L)
                        val buffered = activePlayer.bufferedPosition.coerceAtLeast(pos)
                        val dur = activePlayer.duration.takeIf { it > 0L }
                        _state.update {
                            val playerState = activePlayer.playbackState
                            it.copy(
                                isPlaying = activePlayer.isPlaying,
                                playbackState = playerState,
                                isBuffering = playerState == Player.STATE_BUFFERING,
                                positionMillis = pos,
                                bufferedPositionMillis = buffered,
                                durationMillis = dur ?: it.durationMillis
                            )
                        }
                        if (sponsorBlockEnabled && activePlayer.isPlaying) {
                            val url = _state.value.nowPlaying?.sourceUrl
                            sponsorSegments[url]
                                ?.firstOrNull { pos in it.startMillis..it.endMillis }
                                ?.let { activePlayer.seekTo(it.endMillis + 100L) }
                        }
                        delay(150L)
                    }
                }
        }
    }

    fun play(
        item: ShortVideoItem,
        videoUrl: String,
        audioUrl: String?,
        positionMillis: Long = 0L,
        repeatOne: Boolean = false,
        subtitles: List<YouTubeSubtitleTrack> = emptyList(),
        enableSubtitles: Boolean = _state.value.subtitlesEnabled,
        preferredSubtitleLanguage: String? = _state.value.activeSubtitleLanguage,
        activeAudioTrackId: String? = _state.value.activeAudioTrackId,
        activeAudioTrackLabel: String? = _state.value.activeAudioTrackLabel,
        playbackSpeed: Float = _state.value.playbackSpeed,
        fallbackAvcVideoUrl: String? = null,
        fallbackAvcIsVideoOnly: Boolean = false,
        fallbackAvcAudioUrl: String? = null,
        videoHeaders: Map<String, String> = emptyMap(),
        audioHeaders: Map<String, String> = emptyMap(),
        fallbackAvcHeaders: Map<String, String> = emptyMap()
    ): Result<Unit> = playInternal(
        item = item,
        videoUrl = videoUrl,
        audioUrl = audioUrl,
        positionMillis = positionMillis,
        repeatOne = repeatOne,
        subtitles = subtitles,
        enableSubtitles = enableSubtitles,
        preferredSubtitleLanguage = preferredSubtitleLanguage,
        activeAudioTrackId = activeAudioTrackId,
        activeAudioTrackLabel = activeAudioTrackLabel,
        playbackSpeed = playbackSpeed,
        fallbackAvcVideoUrl = fallbackAvcVideoUrl,
        fallbackAvcIsVideoOnly = fallbackAvcIsVideoOnly,
        fallbackAvcAudioUrl = fallbackAvcAudioUrl,
        videoHeaders = videoHeaders,
        audioHeaders = audioHeaders,
        fallbackAvcHeaders = fallbackAvcHeaders,
        resetNetworkRetry = true,
        resetHttp403Retry = true
    )

    private fun playInternal(
        item: ShortVideoItem,
        videoUrl: String,
        audioUrl: String?,
        positionMillis: Long,
        repeatOne: Boolean,
        subtitles: List<YouTubeSubtitleTrack>,
        enableSubtitles: Boolean,
        preferredSubtitleLanguage: String?,
        activeAudioTrackId: String?,
        activeAudioTrackLabel: String?,
        playbackSpeed: Float,
        fallbackAvcVideoUrl: String?,
        fallbackAvcIsVideoOnly: Boolean,
        fallbackAvcAudioUrl: String?,
        videoHeaders: Map<String, String> = emptyMap(),
        audioHeaders: Map<String, String> = emptyMap(),
        fallbackAvcHeaders: Map<String, String> = emptyMap(),
        resetNetworkRetry: Boolean,
        resetHttp403Retry: Boolean = false
    ): Result<Unit> {
        return try {
        coordinationBus.onYouTubePlaybackStarted()
        if (resetNetworkRetry) {
            networkRetryJob?.cancel()
            networkRetryCountForUrl = 0
            surfaceRetryJob?.cancel()
            surfaceRetryCountForUrl = 0
        }
        val isSameVideo = lastPlaybackItem?.sourceUrl == item.sourceUrl
        if (!isSameVideo) {
            attemptedAvcFallbackForUrl = null
        }
        if (!isSameVideo || resetHttp403Retry) {
            http403RetryJob?.cancel()
            http403RetriedUrl = null
            http403RetryCountForUrl = 0
        }
        val isAlreadyPreparedSameStream = isSameVideo &&
            lastVideoUrl == videoUrl &&
            lastAudioUrl == audioUrl &&
            playerInstance != null &&
            player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED
        lastPlaybackItem = item
        lastVideoUrl = videoUrl
        lastAudioUrl = audioUrl
        lastVideoHeaders = videoHeaders
        lastAudioHeaders = audioHeaders
        lastRepeatOne = repeatOne
        lastSubtitles = subtitles
        lastAudioTrackId = activeAudioTrackId
        lastAudioTrackLabel = activeAudioTrackLabel
        fallbackAvcUrl = fallbackAvcVideoUrl
        this.fallbackAvcIsVideoOnly = fallbackAvcIsVideoOnly
        this.fallbackAvcAudioUrl = fallbackAvcAudioUrl
        this.fallbackAvcHeaders = fallbackAvcHeaders

        activePlaybackHeaders = videoHeaders.ifEmpty { audioHeaders }.ifEmpty { PlexohMediaCache.YOUTUBE_PLAYBACK_HEADERS }
        registerStreamHeaders(videoUrl, videoHeaders)
        registerStreamHeaders(audioUrl, audioHeaders)
        registerStreamHeaders(fallbackAvcVideoUrl, fallbackAvcHeaders)

        val clampedSpeed = playbackSpeed.coerceIn(0.25f, 3f)
        val resolvedSubLang = resolvePreferredSubtitleTag(subtitles, preferredSubtitleLanguage)

        if (isAlreadyPreparedSameStream) {
            player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            setSubtitlesEnabled(enableSubtitles, resolvedSubLang ?: preferredSubtitleLanguage)
            player.volume = if (_state.value.isMuted) 0f else 1f
            player.setPlaybackSpeed(clampedSpeed)
            if (positionMillis > 0L && kotlin.math.abs(player.currentPosition - positionMillis) > 1_500L) {
                player.seekTo(positionMillis)
            }
            player.playWhenReady = true
            if (!player.isPlaying) {
                player.play()
            }
            if (backgroundPlaybackEnabled) {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, YouTubeHubPlaybackService::class.java)
                )
            }
            return Result.success(Unit)
        }

        val subtitleConfigs = buildSubtitleConfigs(
            subtitles = subtitles,
            enableSubtitles = enableSubtitles,
            resolvedSubLang = resolvedSubLang
        )
        val itemForSession = buildBaseMediaItem(
            sourceUrl = item.sourceUrl,
            videoUrl = videoUrl,
            title = item.title,
            author = item.author,
            thumbnailUrl = item.thumbnailUrl,
            subtitleConfigs = subtitleConfigs
        )
        val preloadedVideoSource = synchronized(playerLock) { preloadHolder }?.let { holder ->
            val lookupItem = trackedPreloadEntries["${item.sourceUrl}|$videoUrl"]?.mediaItem ?: itemForSession
            runCatching { holder.manager.getMediaSource(lookupItem) }.getOrNull()
        }
        val videoSource = preloadedVideoSource ?: mediaSourceFactory.createMediaSource(itemForSession)
        val source = if (audioUrl.isNullOrBlank()) {
            videoSource
        } else {
            MergingMediaSource(
                videoSource,
                mediaSourceFactory.createMediaSource(MediaItem.fromUri(audioUrl))
            )
        }

        _state.update {
            it.copy(
                nowPlaying = YouTubeHubNowPlaying(
                    sourceUrl = item.sourceUrl,
                    title = item.title,
                    author = item.author,
                    thumbnailUrl = item.thumbnailUrl,
                    durationSeconds = item.durationSeconds,
                    isShort = item.isShort,
                    isMusicContent = item.isMusicContent
                ),
                isBuffering = true,
                playbackState = Player.STATE_BUFFERING,
                positionMillis = positionMillis.coerceAtLeast(0L),
                bufferedPositionMillis = positionMillis.coerceAtLeast(0L),
                durationMillis = item.durationSeconds.coerceAtLeast(0L) * 1000L,
                errorMessage = null,
                activeAudioTrackId = activeAudioTrackId,
                activeAudioTrackLabel = activeAudioTrackLabel,
                activeSubtitleLanguage = resolvedSubLang ?: preferredSubtitleLanguage?.takeIf { it.isNotBlank() },
                playbackSpeed = clampedSpeed,
                firstFrameRenderedForUrl = if (isSameVideo) it.firstFrameRenderedForUrl else null,
                videoAspectRatio = if (isSameVideo) it.videoAspectRatio else null
            )
        }
        player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        setSubtitlesEnabled(enableSubtitles, resolvedSubLang ?: preferredSubtitleLanguage)
        player.volume = if (_state.value.isMuted) 0f else 1f
        player.setPlaybackSpeed(clampedSpeed)
        player.setMediaSource(source, positionMillis.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = true
        if (backgroundPlaybackEnabled) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, YouTubeHubPlaybackService::class.java)
            )
        }
        Result.success(Unit)
    } catch (error: Exception) {
        DiagnosticLogger.record("YouTubeHub/Media3", "No se pudo iniciar la reproducción", error)
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                playbackState = Player.STATE_IDLE,
                errorMessage = error.message ?: "No se pudo iniciar el video"
            )
        }
            Result.failure(error)
        }
    }

    fun togglePlayback() {
        if (player.isPlaying) {
            player.pause()
        } else {
            coordinationBus.onYouTubePlaybackStarted()
            player.play()
        }
    }

    fun hasNextInQueue(): Boolean {
        val currentUrl = lastPlaybackItem?.sourceUrl ?: return false
        val queue = transportQueue
        val idx = queue.indexOfFirst { it.sourceUrl == currentUrl }
        return queue.isNotEmpty() && (idx < 0 || idx + 1 < queue.size)
    }

    fun hasPreviousInQueue(): Boolean = lastPlaybackItem != null

    fun skipToNext() {
        if (coordinationBus.dispatchYouTubeNext()) return
        val currentUrl = lastPlaybackItem?.sourceUrl ?: return
        val queue = transportQueue
        val idx = queue.indexOfFirst { it.sourceUrl == currentUrl }
        val nextItem = when {
            idx >= 0 -> queue.getOrNull(idx + 1)
            else -> queue.firstOrNull { it.sourceUrl != currentUrl }
        } ?: return
        playQueuedItemInBackground(nextItem)
    }

    fun skipToPrevious() {
        val activePlayer = playerInstance
        if (activePlayer != null && activePlayer.currentPosition > 4_000L) {
            activePlayer.seekTo(0L)
            return
        }
        if (coordinationBus.dispatchYouTubePrevious()) return
        val currentUrl = lastPlaybackItem?.sourceUrl ?: return
        val queue = transportQueue
        val idx = queue.indexOfFirst { it.sourceUrl == currentUrl }
        val prevItem = if (idx > 0) queue.getOrNull(idx - 1) else null
        if (prevItem != null) {
            playQueuedItemInBackground(prevItem)
        } else {
            activePlayer?.seekTo(0L)
        }
    }

    fun closePlayback() {
        if (coordinationBus.dispatchYouTubeClose()) return
        clearNowPlaying()
    }

    private fun playQueuedItemInBackground(target: ShortVideoItem) {
        backgroundSkipJob?.cancel()
        backgroundSkipJob = scope.launch {
            newPipeMediaEngine.resolveShortPlaybackSources(target.sourceUrl)
                .onSuccess { sources ->
                    val audioUrl = if (sources.videoOnly) sources.audioUrl else null
                    val audioHeaders = if (audioUrl != null) sources.httpHeaders else emptyMap()
                    play(
                        item = target,
                        videoUrl = sources.videoUrl,
                        audioUrl = audioUrl,
                        positionMillis = 0L,
                        repeatOne = false,
                        subtitles = sources.subtitles,
                        videoHeaders = sources.httpHeaders,
                        audioHeaders = audioHeaders
                    )
                }
        }
    }

    fun toggleMute(): Boolean {
        val nextMuted = !_state.value.isMuted
        player.volume = if (nextMuted) 0f else 1f
        _state.update { it.copy(isMuted = nextMuted) }
        return nextMuted
    }

    fun setSubtitlesEnabled(enabled: Boolean, preferredLanguageTag: String? = _state.value.activeSubtitleLanguage) {
        val cleanLang = preferredLanguageTag?.trim()?.takeIf { it.isNotBlank() }
        val resolvedTag = if (enabled) {
            resolvePreferredSubtitleTag(lastSubtitles, cleanLang) ?: cleanLang
        } else {
            cleanLang
        }
        val preferredLanguages = listOfNotNull(resolvedTag, "es", "en").distinct()
        subtitlesEnabledDesired = enabled
        preferredSubtitleLanguagesDesired = if (enabled) preferredLanguages else emptyList()

        val activePlayer = synchronized(playerLock) { playerInstance }
        val activeSelector = activePlayer?.trackSelector as? DefaultTrackSelector
        val preferAvc = shouldPreferAvc()
        if (activeSelector != null) {
            activeSelector.setParameters(
                configureTrackParameters(
                    builder = activeSelector.buildUponParameters(),
                    enabled = enabled,
                    preferredLanguages = preferredSubtitleLanguagesDesired,
                    preferAvc = preferAvc
                )
            )
        } else if (activePlayer != null) {
            val builder = activePlayer.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
                .setSelectUndeterminedTextLanguage(enabled)
            if (preferAvc) {
                builder.setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
            } else {
                builder.setPreferredVideoMimeType(null)
            }
            if (enabled) {
                builder.setPreferredTextLanguages(*preferredLanguages.toTypedArray())
            } else {
                builder.setPreferredTextLanguage(null)
            }
            activePlayer.trackSelectionParameters = builder.build()
        }
        _state.update {
            it.copy(
                subtitlesEnabled = enabled,
                activeSubtitleLanguage = resolvedTag ?: it.activeSubtitleLanguage
            )
        }
    }

    private fun markSessionAvcFallbackActive() {
        if (!_forceAvcInSession.value) {
            _forceAvcInSession.value = true
        }
        applyCodecPreferenceToActiveTrackSelector()
    }

    private fun applyCodecPreferenceToActiveTrackSelector() {
        val activePlayer = synchronized(playerLock) { playerInstance } ?: return
        val activeSelector = activePlayer.trackSelector as? DefaultTrackSelector
        val preferAvc = shouldPreferAvc()
        if (activeSelector != null) {
            activeSelector.setParameters(
                configureTrackParameters(
                    builder = activeSelector.buildUponParameters(),
                    enabled = subtitlesEnabledDesired,
                    preferredLanguages = preferredSubtitleLanguagesDesired,
                    preferAvc = preferAvc
                )
            )
        } else {
            val builder = activePlayer.trackSelectionParameters.buildUpon()
            if (preferAvc) {
                builder.setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
            } else {
                builder.setPreferredVideoMimeType(null)
            }
            activePlayer.trackSelectionParameters = builder.build()
        }
    }

    private fun isSurfaceOrTransientCodecStateError(error: PlaybackException): Boolean {
        var cause: Throwable? = error.cause
        var depth = 0
        while (cause != null && depth < 8) {
            if (cause is IllegalStateException) {
                val stackHasCodecOrSurface = cause.stackTrace.any { frame ->
                    val cls = frame.className
                    val m = frame.methodName
                    cls.contains("MediaCodec", ignoreCase = true) ||
                        m.contains("setOutputSurface", ignoreCase = true) ||
                        m.contains("native_setSurface", ignoreCase = true)
                }
                if (stackHasCodecOrSurface || error.errorCode == PlaybackException.ERROR_CODE_UNSPECIFIED) {
                    return true
                }
            }
            cause = cause.cause
            depth++
        }
        return false
    }

    private fun configureTrackParameters(
        builder: DefaultTrackSelector.Parameters.Builder,
        enabled: Boolean,
        preferredLanguages: List<String>,
        preferAvc: Boolean
    ): DefaultTrackSelector.Parameters.Builder {
        builder
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .setSelectUndeterminedTextLanguage(enabled)
        if (preferAvc) {
            builder.setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
        } else {
            builder.setPreferredVideoMimeType(null)
        }
        if (enabled) {
            val langs = (preferredLanguages + listOf("es", "en")).distinct()
            builder.setPreferredTextLanguages(*langs.toTypedArray())
        } else {
            builder.setPreferredTextLanguage(null)
        }
        return builder
    }

    private fun buildSubtitleConfigs(
        subtitles: List<YouTubeSubtitleTrack>,
        enableSubtitles: Boolean,
        resolvedSubLang: String?
    ): List<MediaItem.SubtitleConfiguration> = subtitles
        .filter { it.url.startsWith("http://", ignoreCase = true) || it.url.startsWith("https://", ignoreCase = true) }
        .map { track ->
            val mimeType = when (track.mimeType?.lowercase()) {
                MimeTypes.APPLICATION_TTML, "application/ttml+xml" -> MimeTypes.APPLICATION_TTML
                MimeTypes.APPLICATION_SUBRIP, "application/x-subrip" -> MimeTypes.APPLICATION_SUBRIP
                else -> MimeTypes.TEXT_VTT
            }
            val isSelectedSub = enableSubtitles && resolvedSubLang != null &&
                track.languageTag.equals(resolvedSubLang, ignoreCase = true)
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url))
                .setMimeType(mimeType)
                .setLanguage(track.languageTag.takeIf { it.isNotBlank() })
                .setLabel(track.displayName.takeIf { it.isNotBlank() })
                .setSelectionFlags(if (isSelectedSub) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

    private fun buildBaseMediaItem(
        sourceUrl: String,
        videoUrl: String,
        title: String,
        author: String,
        thumbnailUrl: String?,
        subtitleConfigs: List<MediaItem.SubtitleConfiguration> = emptyList()
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(author)
            .apply {
                thumbnailUrl?.takeIf { it.startsWith("http") }?.let {
                    setArtworkUri(Uri.parse(it))
                }
            }
            .build()
        return MediaItem.Builder()
            .setMediaId(sourceUrl)
            .setUri(videoUrl)
            .setMediaMetadata(metadata)
            .apply {
                if (subtitleConfigs.isNotEmpty()) {
                    setSubtitleConfigurations(subtitleConfigs)
                }
            }
            .build()
    }

    fun updatePreloadWindow(currentIndex: Int, requests: List<YouTubePreloadRequest>) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyPreloadWindow(currentIndex, requests)
        } else {
            scope.launch(Dispatchers.Main.immediate) {
                applyPreloadWindow(currentIndex, requests)
            }
        }
    }

    fun clearPreloadWindow() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyPreloadWindow(0, emptyList())
        } else {
            scope.launch(Dispatchers.Main.immediate) {
                applyPreloadWindow(0, emptyList())
            }
        }
    }

    private fun applyPreloadWindow(currentIndex: Int, requests: List<YouTubePreloadRequest>) {
        val holder = synchronized(playerLock) { ensurePreloadHolderLocked() }
        val activePlayingUrl = lastPlaybackItem?.sourceUrl
        val validRequests = requests.filter { req ->
            req.videoUrl.startsWith("http://", ignoreCase = true) ||
                req.videoUrl.startsWith("https://", ignoreCase = true)
        }
        val desiredByKey = LinkedHashMap<String, YouTubePreloadRequest>(validRequests.size)
        validRequests.forEach { req ->
            desiredByKey["${req.sourceUrl}|${req.videoUrl}"] = req
        }

        val iterator = trackedPreloadEntries.entries.iterator()
        while (iterator.hasNext()) {
            val (key, entry) = iterator.next()
            val desired = desiredByKey[key]
            val shouldRemove = desired == null || desired.index != entry.index
            if (shouldRemove && entry.sourceUrl != activePlayingUrl) {
                runCatching { holder.manager.remove(entry.mediaItem) }
                iterator.remove()
            }
        }

        desiredByKey.forEach { (key, req) ->
            registerStreamHeaders(req.videoUrl, req.httpHeaders)
            if (!trackedPreloadEntries.containsKey(key)) {
                val resolvedSubLang = resolvePreferredSubtitleTag(req.subtitles, req.preferredSubtitleLanguage)
                val subtitleConfigs = buildSubtitleConfigs(
                    subtitles = req.subtitles,
                    enableSubtitles = req.enableSubtitles,
                    resolvedSubLang = resolvedSubLang
                )
                val mediaItem = buildBaseMediaItem(
                    sourceUrl = req.sourceUrl,
                    videoUrl = req.videoUrl,
                    title = req.title,
                    author = req.author,
                    thumbnailUrl = req.thumbnailUrl,
                    subtitleConfigs = subtitleConfigs
                )
                runCatching {
                    holder.manager.add(mediaItem, req.index)
                    trackedPreloadEntries[key] = TrackedPreloadEntry(
                        key = key,
                        sourceUrl = req.sourceUrl,
                        mediaItem = mediaItem,
                        index = req.index
                    )
                }.onFailure { err ->
                    DiagnosticLogger.record("YouTubeHub/Preload", "No se pudo registrar preload para ${req.sourceUrl}", err)
                }
            }
        }

        currentPreloadIndex = currentIndex
        runCatching {
            if (trackedPreloadEntries.isEmpty()) {
                holder.manager.reset()
            } else {
                holder.manager.setCurrentPlayingIndex(currentIndex)
                holder.manager.invalidate()
            }
        }
    }

    private fun evictPreloadEntriesForSourceUrl(sourceUrl: String) {
        val holder = synchronized(playerLock) { preloadHolder }
        val iterator = trackedPreloadEntries.entries.iterator()
        var removed = false
        while (iterator.hasNext()) {
            val (_, entry) = iterator.next()
            if (entry.sourceUrl == sourceUrl) {
                runCatching { holder?.manager?.remove(entry.mediaItem) }
                iterator.remove()
                removed = true
            }
        }
        if (removed) {
            runCatching { holder?.manager?.invalidate() }
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        player.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    fun setRepeatOne(repeatOne: Boolean) {
        lastRepeatOne = repeatOne
        player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    private fun resolvePreferredSubtitleTag(
        subtitles: List<YouTubeSubtitleTrack>,
        preferredTag: String?
    ): String? {
        if (subtitles.isEmpty()) return preferredTag?.takeIf { it.isNotBlank() }
        val clean = preferredTag?.trim()?.takeIf { it.isNotBlank() }
        if (clean != null) {
            subtitles.firstOrNull { it.languageTag.equals(clean, ignoreCase = true) }?.let { return it.languageTag }
            val base = clean.substringBefore('-').lowercase()
            subtitles.firstOrNull {
                it.languageTag.substringBefore('-').equals(base, ignoreCase = true)
            }?.let { return it.languageTag }
        }
        return subtitles.firstOrNull { !it.isAutoGenerated && it.languageTag.startsWith("es", ignoreCase = true) }?.languageTag
            ?: subtitles.firstOrNull { it.languageTag.startsWith("es", ignoreCase = true) }?.languageTag
            ?: subtitles.firstOrNull { !it.isAutoGenerated }?.languageTag
            ?: subtitles.firstOrNull()?.languageTag
    }

    fun pause() {
        player.pause()
    }

    fun seekTo(positionMillis: Long) {
        player.seekTo(positionMillis.coerceAtLeast(0L))
    }

    fun seekRelative(deltaMillis: Long) {
        val activePlayer = playerInstance ?: return
        val duration = activePlayer.duration
        val target = (activePlayer.currentPosition + deltaMillis).coerceAtLeast(0L)
        activePlayer.seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        sponsorBlockEnabled = enabled
    }

    fun setBackgroundPlaybackEnabled(enabled: Boolean) {
        backgroundPlaybackEnabled = enabled
        if (!enabled) {
            runCatching {
                context.stopService(Intent(context, YouTubeHubPlaybackService::class.java))
            }
        } else if (playerInstance?.isPlaying == true || lastPlaybackItem != null) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, YouTubeHubPlaybackService::class.java)
                )
            }
        }
    }

    fun setSponsorSegments(url: String, segments: List<SponsorSegment>) {
        if (sponsorSegments.size >= 40 && !sponsorSegments.containsKey(url)) {
            sponsorSegments.keys.firstOrNull()?.let { sponsorSegments.remove(it) }
        }
        sponsorSegments[url] = segments
    }

    fun consumeError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun clearNowPlaying() {
        backgroundSkipJob?.cancel()
        networkRetryJob?.cancel()
        networkRetryCountForUrl = 0
        surfaceRetryJob?.cancel()
        surfaceRetryCountForUrl = 0
        http403RetryJob?.cancel()
        http403RetriedUrl = null
        http403RetryCountForUrl = 0
        playerInstance?.let { activePlayer ->
            activePlayer.pause()
            activePlayer.repeatMode = Player.REPEAT_MODE_OFF
            activePlayer.volume = 1f
            activePlayer.clearMediaItems()
        }
        lastPlaybackItem = null
        lastVideoUrl = null
        lastAudioUrl = null
        lastVideoHeaders = emptyMap()
        lastAudioHeaders = emptyMap()
        activePlaybackHeaders = emptyMap()
        fallbackAvcUrl = null
        fallbackAvcIsVideoOnly = false
        fallbackAvcAudioUrl = null
        fallbackAvcHeaders = emptyMap()
        clearPreloadWindow()
        _state.value = YouTubeHubPlaybackState()
        runCatching {
            context.stopService(Intent(context, YouTubeHubPlaybackService::class.java))
        }
    }

    private fun updateDuration() {
        val activePlayer = playerInstance ?: return
        val duration = activePlayer.duration.takeIf { it > 0L }
        val buffered = activePlayer.bufferedPosition.coerceAtLeast(0L)
        _state.update {
            it.copy(
                durationMillis = duration ?: it.durationMillis,
                bufferedPositionMillis = buffered
            )
        }
    }

    fun release() {
        backgroundSkipJob?.cancel()
        networkRetryJob?.cancel()
        surfaceRetryJob?.cancel()
        http403RetryJob?.cancel()
        val (releasedPlayer, releasedHolder) = synchronized(playerLock) {
            val p = playerInstance.also { playerInstance = null }
            val h = preloadHolder.also { preloadHolder = null }
            p to h
        }
        trackedPreloadEntries.clear()
        streamHeadersByUrl.clear()
        activePlaybackHeaders = emptyMap()
        runCatching { releasedPlayer?.release() }
        runCatching { releasedHolder?.manager?.release() }
        _state.update { it.copy(isPlaying = false, isBuffering = false, playbackState = Player.STATE_IDLE) }
    }
}
