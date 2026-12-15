package com.cdgapp.plexoh.data.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata as Media3Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaMetadata
import java.util.Locale
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Singleton
@UnstableApi
class MusicPlaybackController internal constructor(
    private val context: Context,
    private val newPipeMediaEngine: NewPipeMediaEngine,
    private val mediaCache: PlexohMediaCache,
    private val coordinationBus: PlaybackCoordinationBus,
    val audioEffectsManager: PlexohAudioEffectsManager,
    autoConnectController: Boolean
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        newPipeMediaEngine: NewPipeMediaEngine,
        mediaCache: PlexohMediaCache,
        coordinationBus: PlaybackCoordinationBus,
        audioEffectsManager: PlexohAudioEffectsManager
    ) : this(
        context = context,
        newPipeMediaEngine = newPipeMediaEngine,
        mediaCache = mediaCache,
        coordinationBus = coordinationBus,
        audioEffectsManager = audioEffectsManager,
        autoConnectController = true
    )

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                DiagnosticLogger.record("MusicController", "Error en corrutina de reproducción", throwable)
            }
        }
    )
    private val _state: MutableStateFlow<MusicPlaybackState> = MutableStateFlow(MusicPlaybackState())
    val state: StateFlow<MusicPlaybackState> = _state.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var pendingTrackStartIndex: Int? = null
    private var pendingTrackStartPositionMillis: Long = 0L
    private var headerProxy: LocalStreamHeaderProxy? = null
    private var sleepTimerJob: Job? = null
    private var resolveJob: Job? = null
    private var preloadJob: Job? = null
    private var localMetricsJob: Job? = null
    private var retried403SourceUrl: String? = null
    private var activeResolvedAudioUrl: String? = null

    init {
        coordinationBus.registerMusicPauser {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                stopAndClear()
            } else {
                scope.launch(Dispatchers.Main.immediate) {
                    stopAndClear()
                }
            }
        }
        coordinationBus.registerMusicTransport(
            onNext = {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    playNext()
                } else {
                    scope.launch(Dispatchers.Main.immediate) { playNext() }
                }
            },
            onPrevious = {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    playPrevious()
                } else {
                    scope.launch(Dispatchers.Main.immediate) { playPrevious() }
                }
            },
            onClose = {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    stopAndClear()
                } else {
                    scope.launch(Dispatchers.Main.immediate) { stopAndClear() }
                }
            }
        )
        if (autoConnectController) {
            connectController()
        }
        scope.launch {
            _state
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collectLatest { playing ->
                    if (!playing) return@collectLatest
                    while (true) {
                        val player = mediaController ?: break
                        if (player.isPlaying) {
                            val pos = player.currentPosition.coerceAtLeast(0L)
                            val buffered = player.bufferedPosition.coerceAtLeast(pos)
                            _state.update { it: MusicPlaybackState ->
                                it.copy(
                                    positionMillis = pos,
                                    bufferedPositionMillis = buffered,
                                    durationMillis = player.duration.takeIf { d -> d > 0 } ?: it.durationMillis
                                )
                            }
                        }
                        delay(400)
                    }
                }
        }
    }

    private fun connectController() {
        val token = SessionToken(context, ComponentName(context, PlexohPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { controller ->
                        mediaController = controller
                        attachPlayerListener(controller)
                        val pendingIdx = pendingTrackStartIndex
                        val pendingPos = pendingTrackStartPositionMillis
                        pendingTrackStartIndex = null
                        pendingTrackStartPositionMillis = 0L
                        if (pendingIdx != null) {
                            playAt(pendingIdx, pendingPos)
                        }
                    }
                    .onFailure { err ->
                        DiagnosticLogger.record("MusicController", "Error conectando MediaSession", err)
                    }
            },
            MoreExecutors.directExecutor()
        )
    }

    private fun attachPlayerListener(player: Player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it: MusicPlaybackState -> it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded()
                } else if (playbackState == Player.STATE_READY) {
                    retried403SourceUrl = null
                    updateLiveAudioMetrics(player)
                }
                _state.update { it: MusicPlaybackState ->
                    it.copy(
                        bufferedPositionMillis = player.bufferedPosition.coerceAtLeast(0L),
                        durationMillis = player.duration.takeIf { d -> d > 0 } ?: it.durationMillis
                    )
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                updateLiveAudioMetrics(player)
            }

            override fun onPlayerError(error: PlaybackException) {
                val currentTrack = _state.value.currentTrack
                if (mediaCache.isHttp403Error(error) &&
                    currentTrack != null &&
                    !currentTrack.isLocalFile &&
                    retried403SourceUrl != currentTrack.sourceUrl
                ) {
                    retried403SourceUrl = currentTrack.sourceUrl
                    val resumePosMs = player.currentPosition.coerceAtLeast(0L)
                    DiagnosticLogger.record(
                        "MusicPlayer/Media3",
                        "HTTP 403 detectado; invalidando caché y re-resolviendo stream fresco (1 reintento)",
                        error
                    )
                    mediaCache.removeCachedUrl(activeResolvedAudioUrl)
                    mediaCache.removeCachedUrl(currentTrack.directStreamUrl)
                    newPipeMediaEngine.invalidateUrlCaches(currentTrack.sourceUrl)
                    playAt(_state.value.currentIndex, resumePosMs, forceRefresh = true)
                    return
                }
                DiagnosticLogger.record("MusicPlayer/Media3", "Error de reproducción", error)
                _state.update { it: MusicPlaybackState ->
                    it.copy(isPlaying = false, errorMessage = error.localizedMessage)
                }
            }
        })
    }

    private fun handleTrackEnded() {
        val cur = _state.value
        when (cur.repeatMode) {
            PlexohRepeatMode.ONE -> playAt(cur.currentIndex)
            PlexohRepeatMode.ALL -> {
                if (cur.queue.isEmpty()) return
                val nextIndex = if (cur.shuffleEnabled && cur.queue.size > 1) {
                    pickRandomNextIndex(cur.queue.size, cur.currentIndex)
                } else {
                    (cur.currentIndex + 1) % cur.queue.size
                }
                playAt(nextIndex)
            }
            PlexohRepeatMode.OFF -> {
                val nextIndex = if (cur.shuffleEnabled && cur.queue.size > 1) {
                    pickRandomNextIndex(cur.queue.size, cur.currentIndex)
                } else {
                    cur.currentIndex + 1
                }
                if (nextIndex in cur.queue.indices) {
                    playAt(nextIndex)
                } else {
                    _state.update { it: MusicPlaybackState -> it.copy(isPlaying = false) }
                }
            }
        }
    }

    fun playQueue(tracks: List<MediaMetadata>, index: Int) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        val selectedTrack = tracks[index]
        val inferredKind = when {
            selectedTrack.isLocalFile -> MusicPlaybackSourceKind.LOCAL_LIBRARY
            !selectedTrack.directStreamUrl.isNullOrBlank() -> MusicPlaybackSourceKind.ONLINE_STREAM
            else -> MusicPlaybackSourceKind.ONLINE_STREAM
        }
        playDirectQueue(
            tracks = tracks,
            index = index,
            startPositionMillis = 0L,
            sourceKind = inferredKind
        )
    }

    fun playDirectQueue(
        tracks: List<MediaMetadata>,
        index: Int,
        startPositionMillis: Long = 0L,
        sourceKind: MusicPlaybackSourceKind = MusicPlaybackSourceKind.LOCAL_LIBRARY
    ) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        retried403SourceUrl = null
        activeResolvedAudioUrl = null
        val startPos = startPositionMillis.coerceAtLeast(0L)
        val selectedTrack = tracks[index]
        val hintCodec = selectedTrack.codecOrFormatHint?.takeIf { it.isNotBlank() }
        val hintLossless = isLosslessDescriptor(hintCodec, selectedTrack.directStreamUrl)
        _state.update { it: MusicPlaybackState ->
            it.copy(
                queue = tracks,
                currentIndex = index,
                positionMillis = startPos,
                bufferedPositionMillis = startPos,
                durationMillis = selectedTrack.durationSeconds.coerceAtLeast(0L) * 1000L,
                errorMessage = null,
                sourceKind = sourceKind,
                audioCodec = hintCodec,
                sampleRateHz = 0,
                channels = 0,
                bitrateBps = 0L,
                isLossless = hintLossless
            )
        }
        playAt(index, startPos)
    }

    fun playIndexFromQueue(index: Int) {
        if (index in _state.value.queue.indices) {
            playAt(index)
        }
    }

    fun togglePlayback() {
        val player = mediaController?.takeIf { it.isConnected }
        if (player == null) {
            mediaController = null
            connectController()
            val cur = _state.value
            if (cur.currentTrack != null) {
                pendingTrackStartIndex = cur.currentIndex
            }
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else if (player.mediaItemCount > 0) {
            coordinationBus.onMusicPlaybackStarted()
            player.play()
        } else {
            val current = _state.value
            if (current.currentTrack != null) playAt(current.currentIndex)
        }
    }

    fun stopAndClear() {
        sleepTimerJob?.cancel()
        resolveJob?.cancel()
        preloadJob?.cancel()
        localMetricsJob?.cancel()
        pendingTrackStartIndex = null
        pendingTrackStartPositionMillis = 0L
        retried403SourceUrl = null
        activeResolvedAudioUrl = null
        mediaController?.stop()
        mediaController?.clearMediaItems()
        _state.value = MusicPlaybackState()
    }

    fun playNext() {
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        val next = when {
            cur.shuffleEnabled && cur.queue.size > 1 -> pickRandomNextIndex(cur.queue.size, cur.currentIndex)
            cur.currentIndex + 1 < cur.queue.size -> cur.currentIndex + 1
            cur.repeatMode == PlexohRepeatMode.ALL -> 0
            else -> return
        }
        playAt(next)
    }

    fun playPrevious() {
        val cur = _state.value
        val player = mediaController
        if (player != null && player.currentPosition > 4_000L) {
            seekTo(0L)
            return
        }
        if (cur.queue.isEmpty()) return
        val prev = when {
            cur.currentIndex > 0 -> cur.currentIndex - 1
            cur.repeatMode == PlexohRepeatMode.ALL -> cur.queue.lastIndex
            else -> 0
        }
        playAt(prev)
    }

    fun toggleShuffle() {
        _state.update { it: MusicPlaybackState -> it.copy(shuffleEnabled = !it.shuffleEnabled) }
    }

    fun cycleRepeatMode() {
        _state.update { it: MusicPlaybackState ->
            val next = when (it.repeatMode) {
                PlexohRepeatMode.OFF -> PlexohRepeatMode.ALL
                PlexohRepeatMode.ALL -> PlexohRepeatMode.ONE
                PlexohRepeatMode.ONE -> PlexohRepeatMode.OFF
            }
            it.copy(repeatMode = next)
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        _state.update { cur: MusicPlaybackState ->
            val queue: List<MediaMetadata> = cur.queue
            if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
                return@update cur
            }
            val mutable: MutableList<MediaMetadata> = queue.toMutableList()
            val moved: MediaMetadata = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            val newCurrentIndex = when (cur.currentIndex) {
                fromIndex -> toIndex
                in (minOf(fromIndex, toIndex)..maxOf(fromIndex, toIndex)) -> {
                    if (fromIndex < toIndex) cur.currentIndex - 1 else cur.currentIndex + 1
                }
                else -> cur.currentIndex
            }
            cur.copy(queue = mutable.toList(), currentIndex = newCurrentIndex)
        }
    }

    fun removeFromQueue(index: Int) {
        var shouldStopPlayer = false
        var nextIndexToPlay: Int? = null
        _state.update { cur: MusicPlaybackState ->
            val queue: List<MediaMetadata> = cur.queue
            if (index !in queue.indices) return@update cur

            val wasCurrent = index == cur.currentIndex
            val updated: MutableList<MediaMetadata> = queue.toMutableList()
            updated.removeAt(index)

            if (updated.isEmpty()) {
                shouldStopPlayer = true
                return@update cur.copy(queue = emptyList(), currentIndex = -1, isPlaying = false, positionMillis = 0L)
            }

            val nextIndex = when {
                index < cur.currentIndex -> cur.currentIndex - 1
                index == cur.currentIndex -> index.coerceAtMost(updated.lastIndex)
                else -> cur.currentIndex
            }

            if (wasCurrent) {
                nextIndexToPlay = nextIndex
            }

            cur.copy(queue = updated.toList(), currentIndex = nextIndex)
        }
        if (shouldStopPlayer) {
            mediaController?.stop()
        } else if (nextIndexToPlay != null) {
            scope.launch { playAt(nextIndexToPlay!!) }
        }
    }

    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.update { it: MusicPlaybackState -> it.copy(sleepTimerRemainingSeconds = null) }
            return
        }
        var remaining = minutes * 60L
        _state.update { it: MusicPlaybackState -> it.copy(sleepTimerRemainingSeconds = remaining) }
        sleepTimerJob = scope.launch {
            while (remaining > 0L) {
                delay(1_000L)
                remaining -= 1L
                _state.update { it: MusicPlaybackState -> it.copy(sleepTimerRemainingSeconds = remaining) }
            }
            mediaController?.pause()
            _state.update { it: MusicPlaybackState -> it.copy(isPlaying = false, sleepTimerRemainingSeconds = null) }
        }
    }

    fun seekTo(positionMillis: Long) {
        val player = mediaController ?: return
        player.seekTo(positionMillis.coerceIn(0L, _state.value.durationMillis.coerceAtLeast(positionMillis)))
        _state.update { it: MusicPlaybackState -> it.copy(positionMillis = player.currentPosition) }
    }

    fun seekRelative(deltaMillis: Long) {
        val player = mediaController ?: return
        val duration = player.duration.takeIf { it > 0L } ?: _state.value.durationMillis
        val target = if (duration > 0L) {
            (player.currentPosition + deltaMillis).coerceIn(0L, duration)
        } else {
            (player.currentPosition + deltaMillis).coerceAtLeast(0L)
        }
        player.seekTo(target)
        _state.update { it.copy(positionMillis = target) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        mediaController?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    private fun playAt(
        index: Int,
        startPositionMillis: Long = 0L,
        forceRefresh: Boolean = false
    ) {
        val snapshot = _state.value
        val track = snapshot.queue.getOrNull(index) ?: return
        if (!forceRefresh && retried403SourceUrl != track.sourceUrl) {
            retried403SourceUrl = null
        }
        val player = mediaController?.takeIf { it.isConnected }
        if (player == null) {
            mediaController = null
            pendingTrackStartIndex = index
            pendingTrackStartPositionMillis = startPositionMillis.coerceAtLeast(0L)
            connectController()
            return
        }

        val initialHintCodec = track.codecOrFormatHint?.takeIf { it.isNotBlank() }
        val initialHintLossless = isLosslessDescriptor(initialHintCodec, track.directStreamUrl)
        val effectiveKind = when {
            track.isLocalFile -> MusicPlaybackSourceKind.LOCAL_LIBRARY
            snapshot.sourceKind == MusicPlaybackSourceKind.YOUTUBE_HUB_AUDIO -> MusicPlaybackSourceKind.YOUTUBE_HUB_AUDIO
            else -> MusicPlaybackSourceKind.ONLINE_STREAM
        }

        coordinationBus.onMusicPlaybackStarted()
        resolveJob?.cancel()
        localMetricsJob?.cancel()
        resolveJob = scope.launch {
            _state.update { it: MusicPlaybackState ->
                it.copy(
                    currentIndex = index,
                    isPlaying = false,
                    errorMessage = null,
                    sourceKind = effectiveKind,
                    audioCodec = initialHintCodec,
                    sampleRateHz = 0,
                    channels = 0,
                    bitrateBps = 0L,
                    isLossless = initialHintLossless
                )
            }
            val resolutionResult: Result<String> = if (!forceRefresh) {
                track.directStreamUrl
                    ?.takeIf { it.isNotBlank() }
                    ?.let { Result.success(it) }
                    ?: newPipeMediaEngine.resolveAudioUrl(track.sourceUrl, forceRefresh = false)
            } else {
                mediaCache.removeCachedUrl(track.directStreamUrl)
                if (track.sourceUrl.startsWith("http://", true) || track.sourceUrl.startsWith("https://", true)) {
                    newPipeMediaEngine.resolveAudioUrl(track.sourceUrl, forceRefresh = true)
                } else {
                    track.directStreamUrl
                        ?.takeIf { it.isNotBlank() }
                        ?.let { Result.success(it) }
                        ?: Result.failure(IllegalStateException("La URL del stream devolvió HTTP 403"))
                }
            }

            resolutionResult
                .onSuccess { rawAudioUrl: String ->
                    activeResolvedAudioUrl = rawAudioUrl
                    if (forceRefresh && track.directStreamUrl != rawAudioUrl) {
                        _state.update { cur ->
                            val updatedQueue = cur.queue.mapIndexed { idx, existing ->
                                if (idx == index && existing.sourceUrl == track.sourceUrl) {
                                    existing.copy(directStreamUrl = rawAudioUrl)
                                } else {
                                    existing
                                }
                            }
                            cur.copy(queue = updatedQueue)
                        }
                    }
                    val needsCustomHeaderProxy = MediaMimeResolver.isHttpUri(rawAudioUrl) &&
                        track.playbackHeaders.isNotEmpty() &&
                        !rawAudioUrl.contains("googlevideo.com", ignoreCase = true)
                    val playbackUriString = if (needsCustomHeaderProxy) {
                        ensureHeaderProxy().registerUrl(rawAudioUrl, track.playbackHeaders)
                    } else {
                        rawAudioUrl
                    }
                    val inferredMime = MediaMimeResolver.inferMimeType(rawAudioUrl, track.codecOrFormatHint)
                    val media3Meta = Media3Metadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.authorOrSite)
                        .apply {
                            track.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { rawThumb ->
                                val normalized = when {
                                    rawThumb.startsWith("http", ignoreCase = true) ||
                                        rawThumb.startsWith("content://", ignoreCase = true) ||
                                        rawThumb.startsWith("file://", ignoreCase = true) -> rawThumb
                                    rawThumb.startsWith("/") -> "file://$rawThumb"
                                    else -> null
                                }
                                normalized?.let { setArtworkUri(Uri.parse(it)) }
                            }
                        }
                        .build()
                    val mediaItem = MediaItem.Builder()
                        .setUri(Uri.parse(playbackUriString))
                        .setMediaId(track.sourceUrl)
                        .setMediaMetadata(media3Meta)
                        .apply {
                            if (!inferredMime.isNullOrBlank()) {
                                setMimeType(inferredMime)
                            }
                        }
                        .build()

                    coordinationBus.onMusicPlaybackStarted()
                    val safeStartMs = startPositionMillis.coerceAtLeast(0L)
                    player.setMediaItem(mediaItem, safeStartMs)
                    player.setPlaybackSpeed(_state.value.playbackSpeed)
                    player.prepare()
                    player.play()
                    _state.update { it: MusicPlaybackState ->
                        it.copy(
                            currentIndex = index,
                            positionMillis = safeStartMs,
                            bufferedPositionMillis = safeStartMs,
                            isPlaying = true,
                            durationMillis = track.durationSeconds.coerceAtLeast(0L) * 1000L
                        )
                    }
                    preloadNextTrack(index)
                }
                .onFailure { error: Throwable ->
                    DiagnosticLogger.record("MusicPlayer/NewPipe", "No se pudo resolver el audio", error)
                    _state.update { it: MusicPlaybackState ->
                        it.copy(isPlaying = false, errorMessage = error.message ?: "No se pudo reproducir")
                    }
                }
        }
    }

    private fun updateLiveAudioMetrics(player: Player) {
        val currentTrack = _state.value.currentTrack ?: return
        var selectedFormat: androidx.media3.common.Format? = null
        val groups = player.currentTracks.groups
        for (i in 0 until groups.size) {
            val group = groups[i]
            if (group.type == C.TRACK_TYPE_AUDIO && group.isSelected) {
                for (j in 0 until group.length) {
                    if (group.isTrackSelected(j)) {
                        selectedFormat = group.getTrackFormat(j)
                        break
                    }
                }
                if (selectedFormat != null) break
            }
        }
        val rawCodec = selectedFormat?.codecs?.takeIf { it.isNotBlank() }
            ?: selectedFormat?.sampleMimeType?.takeIf { it.isNotBlank() }
        val friendlyCodec = rawCodec?.let(MediaTechnicalInfoExtractor::friendlyCodecName)
            ?: _state.value.audioCodec
            ?: currentTrack.codecOrFormatHint
        val sampleRate = selectedFormat?.sampleRate?.takeIf { it > 0 } ?: _state.value.sampleRateHz
        val channels = selectedFormat?.channelCount?.takeIf { it > 0 } ?: _state.value.channels
        val bitrate = selectedFormat?.bitrate?.takeIf { it > 0 }?.toLong() ?: _state.value.bitrateBps
        val lossless = isLosslessDescriptor(
            rawCodec ?: friendlyCodec,
            currentTrack.directStreamUrl ?: currentTrack.sourceUrl,
            currentTrack.codecOrFormatHint
        )

        _state.update {
            it.copy(
                audioCodec = friendlyCodec,
                sampleRateHz = sampleRate,
                channels = channels,
                bitrateBps = bitrate,
                isLossless = lossless
            )
        }

        if (currentTrack.isLocalFile && (sampleRate <= 0 || bitrate <= 0L || friendlyCodec.isNullOrBlank())) {
            val path = currentTrack.directStreamUrl ?: return
            localMetricsJob?.cancel()
            localMetricsJob = scope.launch {
                val tech = runCatching {
                    MediaTechnicalInfoExtractor.extract(
                        context = context,
                        item = LibraryItem(
                            id = currentTrack.sourceUrl,
                            title = currentTrack.title,
                            category = MediaCategory.AUDIO,
                            resolutionOrCodec = currentTrack.codecOrFormatHint.orEmpty(),
                            sizeLabel = "",
                            sizeBytes = 0L,
                            filePath = path,
                            createdAtMillis = 0L,
                            sourceUrl = currentTrack.sourceUrl,
                            durationSeconds = currentTrack.durationSeconds
                        ),
                        liveAudioCodec = friendlyCodec,
                        liveAudioBitrateBps = bitrate,
                        liveSampleRateHz = sampleRate,
                        liveChannels = channels
                    )
                }.getOrNull() ?: return@launch
                if (_state.value.currentTrack?.sourceUrl != currentTrack.sourceUrl) return@launch
                _state.update { cur ->
                    val resolvedCodec = cur.audioCodec ?: tech.audioCodec ?: tech.containerFormat
                    val resolvedSampleRate = cur.sampleRateHz.takeIf { s -> s > 0 } ?: tech.audioSampleRateHz
                    val resolvedChannels = cur.channels.takeIf { c -> c > 0 } ?: tech.audioChannelCount
                    val resolvedBitrate = cur.bitrateBps.takeIf { b -> b > 0L }
                        ?: tech.audioBitrateBps.takeIf { b -> b > 0L }
                        ?: tech.overallBitrateBps
                    val resolvedLossless = cur.isLossless ||
                        isLosslessDescriptor(resolvedCodec, path, tech.containerFormat)
                    cur.copy(
                        audioCodec = resolvedCodec,
                        sampleRateHz = resolvedSampleRate,
                        channels = resolvedChannels,
                        bitrateBps = resolvedBitrate,
                        isLossless = resolvedLossless
                    )
                }
            }
        }
    }

    private fun isLosslessDescriptor(vararg hints: String?): Boolean {
        val joined = hints.filterNotNull().joinToString(" ").lowercase(Locale.US)
        return joined.contains("flac") ||
            joined.contains("alac") ||
            joined.contains("pcm") ||
            joined.contains(".wav") ||
            joined.contains("wav") ||
            joined.contains("lossless")
    }

    private fun ensureHeaderProxy(): LocalStreamHeaderProxy {
        return headerProxy ?: LocalStreamHeaderProxy(emptyMap()).also { headerProxy = it }
    }

    private fun preloadNextTrack(currentIndex: Int) {
        val nextTrack = _state.value.queue.getOrNull(currentIndex + 1) ?: return
        if (nextTrack.isLocalFile) return
        preloadJob?.cancel()
        preloadJob = scope.launch(Dispatchers.IO) {
            val direct = nextTrack.directStreamUrl?.takeIf { it.isNotBlank() }
            if (direct != null) {
                mediaCache.prefetchUrl(
                    url = direct,
                    maxPrefetchBytes = 768_000L,
                    headers = nextTrack.playbackHeaders
                )
            } else {
                newPipeMediaEngine.resolveAudioUrl(nextTrack.sourceUrl)
                    .onSuccess { audioUrl: String ->
                        mediaCache.prefetchUrl(audioUrl, maxPrefetchBytes = 768_000L)
                    }
            }
        }
    }

    private fun pickRandomNextIndex(size: Int, current: Int): Int {
        if (size <= 1) return 0
        var candidate = Random.nextInt(size)
        if (candidate == current) {
            candidate = (current + 1) % size
        }
        return candidate
    }

    fun release() {
        sleepTimerJob?.cancel()
        resolveJob?.cancel()
        preloadJob?.cancel()
        localMetricsJob?.cancel()
        runCatching { headerProxy?.close() }
        headerProxy = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        scope.cancel()
    }
}
