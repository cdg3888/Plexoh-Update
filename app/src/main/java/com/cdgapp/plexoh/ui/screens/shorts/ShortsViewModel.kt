package com.cdgapp.plexoh.ui.screens.shorts

import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.engines.newpipe.ShortPlaybackSources
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeAudioTrack
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeCommentsPage
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeVideoVariant
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.local.YouTubeHistoryDao
import com.cdgapp.plexoh.data.local.YouTubeHistoryEntity
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.data.playback.MusicPlaybackSourceKind
import com.cdgapp.plexoh.data.playback.PlaybackCoordinationBus
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.data.playback.SponsorBlockRepository
import com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager
import com.cdgapp.plexoh.data.playback.YouTubePreloadRequest
import com.cdgapp.plexoh.data.preferences.FollowedYouTubeChannel
import com.cdgapp.plexoh.data.preferences.YouTubeHubQuality
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettings
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettingsStore
import com.cdgapp.plexoh.data.preferences.YouTubeHubTab
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Collections
import java.util.UUID
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class YouTubeHubDrawerSection {
    VIDEOS,
    SHORTS,
    CHANNELS,
    SAVED,
    HISTORY
}

data class ShortsCategory(
    val label: String,
    val query: String
)

data class ShortsUiState(
    val items: List<ShortVideoItem> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val nextPageToken: String? = null,
    val selectedQuery: String = "#trending",
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val activeChannelUrl: String? = null,
    val activeChannelName: String? = null,
    val resolvedSources: Map<String, ShortPlaybackSources> = emptyMap(),
    val resolvingUrls: Set<String> = emptySet(),
    val enrichingUrls: Set<String> = emptySet(),
    val preparingDownloadUrls: Set<String> = emptySet(),
    val playbackErrors: Map<String, String> = emptyMap(),
    val sponsorSegments: Map<String, List<SponsorSegment>> = emptyMap(),
    val playlistTarget: ShortVideoItem? = null,
    val downloadTarget: ShortVideoItem? = null,
    val detailsTarget: ShortVideoItem? = null,
    val detailsInitialTab: Int = 2,
    val isLoadingComments: Boolean = false,
    val commentsPage: YouTubeCommentsPage? = null,
    val commentsError: String? = null,
    val selectedVideo: ShortVideoItem? = null,
    val selectedPlaybackVariant: YouTubeVideoVariant? = null,
    val selectedShortVariants: Map<String, YouTubeVideoVariant> = emptyMap(),
    val selectedAudioTracks: Map<String, YouTubeAudioTrack> = emptyMap(),
    val sessionPreferredAudioLanguage: String? = null,
    val selectedSubtitleLanguages: Map<String, String> = emptyMap(),
    val playbackSpeed: Float = 1f,
    val selectedTab: YouTubeHubTab = YouTubeHubTab.VIDEOS,
    val drawerSection: YouTubeHubDrawerSection = YouTubeHubDrawerSection.VIDEOS,
    val activePlaylistQueue: List<ShortVideoItem> = emptyList(),
    val hubSettings: YouTubeHubSettings = YouTubeHubSettings(),
    val settingsLoaded: Boolean = false,
    val feedbackMessage: String? = null,
    val showSettings: Boolean = false,
    val pendingShortPageUrl: String? = null,
    val availableCategories: List<ShortsCategory> = DEFAULT_CATEGORIES
)

private val DEFAULT_CATEGORIES: List<ShortsCategory> = listOf(
    ShortsCategory("Tendencias", "#trending"),
    ShortsCategory("Música", "music"),
    ShortsCategory("Gaming", "gaming"),
    ShortsCategory("Humor", "comedy"),
    ShortsCategory("Tecnología", "tech"),
    ShortsCategory("Noticias", "news"),
    ShortsCategory("Educación", "education"),
    ShortsCategory("Deportes", "sports")
)

@HiltViewModel
@OptIn(UnstableApi::class)
class ShortsViewModel @Inject constructor(
    private val newPipeMediaEngine: NewPipeMediaEngine,
    private val libraryRepository: LibraryRepository,
    private val watchLaterDao: WatchLaterDao,
    private val youtubeHistoryDao: YouTubeHistoryDao,
    private val hubSettingsStore: YouTubeHubSettingsStore,
    private val sponsorBlockRepository: SponsorBlockRepository,
    private val shieldFilterProvider: ShieldFilterProvider,
    private val mediaCache: PlexohMediaCache,
    private val musicPlaybackController: MusicPlaybackController,
    private val coordinationBus: PlaybackCoordinationBus,
    val youtubeHubPlaybackManager: YouTubeHubPlaybackManager
) : ViewModel() {

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var commentsJob: Job? = null
    private var loadMoreGeneration = 0
    private var loadGeneration = 0

    @Volatile
    private var activeShortPageIndex = 0

    @Volatile
    private var activeVideoFeedIndex = 0

    private val autoEnrichedUrls = mutableSetOf<String>()
    private val resolutionJobs = mutableMapOf<String, Job>()
    private val recentHubDownloadUrls = Collections.synchronizedSet(HashSet<String>())
    private val reportedFailedDownloadIds = Collections.synchronizedSet(HashSet<String>())
    private val prefetchedStreamKeys = Collections.synchronizedSet(LinkedHashSet<String>())

    val categories: List<ShortsCategory> = DEFAULT_CATEGORIES

    val playlistNames: StateFlow<List<String>> = watchLaterDao.observePlaylistNames()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val watchHistory: StateFlow<List<YouTubeHistoryEntity>> = youtubeHistoryDao.observeRecentHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedYouTubeItems: StateFlow<List<WatchLaterEntity>> = watchLaterDao.observeAll()
        .map { list ->
            list.filter { entity ->
                entity.platform.equals("YOUTUBE", ignoreCase = true) ||
                    entity.protocol.contains("YouTube Hub", ignoreCase = true) ||
                    entity.streamUrl.contains("youtube.com", ignoreCase = true) ||
                    entity.streamUrl.contains("youtu.be", ignoreCase = true)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(ShortsUiState())
    val uiState: StateFlow<ShortsUiState> = _uiState.asStateFlow()

    init {
        coordinationBus.registerYouTubeTransport(
            ownerToken = this,
            onNext = {
                val state = _uiState.value
                if (state.selectedTab == YouTubeHubTab.SHORTS && state.selectedVideo == null) {
                    jumpToShortDelta(1)
                } else {
                    playNextRelatedVideo()
                }
            },
            onPrevious = {
                val state = _uiState.value
                if (state.selectedTab == YouTubeHubTab.SHORTS && state.selectedVideo == null) {
                    jumpToShortDelta(-1)
                } else {
                    playPreviousVideo()
                }
            },
            onClose = {
                stopBackgroundPlayback()
            }
        )
        viewModelScope.launch {
            libraryRepository.activeDownloads.collect { downloads ->
                downloads.forEach { dl ->
                    if (dl.sourceUrl in recentHubDownloadUrls) {
                        when (dl.status) {
                            DownloadStatus.COMPLETED -> {
                                recentHubDownloadUrls.remove(dl.sourceUrl)
                            }
                            DownloadStatus.FAILED -> {
                                recentHubDownloadUrls.remove(dl.sourceUrl)
                                if (reportedFailedDownloadIds.add(dl.downloadId)) {
                                    val reason = dl.errorMessage?.takeIf { it.isNotBlank() }
                                        ?: "Revisa la pestaña Descargas"
                                    notifyMessage("Error al descargar ${dl.title}: $reason")
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            _uiState
                .map { state ->
                    if (state.activePlaylistQueue.isNotEmpty()) state.activePlaylistQueue else state.items
                }
                .distinctUntilChanged()
                .collect { queue ->
                    youtubeHubPlaybackManager.updateTransportQueue(queue)
                }
        }
        viewModelScope.launch {
            var firstEmission = true
            hubSettingsStore.settings
                .catch { error ->
                    DiagnosticLogger.record("YouTubeHub/Settings", "No se pudieron leer los ajustes", error)
                    _uiState.update {
                        it.copy(feedbackMessage = "No se pudieron cargar los ajustes de YouTube Hub: ${error.message}")
                    }
                }
                .collect { settings ->
                    val initialTab = if (firstEmission) settings.initialTab else null
                    firstEmission = false
                    val mergedCategories = buildCategories(settings.customSuggestions, settings.startupCategory)
                    _uiState.update { state ->
                        state.copy(
                            hubSettings = settings,
                            availableCategories = mergedCategories,
                            selectedTab = initialTab ?: state.selectedTab,
                            drawerSection = if (initialTab != null) {
                                if (initialTab == YouTubeHubTab.SHORTS) YouTubeHubDrawerSection.SHORTS else YouTubeHubDrawerSection.VIDEOS
                            } else {
                                state.drawerSection
                            },
                            settingsLoaded = true
                        )
                    }
                    youtubeHubPlaybackManager.setSponsorBlockEnabled(settings.useSponsorBlock)
                    youtubeHubPlaybackManager.setBackgroundPlaybackEnabled(settings.backgroundPlayback)
                    youtubeHubPlaybackManager.setSubtitlesEnabled(
                        settings.subtitlesEnabled,
                        settings.preferredSubtitleLanguage.takeIf { it.isNotBlank() }
                    )
                    val activeTab = initialTab ?: _uiState.value.selectedTab
                    youtubeHubPlaybackManager.setRepeatOne(
                        activeTab == YouTubeHubTab.SHORTS && !settings.autoAdvanceShorts
                    )
                    if (initialTab != null) {
                        val activeNowPlaying = youtubeHubPlaybackManager.state.value.nowPlaying
                        val startupQuery = settings.startupCategory.trim().ifBlank { defaultQuery(initialTab) }
                        if (activeNowPlaying != null) {
                            restoreActivePlayback()
                            loadCategory(startupQuery, preserveActiveSelection = true)
                        } else {
                            loadCategory(startupQuery)
                        }
                    }
                }
        }
    }

    override fun onCleared() {
        resolutionJobs.values.forEach { it.cancel() }
        resolutionJobs.clear()
        coordinationBus.unregisterYouTubeTransport(this)
        super.onCleared()
    }

    fun selectDrawerSection(section: YouTubeHubDrawerSection) {
        when (section) {
            YouTubeHubDrawerSection.VIDEOS -> {
                _uiState.update { it.copy(drawerSection = YouTubeHubDrawerSection.VIDEOS) }
                setSelectedTab(YouTubeHubTab.VIDEOS)
            }
            YouTubeHubDrawerSection.SHORTS -> {
                _uiState.update { it.copy(drawerSection = YouTubeHubDrawerSection.SHORTS) }
                setSelectedTab(YouTubeHubTab.SHORTS)
            }
            YouTubeHubDrawerSection.CHANNELS,
            YouTubeHubDrawerSection.SAVED,
            YouTubeHubDrawerSection.HISTORY -> {
                _uiState.update {
                    it.copy(
                        drawerSection = section,
                        selectedVideo = null,
                        selectedPlaybackVariant = null
                    )
                }
            }
        }
    }

    fun deleteSavedYouTubeItem(id: String) {
        viewModelScope.launch {
            runCatching { watchLaterDao.deleteById(id) }
            notifyMessage("Elemento eliminado de Guardados")
        }
    }

    fun openExternalYouTubeQueue(watchLaterItems: List<WatchLaterItem>, startIndex: Int = 0) {
        if (watchLaterItems.isEmpty()) return
        val mapped = watchLaterItems.mapNotNull { entry ->
            val targetUrl = entry.streamUrl.ifBlank { entry.pageUrl }.trim()
            if (targetUrl.isBlank()) return@mapNotNull null
            val videoId = extractYouTubeVideoId(targetUrl)
            ShortVideoItem(
                sourceUrl = targetUrl,
                title = entry.title.ifBlank { "Video de YouTube" },
                author = entry.playlistName.ifBlank { "YouTube" },
                thumbnailUrl = videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
                durationSeconds = entry.durationSeconds,
                isShort = targetUrl.contains("/shorts/", ignoreCase = true)
            )
        }.distinctBy { it.sourceUrl }
        if (mapped.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, mapped.lastIndex)
        val target = mapped[safeIdx]
        val existingUrls = _uiState.value.items.asSequence().map { it.sourceUrl }.toHashSet()
        val combinedItems = mapped + _uiState.value.items.filterNot { it.sourceUrl in mapped.map { m -> m.sourceUrl }.toSet() }
        val targetTab = if (target.isShort) YouTubeHubTab.SHORTS else YouTubeHubTab.VIDEOS
        val targetSection = if (target.isShort) YouTubeHubDrawerSection.SHORTS else YouTubeHubDrawerSection.VIDEOS
        youtubeHubPlaybackManager.setRepeatOne(
            targetTab == YouTubeHubTab.SHORTS && !_uiState.value.hubSettings.autoAdvanceShorts
        )
        _uiState.update { state ->
            state.copy(
                isLoading = false,
                errorMessage = null,
                selectedTab = targetTab,
                drawerSection = targetSection,
                activePlaylistQueue = if (mapped.size > 1) mapped else emptyList(),
                items = if (existingUrls.containsAll(mapped.map { it.sourceUrl })) state.items else combinedItems,
                selectedVideo = if (target.isShort) null else target,
                selectedPlaybackVariant = null,
                pendingShortPageUrl = if (target.isShort) target.sourceUrl else null
            )
        }
        resolveUrl(target.sourceUrl)
    }

    fun setSelectedTab(tab: YouTubeHubTab) {
        val currentState = _uiState.value
        val targetSection = if (tab == YouTubeHubTab.SHORTS) YouTubeHubDrawerSection.SHORTS else YouTubeHubDrawerSection.VIDEOS
        if (currentState.selectedTab == tab && currentState.drawerSection == targetSection && currentState.selectedVideo == null) {
            return
        }
        val activeUrl = currentState.activeChannelUrl
        val activeName = currentState.activeChannelName
        val activeSearch = currentState.searchQuery.trim()
        youtubeHubPlaybackManager.setRepeatOne(
            tab == YouTubeHubTab.SHORTS && !currentState.hubSettings.autoAdvanceShorts
        )
        youtubeHubPlaybackManager.clearPreloadWindow()
        cancelOutOfWindowResolutions()
        _uiState.update {
            it.copy(
                selectedTab = tab,
                drawerSection = targetSection,
                selectedVideo = null,
                selectedPlaybackVariant = null,
                pendingShortPageUrl = null
            )
        }
        when {
            activeSearch.isNotBlank() -> performSearch()
            activeUrl != null && activeName != null -> loadFollowedChannel(FollowedYouTubeChannel(activeUrl, activeName))
            else -> loadCategory(currentState.selectedQuery.ifBlank { defaultQuery(tab) })
        }
    }

    fun setInitialTab(tab: YouTubeHubTab) = persistSetting("No se pudo guardar la pestaña inicial") {
        hubSettingsStore.setInitialTab(tab)
    }

    fun setShowLikesInVideos(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Me gusta") {
        hubSettingsStore.setShowLikesInVideos(enabled)
    }

    fun setShowCommentsInVideos(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Comentarios") {
        hubSettingsStore.setShowCommentsInVideos(enabled)
    }

    fun setShowShareInVideos(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Compartir") {
        hubSettingsStore.setShowShareInVideos(enabled)
    }

    fun setShowLikesInShorts(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Me gusta") {
        hubSettingsStore.setShowLikesInShorts(enabled)
    }

    fun setShowCommentsInShorts(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Comentarios") {
        hubSettingsStore.setShowCommentsInShorts(enabled)
    }

    fun setShowShareInShorts(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Compartir") {
        hubSettingsStore.setShowShareInShorts(enabled)
    }

    fun setUseSponsorBlock(enabled: Boolean) = persistSetting("No se pudo guardar SponsorBlock") {
        hubSettingsStore.setUseSponsorBlock(enabled)
        youtubeHubPlaybackManager.setSponsorBlockEnabled(enabled)
        if (!enabled) _uiState.update { it.copy(sponsorSegments = emptyMap()) }
    }

    fun setBlockAdsAndTrackers(enabled: Boolean) = viewModelScope.launch {
        try {
            shieldFilterProvider.setBlockAds(enabled)
            hubSettingsStore.setBlockAdsAndTrackers(enabled)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DiagnosticLogger.record("YouTubeHub/Settings", "No se pudo actualizar el bloqueo", error)
            notifyMessage("No se pudo actualizar el bloqueo de anuncios: ${error.message}")
        }
    }

    fun setBackgroundPlayback(enabled: Boolean) =
        persistSetting("No se pudo guardar la reproducción en segundo plano") {
            youtubeHubPlaybackManager.setBackgroundPlaybackEnabled(enabled)
            hubSettingsStore.setBackgroundPlayback(enabled)
        }

    fun setPictureInPicture(enabled: Boolean) =
        persistSetting("No se pudo guardar Picture-in-Picture") {
            hubSettingsStore.setPictureInPicture(enabled)
        }

    fun setPlayerGestures(enabled: Boolean) =
        persistSetting("No se pudieron guardar los gestos") {
            hubSettingsStore.setPlayerGestures(enabled)
        }

    fun setAutoPlayNextVideo(enabled: Boolean) =
        persistSetting("No se pudo guardar la reproducción automática") {
            hubSettingsStore.setAutoPlayNextVideo(enabled)
        }

    fun setAutoAdvanceShorts(enabled: Boolean) {
        _uiState.update {
            it.copy(hubSettings = it.hubSettings.copy(autoAdvanceShorts = enabled))
        }
        if (_uiState.value.selectedTab == YouTubeHubTab.SHORTS) {
            youtubeHubPlaybackManager.setRepeatOne(!enabled)
        }
        persistSetting("No se pudo guardar el avance automático de Shorts") {
            hubSettingsStore.setAutoAdvanceShorts(enabled)
        }
    }

    fun setSubtitlesEnabled(enabled: Boolean) =
        persistSetting("No se pudieron guardar los subtítulos") {
            hubSettingsStore.setSubtitlesEnabled(enabled)
            val activeUrl = youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl
            val lang = activeUrl?.let { _uiState.value.selectedSubtitleLanguages[it] }
                ?: _uiState.value.hubSettings.preferredSubtitleLanguage.takeIf { it.isNotBlank() }
            youtubeHubPlaybackManager.setSubtitlesEnabled(enabled, lang)
        }

    fun selectSubtitleLanguage(videoUrl: String, languageTag: String) {
        _uiState.update { state ->
            state.copy(
                selectedSubtitleLanguages = state.selectedSubtitleLanguages.putBounded(
                    videoUrl,
                    languageTag,
                    protectedUrls(state)
                )
            )
        }
        youtubeHubPlaybackManager.setSubtitlesEnabled(true, languageTag)
        persistSetting("No se pudieron guardar los subtítulos") {
            hubSettingsStore.setSubtitlesEnabled(true)
            hubSettingsStore.setPreferredSubtitleLanguage(languageTag)
        }
    }

    fun setPreferredAudioLanguage(languageTag: String) =
        persistSetting("No se pudo guardar el idioma de audio preferido") {
            val clean = languageTag.trim()
            hubSettingsStore.setPreferredAudioLanguage(clean)
            if (clean.isBlank()) {
                _uiState.update {
                    it.copy(
                        selectedAudioTracks = emptyMap(),
                        sessionPreferredAudioLanguage = null
                    )
                }
            } else {
                _uiState.update { it.copy(sessionPreferredAudioLanguage = clean) }
            }
        }

    fun selectAudioTrack(
        videoUrl: String,
        track: YouTubeAudioTrack,
        persistAsPreferred: Boolean = false
    ) {
        val nextSessionLang = if (track.isOriginal) "" else track.languageTag.takeIf { it.isNotBlank() }
        _uiState.update { state ->
            state.copy(
                selectedAudioTracks = state.selectedAudioTracks.putBounded(
                    videoUrl,
                    track,
                    protectedUrls(state)
                ),
                sessionPreferredAudioLanguage = nextSessionLang ?: state.sessionPreferredAudioLanguage
            )
        }
        if (persistAsPreferred) {
            setPreferredAudioLanguage(if (track.isOriginal) "" else track.languageTag)
        }
    }

    fun selectShortVariant(videoUrl: String, variant: YouTubeVideoVariant) {
        _uiState.update { state ->
            state.copy(
                selectedShortVariants = state.selectedShortVariants.putBounded(
                    videoUrl,
                    variant,
                    protectedUrls(state)
                )
            )
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        _uiState.update { it.copy(playbackSpeed = clamped) }
        youtubeHubPlaybackManager.setPlaybackSpeed(clamped)
    }

    fun setTemporarySpeedBoost(boosted: Boolean) {
        val target = if (boosted) 2f else _uiState.value.playbackSpeed
        youtubeHubPlaybackManager.setPlaybackSpeed(target)
    }

    fun toggleMute() {
        youtubeHubPlaybackManager.toggleMute()
    }

    fun setDefaultPlaybackQuality(quality: YouTubeHubQuality) =
        persistSetting("No se pudo guardar la calidad de reproducción") {
            hubSettingsStore.setPlaybackQuality(quality)
        }

    fun setDefaultDownloadQuality(quality: YouTubeHubQuality) =
        persistSetting("No se pudo guardar la calidad de descarga") {
            hubSettingsStore.setDownloadQuality(quality)
            hubSettingsStore.setDirectDownload1080p(quality == YouTubeHubQuality.P1080)
        }

    private fun persistSetting(errorPrefix: String, update: suspend () -> Unit) =
        viewModelScope.launch {
            try {
                update()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DiagnosticLogger.record("YouTubeHub/Settings", errorPrefix, error)
                notifyMessage("$errorPrefix: ${error.message}")
            }
        }

    fun toggleSettings() {
        _uiState.update { it.copy(showSettings = !it.showSettings) }
    }

    fun setShowCategoryChips(enabled: Boolean) {
        persistSetting("No se pudo guardar la opción de categorías") {
            hubSettingsStore.setShowCategoryChips(enabled)
        }
    }

    fun setDirectDownload1080p(enabled: Boolean) {
        persistSetting("No se pudo guardar la calidad de descarga") {
            hubSettingsStore.setDirectDownload1080p(enabled)
        }
    }

    fun setStartupCategory(categoryQuery: String, loadNow: Boolean = true) {
        val clean = categoryQuery.trim().ifBlank { "#trending" }
        persistSetting("No se pudo guardar la categoría de inicio") {
            hubSettingsStore.setStartupCategory(clean)
        }
        if (loadNow && _uiState.value.searchQuery.isBlank()) {
            loadCategory(clean)
        }
    }

    fun addCustomSuggestion(topic: String) {
        val clean = topic.trim()
        if (clean.isBlank()) return
        persistSetting("No se pudo agregar la sugerencia personalizada") {
            hubSettingsStore.addCustomSuggestion(clean)
            hubSettingsStore.setStartupCategory(clean)
        }
        if (_uiState.value.searchQuery.isBlank()) {
            loadCategory(clean)
        }
    }

    fun removeCustomSuggestion(topic: String) {
        persistSetting("No se pudo eliminar la sugerencia") {
            hubSettingsStore.removeCustomSuggestion(topic)
        }
    }

    fun effectiveDirectDownloadQuality(state: ShortsUiState = _uiState.value): YouTubeHubQuality? = when (state.hubSettings.downloadQuality) {
        YouTubeHubQuality.AUTO -> null
        else -> state.hubSettings.downloadQuality
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun notifyMessage(message: String) {
        _uiState.update { it.copy(feedbackMessage = message) }
    }

    fun performSearch() {
        val state = _uiState.value
        val query = state.searchQuery.trim()
        if (query.isBlank()) return
        val filterShorts = state.selectedTab == YouTubeHubTab.SHORTS
        val searchQuery = if (filterShorts && !query.contains("#shorts", true)) "$query #shorts" else query
        val generation = ++loadGeneration
        loadMoreGeneration++
        loadMoreJob?.cancel()
        loadJob?.cancel()

        activeShortPageIndex = 0
        youtubeHubPlaybackManager.clearPreloadWindow()
        cancelOutOfWindowResolutions()

        _uiState.update {
            it.copy(
                isLoading = true,
                isSearching = true,
                activeChannelUrl = null,
                activeChannelName = null,
                errorMessage = null,
                selectedQuery = searchQuery,
                items = emptyList(),
                nextPageToken = null,
                isLoadingMore = false,
                resolvedSources = emptyMap(),
                resolvingUrls = emptySet(),
                playbackErrors = emptyMap(),
                sponsorSegments = emptyMap()
            )
        }

        loadJob = viewModelScope.launch {
            try {
                newPipeMediaEngine.fetchYouTubeHubCategory(searchQuery, filterShorts = filterShorts)
                    .onSuccess { page ->
                        if (generation != loadGeneration) return@onSuccess
                        val visibleItems = visibleItemsForTab(page.items, state.selectedTab)
                        _uiState.update {
                            it.copy(
                                items = visibleItems,
                                nextPageToken = page.nextPageToken,
                                errorMessage = if (visibleItems.isEmpty()) "No se encontraron resultados" else null
                            )
                        }
                        if (visibleItems.isNotEmpty()) {
                            if (filterShorts) {
                                ensureResolvedForPage(0)
                            } else {
                                preloadTopVideoFeedItems(visibleItems)
                            }
                        }
                    }
                    .onFailure { err ->
                        if (generation != loadGeneration) return@onFailure
                        _uiState.update {
                            it.copy(errorMessage = err.message ?: "Error en la búsqueda")
                        }
                    }
            } finally {
                if (generation == loadGeneration) {
                    _uiState.update { it.copy(isLoading = false, isSearching = false) }
                }
            }
        }
    }

    fun loadCategory(query: String, preserveActiveSelection: Boolean = false) {
        val selectedTab = _uiState.value.selectedTab
        val filterShorts = selectedTab == YouTubeHubTab.SHORTS
        val engineQuery = effectiveCategoryQuery(query, filterShorts)
        val generation = ++loadGeneration
        loadMoreGeneration++
        loadMoreJob?.cancel()
        loadJob?.cancel()
        if (!preserveActiveSelection) {
            activeShortPageIndex = 0
            youtubeHubPlaybackManager.clearPreloadWindow()
            cancelOutOfWindowResolutions()
            _uiState.update {
                it.copy(
                    isLoading = true,
                    isSearching = false,
                    activeChannelUrl = null,
                    activeChannelName = null,
                    errorMessage = null,
                    selectedQuery = query,
                    searchQuery = "",
                    selectedVideo = null,
                    selectedPlaybackVariant = null,
                    items = emptyList(),
                    nextPageToken = null,
                    isLoadingMore = false,
                    resolvedSources = emptyMap(),
                    resolvingUrls = emptySet(),
                    playbackErrors = emptyMap(),
                    sponsorSegments = emptyMap()
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isLoading = it.items.isEmpty(),
                    isSearching = false,
                    activeChannelUrl = null,
                    activeChannelName = null,
                    errorMessage = null,
                    selectedQuery = query,
                    searchQuery = ""
                )
            }
        }
        loadJob = viewModelScope.launch {
            try {
                newPipeMediaEngine.fetchYouTubeHubCategory(engineQuery, filterShorts = filterShorts)
                    .onSuccess { page ->
                        if (generation != loadGeneration) return@onSuccess
                        val visibleItems = visibleItemsForTab(page.items, selectedTab)
                        _uiState.update { state ->
                            val mergedItems = if (preserveActiveSelection) {
                                val pinnedItems = buildList {
                                    state.selectedVideo?.let(::add)
                                    youtubeHubPlaybackManager.state.value.nowPlaying?.let { np ->
                                        add(
                                            ShortVideoItem(
                                                sourceUrl = np.sourceUrl,
                                                title = np.title,
                                                author = np.author,
                                                thumbnailUrl = np.thumbnailUrl,
                                                durationSeconds = np.durationSeconds,
                                                isShort = np.isShort,
                                                isMusicContent = np.isMusicContent
                                            )
                                        )
                                    }
                                }.filter { it.isShort == filterShorts }
                                (pinnedItems + visibleItems).distinctBy { it.sourceUrl }
                            } else {
                                visibleItems
                            }
                            state.copy(
                                items = mergedItems,
                                nextPageToken = page.nextPageToken,
                                errorMessage = if (mergedItems.isEmpty()) "No hay contenido disponible" else null
                            )
                        }
                        if (visibleItems.isNotEmpty() && !preserveActiveSelection) {
                            if (filterShorts) {
                                ensureResolvedForPage(0)
                            } else {
                                preloadTopVideoFeedItems(visibleItems)
                            }
                        }
                    }
                    .onFailure { err ->
                        if (generation != loadGeneration) return@onFailure
                        _uiState.update { state ->
                            if (preserveActiveSelection && state.items.isNotEmpty()) {
                                state
                            } else {
                                state.copy(errorMessage = err.message ?: "No se pudo cargar la categoría")
                            }
                        }
                    }
            } finally {
                if (generation == loadGeneration) {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    fun loadFollowedChannel(channel: FollowedYouTubeChannel) {
        val selectedTab = _uiState.value.selectedTab
        val filterShorts = selectedTab == YouTubeHubTab.SHORTS
        val generation = ++loadGeneration
        loadMoreGeneration++
        loadMoreJob?.cancel()
        loadJob?.cancel()
        activeShortPageIndex = 0
        youtubeHubPlaybackManager.clearPreloadWindow()
        cancelOutOfWindowResolutions()
        _uiState.update {
            it.copy(
                isLoading = true,
                isSearching = false,
                activeChannelUrl = channel.url,
                activeChannelName = channel.name,
                searchQuery = "",
                selectedVideo = null,
                selectedPlaybackVariant = null,
                errorMessage = null,
                items = emptyList(),
                nextPageToken = null,
                isLoadingMore = false,
                resolvedSources = emptyMap(),
                resolvingUrls = emptySet(),
                playbackErrors = emptyMap(),
                sponsorSegments = emptyMap()
            )
        }
        loadJob = viewModelScope.launch {
            try {
                newPipeMediaEngine.fetchChannelFeed(channel.url, shortsOnly = filterShorts)
                    .onSuccess { page ->
                        if (generation != loadGeneration) return@onSuccess
                        val visibleItems = visibleItemsForTab(page.items, selectedTab)
                        _uiState.update {
                            it.copy(
                                items = visibleItems,
                                nextPageToken = page.nextPageToken,
                                errorMessage = if (visibleItems.isEmpty()) {
                                    "Este canal no tiene ${if (filterShorts) "Shorts" else "videos"} recientes"
                                } else {
                                    null
                                }
                            )
                        }
                        if (visibleItems.isNotEmpty()) {
                            if (filterShorts) {
                                ensureResolvedForPage(0)
                            } else {
                                preloadTopVideoFeedItems(visibleItems)
                            }
                        }
                    }
                    .onFailure { err ->
                        if (generation != loadGeneration) return@onFailure
                        _uiState.update {
                            it.copy(errorMessage = err.message ?: "No se pudo cargar el canal")
                        }
                    }
            } finally {
                if (generation == loadGeneration) {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    fun toggleFollowChannel(channelUrl: String?, channelName: String, avatarUrl: String?) {
        val cleanUrl = channelUrl?.trim()?.takeIf { it.isNotBlank() }
        if (cleanUrl == null) {
            notifyMessage("Abre un video o espera a que cargue el canal para seguirlo")
            return
        }
        viewModelScope.launch {
            try {
                val nowFollowing = hubSettingsStore.toggleFollowedChannel(
                    FollowedYouTubeChannel(
                        url = cleanUrl,
                        name = channelName.ifBlank { "Canal" },
                        avatarUrl = avatarUrl
                    )
                )
                notifyMessage(
                    if (nowFollowing) "Siguiendo a $channelName" else "Dejaste de seguir a $channelName"
                )
            } catch (error: Exception) {
                notifyMessage("No se pudo actualizar el canal seguido: ${error.message}")
            }
        }
    }

    fun openDetailsSheet(item: ShortVideoItem, initialTab: Int = 2) {
        _uiState.update {
            it.copy(
                detailsTarget = item,
                detailsInitialTab = initialTab,
                commentsPage = null,
                commentsError = null
            )
        }
        resolveUrl(item.sourceUrl)
        loadComments(item.sourceUrl)
    }

    fun closeDetailsSheet() {
        commentsJob?.cancel()
        _uiState.update {
            it.copy(detailsTarget = null, isLoadingComments = false)
        }
    }

    fun loadComments(videoUrl: String) {
        commentsJob?.cancel()
        _uiState.update { it.copy(isLoadingComments = true, commentsError = null) }
        commentsJob = viewModelScope.launch {
            newPipeMediaEngine.fetchVideoComments(videoUrl)
                .onSuccess { page ->
                    _uiState.update { state ->
                        if (state.detailsTarget?.sourceUrl == videoUrl) {
                            state.copy(isLoadingComments = false, commentsPage = page, commentsError = null)
                        } else {
                            state
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update { state ->
                        if (state.detailsTarget?.sourceUrl == videoUrl) {
                            state.copy(
                                isLoadingComments = false,
                                commentsError = err.message ?: "No se pudieron cargar los comentarios"
                            )
                        } else {
                            state
                        }
                    }
                }
        }
    }

    private fun preloadTopVideoFeedItems(visibleItems: List<ShortVideoItem>) {
        activeVideoFeedIndex = 0
        val topUrls = visibleItems.take(2).map { it.sourceUrl }.toSet()
        cancelOutOfWindowResolutions(topUrls)
        visibleItems.take(2).forEach { item ->
            resolveUrl(item.sourceUrl, prefetch = true)
        }
        syncPreloadWindow()
    }

    fun ensureVideoFeedItemsPreloaded(firstVisibleIndex: Int) {
        val state = _uiState.value
        if (state.selectedTab != YouTubeHubTab.VIDEOS || state.selectedVideo != null) return
        val items = state.items
        if (items.isEmpty()) return
        val safeStart = firstVisibleIndex.coerceIn(0, items.lastIndex)
        activeVideoFeedIndex = safeStart
        val keepUrls = buildSet {
            items.getOrNull(safeStart)?.sourceUrl?.let(::add)
            items.getOrNull(safeStart + 1)?.sourceUrl?.let(::add)
        }
        cancelOutOfWindowResolutions(keepUrls)
        items.getOrNull(safeStart)?.let { resolveUrl(it.sourceUrl, prefetch = true) }
        items.getOrNull(safeStart + 1)?.let { resolveUrl(it.sourceUrl, prefetch = true) }
        syncPreloadWindow()
    }

    fun ensureResolvedForPage(index: Int) {
        val items = _uiState.value.items
        if (index !in items.indices) return
        activeShortPageIndex = index
        val windowUrls = (-1..2).mapNotNull { offset -> items.getOrNull(index + offset)?.sourceUrl }.toSet()
        cancelOutOfWindowResolutions(windowUrls)
        resolveUrl(items[index].sourceUrl, prefetch = false, chainNextShortPrefetchIndex = index + 2)
        items.getOrNull(index + 1)?.let { resolveUrl(it.sourceUrl, prefetch = true) }
        syncPreloadWindow()
        if (index >= items.lastIndex - 4) loadNextPage()
    }

    private fun cancelOutOfWindowResolutions(keepUrls: Set<String> = emptySet()) {
        val state = _uiState.value
        val protected = protectedUrls(state) + keepUrls
        val toCancel = resolutionJobs.entries
            .filter { (url, _) -> url !in protected }
            .map { it.key }
        toCancel.forEach { url ->
            resolutionJobs.remove(url)?.cancel()
        }
    }

    fun maybeLoadNextVideoPage(index: Int) {
        if (_uiState.value.selectedTab == YouTubeHubTab.VIDEOS &&
            index >= _uiState.value.items.lastIndex - 4
        ) {
            loadNextPage()
        }
    }

    private fun loadNextPage() {
        val state = _uiState.value
        val token = state.nextPageToken ?: return
        if (state.isLoadingMore) return
        val generation = ++loadMoreGeneration
        val filterShorts = state.selectedTab == YouTubeHubTab.SHORTS
        _uiState.update { it.copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val result = if (state.activeChannelUrl != null) {
                    newPipeMediaEngine.fetchChannelFeed(
                        channelUrl = state.activeChannelUrl,
                        shortsOnly = filterShorts,
                        pageToken = token
                    )
                } else {
                    newPipeMediaEngine.fetchYouTubeHubCategory(
                        categoryQuery = effectiveCategoryQuery(state.selectedQuery, filterShorts),
                        filterShorts = filterShorts,
                        pageToken = token
                    )
                }
                result.onSuccess { page ->
                    if (generation != loadMoreGeneration) return@onSuccess
                    _uiState.update { current ->
                        if (current.selectedQuery != state.selectedQuery ||
                            current.activeChannelUrl != state.activeChannelUrl ||
                            current.nextPageToken != token
                        ) return@update current
                        val existingUrls = current.items.asSequence().map { it.sourceUrl }.toHashSet()
                        val pageItems = visibleItemsForTab(page.items, current.selectedTab)
                        current.copy(
                            items = current.items + pageItems.filter { it.sourceUrl !in existingUrls },
                            nextPageToken = page.nextPageToken
                        )
                    }
                }.onFailure { error ->
                    if (generation == loadMoreGeneration) {
                        _uiState.update { current ->
                            if (current.selectedQuery == state.selectedQuery &&
                                current.activeChannelUrl == state.activeChannelUrl &&
                                current.nextPageToken == token
                            ) {
                                current.copy(feedbackMessage = error.message ?: "No se pudo cargar más contenido")
                            } else {
                                current
                            }
                        }
                    }
                }
            } finally {
                if (generation == loadMoreGeneration) {
                    _uiState.update { it.copy(isLoadingMore = false) }
                }
            }
        }
    }

    fun retryShortPlayback(url: String) {
        _uiState.update { state ->
            state.copy(
                playbackErrors = state.playbackErrors - url,
                resolvedSources = state.resolvedSources - url
            )
        }
        resolveUrl(url)
    }

    private fun resolveUrl(
        url: String,
        prefetch: Boolean = false,
        chainNextShortPrefetchIndex: Int? = null
    ) {
        val current = _uiState.value
        val alreadyResolved = current.resolvedSources[url]
        if (alreadyResolved != null) {
            if (prefetch) {
                syncPreloadWindow()
                viewModelScope.launch { prefetchResolvedItem(url, alreadyResolved) }
            }
            if (chainNextShortPrefetchIndex != null && current.selectedTab == YouTubeHubTab.SHORTS) {
                current.items.getOrNull(chainNextShortPrefetchIndex)?.let { next ->
                    resolveUrl(next.sourceUrl, prefetch = true)
                }
            }
            return
        }
        if (url in current.resolvingUrls && resolutionJobs[url]?.isActive == true) return
        _uiState.update { it.copy(resolvingUrls = it.resolvingUrls + url) }
        var launchedJob: Job? = null
        launchedJob = viewModelScope.launch {
            try {
                newPipeMediaEngine.resolveShortPlaybackSources(url)
                    .onSuccess { sources ->
                        _uiState.update {
                            it.copy(
                                resolvedSources = it.resolvedSources.putBounded(
                                    url,
                                    sources,
                                    protectedUrls(it)
                                ),
                                playbackErrors = it.playbackErrors - url
                            )
                        }
                        if (_uiState.value.pendingShortPageUrl == url) {
                            val pendingItem = _uiState.value.items.firstOrNull { it.sourceUrl == url }
                            if (pendingItem != null) {
                                val currentState = _uiState.value
                                val activeAudio = resolveActiveAudioTrack(url, sources, currentState)
                                val preferMuxed = activeAudio == null || activeAudio.isOriginal
                                val variant = currentState.selectedShortVariants[url]
                                    ?: preferredYouTubeVariant(
                                        sources = sources,
                                        quality = currentState.hubSettings.playbackQuality,
                                        preferMuxedForInstantStart = preferMuxed,
                                        preferAvc = shouldPreferAvcPlayback()
                                    )
                                playHubVideo(
                                    item = pendingItem,
                                    sources = sources,
                                    variant = variant,
                                    positionMillis = 0L,
                                    preservePositionForSameVideo = false
                                )
                            }
                        }
                        val preferredLang = (_uiState.value.sessionPreferredAudioLanguage
                            ?: _uiState.value.hubSettings.preferredAudioLanguage).trim()
                        val needsAudioEnrich = sources.availableAudioTracks.size <= 1 &&
                            preferredLang.isNotBlank()
                        if (!prefetch && needsAudioEnrich && autoEnrichedUrls.add(url)) {
                            if (autoEnrichedUrls.size > 120) {
                                autoEnrichedUrls.clear()
                                autoEnrichedUrls.add(url)
                            }
                            launch {
                                delay(450L)
                                val latest = _uiState.value
                                val stillViewing = latest.selectedVideo?.sourceUrl == url ||
                                    latest.detailsTarget?.sourceUrl == url ||
                                    (latest.selectedTab == YouTubeHubTab.SHORTS &&
                                        latest.items.getOrNull(activeShortPageIndex)?.sourceUrl == url)
                                if (stillViewing) {
                                    enrichAudioTracksAndVariants(url, silent = true)
                                }
                            }
                        }
                        syncPreloadWindow()
                        if (prefetch) {
                            launch { prefetchResolvedItem(url, sources) }
                        }
                        if (chainNextShortPrefetchIndex != null && _uiState.value.selectedTab == YouTubeHubTab.SHORTS) {
                            _uiState.value.items.getOrNull(chainNextShortPrefetchIndex)?.let { next ->
                                resolveUrl(next.sourceUrl, prefetch = true)
                            }
                        }
                        if (_uiState.value.hubSettings.useSponsorBlock) {
                            launch {
                                sponsorBlockRepository.fetchSegments(url)
                                    .onSuccess { segments ->
                                        youtubeHubPlaybackManager.setSponsorSegments(url, segments)
                                        _uiState.update {
                                            it.copy(
                                                sponsorSegments = it.sponsorSegments.putBounded(
                                                    url,
                                                    segments,
                                                    protectedUrls(it)
                                                )
                                            )
                                        }
                                    }
                                    .onFailure { error ->
                                        DiagnosticLogger.record(
                                            "YouTubeHub/SponsorBlock",
                                            "No se pudieron consultar segmentos para $url",
                                            error
                                        )
                                    }
                            }
                        }
                    }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        _uiState.update {
                            it.copy(
                                playbackErrors = it.playbackErrors.putBounded(
                                    url,
                                    err.message ?: "Error al cargar stream",
                                    protectedUrls(it)
                                )
                            )
                        }
                    }
            } finally {
                if (resolutionJobs[url] === launchedJob) {
                    resolutionJobs.remove(url)
                }
                _uiState.update { it.copy(resolvingUrls = it.resolvingUrls - url) }
            }
        }
        resolutionJobs[url] = launchedJob
    }

    fun shouldPreferAvcPlayback(): Boolean = youtubeHubPlaybackManager.shouldPreferAvc()

    private data class PreloadStreamSelection(
        val videoUrl: String,
        val audioUrl: String?,
        val videoHeaders: Map<String, String>,
        val audioHeaders: Map<String, String>
    )

    private fun resolvePreloadStreamSelection(
        item: ShortVideoItem,
        sources: ShortPlaybackSources,
        state: ShortsUiState,
        isShortsMode: Boolean
    ): PreloadStreamSelection {
        val preferAvc = shouldPreferAvcPlayback()
        val activeAudio = resolveActiveAudioTrack(item.sourceUrl, sources, state)
        val isNonOriginalAudio = activeAudio != null && !activeAudio.isOriginal
        val variant = if (isShortsMode) {
            state.selectedShortVariants[item.sourceUrl]
                ?: preferredYouTubeVariant(
                    sources = sources,
                    quality = state.hubSettings.playbackQuality,
                    preferMuxedForInstantStart = !isNonOriginalAudio,
                    preferAvc = preferAvc
                )
        } else {
            preferredYouTubeVariant(
                sources = sources,
                quality = state.hubSettings.playbackQuality,
                preferMuxedForInstantStart = false,
                preferAvc = preferAvc
            )
        }
        val targetHeight = variant?.height ?: 720
        val avcVideoOnlyPool = sources.availableVariants.filter { it.videoOnlyUrl != null && it.videoOnlyIsAvc }
        val videoOnlyPool = if (preferAvc && avcVideoOnlyPool.isNotEmpty()) {
            avcVideoOnlyPool
        } else {
            sources.availableVariants.filter { it.videoOnlyUrl != null }
        }
        val closestVideoOnlyVariant = videoOnlyPool
            .minByOrNull { abs(it.height - targetHeight) }
        val closestVideoOnlyUrl = closestVideoOnlyVariant?.videoOnlyUrl
        val variantVideoOnlyUrl = if (preferAvc && variant?.videoOnlyIsAvc == false && avcVideoOnlyPool.isNotEmpty()) {
            null
        } else {
            variant?.videoOnlyUrl
        }
        val videoOnlyCandidate = variantVideoOnlyUrl ?: closestVideoOnlyUrl ?: sources.videoUrl.takeIf { sources.videoOnly }
        val useSeparateVideoOnly = if (isNonOriginalAudio) {
            videoOnlyCandidate != null
        } else {
            variant?.videoOnly ?: sources.videoOnly
        }
        val videoUrl = if (useSeparateVideoOnly) {
            videoOnlyCandidate ?: variant?.videoUrl ?: sources.videoUrl
        } else {
            variant?.videoUrl ?: sources.videoUrl
        }
        val audioUrl = if (useSeparateVideoOnly) {
            activeAudio?.audioUrl ?: sources.audioUrl
        } else {
            null
        }
        val defaultHeaders = sources.httpHeaders.takeIf { it.isNotEmpty() }
            ?: PlexohMediaCache.YOUTUBE_PLAYBACK_HEADERS
        val videoHeaders = if (useSeparateVideoOnly) {
            when {
                variantVideoOnlyUrl != null -> variant?.videoOnlyHttpHeaders
                closestVideoOnlyUrl != null -> closestVideoOnlyVariant?.videoOnlyHttpHeaders
                else -> sources.httpHeaders
            }
        } else {
            variant?.httpHeaders
        }?.takeIf { it.isNotEmpty() } ?: defaultHeaders
        val audioHeaders = if (audioUrl != null) {
            activeAudio?.httpHeaders?.takeIf { it.isNotEmpty() } ?: defaultHeaders
        } else {
            emptyMap()
        }
        return PreloadStreamSelection(
            videoUrl = videoUrl,
            audioUrl = audioUrl,
            videoHeaders = videoHeaders,
            audioHeaders = audioHeaders
        )
    }

    private fun syncPreloadWindow() {
        val state = _uiState.value
        val items = state.items
        if (items.isEmpty()) {
            youtubeHubPlaybackManager.clearPreloadWindow()
            return
        }
        val isShortsMode = state.selectedTab == YouTubeHubTab.SHORTS && state.selectedVideo == null
        val anchorIndex = if (isShortsMode) {
            activeShortPageIndex.coerceIn(0, items.lastIndex)
        } else {
            activeVideoFeedIndex.coerceIn(0, items.lastIndex)
        }
        val windowEnd = if (isShortsMode) {
            minOf(items.lastIndex, anchorIndex + 2)
        } else {
            minOf(items.lastIndex, anchorIndex + 1)
        }
        val requests = (anchorIndex..windowEnd).mapNotNull { idx ->
            val item = items.getOrNull(idx) ?: return@mapNotNull null
            val sources = state.resolvedSources[item.sourceUrl] ?: return@mapNotNull null
            val selection = resolvePreloadStreamSelection(item, sources, state, isShortsMode)
            val preferredSubLang = state.selectedSubtitleLanguages[item.sourceUrl]
                ?: state.hubSettings.preferredSubtitleLanguage.takeIf { it.isNotBlank() }
            YouTubePreloadRequest(
                sourceUrl = item.sourceUrl,
                videoUrl = selection.videoUrl,
                title = item.title,
                author = item.author,
                thumbnailUrl = item.thumbnailUrl,
                index = idx,
                subtitles = sources.subtitles,
                enableSubtitles = state.hubSettings.subtitlesEnabled,
                preferredSubtitleLanguage = preferredSubLang,
                httpHeaders = selection.videoHeaders
            )
        }
        youtubeHubPlaybackManager.updatePreloadWindow(anchorIndex, requests)
    }

    private suspend fun prefetchResolvedItem(url: String, sources: ShortPlaybackSources) {
        val state = _uiState.value
        val item = state.items.firstOrNull { it.sourceUrl == url }
            ?: ShortVideoItem(url, "", "", null, 0L, isShort = state.selectedTab == YouTubeHubTab.SHORTS)
        val isShortsMode = item.isShort || state.selectedTab == YouTubeHubTab.SHORTS
        val selection = resolvePreloadStreamSelection(
            item = item,
            sources = sources,
            state = state,
            isShortsMode = isShortsMode
        )
        val videoUrlToPrefetch = selection.videoUrl
        val audioUrlToPrefetch = selection.audioUrl
        val prefetchKey = "$videoUrlToPrefetch|${audioUrlToPrefetch.orEmpty()}"
        synchronized(prefetchedStreamKeys) {
            if (!prefetchedStreamKeys.add(prefetchKey)) return
            if (prefetchedStreamKeys.size > 60) {
                prefetchedStreamKeys.iterator().let { iterator ->
                    if (iterator.hasNext()) {
                        iterator.next()
                        iterator.remove()
                    }
                }
            }
        }
        mediaCache.prefetchUrl(videoUrlToPrefetch, headers = selection.videoHeaders)
        if (audioUrlToPrefetch != null) {
            mediaCache.prefetchUrl(
                url = audioUrlToPrefetch,
                maxPrefetchBytes = 192_000L,
                headers = selection.audioHeaders
            )
        }
    }

    fun enrichAudioTracksAndVariants(videoUrl: String, silent: Boolean = false) {
        val current = _uiState.value
        if (videoUrl in current.enrichingUrls) return
        _uiState.update { it.copy(enrichingUrls = it.enrichingUrls + videoUrl) }
        viewModelScope.launch {
            try {
                val existing = _uiState.value.resolvedSources[videoUrl]
                newPipeMediaEngine.enrichPlaybackSourcesWithYtDlp(videoUrl, existing)
                    .onSuccess { upgraded ->
                        _uiState.update { state ->
                            state.copy(
                                resolvedSources = state.resolvedSources.putBounded(
                                    videoUrl,
                                    upgraded,
                                    protectedUrls(state)
                                ),
                                playbackErrors = state.playbackErrors - videoUrl
                            )
                        }
                        if (!silent) {
                            val tracksCount = upgraded.availableAudioTracks.size
                            val maxH = upgraded.availableVariants.maxOfOrNull { it.height } ?: 0
                            notifyMessage(
                                "Actualizado: ${maxH}p · $tracksCount ${if (tracksCount == 1) "pista de audio" else "pistas de audio"}"
                            )
                        }
                    }
                    .onFailure { error ->
                        if (!silent) {
                            notifyMessage("No se encontraron más pistas o calidades: ${error.message}")
                        }
                    }
            } finally {
                _uiState.update { it.copy(enrichingUrls = it.enrichingUrls - videoUrl) }
            }
        }
    }

    fun selectVideo(item: ShortVideoItem) {
        val targetTab = YouTubeHubTab.VIDEOS
        _uiState.update {
            it.copy(
                selectedTab = targetTab,
                drawerSection = YouTubeHubDrawerSection.VIDEOS,
                selectedVideo = item,
                selectedPlaybackVariant = null
            )
        }
        resolveUrl(item.sourceUrl)
    }

    fun playNextRelatedVideo(): Boolean {
        saveCurrentWatchProgress()
        val state = _uiState.value
        val current = state.selectedVideo
            ?: youtubeHubPlaybackManager.state.value.nowPlaying?.let { np ->
                state.items.firstOrNull { it.sourceUrl == np.sourceUrl }
            }
            ?: return false
        val queueIdx = state.activePlaylistQueue.indexOfFirst { it.sourceUrl == current.sourceUrl }
        val nextInQueue = if (queueIdx >= 0) state.activePlaylistQueue.getOrNull(queueIdx + 1) else null
        val related = state.resolvedSources[current.sourceUrl]?.relatedItems.orEmpty()
        val nextItem = nextInQueue
            ?: related.firstOrNull { it.sourceUrl != current.sourceUrl }
            ?: run {
                val idx = state.items.indexOfFirst { it.sourceUrl == current.sourceUrl }
                if (idx >= 0) state.items.getOrNull(idx + 1) else null
            }
            ?: return false
        selectVideo(nextItem)
        return true
    }

    private fun playPreviousVideo(): Boolean {
        saveCurrentWatchProgress()
        val state = _uiState.value
        val current = state.selectedVideo
            ?: youtubeHubPlaybackManager.state.value.nowPlaying?.let { np ->
                state.items.firstOrNull { it.sourceUrl == np.sourceUrl }
            }
            ?: return false
        val queueIdx = state.activePlaylistQueue.indexOfFirst { it.sourceUrl == current.sourceUrl }
        val prevInQueue = if (queueIdx > 0) state.activePlaylistQueue.getOrNull(queueIdx - 1) else null
        val prevItem = prevInQueue ?: run {
            val idx = state.items.indexOfFirst { it.sourceUrl == current.sourceUrl }
            if (idx > 0) state.items.getOrNull(idx - 1) else null
        } ?: return false
        selectVideo(prevItem)
        return true
    }

    private fun jumpToShortDelta(delta: Int): Boolean {
        val state = _uiState.value
        if (state.selectedTab != YouTubeHubTab.SHORTS) return false
        val currentUrl = youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl
        val currentIdx = currentUrl?.let { u -> state.items.indexOfFirst { it.sourceUrl == u } }
            ?.takeIf { it >= 0 }
            ?: activeShortPageIndex
        val targetIndex = currentIdx + delta
        val targetItem = state.items.getOrNull(targetIndex) ?: return false
        ensureResolvedForPage(targetIndex)
        _uiState.update { it.copy(pendingShortPageUrl = targetItem.sourceUrl) }
        val targetSources = state.resolvedSources[targetItem.sourceUrl]
        if (targetSources != null) {
            val activeAudio = resolveActiveAudioTrack(targetItem.sourceUrl, targetSources, state)
            val variant = state.selectedShortVariants[targetItem.sourceUrl]
                ?: preferredYouTubeVariant(
                    sources = targetSources,
                    quality = state.hubSettings.playbackQuality,
                    preferMuxedForInstantStart = activeAudio == null || activeAudio.isOriginal,
                    preferAvc = shouldPreferAvcPlayback()
                )
            playHubVideo(
                item = targetItem,
                sources = targetSources,
                variant = variant,
                positionMillis = 0L,
                preservePositionForSameVideo = false
            )
        }
        return true
    }

    fun closeSelectedVideo() {
        saveCurrentWatchProgress()
        _uiState.update { it.copy(selectedVideo = null, selectedPlaybackVariant = null, activePlaylistQueue = emptyList()) }
    }

    fun saveCurrentWatchProgress() {
        val currentUrl = youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl ?: return
        val pos = youtubeHubPlaybackManager.player.currentPosition.coerceAtLeast(0L)
        viewModelScope.launch {
            runCatching { youtubeHistoryDao.updatePosition(currentUrl, pos) }
        }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            runCatching { youtubeHistoryDao.clearHistory() }
            notifyMessage("Historial de YouTube Hub limpiado")
        }
    }

    fun selectPlaybackVariant(variant: YouTubeVideoVariant) {
        _uiState.update { it.copy(selectedPlaybackVariant = variant) }
    }

    fun resolveActiveAudioTrack(
        videoUrl: String,
        sources: ShortPlaybackSources,
        state: ShortsUiState = _uiState.value
    ): YouTubeAudioTrack? {
        val tracks = sources.availableAudioTracks
        if (tracks.isEmpty()) return null

        // Respetar selección manual explícita en UI para este video
        state.selectedAudioTracks[videoUrl]?.let { chosen ->
            tracks.firstOrNull { it.id == chosen.id }?.let { return it }
        }
        // Respetar idioma preferido explícito si no es "Original / Auto"
        val preferredLang = (state.sessionPreferredAudioLanguage
            ?: state.hubSettings.preferredAudioLanguage).trim()
        if (preferredLang.isNotBlank()) {
            matchAudioTrackByLanguage(tracks, preferredLang)?.let { return it }
        }

        val nonDescriptive = tracks.filterNot {
            it.trackTypeLabel.equals("Audiodescripción", ignoreCase = true)
        }.ifEmpty { tracks }
        val qualityComparator = compareByDescending<YouTubeAudioTrack> { it.bitrate }
            .thenByDescending { it.formatExtension.equals("m4a", ignoreCase = true) }

        // Prioridad 1: Audio Original en Español
        val originalSpanish = nonDescriptive
            .filter { it.isOriginal && isSpanishTrack(it) }
            .sortedWith(qualityComparator)
            .firstOrNull()
        if (originalSpanish != null) return originalSpanish

        // Prioridad 2: Doblaje al Español para videos en otro idioma
        val spanishDub = nonDescriptive
            .filter(::isSpanishTrack)
            .sortedWith(qualityComparator)
            .firstOrNull()
        if (spanishDub != null) return spanishDub

        // Prioridad 3: Audio Original (Fallback)
        return nonDescriptive
            .filter { it.isOriginal }
            .sortedWith(qualityComparator)
            .firstOrNull()
            ?: nonDescriptive.sortedWith(qualityComparator).firstOrNull()
    }

    private fun isSpanishTrack(track: YouTubeAudioTrack): Boolean {
        val tag = track.languageTag.trim().lowercase()
        if (tag == "es" || tag.startsWith("es-") || tag.startsWith("es_") || tag == "spa") return true
        val name = track.displayName.lowercase()
        return listOf("español", "espanol", "spanish", "latino", "castellano").any { name.contains(it) }
    }

    private fun matchAudioTrackByLanguage(
        tracks: List<YouTubeAudioTrack>,
        languageTag: String
    ): YouTubeAudioTrack? {
        val clean = languageTag.trim()
        val nonDescriptive = tracks.filterNot {
            it.trackTypeLabel.equals("Audiodescripción", ignoreCase = true)
        }.ifEmpty { tracks }
        val qualityComparator = compareByDescending<YouTubeAudioTrack> { it.bitrate }
            .thenByDescending { it.formatExtension.equals("m4a", ignoreCase = true) }

        val exactTagMatches = nonDescriptive.filter { it.languageTag.equals(clean, ignoreCase = true) }
        if (exactTagMatches.isNotEmpty()) return exactTagMatches.sortedWith(qualityComparator).first()

        val base = clean.substringBefore('-').lowercase()
        val baseTagMatches = nonDescriptive.filter {
            it.languageTag.substringBefore('-').equals(base, ignoreCase = true)
        }
        if (baseTagMatches.isNotEmpty()) return baseTagMatches.sortedWith(qualityComparator).first()

        val aliases = when (base) {
            "es" -> listOf("español", "espanol", "spanish", "latino", "castellano")
            "en" -> listOf("inglés", "ingles", "english")
            "pt" -> listOf("portugués", "portugues", "portuguese", "brasil")
            "fr" -> listOf("francés", "frances", "french")
            "de" -> listOf("alemán", "aleman", "german")
            "ja" -> listOf("japonés", "japones", "japanese")
            "it" -> listOf("italiano", "italian")
            else -> listOf(base)
        }
        return nonDescriptive
            .filter { track -> aliases.any { alias -> track.displayName.contains(alias, ignoreCase = true) } }
            .sortedWith(qualityComparator)
            .firstOrNull()
    }

    fun playHubVideo(
        item: ShortVideoItem,
        sources: ShortPlaybackSources,
        variant: YouTubeVideoVariant? = null,
        positionMillis: Long = 0L,
        preservePositionForSameVideo: Boolean = true
    ) {
        val state = _uiState.value
        val isShortsPlayback = item.isShort || state.selectedTab == YouTubeHubTab.SHORTS
        val savedHistoryPos = if (!isShortsPlayback) {
            watchHistory.value
                .firstOrNull { it.sourceUrl == item.sourceUrl }
                ?.positionMillis
                ?.takeIf { savedMs ->
                    val maxDurationMs = item.durationSeconds * 1000L
                    savedMs > 5_000L && (maxDurationMs <= 0L || savedMs < maxDurationMs - 10_000L)
                } ?: 0L
        } else {
            0L
        }
        val activePlayback = youtubeHubPlaybackManager.state.value
        val isSamePlayingItem = activePlayback.nowPlaying?.sourceUrl == item.sourceUrl
        val resumePosition = if (preservePositionForSameVideo && isSamePlayingItem) {
            if (positionMillis > 0L) positionMillis else activePlayback.positionMillis
        } else if (!isShortsPlayback) {
            positionMillis.coerceAtLeast(0L).takeIf { it > 0L } ?: savedHistoryPos
        } else {
            positionMillis.coerceAtLeast(0L)
        }
        val preferAvc = shouldPreferAvcPlayback()
        val activeAudio = resolveActiveAudioTrack(item.sourceUrl, sources, state)
        val isNonOriginalAudio = activeAudio != null && !activeAudio.isOriginal
        val targetHeight = variant?.height ?: 720
        val avcVideoOnlyPool = sources.availableVariants.filter { it.videoOnlyUrl != null && it.videoOnlyIsAvc }
        val videoOnlyPool = if (preferAvc && avcVideoOnlyPool.isNotEmpty()) {
            avcVideoOnlyPool
        } else {
            sources.availableVariants.filter { it.videoOnlyUrl != null }
        }
        val closestVideoOnlyVariant = videoOnlyPool
            .minByOrNull { abs(it.height - targetHeight) }
        val closestVideoOnlyUrl = closestVideoOnlyVariant?.videoOnlyUrl
        val variantVideoOnlyUrl = if (preferAvc && variant?.videoOnlyIsAvc == false && avcVideoOnlyPool.isNotEmpty()) {
            null
        } else {
            variant?.videoOnlyUrl
        }
        val videoOnlyCandidateUrl = variantVideoOnlyUrl
            ?: closestVideoOnlyUrl
            ?: sources.videoUrl.takeIf { sources.videoOnly }
        val useSeparateVideoOnly = if (isNonOriginalAudio) {
            videoOnlyCandidateUrl != null
        } else {
            variant?.videoOnly ?: sources.videoOnly
        }
        val finalVideoUrl = if (useSeparateVideoOnly) {
            videoOnlyCandidateUrl ?: variant?.videoUrl ?: sources.videoUrl
        } else {
            variant?.videoUrl ?: sources.videoUrl
        }
        val finalAudioUrl = if (useSeparateVideoOnly) {
            activeAudio?.audioUrl ?: sources.audioUrl
        } else {
            null
        }
        val defaultHeaders = sources.httpHeaders.takeIf { it.isNotEmpty() }
            ?: PlexohMediaCache.YOUTUBE_PLAYBACK_HEADERS
        val finalVideoHeaders = if (useSeparateVideoOnly && videoOnlyCandidateUrl != null) {
            when {
                variantVideoOnlyUrl != null -> variant?.videoOnlyHttpHeaders
                closestVideoOnlyUrl != null -> closestVideoOnlyVariant?.videoOnlyHttpHeaders
                else -> sources.httpHeaders
            }
        } else {
            variant?.httpHeaders
        }?.takeIf { it.isNotEmpty() } ?: defaultHeaders
        val finalAudioHeaders = if (finalAudioUrl != null) {
            activeAudio?.httpHeaders?.takeIf { it.isNotEmpty() } ?: defaultHeaders
        } else {
            emptyMap()
        }
        val avcVar = if (useSeparateVideoOnly) {
            avcVideoOnlyPool.firstOrNull()
                ?: sources.availableVariants.firstOrNull { it.isAvc }
        } else {
            sources.availableVariants.firstOrNull { it.isAvc }
        }
        val avcUrl = avcVar?.let { candidate ->
            if (useSeparateVideoOnly) candidate.videoOnlyUrl ?: candidate.videoUrl else candidate.videoUrl
        }?.takeIf { it != finalVideoUrl }
        val avcIsVideoOnly = if (avcVar != null) {
            if (useSeparateVideoOnly && avcVar.videoOnlyUrl != null) true else avcVar.videoOnly
        } else {
            false
        }
        val avcAudioUrl = if (avcIsVideoOnly) {
            activeAudio?.audioUrl ?: sources.audioUrl
        } else {
            null
        }
        val avcHeaders = avcVar?.takeIf { avcUrl != null }?.let { candidate ->
            (if (useSeparateVideoOnly && candidate.videoOnlyUrl != null) {
                candidate.videoOnlyHttpHeaders
            } else {
                candidate.httpHeaders
            }).takeIf { it.isNotEmpty() } ?: defaultHeaders
        } ?: emptyMap()
        val repeatOne = isShortsPlayback && !state.hubSettings.autoAdvanceShorts
        val preferredSubtitleTag = state.selectedSubtitleLanguages[item.sourceUrl]
            ?: state.hubSettings.preferredSubtitleLanguage.takeIf { it.isNotBlank() }

        youtubeHubPlaybackManager.play(
            item = item,
            videoUrl = finalVideoUrl,
            audioUrl = finalAudioUrl,
            positionMillis = resumePosition,
            repeatOne = repeatOne,
            subtitles = sources.subtitles,
            enableSubtitles = state.hubSettings.subtitlesEnabled,
            preferredSubtitleLanguage = preferredSubtitleTag,
            activeAudioTrackId = activeAudio?.id,
            activeAudioTrackLabel = activeAudio?.displayName,
            playbackSpeed = state.playbackSpeed,
            fallbackAvcVideoUrl = avcUrl,
            fallbackAvcIsVideoOnly = avcIsVideoOnly,
            fallbackAvcAudioUrl = avcAudioUrl,
            videoHeaders = finalVideoHeaders,
            audioHeaders = finalAudioHeaders,
            fallbackAvcHeaders = avcHeaders
        )
        viewModelScope.launch {
            runCatching {
                youtubeHistoryDao.upsert(
                    YouTubeHistoryEntity(
                        sourceUrl = item.sourceUrl,
                        title = item.title,
                        author = item.author,
                        thumbnailUrl = item.thumbnailUrl,
                        durationSeconds = item.durationSeconds,
                        isShort = item.isShort,
                        positionMillis = resumePosition,
                        watchedAtMillis = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun advanceShortInBackground(): Boolean {
        val state = _uiState.value
        if (state.selectedTab != YouTubeHubTab.SHORTS || !state.hubSettings.autoAdvanceShorts) return false
        val currentUrl = youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl ?: return false
        val currentIdx = state.items.indexOfFirst { it.sourceUrl == currentUrl }
        val nextItem = if (currentIdx >= 0) state.items.getOrNull(currentIdx + 1) else null
        if (nextItem == null) return false
        ensureResolvedForPage(currentIdx + 1)
        _uiState.update { it.copy(pendingShortPageUrl = nextItem.sourceUrl) }
        val nextSources = state.resolvedSources[nextItem.sourceUrl]
        if (nextSources != null) {
            val activeAudio = resolveActiveAudioTrack(nextItem.sourceUrl, nextSources, state)
            val variant = state.selectedShortVariants[nextItem.sourceUrl]
                ?: preferredYouTubeVariant(
                    sources = nextSources,
                    quality = state.hubSettings.playbackQuality,
                    preferMuxedForInstantStart = activeAudio == null || activeAudio.isOriginal,
                    preferAvc = shouldPreferAvcPlayback()
                )
            playHubVideo(
                item = nextItem,
                sources = nextSources,
                variant = variant,
                positionMillis = 0L,
                preservePositionForSameVideo = false
            )
        }
        return true
    }

    fun consumePendingShortPage() {
        _uiState.update { it.copy(pendingShortPageUrl = null) }
    }

    fun restoreActivePlayback() {
        val nowPlaying = youtubeHubPlaybackManager.state.value.nowPlaying ?: return
        val item = ShortVideoItem(
            sourceUrl = nowPlaying.sourceUrl,
            title = nowPlaying.title,
            author = nowPlaying.author,
            thumbnailUrl = nowPlaying.thumbnailUrl,
            durationSeconds = nowPlaying.durationSeconds,
            isShort = nowPlaying.isShort,
            isMusicContent = nowPlaying.isMusicContent
        )
        _uiState.update { state ->
            if (item.isShort) {
                val updatedItems = if (state.items.any { it.sourceUrl == item.sourceUrl }) {
                    state.items
                } else {
                    listOf(item) + state.items
                }
                state.copy(
                    selectedTab = YouTubeHubTab.SHORTS,
                    drawerSection = YouTubeHubDrawerSection.SHORTS,
                    selectedVideo = null,
                    pendingShortPageUrl = item.sourceUrl,
                    items = updatedItems
                )
            } else {
                val updatedItems = if (state.items.any { it.sourceUrl == item.sourceUrl }) {
                    state.items
                } else {
                    state.items + item
                }
                state.copy(
                    selectedTab = YouTubeHubTab.VIDEOS,
                    drawerSection = YouTubeHubDrawerSection.VIDEOS,
                    selectedVideo = item,
                    pendingShortPageUrl = null,
                    items = updatedItems
                )
            }
        }
        resolveUrl(item.sourceUrl)
    }

    fun switchToAudioOnlyHeadphonesMode(item: ShortVideoItem) {
        val state = _uiState.value
        val existingSources = state.resolvedSources[item.sourceUrl]
        val activeTrack = existingSources?.let { resolveActiveAudioTrack(item.sourceUrl, it, state) }
            ?: existingSources?.availableAudioTracks?.maxByOrNull { it.bitrate }
        val positionMs = if (youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl == item.sourceUrl) {
            youtubeHubPlaybackManager.player.currentPosition.coerceAtLeast(0L)
        } else {
            0L
        }
        val directAudioUrl = activeTrack?.audioUrl?.takeIf { it.isNotBlank() }
            ?: existingSources?.audioUrl?.takeIf { it.isNotBlank() }

        fun launchBackgroundAudio(audioStreamUrl: String) {
            saveCurrentWatchProgress()
            youtubeHubPlaybackManager.clearNowPlaying()
            _uiState.update {
                it.copy(
                    selectedVideo = null,
                    selectedPlaybackVariant = null,
                    activePlaylistQueue = emptyList(),
                    feedbackMessage = "Reproduciendo audio en segundo plano"
                )
            }
            val audioHeaders = activeTrack?.httpHeaders?.takeIf { it.isNotEmpty() }
                ?: existingSources?.httpHeaders?.takeIf { it.isNotEmpty() }
                ?: PlexohMediaCache.YOUTUBE_PLAYBACK_HEADERS
            val metadata = MediaMetadata(
                sourceUrl = item.sourceUrl,
                title = item.title,
                authorOrSite = item.author,
                durationSeconds = item.durationSeconds,
                thumbnailUrl = item.thumbnailUrl,
                directStreamUrl = audioStreamUrl,
                playbackHeaders = audioHeaders,
                isLocalFile = false,
                codecOrFormatHint = activeTrack?.formatExtension?.uppercase()
            )
            musicPlaybackController.playDirectQueue(
                tracks = listOf(metadata),
                index = 0,
                startPositionMillis = positionMs,
                sourceKind = MusicPlaybackSourceKind.YOUTUBE_HUB_AUDIO
            )
        }

        if (directAudioUrl != null) {
            launchBackgroundAudio(directAudioUrl)
            return
        }

        _uiState.update { it.copy(feedbackMessage = "Preparando audio en segundo plano…") }
        viewModelScope.launch {
            newPipeMediaEngine.resolveAudioUrl(item.sourceUrl)
                .onSuccess { resolvedUrl ->
                    launchBackgroundAudio(resolvedUrl)
                }
                .onFailure { err ->
                    notifyMessage("No se pudo iniciar modo auriculares: ${err.message ?: "Stream de audio no disponible"}")
                }
        }
    }

    fun stopBackgroundPlayback() {
        saveCurrentWatchProgress()
        youtubeHubPlaybackManager.clearNowPlaying()
    }

    fun handleDownloadClick(item: ShortVideoItem) {
        openDownloadOptions(item)
    }

    fun openDownloadOptions(item: ShortVideoItem) {
        _uiState.update { it.copy(downloadTarget = item) }
        if (_uiState.value.resolvedSources[item.sourceUrl] == null) {
            resolveUrl(item.sourceUrl, prefetch = false)
        }
    }

    fun enqueueDirect1080pDownload(item: ShortVideoItem) {
        enqueueDirectQualityDownload(item, YouTubeHubQuality.P1080)
    }

    fun enqueueDirectQualityDownload(item: ShortVideoItem, quality: YouTubeHubQuality) {
        val height = quality.height ?: 1080
        val label = if (quality == YouTubeHubQuality.AUTO) "1080p" else quality.label
        enqueueHubDownload(
            item = item,
            format = MediaFormatOption(
                id = "youtube_hub_video_${height}p",
                label = "$label MP4",
                extension = "mp4",
                category = MediaCategory.VIDEO,
                resolution = "${height}p",
                estimatedSizeBytes = 0L,
                estimatedSizeLabel = label,
                requiresMuxing = true
            )
        )
    }

    fun dismissDownloadDialog() {
        _uiState.update { it.copy(downloadTarget = null) }
    }

    fun enqueueHubDownload(item: ShortVideoItem, format: MediaFormatOption) {
        val state = _uiState.value
        _uiState.update { it.copy(downloadTarget = null) }

        if (item.sourceUrl in state.preparingDownloadUrls) {
            notifyMessage("Ya se está preparando la descarga de ${item.title}")
            return
        }

        val existingSources = state.resolvedSources[item.sourceUrl]
        val preferredLang = (state.sessionPreferredAudioLanguage
            ?: state.hubSettings.preferredAudioLanguage).trim()
        val existingTrack = existingSources?.let { resolveActiveAudioTrack(item.sourceUrl, it, state) }

        val needsPreferredDubLookup = format.category == MediaCategory.VIDEO &&
            preferredLang.isNotBlank() &&
            (existingTrack == null || existingTrack.isOriginal) &&
            (existingSources?.availableAudioTracks?.size ?: 0) <= 1 &&
            item.sourceUrl !in autoEnrichedUrls

        if (!needsPreferredDubLookup) {
            val selectedAudioUrl = if (format.category == MediaCategory.VIDEO &&
                existingTrack != null &&
                !existingTrack.isOriginal
            ) {
                existingTrack.audioUrl.takeIf { it.isNotBlank() }
            } else {
                null
            }
            dispatchHubDownload(
                item = item,
                format = format,
                dubbedAudioUrl = selectedAudioUrl,
                audioTrackName = existingTrack?.displayName,
                audioHeaders = existingTrack?.httpHeaders.orEmpty()
            )
            return
        }

        _uiState.update {
            it.copy(
                preparingDownloadUrls = it.preparingDownloadUrls + item.sourceUrl,
                feedbackMessage = "Preparando descarga: ${item.title}..."
            )
        }
        viewModelScope.launch {
            var latestSources = existingSources
            try {
                withContext(NonCancellable) {
                    withTimeoutOrNull(8_000L) {
                        if (latestSources == null) {
                            latestSources = newPipeMediaEngine.resolveShortPlaybackSources(item.sourceUrl).getOrNull()
                        }
                        val current = latestSources
                        if (current != null &&
                            current.availableAudioTracks.size <= 1 &&
                            autoEnrichedUrls.add(item.sourceUrl)
                        ) {
                            newPipeMediaEngine.enrichPlaybackSourcesWithYtDlp(item.sourceUrl, current)
                                .onSuccess { latestSources = it }
                        }
                    }
                    latestSources?.let { resolved ->
                        _uiState.update { s ->
                            s.copy(resolvedSources = s.resolvedSources.putBounded(item.sourceUrl, resolved, protectedUrls(s)))
                        }
                    }
                }
            } finally {
                _uiState.update { it.copy(preparingDownloadUrls = it.preparingDownloadUrls - item.sourceUrl) }
                val activeTrack = latestSources?.let { resolveActiveAudioTrack(item.sourceUrl, it, _uiState.value) }
                val selectedAudioUrl = if (activeTrack != null && !activeTrack.isOriginal) {
                    activeTrack.audioUrl.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                dispatchHubDownload(
                    item = item,
                    format = format,
                    dubbedAudioUrl = selectedAudioUrl,
                    audioTrackName = activeTrack?.displayName,
                    audioHeaders = activeTrack?.httpHeaders.orEmpty()
                )
            }
        }
    }

    private fun dispatchHubDownload(
        item: ShortVideoItem,
        format: MediaFormatOption,
        dubbedAudioUrl: String?,
        audioTrackName: String?,
        audioHeaders: Map<String, String> = emptyMap()
    ) {
        recentHubDownloadUrls.add(item.sourceUrl)
        val requestHeaders = if (dubbedAudioUrl != null && audioHeaders.isNotEmpty()) {
            audioHeaders + ("Referer" to "https://www.youtube.com/")
        } else {
            mapOf("Referer" to "https://www.youtube.com/")
        }
        libraryRepository.enqueueDownload(
            sourceUrl = item.sourceUrl,
            title = item.title,
            format = format,
            isBatch = false,
            headers = requestHeaders,
            secondarySourceUrl = dubbedAudioUrl,
            thumbnailUrl = item.thumbnailUrl
        )
        val audioHint = if (dubbedAudioUrl != null && !audioTrackName.isNullOrBlank()) " ($audioTrackName)" else ""
        _uiState.update {
            it.copy(feedbackMessage = "Enviado a descargas: ${item.title}$audioHint")
        }
    }

    fun openPlaylistDialog(item: ShortVideoItem) {
        _uiState.update { it.copy(playlistTarget = item) }
    }

    fun dismissPlaylistDialog() {
        _uiState.update { it.copy(playlistTarget = null) }
    }

    fun saveToPlaylist(item: ShortVideoItem, playlistName: String) {
        val cleanName = playlistName.trim().ifBlank { "Ver Después" }
        viewModelScope.launch {
            watchLaterDao.upsert(
                WatchLaterEntity(
                    id = UUID.randomUUID().toString(),
                    title = item.title,
                    streamUrl = item.sourceUrl,
                    pageUrl = item.sourceUrl,
                    protocol = "YouTube Hub",
                    resolution = _uiState.value.resolvedSources[item.sourceUrl]?.resolutionLabel ?: "HD",
                    playlistName = cleanName,
                    platform = "YOUTUBE"
                )
            )
            _uiState.update {
                it.copy(
                    playlistTarget = null,
                    feedbackMessage = "Guardado en $cleanName"
                )
            }
        }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun defaultQuery(tab: YouTubeHubTab): String =
        _uiState.value.hubSettings.startupCategory.trim().ifBlank {
            if (tab == YouTubeHubTab.SHORTS) "#trending" else "#trending"
        }

    private fun buildCategories(
        customSuggestions: List<String>,
        startupCategory: String
    ): List<ShortsCategory> {
        val merged = linkedMapOf<String, ShortsCategory>()
        DEFAULT_CATEGORIES.forEach { merged[it.query.lowercase()] = it }
        customSuggestions
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { query ->
                merged.putIfAbsent(query.lowercase(), ShortsCategory(query, query))
            }
        val cleanStartup = startupCategory.trim()
        if (cleanStartup.isNotBlank()) {
            merged.putIfAbsent(cleanStartup.lowercase(), ShortsCategory(cleanStartup, cleanStartup))
        }
        return merged.values.toList()
    }

    private fun effectiveCategoryQuery(query: String, filterShorts: Boolean): String = when {
        !filterShorts -> query
        query == "#trending" || query.equals("#shorts", ignoreCase = true) -> "#shorts"
        query.contains("#shorts", ignoreCase = true) -> query
        else -> "$query #shorts"
    }

    private fun visibleItemsForTab(items: List<ShortVideoItem>, tab: YouTubeHubTab) =
        if (tab == YouTubeHubTab.SHORTS) items.filter(ShortVideoItem::isShort)
        else items.filterNot(ShortVideoItem::isShort)

    private fun protectedUrls(state: ShortsUiState): Set<String> = buildSet {
        state.selectedVideo?.sourceUrl?.let(::add)
        state.detailsTarget?.sourceUrl?.let(::add)
        state.pendingShortPageUrl?.let(::add)
        addAll(state.preparingDownloadUrls)
        youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl?.let(::add)
    }

    private fun <V> Map<String, V>.putBounded(
        key: String,
        value: V,
        protectedKeys: Set<String> = emptySet(),
        maxEntries: Int = MAX_CACHED_SHORT_MAPS
    ): Map<String, V> {
        val updated = LinkedHashMap(this)
        updated[key] = value
        if (updated.size > maxEntries) {
            val iterator = updated.keys.iterator()
            while (updated.size > maxEntries && iterator.hasNext()) {
                val candidate = iterator.next()
                if (candidate != key && candidate !in protectedKeys) {
                    iterator.remove()
                }
            }
        }
        return updated
    }

    private companion object {
        const val MAX_CACHED_SHORT_MAPS = 30
        private val YOUTUBE_ID_REGEX = Regex("""(?:v=|/shorts/|youtu\.be/|/embed/)([A-Za-z0-9_-]{11})""")

        private fun extractYouTubeVideoId(url: String): String? =
            YOUTUBE_ID_REGEX.find(url)?.groupValues?.getOrNull(1)
    }
}

internal fun preferredYouTubeVariant(
    sources: ShortPlaybackSources,
    quality: YouTubeHubQuality,
    preferMuxedForInstantStart: Boolean = false,
    preferAvc: Boolean = false
): YouTubeVideoVariant? {
    val variants = sources.availableVariants
    if (variants.isEmpty()) return null
    val maximumHeight = quality.height ?: 1080
    val eligible = variants.filter { it.height <= maximumHeight }
    val avcPool = if (preferAvc) {
        eligible.filter { it.isAvc && it.height >= 360 }.ifEmpty { eligible.filter { it.isAvc } }
    } else {
        emptyList()
    }
    val candidatePool = avcPool.ifEmpty { eligible }
    if (preferMuxedForInstantStart && (quality == YouTubeHubQuality.AUTO || maximumHeight <= 720)) {
        val instantComparator = compareBy<YouTubeVideoVariant> { it.height }
            .thenBy { if (it.isAvc) 1 else 0 }
            .thenBy {
                if (it.mimeType?.contains("mp4", ignoreCase = true) == true ||
                    it.mimeType?.contains("mpegurl", ignoreCase = true) == true
                ) {
                    1
                } else {
                    0
                }
            }
        val bestHdReady = candidatePool
            .filter { !it.videoOnly && it.height >= 720 }
            .maxWithOrNull(instantComparator)
        if (bestHdReady != null) return bestHdReady
    }
    val comparator = compareBy<YouTubeVideoVariant> { it.height }
        .thenBy { if (!it.videoOnly) 1 else 0 }
        .thenBy { if (it.isAvc) 1 else 0 }
        .thenBy { if (it.mimeType?.contains("mp4", ignoreCase = true) == true) 1 else 0 }
    return candidatePool.maxWithOrNull(comparator)
        ?: variants.minByOrNull { it.height }
}
