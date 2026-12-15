package com.cdgapp.plexoh.ui.screens.shorts

import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.cdgapp.plexoh.R
import com.cdgapp.plexoh.data.engines.newpipe.ShortPlaybackSources
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeAudioTrack
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeVideoVariant
import com.cdgapp.plexoh.data.local.HeaderJsonCodec
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.local.YouTubeHistoryEntity
import com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager
import com.cdgapp.plexoh.data.playback.MediaMimeResolver
import com.cdgapp.plexoh.data.preferences.FollowedYouTubeChannel
import com.cdgapp.plexoh.data.preferences.YouTubeHubQuality
import com.cdgapp.plexoh.data.preferences.YouTubeHubTab
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.SponsorSegment
import com.cdgapp.plexoh.domain.model.WatchLaterItem
import com.cdgapp.plexoh.ui.components.YouTubeHubMiniBar
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@Composable
fun ShortsScreen(
    onBack: () -> Unit,
    viewModel: ShortsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playlistNames by viewModel.playlistNames.collectAsStateWithLifecycle()
    val watchHistory by viewModel.watchHistory.collectAsStateWithLifecycle()
    val savedYouTubeItems by viewModel.savedYouTubeItems.collectAsStateWithLifecycle()
    val hubPlaybackState by remember(viewModel.youtubeHubPlaybackManager) {
        viewModel.youtubeHubPlaybackManager.state
            .map { it.copy(positionMillis = 0L, bufferedPositionMillis = 0L, durationMillis = 0L) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = viewModel.youtubeHubPlaybackManager.state.value
            .copy(positionMillis = 0L, bufferedPositionMillis = 0L, durationMillis = 0L)
    )
    val forceAvcInSession by viewModel.youtubeHubPlaybackManager.forceAvcInSession.collectAsStateWithLifecycle()
    val preferAvcPlayback = forceAvcInSession || viewModel.shouldPreferAvcPlayback()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val snackbarHostState = remember { SnackbarHostState() }
    val activityCoordinator = LocalActivityCoordinator.current
    val isInPipMode by activityCoordinator?.isInPipMode?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }
    val globalPipEnabled = activityCoordinator?.appSettings?.collectAsStateWithLifecycle()?.value
        ?.enableGlobalPictureInPicture ?: false
    val pendingHubLaunch by activityCoordinator?.pendingYouTubeHubLaunch?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(null) }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val screenScope = rememberCoroutineScope()

    var isPausedByUser by remember { mutableStateOf(false) }
    var isHoldSpeedBoost by remember { mutableStateOf(false) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var optionsTarget by remember { mutableStateOf<ShortVideoItem?>(null) }
    var onShortEndedHandler by remember { mutableStateOf<(() -> Unit)?>(null) }
    val currentShortEndedHandler by rememberUpdatedState(onShortEndedHandler)
    var shortsCategoriesExpanded by remember { mutableStateOf(false) }
    var shortsChannelsExpanded by remember { mutableStateOf(false) }
    val directQualityLabel = viewModel.effectiveDirectDownloadQuality(uiState)?.label

    val exoPlayer = viewModel.youtubeHubPlaybackManager.player

    LaunchedEffect(pendingHubLaunch?.requestId) {
        val req = pendingHubLaunch ?: return@LaunchedEffect
        viewModel.openExternalYouTubeQueue(req.items, req.startIndex)
        activityCoordinator?.consumePendingYouTubeHubLaunch()
    }

    BackHandler(
        enabled = drawerState.isOpen ||
            uiState.showSettings ||
            uiState.selectedVideo != null ||
            optionsTarget != null ||
            (uiState.drawerSection != YouTubeHubDrawerSection.VIDEOS && uiState.drawerSection != YouTubeHubDrawerSection.SHORTS)
    ) {
        when {
            drawerState.isOpen -> screenScope.launch { drawerState.close() }
            optionsTarget != null -> optionsTarget = null
            uiState.showSettings -> viewModel.toggleSettings()
            uiState.selectedVideo != null -> viewModel.closeSelectedVideo()
            else -> viewModel.selectDrawerSection(YouTubeHubDrawerSection.VIDEOS)
        }
    }

    LaunchedEffect(uiState.settingsLoaded) {
        if (uiState.settingsLoaded && viewModel.youtubeHubPlaybackManager.state.value.nowPlaying != null) {
            viewModel.restoreActivePlayback()
        }
    }

    LaunchedEffect(uiState.selectedTab, uiState.selectedVideo) {
        isHoldSpeedBoost = false
        viewModel.setTemporarySpeedBoost(false)
        shortsCategoriesExpanded = false
        shortsChannelsExpanded = false
    }

    LaunchedEffect(shortsCategoriesExpanded) {
        if (shortsCategoriesExpanded) {
            delay(6_000L)
            shortsCategoriesExpanded = false
        }
    }

    LaunchedEffect(shortsChannelsExpanded) {
        if (shortsChannelsExpanded) {
            delay(6_000L)
            shortsChannelsExpanded = false
        }
    }

    val backgroundPlaybackEnabled = rememberUpdatedState(uiState.hubSettings.backgroundPlayback)
    val isInPipModeState = rememberUpdatedState(isInPipMode)
    val isShortsTabState = rememberUpdatedState(uiState.selectedTab == YouTubeHubTab.SHORTS)
    val hasSelectedVideoState = rememberUpdatedState(uiState.selectedVideo != null)
    var pausedByLifecycle by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    isHoldSpeedBoost = false
                    viewModel.setTemporarySpeedBoost(false)
                    viewModel.saveCurrentWatchProgress()
                    if (!backgroundPlaybackEnabled.value && !isInPipModeState.value) {
                        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
                            pausedByLifecycle = true
                        }
                        exoPlayer.pause()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (pausedByLifecycle && !isPausedByUser && (isShortsTabState.value || hasSelectedVideoState.value)) {
                        exoPlayer.play()
                    }
                    pausedByLifecycle = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val autoPlayNextState = rememberUpdatedState(uiState.hubSettings.autoPlayNextVideo)
    val autoAdvanceShortsState = rememberUpdatedState(uiState.hubSettings.autoAdvanceShorts)
    val selectedTabState = rememberUpdatedState(uiState.selectedTab)
    val selectedVideoState = rememberUpdatedState(uiState.selectedVideo)
    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (selectedTabState.value == YouTubeHubTab.VIDEOS &&
                        selectedVideoState.value != null &&
                        autoPlayNextState.value
                    ) {
                        viewModel.playNextRelatedVideo()
                    } else if (selectedTabState.value == YouTubeHubTab.SHORTS &&
                        autoAdvanceShortsState.value
                    ) {
                        val isForeground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                        if (isForeground) {
                            currentShortEndedHandler?.invoke()
                        } else {
                            viewModel.advanceShortInBackground()
                        }
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    LaunchedEffect(
        uiState.selectedVideo,
        uiState.selectedTab,
        uiState.items.size,
        uiState.hubSettings.pictureInPicture,
        globalPipEnabled
    ) {
        val isShortsMode = uiState.selectedTab == YouTubeHubTab.SHORTS && uiState.selectedVideo == null
        val hasActiveVideo = uiState.selectedVideo != null ||
            (isShortsMode && uiState.items.isNotEmpty())
        activityCoordinator?.setPipAspectRatio(
            width = if (isShortsMode) 9 else 16,
            height = if (isShortsMode) 16 else 9
        )
        activityCoordinator?.setCanEnterPipOnLeave(
            hasActiveVideo && (uiState.hubSettings.pictureInPicture || globalPipEnabled)
        )
    }

    DisposableEffect(activityCoordinator) {
        onDispose {
            activityCoordinator?.setCanEnterPipOnLeave(false)
            activityCoordinator?.setPipAspectRatio(16, 9)
        }
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val msg = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeFeedback()
    }

    LaunchedEffect(hubPlaybackState.errorMessage) {
        val error = hubPlaybackState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar("Error de reproducción: $error")
        viewModel.youtubeHubPlaybackManager.consumeError()
    }

    val isShortsFeedActive = uiState.drawerSection == YouTubeHubDrawerSection.SHORTS &&
        uiState.selectedVideo == null
    val hubFeedBackground = if (isShortsFeedActive) Color.Black else Color(0xFF0F0F0F)
    val showTopHeader = !isInPipMode && uiState.selectedVideo == null

    @Composable
    fun YouTubeHubTopBarContent(isSolidBar: Boolean) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { headerHeightPx = it.height }
                .then(
                    if (isSolidBar) {
                        Modifier.background(Color(0xFF0F0F0F))
                    } else {
                        Modifier.background(
                            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.88f), Color.Transparent))
                        )
                    }
                )
                .statusBarsPadding()
                .padding(top = 6.dp, bottom = if (isSolidBar) 10.dp else 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { screenScope.launch { drawerState.open() } }) {
                    Icon(Icons.Rounded.Menu, "Abrir menú de YouTube Hub", tint = Color.White)
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp),
                    shape = RoundedCornerShape(22.dp),
                    color = if (isSolidBar) Color(0xFF212121) else Color.White.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(19.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (uiState.searchQuery.isEmpty()) {
                                Text(
                                    text = "Buscar en YouTube Hub...",
                                    color = Color(0xFFAAAAAA),
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = uiState.searchQuery,
                                onValueChange = viewModel::onSearchQueryChange,
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = Color.White,
                                    fontSize = 15.sp
                                ),
                                cursorBrush = SolidColor(PlexohColors.ElectricCyan),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = {
                                    focusManager.clearFocus()
                                    if (uiState.drawerSection != YouTubeHubDrawerSection.VIDEOS &&
                                        uiState.drawerSection != YouTubeHubDrawerSection.SHORTS
                                    ) {
                                        viewModel.selectDrawerSection(YouTubeHubDrawerSection.VIDEOS)
                                    }
                                    viewModel.performSearch()
                                }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (uiState.searchQuery.isNotEmpty()) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Limpiar búsqueda",
                                tint = Color(0xFFAAAAAA),
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { viewModel.onSearchQueryChange("") }
                            )
                        }
                    }
                }
            }

            if (isSolidBar && (uiState.activeChannelName != null ||
                    (uiState.hubSettings.showCategoryChips && uiState.drawerSection == YouTubeHubDrawerSection.VIDEOS) ||
                    (uiState.hubSettings.followedChannels.isNotEmpty() && uiState.drawerSection == YouTubeHubDrawerSection.VIDEOS))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    uiState.activeChannelName?.let { channelName ->
                        AssistChip(
                            onClick = { viewModel.loadCategory(uiState.hubSettings.startupCategory) },
                            label = { Text(channelName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                Icon(Icons.Rounded.Close, contentDescription = "Quitar filtro de canal", modifier = Modifier.size(16.dp))
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = Color(0xFFAEEA00).copy(alpha = 0.25f),
                                labelColor = Color.White,
                                trailingIconContentColor = Color.White
                            )
                        )
                    }
                    if (uiState.hubSettings.showCategoryChips && uiState.drawerSection == YouTubeHubDrawerSection.VIDEOS) {
                        uiState.availableCategories.forEach { category ->
                            val selected = uiState.activeChannelUrl == null &&
                                uiState.selectedQuery.equals(category.query, ignoreCase = true) &&
                                !uiState.isSearching
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.loadCategory(category.query) },
                                label = { Text(category.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color.White,
                                    selectedLabelColor = Color.Black,
                                    containerColor = Color(0xFF212121),
                                    labelColor = Color.White
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) Color.White else Color(0xFF333333)
                                )
                            )
                        }
                    }
                }
            }
            if (isSolidBar) {
                HorizontalDivider(color = Color(0xFF222222), thickness = 1.dp)
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = uiState.selectedVideo == null && !isInPipMode,
        drawerContent = {
            YouTubeHubNavigationDrawerSheet(
                activeSection = uiState.drawerSection,
                followedCount = uiState.hubSettings.followedChannels.size,
                savedCount = savedYouTubeItems.size,
                historyCount = watchHistory.size,
                onSelectSection = { section ->
                    viewModel.selectDrawerSection(section)
                    screenScope.launch { drawerState.close() }
                },
                onOpenSettings = {
                    screenScope.launch { drawerState.close() }
                    viewModel.toggleSettings()
                },
                onExitHub = {
                    screenScope.launch { drawerState.close() }
                    onBack()
                }
            )
        }
    ) {
    Scaffold(
        containerColor = hubFeedBackground,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
                .background(hubFeedBackground)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (showTopHeader && !isShortsFeedActive) {
                    YouTubeHubTopBarContent(isSolidBar = true)
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(hubFeedBackground)
                ) {
                when {
                    uiState.drawerSection == YouTubeHubDrawerSection.CHANNELS -> {
                        YouTubeHubChannelsSectionView(
                            channels = uiState.hubSettings.followedChannels,
                            hasMiniPlayer = hubPlaybackState.nowPlaying != null,
                            onSelectChannel = { ch ->
                                viewModel.loadFollowedChannel(ch)
                                viewModel.selectDrawerSection(YouTubeHubDrawerSection.VIDEOS)
                            },
                            onUnfollow = { ch ->
                                viewModel.toggleFollowChannel(ch.url, ch.name, ch.avatarUrl)
                            }
                        )
                    }

                    uiState.drawerSection == YouTubeHubDrawerSection.SAVED -> {
                        YouTubeHubSavedSectionView(
                            items = savedYouTubeItems,
                            hasMiniPlayer = hubPlaybackState.nowPlaying != null,
                            onPlayItem = { index ->
                                val mapped = savedYouTubeItems.map { entity ->
                                    WatchLaterItem(
                                        id = entity.id,
                                        title = entity.title,
                                        streamUrl = entity.streamUrl,
                                        pageUrl = entity.pageUrl,
                                        headers = HeaderJsonCodec.decode(entity.headersJson),
                                        protocol = entity.protocol,
                                        resolution = entity.resolution,
                                        playlistName = entity.playlistName,
                                        addedAtMillis = entity.addedAtMillis,
                                        platform = entity.platform,
                                        durationSeconds = entity.durationSeconds
                                    )
                                }
                                viewModel.openExternalYouTubeQueue(mapped, index)
                            },
                            onDeleteItem = viewModel::deleteSavedYouTubeItem
                        )
                    }

                    uiState.drawerSection == YouTubeHubDrawerSection.HISTORY -> {
                        YouTubeHubHistorySectionView(
                            history = watchHistory,
                            hasMiniPlayer = hubPlaybackState.nowPlaying != null,
                            onPlayEntry = { entry ->
                                val item = ShortVideoItem(
                                    sourceUrl = entry.sourceUrl,
                                    title = entry.title,
                                    author = entry.author,
                                    thumbnailUrl = entry.thumbnailUrl,
                                    durationSeconds = entry.durationSeconds,
                                    isShort = entry.isShort
                                )
                                if (entry.isShort) {
                                    val wl = WatchLaterItem(
                                        id = entry.sourceUrl,
                                        title = entry.title,
                                        streamUrl = entry.sourceUrl,
                                        pageUrl = entry.sourceUrl,
                                        headers = emptyMap(),
                                        protocol = "YouTube Hub",
                                        resolution = null,
                                        playlistName = "Historial",
                                        addedAtMillis = entry.watchedAtMillis,
                                        platform = "YOUTUBE",
                                        durationSeconds = entry.durationSeconds
                                    )
                                    viewModel.openExternalYouTubeQueue(listOf(wl), 0)
                                } else {
                                    viewModel.selectDrawerSection(YouTubeHubDrawerSection.VIDEOS)
                                    viewModel.selectVideo(item)
                                }
                            },
                            onClearHistory = viewModel::clearWatchHistory
                        )
                    }

                    uiState.isLoading &&
                        uiState.selectedVideo == null &&
                        uiState.pendingShortPageUrl == null -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = PlexohColors.ElectricCyan)
                            Text(
                                text = uiState.activeChannelName?.let { "Cargando $it..." }
                                    ?: "Abriendo YouTube Hub...",
                                color = Color.White
                            )
                        }
                    }

                    uiState.items.isEmpty() -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = uiState.errorMessage ?: "Sin resultados",
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            Button(
                                onClick = {
                                    val chUrl = uiState.activeChannelUrl
                                    val chName = uiState.activeChannelName
                                    if (chUrl != null && chName != null) {
                                        viewModel.loadFollowedChannel(FollowedYouTubeChannel(chUrl, chName))
                                    } else {
                                        viewModel.loadCategory(uiState.selectedQuery)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                            ) {
                                Text("Reintentar", color = PlexohColors.OnCyan)
                            }
                        }
                    }

                    else -> {
                        if (uiState.selectedTab == YouTubeHubTab.VIDEOS) {
                            val selectedVideo = uiState.selectedVideo
                            val selectedSources = selectedVideo?.let {
                                uiState.resolvedSources[it.sourceUrl]
                            }
                            val selectedVariant = selectedSources?.let { sources ->
                                uiState.selectedPlaybackVariant
                                    ?: preferredYouTubeVariant(
                                        sources = sources,
                                        quality = uiState.hubSettings.playbackQuality,
                                        preferAvc = preferAvcPlayback
                                    )
                            }
                            val activeAudioTrack = selectedVideo?.let { video ->
                                selectedSources?.let { sources ->
                                    viewModel.resolveActiveAudioTrack(video.sourceUrl, sources, uiState)
                                }
                            }
                            val activeUrl = selectedVariant?.videoUrl ?: selectedSources?.videoUrl

                            LaunchedEffect(selectedVideo?.sourceUrl, activeUrl, activeAudioTrack?.id) {
                                if (selectedVideo == null) {
                                    return@LaunchedEffect
                                }
                                isPausedByUser = false
                                if (activeUrl == null) {
                                    if (hubPlaybackState.nowPlaying?.sourceUrl != selectedVideo.sourceUrl) {
                                        exoPlayer.pause()
                                    }
                                } else {
                                    selectedSources?.let { sources ->
                                        val livePositionMs = if (hubPlaybackState.nowPlaying?.sourceUrl == selectedVideo.sourceUrl) {
                                            exoPlayer.currentPosition.coerceAtLeast(0L)
                                        } else {
                                            0L
                                        }
                                        viewModel.playHubVideo(
                                            item = selectedVideo,
                                            sources = sources,
                                            variant = selectedVariant,
                                            positionMillis = livePositionMs,
                                            preservePositionForSameVideo = true
                                        )
                                    }
                                }
                            }

                            if (selectedVideo == null) {
                                val continueWatching = remember(watchHistory) {
                                    watchHistory.filterNot { it.isShort }.take(12)
                                }
                                VideoResultsList(
                                    items = uiState.items,
                                    continueWatching = continueWatching,
                                    topContentPadding = 0.dp,
                                    hasMiniPlayer = hubPlaybackState.nowPlaying != null,
                                    directQualityLabel = directQualityLabel,
                                    preparingDownloadUrls = uiState.preparingDownloadUrls,
                                    showLikes = uiState.hubSettings.showLikesInVideos,
                                    showComments = uiState.hubSettings.showCommentsInVideos,
                                    showShare = uiState.hubSettings.showShareInVideos,
                                    onSelect = viewModel::selectVideo,
                                    onSelectHistory = { entry ->
                                        viewModel.selectVideo(
                                            ShortVideoItem(
                                                sourceUrl = entry.sourceUrl,
                                                title = entry.title,
                                                author = entry.author,
                                                thumbnailUrl = entry.thumbnailUrl,
                                                durationSeconds = entry.durationSeconds,
                                                isShort = entry.isShort
                                            )
                                        )
                                    },
                                    onClearHistory = viewModel::clearWatchHistory,
                                    onVisibleStartChanged = viewModel::ensureVideoFeedItemsPreloaded,
                                    onReachEnd = viewModel::maybeLoadNextVideoPage,
                                    onDownload = viewModel::handleDownloadClick,
                                    onOpenDownloadOptions = viewModel::openDownloadOptions,
                                    onSave = viewModel::openPlaylistDialog,
                                    onOpenDetails = { item, tab -> viewModel.openDetailsSheet(item, tab) },
                                    onShare = { item -> shareVideo(context, item, viewModel::notifyMessage) }
                                )
                            } else {
                                val isFollowing = selectedSources?.uploaderUrl?.let { chUrl ->
                                    uiState.hubSettings.followedChannels.any {
                                        it.url.equals(chUrl, ignoreCase = true)
                                    }
                                } ?: false
                                VideoPlaybackContent(
                                    item = selectedVideo,
                                    sources = selectedSources,
                                    selectedVariant = selectedVariant,
                                    activeAudioTrack = activeAudioTrack,
                                    activeSubtitleLanguage = uiState.selectedSubtitleLanguages[selectedVideo.sourceUrl]
                                        ?: hubPlaybackState.activeSubtitleLanguage,
                                    isResolving = selectedVideo.sourceUrl in uiState.resolvingUrls,
                                    isEnrichingSources = selectedVideo.sourceUrl in uiState.enrichingUrls,
                                    isBuffering = hubPlaybackState.isBuffering,
                                    playbackState = hubPlaybackState.playbackState,
                                    isPlaying = hubPlaybackState.isPlaying,
                                    playbackError = uiState.playbackErrors[selectedVideo.sourceUrl],
                                    isSpeedBoostActive = isHoldSpeedBoost,
                                    items = uiState.items,
                                    player = exoPlayer,
                                    playbackManager = viewModel.youtubeHubPlaybackManager,
                                    playbackSpeed = uiState.playbackSpeed,
                                    sponsorSegments = uiState.sponsorSegments[selectedVideo.sourceUrl].orEmpty(),
                                    subtitlesEnabled = uiState.hubSettings.subtitlesEnabled,
                                    isMuted = hubPlaybackState.isMuted,
                                    isFollowingChannel = isFollowing,
                                    directQualityLabel = directQualityLabel,
                                    preparingDownloadUrls = uiState.preparingDownloadUrls,
                                    onBack = viewModel::closeSelectedVideo,
                                    onRetry = { viewModel.retryShortPlayback(selectedVideo.sourceUrl) },
                                    onSelectRelated = viewModel::selectVideo,
                                    onSelectVariant = viewModel::selectPlaybackVariant,
                                    onSelectAudioTrack = { track ->
                                        viewModel.selectAudioTrack(selectedVideo.sourceUrl, track)
                                    },
                                    onEnrichSources = {
                                        viewModel.enrichAudioTracksAndVariants(selectedVideo.sourceUrl)
                                    },
                                    onSelectSubtitleLanguage = { lang ->
                                        viewModel.selectSubtitleLanguage(selectedVideo.sourceUrl, lang)
                                    },
                                    onSpeedChange = viewModel::setPlaybackSpeed,
                                    onHoldSpeedChange = { boosted ->
                                        isHoldSpeedBoost = boosted
                                        viewModel.setTemporarySpeedBoost(boosted)
                                    },
                                    onToggleSubtitles = {
                                        viewModel.setSubtitlesEnabled(!uiState.hubSettings.subtitlesEnabled)
                                    },
                                    onToggleMute = viewModel::toggleMute,
                                    onOpenOptions = { optionsTarget = selectedVideo },
                                    onPlayNext = {
                                        if (!viewModel.playNextRelatedVideo()) {
                                            viewModel.notifyMessage("No hay más videos en la cola")
                                        }
                                    },
                                    onToggleFollow = {
                                        viewModel.toggleFollowChannel(
                                            channelUrl = selectedSources?.uploaderUrl,
                                            channelName = selectedVideo.author,
                                            avatarUrl = selectedVideo.authorAvatarUrl
                                        )
                                    },
                                    onOpenDetails = { tab ->
                                        viewModel.openDetailsSheet(selectedVideo, tab)
                                    },
                                    allowPictureInPicture = uiState.hubSettings.pictureInPicture || globalPipEnabled,
                                    gesturesEnabled = uiState.hubSettings.playerGestures,
                                    isMusicContent = !selectedVideo.isShort &&
                                        (selectedVideo.isMusicContent || selectedSources?.isMusicContent == true),
                                    showLikes = uiState.hubSettings.showLikesInVideos,
                                    showComments = uiState.hubSettings.showCommentsInVideos,
                                    showShare = uiState.hubSettings.showShareInVideos,
                                    onSwitchToHeadphonesMode = {
                                        viewModel.switchToAudioOnlyHeadphonesMode(selectedVideo)
                                    },
                                    onEnterPictureInPicture = { activityCoordinator?.requestEnterPip() },
                                    onDownload = viewModel::handleDownloadClick,
                                    onOpenDownloadOptions = viewModel::openDownloadOptions,
                                    onSave = viewModel::openPlaylistDialog,
                                    onOpenExternal = { url -> openYouTubeAction(context, url, viewModel::notifyMessage) },
                                    onShare = { item -> shareVideo(context, item, viewModel::notifyMessage) }
                                )
                            }
                        } else {
                            val pagerState = rememberPagerState(pageCount = { uiState.items.size })
                            val coroutineScope = rememberCoroutineScope()
                            var skipNextAutoPlayForUrl by remember { mutableStateOf<String?>(null) }
                            val currentItem = uiState.items.getOrNull(pagerState.currentPage)
                            val currentSources = currentItem?.let { uiState.resolvedSources[it.sourceUrl] }
                            val currentActiveAudio = currentItem?.let { item ->
                                currentSources?.let { sources ->
                                    viewModel.resolveActiveAudioTrack(item.sourceUrl, sources, uiState)
                                }
                            }
                            val preferredShortVariant = currentItem?.let { item ->
                                currentSources?.let { sources ->
                                    uiState.selectedShortVariants[item.sourceUrl]
                                        ?: preferredYouTubeVariant(
                                            sources = sources,
                                            quality = uiState.hubSettings.playbackQuality,
                                            preferMuxedForInstantStart = currentActiveAudio == null || currentActiveAudio.isOriginal,
                                            preferAvc = preferAvcPlayback
                                        )
                                }
                            }

                            SideEffect {
                                onShortEndedHandler = {
                                    val nextPage = pagerState.currentPage + 1
                                    if (nextPage < uiState.items.size) {
                                        coroutineScope.launch {
                                            pagerState.animateScrollToPage(nextPage)
                                        }
                                    }
                                }
                            }

                            DisposableEffect(Unit) {
                                onDispose { onShortEndedHandler = null }
                            }

                            LaunchedEffect(uiState.pendingShortPageUrl, uiState.items) {
                                val pendingUrl = uiState.pendingShortPageUrl ?: return@LaunchedEffect
                                val targetIndex = uiState.items.indexOfFirst { it.sourceUrl == pendingUrl }
                                if (targetIndex in uiState.items.indices) {
                                    if (hubPlaybackState.nowPlaying?.sourceUrl == pendingUrl) {
                                        skipNextAutoPlayForUrl = pendingUrl
                                    }
                                    if (targetIndex != pagerState.currentPage) {
                                        pagerState.scrollToPage(targetIndex)
                                    }
                                }
                                viewModel.consumePendingShortPage()
                            }

                            LaunchedEffect(pagerState.currentPage, uiState.items.size) {
                                isPausedByUser = false
                                isHoldSpeedBoost = false
                                viewModel.setTemporarySpeedBoost(false)
                                viewModel.ensureResolvedForPage(pagerState.currentPage)
                            }

                            LaunchedEffect(
                                currentItem?.sourceUrl,
                                currentSources,
                                preferredShortVariant?.videoUrl,
                                currentActiveAudio?.id
                            ) {
                                if (currentItem != null && skipNextAutoPlayForUrl == currentItem.sourceUrl) {
                                    skipNextAutoPlayForUrl = null
                                } else if (currentSources == null) {
                                    if (hubPlaybackState.nowPlaying?.sourceUrl != currentItem?.sourceUrl) {
                                        exoPlayer.pause()
                                    }
                                } else {
                                    currentItem?.let { item ->
                                        val isSamePlaying = hubPlaybackState.nowPlaying?.sourceUrl == item.sourceUrl &&
                                            exoPlayer.playbackState != Player.STATE_ENDED
                                        viewModel.playHubVideo(
                                            item = item,
                                            sources = currentSources,
                                            variant = preferredShortVariant,
                                            positionMillis = if (isSamePlaying) {
                                                exoPlayer.currentPosition.coerceAtLeast(0L)
                                            } else {
                                                0L
                                            },
                                            preservePositionForSameVideo = isSamePlaying
                                        )
                                    }
                                    if (isPausedByUser) exoPlayer.pause()
                                }
                            }

                            VerticalPager(
                                state = pagerState,
                                beyondViewportPageCount = 1,
                                modifier = Modifier.fillMaxSize()
                            ) { page ->
                                val item = uiState.items[page]
                                val pageSources = uiState.resolvedSources[item.sourceUrl]
                                val pageAudioTrack = pageSources?.let { sources ->
                                    viewModel.resolveActiveAudioTrack(item.sourceUrl, sources, uiState)
                                }
                                val pageVariant = pageSources?.let { sources ->
                                    uiState.selectedShortVariants[item.sourceUrl]
                                        ?: preferredYouTubeVariant(
                                            sources = sources,
                                            quality = uiState.hubSettings.playbackQuality,
                                            preferMuxedForInstantStart = pageAudioTrack == null || pageAudioTrack.isOriginal,
                                            preferAvc = preferAvcPlayback
                                        )
                                }
                                val isFollowing = pageSources?.uploaderUrl?.let { chUrl ->
                                    uiState.hubSettings.followedChannels.any {
                                        it.url.equals(chUrl, ignoreCase = true)
                                    }
                                } ?: false
                                ShortPageContent(
                                    item = item,
                                    isCurrentPage = page == pagerState.currentPage,
                                    isInPipMode = isInPipMode,
                                    exoPlayer = exoPlayer,
                                    resolvedSources = pageSources,
                                    activeVariant = pageVariant,
                                    activeAudioTrack = pageAudioTrack,
                                    firstFrameRenderedForUrl = hubPlaybackState.firstFrameRenderedForUrl,
                                    videoAspectRatio = hubPlaybackState.videoAspectRatio,
                                    isResolving = item.sourceUrl in uiState.resolvingUrls,
                                    isEnrichingSources = item.sourceUrl in uiState.enrichingUrls,
                                    isPreparingDownload = item.sourceUrl in uiState.preparingDownloadUrls,
                                    isBuffering = hubPlaybackState.isBuffering,
                                    playbackState = hubPlaybackState.playbackState,
                                    playbackError = uiState.playbackErrors[item.sourceUrl],
                                    isPaused = isPausedByUser,
                                    isMuted = hubPlaybackState.isMuted,
                                    subtitlesEnabled = uiState.hubSettings.subtitlesEnabled,
                                    autoAdvanceShorts = uiState.hubSettings.autoAdvanceShorts,
                                    playbackSpeed = uiState.playbackSpeed,
                                    isSpeedBoostActive = isHoldSpeedBoost,
                                    isFollowingChannel = isFollowing,
                                    playbackManager = viewModel.youtubeHubPlaybackManager,
                                    directQualityLabel = directQualityLabel,
                                    gesturesEnabled = uiState.hubSettings.playerGestures,
                                    showLikes = uiState.hubSettings.showLikesInShorts,
                                    showComments = uiState.hubSettings.showCommentsInShorts,
                                    showShare = uiState.hubSettings.showShareInShorts,
                                    allowPictureInPicture = uiState.hubSettings.pictureInPicture || globalPipEnabled,
                                    onEnterPictureInPicture = { activityCoordinator?.requestEnterPip() },
                                    onTogglePause = {
                                        isPausedByUser = !isPausedByUser
                                        if (isPausedByUser) exoPlayer.pause() else exoPlayer.play()
                                    },
                                    onToggleMute = viewModel::toggleMute,
                                    onToggleSubtitles = {
                                        viewModel.setSubtitlesEnabled(!uiState.hubSettings.subtitlesEnabled)
                                    },
                                    onToggleAutoAdvanceShorts = viewModel::setAutoAdvanceShorts,
                                    onToggleFollow = {
                                        viewModel.toggleFollowChannel(
                                            channelUrl = pageSources?.uploaderUrl,
                                            channelName = item.author,
                                            avatarUrl = item.authorAvatarUrl
                                        )
                                    },
                                    onSelectVariant = { variant ->
                                        viewModel.selectShortVariant(item.sourceUrl, variant)
                                    },
                                    onSelectAudioTrack = { track ->
                                        viewModel.selectAudioTrack(item.sourceUrl, track)
                                    },
                                    onEnrichSources = {
                                        viewModel.enrichAudioTracksAndVariants(item.sourceUrl)
                                    },
                                    onOpenOptions = { optionsTarget = item },
                                    onCast = {
                                        val castVariant = pageVariant?.takeIf { !it.videoOnly }
                                            ?: pageSources?.availableVariants?.firstOrNull { !it.videoOnly }
                                        val castUrl = castVariant?.videoUrl
                                            ?: pageSources?.takeIf { !it.videoOnly }?.videoUrl
                                        val pageCanCast = pageSources != null &&
                                            castUrl != null &&
                                            (pageAudioTrack == null || pageAudioTrack.isOriginal)
                                        if (castUrl != null && pageCanCast) {
                                            activityCoordinator?.requestScreencast(
                                                streamUrl = castUrl,
                                                title = item.title,
                                                mimeType = castVariant?.mimeType
                                                    ?: MediaMimeResolver.inferMimeType(castUrl)
                                                    ?: "video/mp4",
                                                headers = castVariant?.httpHeaders
                                                    ?.takeIf { it.isNotEmpty() }
                                                    ?: pageSources?.httpHeaders.orEmpty()
                                            )
                                        } else {
                                            viewModel.notifyMessage(
                                                "Este stream no tiene una pista de audio compatible para transmitir."
                                            )
                                        }
                                    },
                                    onHoldSpeedChange = { boosted ->
                                        isHoldSpeedBoost = boosted
                                        viewModel.setTemporarySpeedBoost(boosted)
                                    },
                                    onSeekTo = { pos -> exoPlayer.seekTo(pos) },
                                    onRetry = { viewModel.retryShortPlayback(item.sourceUrl) },
                                    onDownload = { viewModel.handleDownloadClick(item) },
                                    onOpenDownloadOptions = { viewModel.openDownloadOptions(item) },
                                    onSave = { viewModel.openPlaylistDialog(item) },
                                    onOpenDetails = { tab -> viewModel.openDetailsSheet(item, tab) },
                                    onOpenExternal = { url -> openYouTubeAction(context, url, viewModel::notifyMessage) },
                                    onShare = { shareVideo(context, item, viewModel::notifyMessage) }
                                )
                            }
                        }
                    }
                }

                if (showTopHeader && isShortsFeedActive) {
                    Box(modifier = Modifier.align(Alignment.TopCenter)) {
                        YouTubeHubTopBarContent(isSolidBar = false)
                    }
                }
                }
            }

            val activeMiniNowPlaying = hubPlaybackState.nowPlaying
            AnimatedVisibility(
                visible = !isInPipMode &&
                    uiState.drawerSection != YouTubeHubDrawerSection.SHORTS &&
                    uiState.selectedVideo == null &&
                    activeMiniNowPlaying != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                activeMiniNowPlaying?.let { activeItem ->
                    YouTubeHubMiniBar(
                        nowPlaying = activeItem,
                        isPlaying = hubPlaybackState.isPlaying,
                        allowPictureInPicture = uiState.hubSettings.pictureInPicture || globalPipEnabled,
                        onExpand = viewModel::restoreActivePlayback,
                        onTogglePlayPause = viewModel.youtubeHubPlaybackManager::togglePlayback,
                        onEnterPictureInPicture = { activityCoordinator?.requestEnterPip() },
                        onClose = viewModel::stopBackgroundPlayback
                    )
                }
            }

            }
        }
    }

    if (uiState.showSettings) {
        YouTubeHubSettingsSheet(
            uiState = uiState,
            onDismiss = viewModel::toggleSettings,
            onSetInitialTab = viewModel::setInitialTab,
            onSetDefaultDownloadQuality = viewModel::setDefaultDownloadQuality,
            onSetShowCategoryChips = viewModel::setShowCategoryChips,
            onSetStartupCategory = { query -> viewModel.setStartupCategory(query) },
            onAddCustomSuggestion = viewModel::addCustomSuggestion,
            onRemoveCustomSuggestion = viewModel::removeCustomSuggestion
        )
    }

    uiState.playlistTarget?.let { target ->
        ShortsPlaylistDialog(
            playlistNames = playlistNames,
            onDismiss = viewModel::dismissPlaylistDialog,
            onSelectPlaylist = { name -> viewModel.saveToPlaylist(target, name) }
        )
    }

    uiState.downloadTarget?.let { target ->
        val targetSources = uiState.resolvedSources[target.sourceUrl]
        val isLoadingFormats = target.sourceUrl in uiState.resolvingUrls ||
            target.sourceUrl in uiState.enrichingUrls
        val activeAudio = targetSources?.let { viewModel.resolveActiveAudioTrack(target.sourceUrl, it, uiState) }
        YouTubeHubDownloadDialog(
            item = target,
            resolvedSources = targetSources,
            isLoadingFormats = isLoadingFormats,
            activeAudioTrack = activeAudio,
            defaultQuality = viewModel.effectiveDirectDownloadQuality(uiState)
                ?: uiState.hubSettings.downloadQuality,
            onSelectAudioTrack = { track -> viewModel.selectAudioTrack(target.sourceUrl, track) },
            onEnrichSources = { viewModel.enrichAudioTracksAndVariants(target.sourceUrl) },
            onDismiss = viewModel::dismissDownloadDialog,
            onDownload = { format -> viewModel.enqueueHubDownload(target, format) }
        )
    }

    uiState.detailsTarget?.let { target ->
        val targetSources = uiState.resolvedSources[target.sourceUrl]
        val isFollowing = targetSources?.uploaderUrl?.let { chUrl ->
            uiState.hubSettings.followedChannels.any {
                it.url.equals(chUrl, ignoreCase = true)
            }
        } ?: false
        YouTubeHubDetailsSheet(
            item = target,
            sources = targetSources,
            commentsPage = uiState.commentsPage,
            isLoadingComments = uiState.isLoadingComments,
            commentsError = uiState.commentsError,
            isFollowingChannel = isFollowing,
            initialTabIndex = uiState.detailsInitialTab,
            onDismiss = viewModel::closeDetailsSheet,
            onRetryComments = { viewModel.loadComments(target.sourceUrl) },
            onToggleFollow = {
                viewModel.toggleFollowChannel(
                    channelUrl = targetSources?.uploaderUrl,
                    channelName = target.author,
                    avatarUrl = target.authorAvatarUrl
                )
            },
            onSeekToChapter = { pos -> exoPlayer.seekTo(pos) },
            onOpenExternal = { url -> openYouTubeAction(context, url, viewModel::notifyMessage) }
        )
    }

    optionsTarget?.let { target ->
        val targetSources = uiState.resolvedSources[target.sourceUrl]
        val isShortsItem = uiState.selectedTab == YouTubeHubTab.SHORTS
        val activeAudio = targetSources?.let { viewModel.resolveActiveAudioTrack(target.sourceUrl, it, uiState) }
        val currentVariant = if (isShortsItem) {
            uiState.selectedShortVariants[target.sourceUrl]
                ?: targetSources?.let {
                    preferredYouTubeVariant(
                        sources = it,
                        quality = uiState.hubSettings.playbackQuality,
                        preferMuxedForInstantStart = activeAudio == null || activeAudio.isOriginal,
                        preferAvc = preferAvcPlayback
                    )
                }
        } else {
            uiState.selectedPlaybackVariant
                ?: targetSources?.let {
                    preferredYouTubeVariant(
                        sources = it,
                        quality = uiState.hubSettings.playbackQuality,
                        preferAvc = preferAvcPlayback
                    )
                }
        }
        YouTubeHubOptionsSheet(
            item = target,
            sources = targetSources,
            activeAudioTrack = activeAudio,
            selectedVariant = currentVariant,
            subtitlesEnabled = uiState.hubSettings.subtitlesEnabled,
            activeSubtitleLanguage = uiState.selectedSubtitleLanguages[target.sourceUrl]
                ?: hubPlaybackState.activeSubtitleLanguage,
            playbackSpeed = uiState.playbackSpeed,
            autoAdvanceShorts = uiState.hubSettings.autoAdvanceShorts,
            isShortsMode = isShortsItem,
            hubSettings = uiState.hubSettings,
            isEnrichingSources = target.sourceUrl in uiState.enrichingUrls,
            onDismiss = { optionsTarget = null },
            onSelectAudioTrack = { track, persist ->
                viewModel.selectAudioTrack(target.sourceUrl, track, persist)
            },
            onSelectVariant = { variant ->
                if (isShortsItem) {
                    viewModel.selectShortVariant(target.sourceUrl, variant)
                } else {
                    viewModel.selectPlaybackVariant(variant)
                }
            },
            onToggleSubtitles = viewModel::setSubtitlesEnabled,
            onSelectSubtitleLanguage = { lang -> viewModel.selectSubtitleLanguage(target.sourceUrl, lang) },
            onSelectSpeed = viewModel::setPlaybackSpeed,
            onSetAutoAdvanceShorts = viewModel::setAutoAdvanceShorts,
            onSetUseSponsorBlock = viewModel::setUseSponsorBlock,
            onSetBlockAdsAndTrackers = viewModel::setBlockAdsAndTrackers,
            onSetBackgroundPlayback = viewModel::setBackgroundPlayback,
            onSetPictureInPicture = viewModel::setPictureInPicture,
            onSetPlayerGestures = viewModel::setPlayerGestures,
            onSetAutoPlayNextVideo = viewModel::setAutoPlayNextVideo,
            onSetShowLikesInVideos = viewModel::setShowLikesInVideos,
            onSetShowCommentsInVideos = viewModel::setShowCommentsInVideos,
            onSetShowShareInVideos = viewModel::setShowShareInVideos,
            onSetShowLikesInShorts = viewModel::setShowLikesInShorts,
            onSetShowCommentsInShorts = viewModel::setShowCommentsInShorts,
            onSetShowShareInShorts = viewModel::setShowShareInShorts,
            onEnrichSources = { viewModel.enrichAudioTracksAndVariants(target.sourceUrl) }
        )
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YouTubeHubSettingsSheet(
    uiState: ShortsUiState,
    onDismiss: () -> Unit,
    onSetInitialTab: (YouTubeHubTab) -> Unit,
    onSetDefaultDownloadQuality: (YouTubeHubQuality) -> Unit,
    onSetShowCategoryChips: (Boolean) -> Unit,
    onSetStartupCategory: (String) -> Unit,
    onAddCustomSuggestion: (String) -> Unit,
    onRemoveCustomSuggestion: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF141414),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Ajustes de YouTube Hub",
                    style = MaterialTheme.typography.titleMedium,
                    color = PlexohColors.ElectricCyan,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onDismiss) {
                    Text("Listo", color = PlexohColors.ElectricCyan, fontWeight = FontWeight.SemiBold)
                }
            }

            HubSettingsSectionCard(title = "Inicio del Hub") {
                Text(
                    text = "Pestaña inicial",
                    color = PlexohColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YouTubeHubTab.entries.forEach { tab ->
                        FilterChip(
                            selected = uiState.hubSettings.initialTab == tab,
                            onClick = { onSetInitialTab(tab) },
                            label = { Text(if (tab == YouTubeHubTab.VIDEOS) "Videos" else "Shorts") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = PlexohColors.ElectricCyan,
                                selectedLabelColor = PlexohColors.OnCyan,
                                containerColor = Color(0xFF212121),
                                labelColor = Color.White
                            )
                        )
                    }
                }
            }

            HubSettingsSectionCard(title = "Descargas y Compartir") {
                HubShareDownloadQualitySetting(
                    selected = uiState.hubSettings.downloadQuality,
                    onSelect = onSetDefaultDownloadQuality
                )
            }

            HubSettingsSectionCard(title = "Feed y Sugerencias") {
                HubSettingItem("Categorías", uiState.hubSettings.showCategoryChips, onSetShowCategoryChips)
                HubStartupCategorySetting(
                    categories = uiState.availableCategories,
                    selectedStartup = uiState.hubSettings.startupCategory,
                    customSuggestions = uiState.hubSettings.customSuggestions,
                    onSelectStartup = onSetStartupCategory,
                    onAddCustom = onAddCustomSuggestion,
                    onRemoveCustom = onRemoveCustomSuggestion
                )
            }
        }
    }
}

@Composable
private fun HubSettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF1B1B1B),
        border = BorderStroke(1.dp, Color(0xFF2B2B2B))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = PlexohColors.ElectricCyan,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@Composable
private fun HubSettingItem(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = PlexohColors.ElectricCyan)
        )
    }
}

@Composable
private fun HubShareDownloadQualitySetting(
    selected: YouTubeHubQuality,
    onSelect: (YouTubeHubQuality) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val displayLabel: (YouTubeHubQuality) -> String = { quality ->
        if (quality == YouTubeHubQuality.AUTO) "Preguntar siempre" else quality.label
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Descargar con Plexoh",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Box {
                TextButton(onClick = { expanded = true }) {
                    Text(displayLabel(selected), color = PlexohColors.ElectricCyan)
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = Color(0xFF212121)
                ) {
                    YouTubeHubQuality.entries.forEach { quality ->
                        DropdownMenuItem(
                            text = { Text(displayLabel(quality), color = Color.White) },
                            onClick = {
                                onSelect(quality)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
        Text(
            text = "Si eliges una calidad fija (ej. 1080p) y no está disponible al compartir un enlace, se guardará automáticamente en Cola de Captura.",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF9E9E9E)
        )
    }
}

@Composable
private fun HubStartupCategorySetting(
    categories: List<ShortsCategory>,
    selectedStartup: String,
    customSuggestions: List<String>,
    onSelectStartup: (String) -> Unit,
    onAddCustom: (String) -> Unit,
    onRemoveCustom: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var newSuggestionText by remember { mutableStateOf("") }
    val selectedLabel = categories.firstOrNull { it.query.equals(selectedStartup, ignoreCase = true) }?.label
        ?: selectedStartup.ifBlank { "Tendencias" }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "Sugerencia de inicio",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Box {
                TextButton(onClick = { expanded = true }) {
                    Text(selectedLabel, color = PlexohColors.ElectricCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = Color(0xFF212121)
                ) {
                    categories.forEach { cat ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    cat.label,
                                    color = if (cat.query.equals(selectedStartup, ignoreCase = true)) {
                                        PlexohColors.ElectricCyan
                                    } else {
                                        Color.White
                                    }
                                )
                            },
                            onClick = {
                                onSelectStartup(cat.query)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = newSuggestionText,
                onValueChange = { newSuggestionText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Tema personalizado (ej. fútbol)", fontSize = 12.sp, color = Color(0xFFAAAAAA)) },
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, color = Color.White)
            )
            Button(
                onClick = {
                    val clean = newSuggestionText.trim()
                    if (clean.isNotBlank()) {
                        onAddCustom(clean)
                        newSuggestionText = ""
                    }
                },
                enabled = newSuggestionText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text("Fijar", color = PlexohColors.OnCyan, fontSize = 12.sp)
            }
        }
        if (customSuggestions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(customSuggestions, key = { idx, topic -> "${topic.lowercase()}_$idx" }) { _, topic ->
                    InputChip(
                        selected = topic.equals(selectedStartup, ignoreCase = true),
                        onClick = { onSelectStartup(topic) },
                        label = { Text(topic, fontSize = 12.sp) },
                        colors = InputChipDefaults.inputChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyan,
                            selectedLabelColor = PlexohColors.OnCyan,
                            containerColor = Color(0xFF212121),
                            labelColor = Color.White,
                            trailingIconColor = Color(0xFFAAAAAA)
                        ),
                        trailingIcon = {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Eliminar sugerencia $topic",
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onRemoveCustom(topic) }
                            )
                        }
                    )
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoResultsList(
    items: List<ShortVideoItem>,
    continueWatching: List<YouTubeHistoryEntity>,
    topContentPadding: Dp,
    hasMiniPlayer: Boolean,
    directQualityLabel: String?,
    preparingDownloadUrls: Set<String> = emptySet(),
    showLikes: Boolean,
    showComments: Boolean,
    showShare: Boolean,
    onSelect: (ShortVideoItem) -> Unit,
    onSelectHistory: (YouTubeHistoryEntity) -> Unit,
    onClearHistory: () -> Unit,
    onVisibleStartChanged: (Int) -> Unit,
    onReachEnd: (Int) -> Unit,
    onDownload: (ShortVideoItem) -> Unit,
    onOpenDownloadOptions: (ShortVideoItem) -> Unit,
    onSave: (ShortVideoItem) -> Unit,
    onOpenDetails: (ShortVideoItem, Int) -> Unit,
    onShare: (ShortVideoItem) -> Unit
) {
    val uniqueItems = remember(items) { items.distinctBy { it.sourceUrl } }
    val listState = rememberLazyListState()
    val headerOffset = if (continueWatching.isNotEmpty()) 1 else 0
    LaunchedEffect(listState, uniqueItems.size, headerOffset) {
        snapshotFlow { (listState.firstVisibleItemIndex - headerOffset).coerceAtLeast(0) }
            .distinctUntilChanged()
            .collect { visibleStart ->
                onVisibleStartChanged(visibleStart)
            }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = topContentPadding + 8.dp,
            start = 16.dp,
            end = 16.dp,
            bottom = if (hasMiniPlayer) 96.dp else 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (continueWatching.isNotEmpty()) {
            item(key = "continue_watching_section") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Continuar viendo",
                            style = MaterialTheme.typography.titleSmall,
                            color = PlexohColors.ElectricCyan,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = onClearHistory,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Limpiar",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextSecondary
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(continueWatching, key = { "hist_${it.sourceUrl}" }) { entry ->
                            val durationMs = (entry.durationSeconds * 1000L).coerceAtLeast(1L)
                            val progress = if (entry.durationSeconds > 0L) {
                                (entry.positionMillis.toFloat() / durationMs).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            Card(
                                modifier = Modifier.width(172.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                                border = BorderStroke(1.dp, Color(0xFF282828)),
                                onClick = { onSelectHistory(entry) }
                            ) {
                                Column {
                                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                                        AsyncImage(
                                            model = entry.thumbnailUrl,
                                            contentDescription = entry.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (progress > 0.02f) {
                                            LinearProgressIndicator(
                                                progress = { progress },
                                                modifier = Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .fillMaxWidth()
                                                    .height(3.dp),
                                                color = PlexohColors.ElectricCyan,
                                                trackColor = Color.Black.copy(alpha = 0.55f)
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Text(
                                            text = entry.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = entry.author,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFAAAAAA),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        itemsIndexed(uniqueItems, key = { idx, item -> "${item.sourceUrl}_$idx" }) { index, item ->
            if (index >= uniqueItems.lastIndex - 4) {
                LaunchedEffect(uniqueItems.size, index) { onReachEnd(index) }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                border = BorderStroke(1.dp, Color(0xFF262626)),
                onClick = { onSelect(item) }
            ) {
                Column {
                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Surface(
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                            color = Color.Black.copy(alpha = 0.8f),
                            shape = RoundedCornerShape(5.dp)
                        ) {
                            Text(
                                text = formatDuration(item.durationSeconds),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!item.authorAvatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = item.authorAvatarUrl,
                                contentDescription = "Avatar de ${item.author}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(40.dp).clip(CircleShape)
                            )
                        } else {
                            Surface(shape = CircleShape, color = PlexohColors.ElectricCyan.copy(alpha = 0.2f)) {
                                Text(
                                    text = item.author.take(1).uppercase(),
                                    modifier = Modifier.padding(10.dp),
                                    color = PlexohColors.ElectricCyan,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(
                                item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                buildString {
                                    append(item.author)
                                    item.viewCount?.let {
                                        append(" · ")
                                        append(formatViewCount(it))
                                        append(" vistas")
                                    }
                                    item.uploadDate?.let {
                                        append(" · ")
                                        append(it)
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFAAAAAA),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isPreparingDownload = item.sourceUrl in preparingDownloadUrls
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    enabled = !isPreparingDownload,
                                    role = Role.Button,
                                    onClick = { onDownload(item) },
                                    onLongClick = { onOpenDownloadOptions(item) }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isPreparingDownload) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = PlexohColors.ElectricCyan
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.DownloadForOffline,
                                    contentDescription = directQualityLabel?.let { "Descargar $it (mantén para opciones)" } ?: "Descargar",
                                    tint = if (directQualityLabel != null) PlexohColors.ElectricCyan else Color.White
                                )
                            }
                        }
                        IconButton(onClick = { onSave(item) }) {
                            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Agregar a playlist", tint = Color.White)
                        }
                        if (showLikes) {
                            IconButton(onClick = { onOpenDetails(item, 1) }) {
                                Icon(Icons.Rounded.ThumbUp, "Detalles y estadísticas", tint = Color.White)
                            }
                        }
                        if (showComments) {
                            IconButton(onClick = { onOpenDetails(item, 2) }) {
                                Icon(Icons.Rounded.ChatBubbleOutline, "Comentarios", tint = Color.White)
                            }
                        }
                        if (showShare) {
                            IconButton(onClick = { onShare(item) }) {
                                Icon(Icons.Rounded.Share, "Compartir", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@OptIn(UnstableApi::class)
@Composable
private fun VideoPlaybackContent(
    item: ShortVideoItem,
    sources: ShortPlaybackSources?,
    selectedVariant: YouTubeVideoVariant?,
    activeAudioTrack: YouTubeAudioTrack?,
    activeSubtitleLanguage: String?,
    isResolving: Boolean,
    isEnrichingSources: Boolean,
    isBuffering: Boolean,
    playbackState: Int,
    isPlaying: Boolean,
    playbackError: String?,
    isSpeedBoostActive: Boolean,
    items: List<ShortVideoItem>,
    player: ExoPlayer,
    playbackManager: YouTubeHubPlaybackManager,
    playbackSpeed: Float,
    sponsorSegments: List<SponsorSegment>,
    subtitlesEnabled: Boolean,
    isMuted: Boolean,
    isFollowingChannel: Boolean,
    directQualityLabel: String?,
    preparingDownloadUrls: Set<String> = emptySet(),
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectRelated: (ShortVideoItem) -> Unit,
    onSelectVariant: (YouTubeVideoVariant) -> Unit,
    onSelectAudioTrack: (YouTubeAudioTrack) -> Unit,
    onEnrichSources: () -> Unit,
    onSelectSubtitleLanguage: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onHoldSpeedChange: (Boolean) -> Unit,
    onToggleSubtitles: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenOptions: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleFollow: () -> Unit,
    onOpenDetails: (Int) -> Unit,
    allowPictureInPicture: Boolean,
    gesturesEnabled: Boolean,
    isMusicContent: Boolean,
    showLikes: Boolean,
    showComments: Boolean,
    showShare: Boolean,
    onSwitchToHeadphonesMode: () -> Unit,
    onEnterPictureInPicture: () -> Unit,
    onDownload: (ShortVideoItem) -> Unit,
    onOpenDownloadOptions: (ShortVideoItem) -> Unit,
    onSave: (ShortVideoItem) -> Unit,
    onOpenExternal: (String) -> Unit,
    onShare: (ShortVideoItem) -> Unit
) {
    val isPreparingCurrentDownload = item.sourceUrl in preparingDownloadUrls
    var qualityMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    var speedMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    var audioMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    var subtitleMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    val activityCoordinator = LocalActivityCoordinator.current
    val castVariant = selectedVariant?.takeIf { !it.videoOnly }
        ?: sources?.availableVariants?.firstOrNull { !it.videoOnly }
    val castUrl = castVariant?.videoUrl ?: sources?.takeIf { !it.videoOnly }?.videoUrl
    val canCast = sources != null &&
        castUrl != null &&
        (activeAudioTrack == null || activeAudioTrack.isOriginal)
    val castSelectedVideo = {
        val url = castUrl
        if (sources != null && url != null && (activeAudioTrack == null || activeAudioTrack.isOriginal)) {
            activityCoordinator?.requestScreencast(
                streamUrl = url,
                title = item.title,
                mimeType = castVariant?.mimeType
                    ?: MediaMimeResolver.inferMimeType(url)
                    ?: "video/mp4",
                headers = castVariant?.httpHeaders
                    ?.takeIf { it.isNotEmpty() }
                    ?: sources.httpHeaders
            )
        }
    }
    val related = remember(items, item, sources) {
        val fromStream = sources?.relatedItems.orEmpty()
            .filterNot { it.sourceUrl == item.sourceUrl }
        val base = if (fromStream.isNotEmpty()) fromStream else items.filterNot { it.sourceUrl == item.sourceUrl }
        base.distinctBy { it.sourceUrl }
    }
    var fullscreen by remember(item.sourceUrl) { mutableStateOf(false) }
    var showFullscreenControls by remember(item.sourceUrl) { mutableStateOf(true) }

    if (fullscreen) {
        BackHandler { fullscreen = false }
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            key("fullscreen", player) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        (LayoutInflater.from(viewContext).inflate(R.layout.view_plexoh_texture_player, null, false) as PlayerView).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            useController = false
                            setKeepContentOnPlayerReset(true)
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            this.player = player
                        }
                    },
                    update = { view ->
                        if (view.player !== player) view.player = player
                    },
                    onRelease = { view ->
                        view.player = null
                    }
                )
            }
            PlayerGestureOverlay(
                modifier = Modifier.matchParentSize(),
                player = player,
                enabled = gesturesEnabled,
                onTap = { showFullscreenControls = !showFullscreenControls },
                onHoldSpeedChange = onHoldSpeedChange
            )
            if (sources != null && isBuffering && playbackState == Player.STATE_BUFFERING) {
                CircularProgressIndicator(
                    color = PlexohColors.ElectricCyan,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            if (isSpeedBoostActive) {
                Surface(
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 14.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "2.0x >>",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        color = PlexohColors.ElectricCyan,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            AnimatedVisibility(
                visible = showFullscreenControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent)))
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = castSelectedVideo,
                            enabled = canCast
                        ) {
                            Icon(Icons.Rounded.Cast, "Transmitir a TV", tint = PlexohColors.ElectricCyan)
                        }
                        IconButton(onClick = onOpenOptions) {
                            Icon(Icons.Rounded.Tune, "Opciones de reproducción", tint = Color.White)
                        }
                        IconButton(onClick = { fullscreen = false }) {
                            Icon(Icons.Rounded.FullscreenExit, "Salir de pantalla completa", tint = Color.White)
                        }
                    }
                    IconButton(
                        onClick = { if (player.isPlaying) player.pause() else player.play() },
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            "Reproducir o pausar",
                            tint = Color.White,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    FullscreenVideoSeekSection(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        playbackManager = playbackManager,
                        player = player,
                        videoUrl = item.sourceUrl,
                        hasSources = sources != null,
                        activeAudioName = activeAudioTrack?.displayName,
                        playbackSpeed = playbackSpeed,
                        onOpenOptions = onOpenOptions
                    )
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver a Videos", tint = Color.White)
            }
            Text(
                text = item.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(onClick = onOpenOptions) {
                Icon(Icons.Rounded.Tune, "Opciones", tint = PlexohColors.ElectricCyan)
            }
            IconButton(
                onClick = castSelectedVideo,
                enabled = canCast
            ) {
                Icon(Icons.Rounded.Cast, "Transmitir a TV", tint = PlexohColors.ElectricCyan)
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            key("portrait", player) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        (LayoutInflater.from(viewContext).inflate(R.layout.view_plexoh_texture_player, null, false) as PlayerView).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            useController = false
                            setKeepContentOnPlayerReset(true)
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            this.player = player
                        }
                    },
                    update = { view ->
                        if (view.player !== player) view.player = player
                    },
                    onRelease = { view ->
                        view.player = null
                    }
                )
            }
            PlayerGestureOverlay(
                modifier = Modifier.matchParentSize(),
                player = player,
                enabled = gesturesEnabled,
                onHoldSpeedChange = onHoldSpeedChange
            )
            if (isSpeedBoostActive) {
                Surface(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Black.copy(alpha = 0.72f)
                ) {
                    Text(
                        text = "2.0x >>",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = PlexohColors.ElectricCyan,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            IconButton(
                onClick = { fullscreen = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
            ) {
                Icon(Icons.Rounded.Fullscreen, "Pantalla completa", tint = Color.White)
            }
            if ((sources == null && isResolving) || (sources != null && isBuffering && playbackState == Player.STATE_BUFFERING)) {
                CircularProgressIndicator(color = PlexohColors.ElectricCyan)
            } else if (sources == null && playbackError != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF181818).copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, Color(0xFF333333)),
                    modifier = Modifier.padding(horizontal = 20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = playbackError,
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = PlexohColors.OnCyan)
                            Spacer(Modifier.width(6.dp))
                            Text("Reintentar", color = PlexohColors.OnCyan)
                        }
                    }
                }
            }
        }

        Text(
            item.title,
            modifier = Modifier
                .padding(top = 10.dp)
                .clickable { onOpenDetails(1) },
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = buildString {
                    append(item.author)
                    (sources?.viewCount ?: item.viewCount)?.let {
                        append(" · ")
                        append(formatViewCount(it))
                        append(" vistas")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFAAAAAA),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (sources?.uploaderUrl != null) {
                FilterChip(
                    selected = isFollowingChannel,
                    onClick = onToggleFollow,
                    label = { Text(if (isFollowingChannel) "Siguiendo" else "Seguir", fontSize = 11.sp) },
                    leadingIcon = {
                        Icon(
                            if (isFollowingChannel) Icons.Rounded.Check else Icons.Rounded.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color.White,
                        selectedLabelColor = Color.Black,
                        selectedLeadingIconColor = Color.Black,
                        containerColor = Color(0xFF212121),
                        labelColor = Color.White,
                        iconColor = Color.White
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isFollowingChannel,
                        borderColor = Color(0xFF3F3F3F),
                        selectedBorderColor = Color.White
                    )
                )
            }
            if (sources?.chapters?.isNotEmpty() == true) {
                AssistChip(
                    onClick = { onOpenDetails(0) },
                    label = { Text("${sources.chapters.size} cap.", fontSize = 11.sp) },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = Color(0xFF212121),
                        labelColor = Color.White
                    ),
                    border = AssistChipDefaults.assistChipBorder(
                        enabled = true,
                        borderColor = Color(0xFF3F3F3F)
                    )
                )
            }
        }

        PortraitVideoSeekSection(
            playbackManager = playbackManager,
            player = player,
            videoUrl = item.sourceUrl,
            isPlaying = isPlaying,
            sponsorSegments = sponsorSegments,
            canPlayNext = related.isNotEmpty(),
            onPlayNext = onPlayNext
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                TextButton(onClick = { qualityMenuExpanded = true }, enabled = sources != null) {
                    Text(selectedVariant?.resolutionLabel ?: sources?.resolutionLabel ?: "Calidad", color = PlexohColors.ElectricCyan)
                }
                DropdownMenu(
                    expanded = qualityMenuExpanded,
                    onDismissRequest = { qualityMenuExpanded = false },
                    containerColor = Color(0xFF212121)
                ) {
                    val currentLabel = selectedVariant?.resolutionLabel ?: sources?.resolutionLabel
                    sources?.availableVariants.orEmpty().forEach { variant ->
                        val selected = selectedVariant?.height == variant.height ||
                            (selectedVariant == null && currentLabel == variant.resolutionLabel)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    variant.resolutionLabel,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) PlexohColors.ElectricCyan else Color.White
                                )
                            },
                            trailingIcon = if (selected) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, tint = PlexohColors.ElectricCyan) }
                            } else null,
                            onClick = {
                                onSelectVariant(variant)
                                qualityMenuExpanded = false
                            }
                        )
                    }
                    if ((sources?.availableVariants?.maxOfOrNull { it.height } ?: 0) <= 360) {
                        HorizontalDivider(color = Color(0xFF333333))
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (isEnrichingSources) "Buscando calidad HD..." else "Buscar calidad HD",
                                    color = PlexohColors.ElectricCyan
                                )
                            },
                            enabled = !isEnrichingSources,
                            leadingIcon = {
                                Icon(Icons.Rounded.Sync, contentDescription = null, tint = PlexohColors.ElectricCyan)
                            },
                            onClick = {
                                onEnrichSources()
                                qualityMenuExpanded = false
                            }
                        )
                    }
                }
            }
            if (sources != null) {
                Box {
                    TextButton(onClick = { audioMenuExpanded = true }) {
                        Icon(
                            Icons.Rounded.Translate,
                            contentDescription = "Idioma de audio",
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = activeAudioTrack?.displayName ?: "Audio",
                            color = PlexohColors.ElectricCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DropdownMenu(
                        expanded = audioMenuExpanded,
                        onDismissRequest = { audioMenuExpanded = false },
                        containerColor = Color(0xFF212121)
                    ) {
                        sources.availableAudioTracks.forEach { track ->
                            val selected = activeAudioTrack?.id == track.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        buildString {
                                            append(track.displayName)
                                            track.trackTypeLabel?.let { append(" ($it)") }
                                        },
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) PlexohColors.ElectricCyan else Color.White
                                    )
                                },
                                trailingIcon = if (selected) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, tint = PlexohColors.ElectricCyan) }
                                } else null,
                                onClick = {
                                    onSelectAudioTrack(track)
                                    audioMenuExpanded = false
                                }
                            )
                        }
                        if (sources.availableAudioTracks.size <= 1) {
                            if (sources.availableAudioTracks.isNotEmpty()) HorizontalDivider(color = Color(0xFF333333))
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (isEnrichingSources) "Buscando pistas de audio..." else "Buscar más pistas de audio",
                                        color = PlexohColors.ElectricCyan
                                    )
                                },
                                enabled = !isEnrichingSources,
                                leadingIcon = {
                                    Icon(Icons.Rounded.Sync, contentDescription = null, tint = PlexohColors.ElectricCyan)
                                },
                                onClick = {
                                    onEnrichSources()
                                    audioMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            }
            Box {
                TextButton(onClick = { speedMenuExpanded = true }) {
                    Text("${playbackSpeed}x", color = PlexohColors.ElectricCyan)
                }
                DropdownMenu(
                    expanded = speedMenuExpanded,
                    onDismissRequest = { speedMenuExpanded = false },
                    containerColor = Color(0xFF212121)
                ) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                        DropdownMenuItem(
                            text = { Text("${speed}x", color = Color.White) },
                            onClick = {
                                onSpeedChange(speed)
                                speedMenuExpanded = false
                            }
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = {
                    if ((sources?.subtitles?.size ?: 0) > 1 && subtitlesEnabled) {
                        subtitleMenuExpanded = true
                    } else {
                        onToggleSubtitles()
                    }
                }) {
                    Icon(
                        Icons.Rounded.ClosedCaption,
                        "Subtítulos",
                        tint = if (subtitlesEnabled) PlexohColors.ElectricCyan else Color.White
                    )
                }
                DropdownMenu(
                    expanded = subtitleMenuExpanded,
                    onDismissRequest = { subtitleMenuExpanded = false },
                    containerColor = Color(0xFF212121)
                ) {
                    DropdownMenuItem(
                        text = { Text("Desactivar subtítulos", color = Color.White) },
                        onClick = {
                            if (subtitlesEnabled) onToggleSubtitles()
                            subtitleMenuExpanded = false
                        }
                    )
                    sources?.subtitles.orEmpty().forEach { sub ->
                        val selected = subtitlesEnabled && activeSubtitleLanguage.equals(sub.languageTag, ignoreCase = true)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (sub.isAutoGenerated) "${sub.displayName} (auto)" else sub.displayName,
                                    color = if (selected) PlexohColors.ElectricCyan else Color.White
                                )
                            },
                            onClick = {
                                onSelectSubtitleLanguage(sub.languageTag)
                                subtitleMenuExpanded = false
                            }
                        )
                    }
                }
            }
            IconButton(onClick = onToggleMute) {
                Icon(
                    if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    if (isMuted) "Activar sonido" else "Silenciar",
                    tint = if (isMuted) PlexohColors.Warning else Color.White
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        enabled = !isPreparingCurrentDownload,
                        role = Role.Button,
                        onClick = { onDownload(item) },
                        onLongClick = { onOpenDownloadOptions(item) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isPreparingCurrentDownload) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = PlexohColors.ElectricCyan
                    )
                } else {
                    Icon(
                        Icons.Rounded.DownloadForOffline,
                        contentDescription = directQualityLabel?.let { "Descargar $it (mantén para opciones)" } ?: "Descargar",
                        tint = if (directQualityLabel != null) PlexohColors.ElectricCyan else Color.White
                    )
                }
            }
            IconButton(onClick = { onSave(item) }) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Agregar a playlist", tint = Color.White)
            }
            if (showLikes) {
                IconButton(onClick = { onOpenDetails(1) }) {
                    Icon(Icons.Rounded.ThumbUp, "Detalles y estadísticas", tint = Color.White)
                }
            }
            if (showComments) {
                IconButton(onClick = { onOpenDetails(2) }) {
                    Icon(Icons.Rounded.ChatBubbleOutline, "Comentarios y detalles", tint = Color.White)
                }
            }
            IconButton(onClick = { onOpenExternal(item.sourceUrl) }) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Abrir en YouTube", tint = Color.White)
            }
            if (isMusicContent) {
                FilledTonalButton(
                    onClick = onSwitchToHeadphonesMode,
                    modifier = Modifier.testTag("video_headphones_mode_button"),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = PlexohColors.ElectricCyan.copy(alpha = 0.16f),
                        contentColor = PlexohColors.ElectricCyan
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        Icons.Rounded.Headphones,
                        contentDescription = "Solo audio con auriculares",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Auriculares", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (allowPictureInPicture) {
                IconButton(onClick = onEnterPictureInPicture) {
                    Icon(Icons.Rounded.PictureInPictureAlt, "Picture-in-Picture", tint = Color.White)
                }
            }
            if (showShare) {
                IconButton(onClick = { onShare(item) }) {
                    Icon(Icons.Rounded.Share, "Compartir", tint = Color.White)
                }
            }
        }

        Text("Videos relacionados", color = PlexohColors.ElectricCyan, style = MaterialTheme.typography.titleSmall)
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(related, key = ShortVideoItem::sourceUrl) { relatedItem ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectRelated(relatedItem) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = relatedItem.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.width(128.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp))
                    )
                    Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(relatedItem.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(relatedItem.author, color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
                    }
                    val isPreparingRelated = relatedItem.sourceUrl in preparingDownloadUrls
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                enabled = !isPreparingRelated,
                                role = Role.Button,
                                onClick = { onDownload(relatedItem) },
                                onLongClick = { onOpenDownloadOptions(relatedItem) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isPreparingRelated) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = PlexohColors.ElectricCyan
                            )
                        } else {
                            Icon(
                                Icons.Rounded.DownloadForOffline,
                                contentDescription = directQualityLabel?.let { "Descargar $it (mantén para opciones)" } ?: "Descargar",
                                tint = if (directQualityLabel != null) PlexohColors.ElectricCyan else Color.White
                            )
                        }
                    }
                    IconButton(onClick = { onSave(relatedItem) }) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Agregar a playlist", tint = Color.White)
                    }
                }
            }
        }
    }
}

private fun formatDuration(durationSeconds: Long): String {
    val seconds = durationSeconds.coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

private fun formatViewCount(views: Long): String = when {
    views >= 1_000_000 -> "%.1f M".format(views / 1_000_000.0)
    views >= 1_000 -> "%.1f mil".format(views / 1_000.0)
    else -> views.toString()
}

private fun formatPlaybackTime(positionMillis: Long): String {
    val totalSeconds = (positionMillis.coerceAtLeast(0L) / 1000L).toInt()
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

private fun openYouTubeAction(
    context: android.content.Context,
    url: String,
    onError: (String) -> Unit
) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (error: android.content.ActivityNotFoundException) {
        onError("No hay una aplicación disponible para abrir YouTube: ${error.message}")
    }
}

private fun shareVideo(
    context: android.content.Context,
    item: ShortVideoItem,
    onError: (String) -> Unit
) {
    try {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.sourceUrl}")
        }
        context.startActivity(Intent.createChooser(shareIntent, "Compartir video"))
    } catch (error: android.content.ActivityNotFoundException) {
        onError("No se pudo abrir el menú para compartir: ${error.message}")
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ShortPageContent(
    item: ShortVideoItem,
    isCurrentPage: Boolean,
    isInPipMode: Boolean,
    exoPlayer: ExoPlayer,
    resolvedSources: ShortPlaybackSources?,
    activeVariant: YouTubeVideoVariant?,
    activeAudioTrack: YouTubeAudioTrack?,
    firstFrameRenderedForUrl: String?,
    videoAspectRatio: Float?,
    isResolving: Boolean,
    isEnrichingSources: Boolean,
    isPreparingDownload: Boolean = false,
    isBuffering: Boolean,
    playbackState: Int,
    playbackError: String?,
    isPaused: Boolean,
    isMuted: Boolean,
    subtitlesEnabled: Boolean,
    autoAdvanceShorts: Boolean,
    playbackSpeed: Float,
    isSpeedBoostActive: Boolean,
    isFollowingChannel: Boolean,
    playbackManager: YouTubeHubPlaybackManager,
    directQualityLabel: String?,
    gesturesEnabled: Boolean,
    showLikes: Boolean,
    showComments: Boolean,
    showShare: Boolean,
    allowPictureInPicture: Boolean,
    onEnterPictureInPicture: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSubtitles: () -> Unit,
    onToggleAutoAdvanceShorts: (Boolean) -> Unit,
    onToggleFollow: () -> Unit,
    onSelectVariant: (YouTubeVideoVariant) -> Unit,
    onSelectAudioTrack: (YouTubeAudioTrack) -> Unit,
    onEnrichSources: () -> Unit,
    onOpenOptions: () -> Unit,
    onCast: () -> Unit,
    onHoldSpeedChange: (Boolean) -> Unit,
    onSeekTo: (Long) -> Unit,
    onRetry: () -> Unit,
    onDownload: () -> Unit,
    onOpenDownloadOptions: () -> Unit,
    onSave: () -> Unit,
    onOpenDetails: (Int) -> Unit,
    onOpenExternal: (String) -> Unit,
    onShare: (ShortVideoItem) -> Unit
) {
    var audioMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    var qualityMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    val isFirstFrameReady = isCurrentPage &&
        resolvedSources != null &&
        firstFrameRenderedForUrl == item.sourceUrl
    val desiredResizeMode = if ((videoAspectRatio ?: 0.5625f) > 1.05f) {
        AspectRatioFrameLayout.RESIZE_MODE_FIT
    } else {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }
    val canCastCurrentShort = isCurrentPage &&
        resolvedSources != null &&
        !(activeVariant?.videoOnly ?: resolvedSources.videoOnly) &&
        (activeAudioTrack == null || activeAudioTrack.isOriginal)

    Box(modifier = Modifier.fillMaxSize()) {
        if (isCurrentPage && resolvedSources != null) {
            key(item.sourceUrl, exoPlayer) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(R.layout.view_plexoh_texture_player, null, false) as PlayerView).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            useController = false
                            setKeepContentOnPlayerReset(true)
                            player = exoPlayer
                            resizeMode = desiredResizeMode
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) view.player = exoPlayer
                        if (view.resizeMode != desiredResizeMode) view.resizeMode = desiredResizeMode
                    },
                    onRelease = { view ->
                        view.player = null
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = !isFirstFrameReady,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        PlayerGestureOverlay(
            modifier = Modifier.matchParentSize(),
            player = exoPlayer,
            enabled = gesturesEnabled,
            volumeGesturesEnabled = false,
            onTap = onTogglePause,
            onHoldSpeedChange = onHoldSpeedChange
        )

        if (isCurrentPage && isSpeedBoostActive && !isInPipMode) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 128.dp),
                shape = RoundedCornerShape(18.dp),
                color = Color.Black.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.55f))
            ) {
                Text(
                    text = "2.0x Velocidad >>",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = PlexohColors.ElectricCyan,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        val showLoadingSpinner = isCurrentPage && (
            (resolvedSources == null && isResolving) ||
                (resolvedSources != null && isBuffering && playbackState == Player.STATE_BUFFERING)
            )
        if (showLoadingSpinner) {
            CircularProgressIndicator(
                color = PlexohColors.ElectricCyan,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        if (isCurrentPage && playbackError != null && resolvedSources == null && !isResolving) {
            Card(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF181818).copy(alpha = 0.94f)),
                border = BorderStroke(1.dp, Color(0xFF333333)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = PlexohColors.Error)
                    Text(
                        text = playbackError,
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = PlexohColors.OnCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("Reintentar", color = PlexohColors.OnCyan)
                    }
                }
            }
        }

        if (isCurrentPage && isPaused && playbackError == null && !showLoadingSpinner) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = "Reproducir",
                tint = Color.White.copy(alpha = 0.65f),
                modifier = Modifier.align(Alignment.Center).size(76.dp)
            )
        }

        if (!isInPipMode) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 12.dp, top = 28.dp, bottom = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                            .clickable { onOpenDetails(1) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!item.authorAvatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = item.authorAvatarUrl,
                                    contentDescription = "Avatar de ${item.author}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(32.dp).clip(CircleShape)
                                )
                            } else {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = 0.18f),
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = item.author.removePrefix("@").take(1).uppercase(),
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "@${item.author.removePrefix("@")}",
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (resolvedSources?.uploaderUrl != null) {
                                Surface(
                                    onClick = onToggleFollow,
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isFollowingChannel) {
                                        Color.White.copy(alpha = 0.22f)
                                    } else {
                                        Color.White
                                    }
                                ) {
                                    Text(
                                        text = if (isFollowingChannel) "Seguido" else "Seguir",
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isFollowingChannel) Color.White else Color.Black,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val hashtagColor = PlexohColors.ElectricCyan
                        val styledTitle = remember(item.title, hashtagColor) {
                            buildAnnotatedString {
                                item.title.split(" ").forEachIndexed { idx, token ->
                                    if (idx > 0) append(' ')
                                    if (token.startsWith("#") && token.length > 1) {
                                        withStyle(SpanStyle(color = hashtagColor, fontWeight = FontWeight.SemiBold)) {
                                            append(token)
                                        }
                                    } else {
                                        append(token)
                                    }
                                }
                            }
                        }
                        Text(
                            text = styledTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.94f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val qualityBadge = activeVariant?.resolutionLabel ?: resolvedSources?.resolutionLabel
                        val speedBadge = if (playbackSpeed != 1f) "${playbackSpeed}x" else null
                        val viewsBadge = (resolvedSources?.viewCount ?: item.viewCount)?.let {
                            "${formatViewCount(it)} vistas"
                        }
                        if (qualityBadge != null || viewsBadge != null || speedBadge != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = listOfNotNull(qualityBadge, speedBadge, viewsBadge).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFCCCCCC)
                            )
                        }
                        if (resolvedSources != null) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (resolvedSources.availableVariants.isNotEmpty()) {
                                    Box {
                                        Surface(
                                            onClick = { qualityMenuExpanded = true },
                                            shape = RoundedCornerShape(14.dp),
                                            color = Color.Black.copy(alpha = 0.55f),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.HighQuality,
                                                    contentDescription = "Calidad",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = activeVariant?.resolutionLabel ?: resolvedSources.resolutionLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.White,
                                                    maxLines = 1
                                                )
                                                Icon(
                                                    Icons.Rounded.ArrowDropDown,
                                                    contentDescription = null,
                                                    tint = Color.White.copy(alpha = 0.8f),
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = qualityMenuExpanded,
                                            onDismissRequest = { qualityMenuExpanded = false },
                                            containerColor = Color(0xFF212121)
                                        ) {
                                            val currentLabel = activeVariant?.resolutionLabel ?: resolvedSources.resolutionLabel
                                            resolvedSources.availableVariants.forEach { variant ->
                                                val selected = activeVariant?.height == variant.height ||
                                                    (activeVariant == null && currentLabel == variant.resolutionLabel)
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            variant.resolutionLabel,
                                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                            color = if (selected) PlexohColors.ElectricCyan else Color.White
                                                        )
                                                    },
                                                    trailingIcon = if (selected) {
                                                        { Icon(Icons.Rounded.Check, contentDescription = null, tint = PlexohColors.ElectricCyan) }
                                                    } else null,
                                                    onClick = {
                                                        onSelectVariant(variant)
                                                        qualityMenuExpanded = false
                                                    }
                                                )
                                            }
                                            if ((resolvedSources.availableVariants.maxOfOrNull { it.height } ?: 0) <= 360) {
                                                HorizontalDivider(color = Color(0xFF333333))
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            if (isEnrichingSources) "Buscando HD..." else "Buscar calidad HD",
                                                            color = PlexohColors.ElectricCyan
                                                        )
                                                    },
                                                    enabled = !isEnrichingSources,
                                                    leadingIcon = {
                                                        Icon(Icons.Rounded.Sync, contentDescription = null, tint = PlexohColors.ElectricCyan)
                                                    },
                                                    onClick = {
                                                        onEnrichSources()
                                                        qualityMenuExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                Box {
                                    Surface(
                                        onClick = { audioMenuExpanded = true },
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color.Black.copy(alpha = 0.55f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (resolvedSources.availableAudioTracks.size > 1) {
                                                PlexohColors.ElectricCyan.copy(alpha = 0.55f)
                                            } else {
                                                Color.White.copy(alpha = 0.22f)
                                            }
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Translate,
                                                contentDescription = "Idioma de audio",
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Audio: ${activeAudioTrack?.displayName ?: "Original"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Icon(
                                                Icons.Rounded.ArrowDropDown,
                                                contentDescription = null,
                                                tint = Color.White.copy(alpha = 0.8f),
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = audioMenuExpanded,
                                        onDismissRequest = { audioMenuExpanded = false },
                                        containerColor = Color(0xFF212121)
                                    ) {
                                        resolvedSources.availableAudioTracks.forEach { track ->
                                            val selected = activeAudioTrack?.id == track.id
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        buildString {
                                                            append(track.displayName)
                                                            track.trackTypeLabel?.let { append(" ($it)") }
                                                        },
                                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (selected) PlexohColors.ElectricCyan else Color.White
                                                    )
                                                },
                                                trailingIcon = if (selected) {
                                                    { Icon(Icons.Rounded.Check, contentDescription = null, tint = PlexohColors.ElectricCyan) }
                                                } else null,
                                                onClick = {
                                                    onSelectAudioTrack(track)
                                                    audioMenuExpanded = false
                                                }
                                            )
                                        }
                                        if (resolvedSources.availableAudioTracks.size <= 1) {
                                            if (resolvedSources.availableAudioTracks.isNotEmpty()) HorizontalDivider(color = Color(0xFF333333))
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        if (isEnrichingSources) "Buscando pistas..." else "Buscar más pistas de audio",
                                                        color = PlexohColors.ElectricCyan
                                                    )
                                                },
                                                enabled = !isEnrichingSources,
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.Sync, contentDescription = null, tint = PlexohColors.ElectricCyan)
                                                },
                                                onClick = {
                                                    onEnrichSources()
                                                    audioMenuExpanded = false
                                                }
                                            )
                                        }
                                        HorizontalDivider(color = Color(0xFF333333))
                                        DropdownMenuItem(
                                            text = { Text("Todas las opciones", color = Color.White) },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.Tune, contentDescription = null, tint = Color.White)
                                            },
                                            onClick = {
                                                audioMenuExpanded = false
                                                onOpenOptions()
                                            }
                                        )
                                    }
                                }

                                Surface(
                                    onClick = { onToggleAutoAdvanceShorts(!autoAdvanceShorts) },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (autoAdvanceShorts) {
                                        Color(0xFFAEEA00).copy(alpha = 0.25f)
                                    } else {
                                        Color.Black.copy(alpha = 0.55f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (autoAdvanceShorts) {
                                            Color(0xFFAEEA00).copy(alpha = 0.8f)
                                        } else {
                                            Color.White.copy(alpha = 0.22f)
                                        }
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            if (autoAdvanceShorts) Icons.Rounded.SkipNext else Icons.Rounded.RepeatOne,
                                            contentDescription = "Modo al terminar Short",
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (autoAdvanceShorts) "Auto-sig." else "Bucle",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ShortActionButton(
                            icon = Icons.Rounded.Tune,
                            label = "Opciones",
                            onClick = onOpenOptions,
                            highlighted = (resolvedSources?.availableAudioTracks?.size ?: 0) > 1
                        )
                        ShortActionButton(
                            icon = Icons.Rounded.Cast,
                            label = "TV",
                            onClick = onCast,
                            enabled = canCastCurrentShort
                        )
                        if (allowPictureInPicture) {
                            ShortActionButton(
                                icon = Icons.Rounded.PictureInPictureAlt,
                                label = "PiP",
                                onClick = onEnterPictureInPicture
                            )
                        }
                        ShortActionButton(
                            icon = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            label = if (isMuted) "Mudo" else "Sonido",
                            onClick = onToggleMute,
                            highlighted = isMuted
                        )
                        ShortActionButton(
                            icon = Icons.Rounded.ClosedCaption,
                            label = "CC",
                            onClick = onToggleSubtitles,
                            highlighted = subtitlesEnabled
                        )
                        ShortActionButton(icon = Icons.Rounded.BookmarkAdd, label = "Guardar", onClick = onSave)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ShortActionButton(
                                icon = Icons.Rounded.Download,
                                label = if (isPreparingDownload) "Prep..." else "Turbo",
                                onClick = onDownload,
                                onLongClick = onOpenDownloadOptions,
                                iconTintOverride = Color(0xFF3EA6FF),
                                enabled = !isPreparingDownload
                            )
                            Text(
                                text = directQualityLabel?.let { "($it)" } ?: "(Calidad)",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (showLikes) {
                            ShortActionButton(
                                icon = Icons.Rounded.ThumbUp,
                                label = "Me gusta",
                                onClick = { onOpenExternal(item.sourceUrl) }
                            )
                        }
                        if (showComments) {
                            ShortActionButton(
                                icon = Icons.Rounded.ChatBubbleOutline,
                                label = "Comentarios",
                                onClick = { onOpenDetails(2) }
                            )
                        }
                        if (showShare) {
                            ShortActionButton(
                                icon = Icons.Rounded.Share,
                                label = "Compartir",
                                onClick = { onShare(item) }
                            )
                        }
                    }
                }

                if (isCurrentPage) {
                    ShortPageProgressRow(
                        playbackManager = playbackManager,
                        onSeekTo = onSeekTo
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerGestureOverlay(
    modifier: Modifier,
    player: Player,
    enabled: Boolean,
    volumeGesturesEnabled: Boolean = true,
    onTap: (() -> Unit)? = null,
    onHoldSpeedChange: ((Boolean) -> Unit)? = null
) {
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
    }
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHoldSpeedChange by rememberUpdatedState(onHoldSpeedChange)
    val hasHoldSpeed = onHoldSpeedChange != null
    var seekHudSide by remember { mutableStateOf<Int?>(null) }
    var seekHudCounter by remember { mutableIntStateOf(0) }

    LaunchedEffect(seekHudCounter) {
        if (seekHudCounter > 0) {
            delay(650L)
            seekHudSide = null
        }
    }

    val gestureModifier = if (enabled) {
        Modifier
            .pointerInput(player, hasHoldSpeed) {
                var pressActive = false
                var longPressTriggered = false
                detectTapGestures(
                    onPress = {
                        pressActive = true
                        longPressTriggered = false
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressActive = false
                            if (longPressTriggered) {
                                longPressTriggered = false
                                currentOnHoldSpeedChange?.invoke(false)
                            }
                        }
                    },
                    onLongPress = {
                        if (pressActive && hasHoldSpeed) {
                            longPressTriggered = true
                            currentOnHoldSpeedChange?.invoke(true)
                        }
                    },
                    onTap = { currentOnTap?.invoke() },
                    onDoubleTap = { offset ->
                        val isRewind = offset.x < size.width / 2f
                        val delta = if (isRewind) -10_000L else 10_000L
                        val duration = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                        player.seekTo((player.currentPosition + delta).coerceIn(0L, duration))
                        seekHudSide = if (isRewind) -1 else 1
                        seekHudCounter++
                    }
                )
            }
            .then(
                if (volumeGesturesEnabled) {
                    Modifier.pointerInput(player, audioManager) {
                        var dragStartX = 0f
                        detectDragGestures(
                            onDragStart = { dragStartX = it.x },
                            onDrag = { change, dragAmount ->
                                if (dragStartX >= size.width / 2f) {
                                    val height = size.height.coerceAtLeast(1).toFloat()
                                    val adjustment = (-dragAmount.y / height).coerceIn(-0.15f, 0.15f)
                                    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                    val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                    val nextVolume = (currentVolume + (adjustment * maxVolume).toInt())
                                        .coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVolume, 0)
                                    change.consume()
                                }
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
    } else {
        Modifier
    }

    Box(modifier = modifier.then(gestureModifier)) {
        AnimatedVisibility(
            visible = seekHudSide == -1,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 32.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                    Text("-10s", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        AnimatedVisibility(
            visible = seekHudSide == 1,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 32.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(28.dp))
                    Text("+10s", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    iconTintOverride: Color? = null,
    enabled: Boolean = true
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(
                    if (highlighted) {
                        Color(0xFFAEEA00).copy(alpha = 0.90f)
                    } else {
                        Color.White.copy(alpha = if (enabled) 0.15f else 0.06f)
                    }
                )
                .combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = onLongClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = iconTintOverride ?: if (highlighted) Color(0xFF08141A) else Color.White.copy(alpha = if (enabled) 1f else 0.4f),
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = if (enabled) 1f else 0.45f),
            fontSize = 11.sp
        )
    }
}

@Composable
private fun ShortsPlaylistDialog(playlistNames: List<String>, onDismiss: () -> Unit, onSelectPlaylist: (String) -> Unit) {
    var createMode by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text("Guardar en Playlist", color = PlexohColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!createMode) {
                    (listOf("Playlist (YouTube Hub)", "Playlist (Music Hub)") + playlistNames)
                        .distinct()
                        .forEach { name ->
                            TextButton(onClick = { onSelectPlaylist(name) }, modifier = Modifier.fillMaxWidth()) {
                                Text(name, color = PlexohColors.TextPrimary)
                            }
                        }
                    TextButton(onClick = { createMode = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("+ Crear playlist", color = PlexohColors.ElectricCyan)
                    }
                } else {
                    OutlinedTextField(
                        value = playlistName,
                        onValueChange = { playlistName = it },
                        singleLine = true,
                        label = { Text("Nombre de la playlist") }
                    )
                    Button(
                        onClick = { onSelectPlaylist(playlistName.trim()) },
                        enabled = playlistName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Guardar")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar", color = PlexohColors.TextSecondary) } }
    )
}

@Composable
private fun YouTubeHubDownloadDialog(
    item: ShortVideoItem,
    resolvedSources: ShortPlaybackSources?,
    isLoadingFormats: Boolean,
    activeAudioTrack: YouTubeAudioTrack?,
    defaultQuality: YouTubeHubQuality,
    onSelectAudioTrack: (YouTubeAudioTrack) -> Unit,
    onEnrichSources: () -> Unit,
    onDismiss: () -> Unit,
    onDownload: (MediaFormatOption) -> Unit
) {
    var category by remember(item.sourceUrl) { mutableStateOf(MediaCategory.VIDEO) }
    var audioFormat by remember(item.sourceUrl) { mutableStateOf(AudioQualityFormat.MP3) }

    val availableVariants = remember(resolvedSources) {
        resolvedSources?.availableVariants
            .orEmpty()
            .filter { it.height > 0 }
            .distinctBy { it.height }
            .sortedByDescending { it.height }
    }
    var selectedHeight by remember(item.sourceUrl, defaultQuality) {
        mutableStateOf<Int?>(defaultQuality.height)
    }
    LaunchedEffect(availableVariants) {
        val chosen = selectedHeight
        if (availableVariants.isNotEmpty() && chosen != null && availableVariants.none { it.height == chosen }) {
            selectedHeight = availableVariants.firstOrNull { it.height <= chosen }?.height
                ?: availableVariants.first().height
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text("Descargar video", color = PlexohColors.TextPrimary) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(item.title, color = PlexohColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = category == MediaCategory.VIDEO,
                        onClick = { category = MediaCategory.VIDEO },
                        label = { Text("Video MP4") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyan,
                            selectedLabelColor = PlexohColors.OnCyan,
                            containerColor = Color(0xFF212121),
                            labelColor = Color.White
                        )
                    )
                    FilterChip(
                        selected = category == MediaCategory.AUDIO,
                        onClick = { category = MediaCategory.AUDIO },
                        label = { Text("Audio") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyan,
                            selectedLabelColor = PlexohColors.OnCyan,
                            containerColor = Color(0xFF212121),
                            labelColor = Color.White
                        )
                    )
                }
                if (isLoadingFormats) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = PlexohColors.ElectricCyan
                        )
                        Text(
                            text = if (resolvedSources == null) {
                                "Extrayendo calidades y formatos disponibles..."
                            } else {
                                "Buscando más calidades y pistas..."
                            },
                            color = PlexohColors.ElectricCyan,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                if (category == MediaCategory.VIDEO) {
                    Text(
                        text = if (availableVariants.isNotEmpty()) "Calidades disponibles" else "Calidad",
                        color = PlexohColors.TextSecondary,
                        style = MaterialTheme.typography.labelMedium
                    )
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedHeight = null },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedHeight == null,
                                onClick = { selectedHeight = null },
                                colors = RadioButtonDefaults.colors(selectedColor = PlexohColors.ElectricCyan)
                            )
                            Text(
                                text = availableVariants.firstOrNull()?.let {
                                    "Automática (mejor: ${it.resolutionLabel})"
                                } ?: "Automática (mejor)",
                                color = PlexohColors.TextPrimary
                            )
                        }
                        if (availableVariants.isNotEmpty()) {
                            availableVariants.forEach { variant ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedHeight = variant.height },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selectedHeight == variant.height,
                                        onClick = { selectedHeight = variant.height },
                                        colors = RadioButtonDefaults.colors(selectedColor = PlexohColors.ElectricCyan)
                                    )
                                    Text(
                                        text = buildString {
                                            append(variant.resolutionLabel)
                                            append(" · MP4")
                                            if (variant.videoOnly) append(" (HD)")
                                        },
                                        color = PlexohColors.TextPrimary
                                    )
                                }
                            }
                            if ((availableVariants.maxOfOrNull { it.height } ?: 0) <= 360 && !isLoadingFormats) {
                                TextButton(onClick = onEnrichSources) {
                                    Text("Buscar más calidades HD", color = PlexohColors.ElectricCyan)
                                }
                            }
                        } else {
                            YouTubeHubQuality.entries
                                .filter { it != YouTubeHubQuality.AUTO }
                                .forEach { option ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selectedHeight = option.height },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = selectedHeight == option.height,
                                            onClick = { selectedHeight = option.height },
                                            colors = RadioButtonDefaults.colors(selectedColor = PlexohColors.ElectricCyan)
                                        )
                                        Text(
                                            text = option.label,
                                            color = PlexohColors.TextPrimary
                                        )
                                    }
                                }
                        }
                    }
                    val audioTracks = resolvedSources?.availableAudioTracks.orEmpty()
                    if (audioTracks.size > 1) {
                        Text(
                            text = "Pista de audio",
                            color = PlexohColors.TextSecondary,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            audioTracks.forEach { track ->
                                val selected = activeAudioTrack?.id == track.id
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectAudioTrack(track) },
                                    label = { Text(track.displayName, maxLines = 1) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PlexohColors.ElectricCyan,
                                        selectedLabelColor = PlexohColors.OnCyan,
                                        containerColor = Color(0xFF212121),
                                        labelColor = Color.White
                                    )
                                )
                            }
                        }
                    }
                } else {
                    Text("Formato de audio", color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(AudioQualityFormat.MP3, AudioQualityFormat.M4A).forEach { option ->
                            FilterChip(
                                selected = audioFormat == option,
                                onClick = { audioFormat = option },
                                label = { Text("${option.label} (${option.bitrateHint})") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = PlexohColors.ElectricCyan,
                                    selectedLabelColor = PlexohColors.OnCyan,
                                    containerColor = Color(0xFF212121),
                                    labelColor = Color.White
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val format = if (category == MediaCategory.VIDEO) {
                        val height = selectedHeight ?: availableVariants.firstOrNull()?.height ?: 4320
                        val label = selectedHeight?.let { "${it}p" }
                            ?: availableVariants.firstOrNull()?.resolutionLabel
                            ?: "Mejor disponible"
                        MediaFormatOption(
                            id = "youtube_hub_video_${height}p",
                            label = "$label MP4",
                            extension = "mp4",
                            category = MediaCategory.VIDEO,
                            resolution = "${height}p",
                            estimatedSizeBytes = 0L,
                            estimatedSizeLabel = label,
                            requiresMuxing = true
                        )
                    } else {
                        MediaFormatOption(
                            id = "youtube_hub_audio_${audioFormat.extension}",
                            label = audioFormat.label,
                            extension = audioFormat.extension,
                            category = MediaCategory.AUDIO,
                            resolution = audioFormat.bitrateHint,
                            estimatedSizeBytes = 0L,
                            estimatedSizeLabel = "Tamaño variable",
                            requiresMuxing = true
                        )
                    }
                    onDownload(format)
                },
                colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
            ) {
                Text("Encolar descarga", color = PlexohColors.OnCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar", color = PlexohColors.TextSecondary) }
        }
    )
}

@Composable
private fun FullscreenVideoSeekSection(
    modifier: Modifier = Modifier,
    playbackManager: YouTubeHubPlaybackManager,
    player: ExoPlayer,
    videoUrl: String,
    hasSources: Boolean,
    activeAudioName: String?,
    playbackSpeed: Float,
    onOpenOptions: () -> Unit
) {
    val progressTriple by remember(playbackManager) {
        playbackManager.state
            .map { Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = playbackManager.state.value.let {
            Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis)
        }
    )
    val (positionMs, durationMs, bufferedMs) = progressTriple
    var isUserSeeking by remember(videoUrl) { mutableStateOf(false) }
    var pendingSeek by remember(videoUrl) { mutableFloatStateOf(0f) }
    val seekValue = if (isUserSeeking) {
        pendingSeek
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (durationMs > 0L) {
        (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(modifier = modifier) {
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
                    color = Color.White.copy(alpha = 0.24f),
                    cornerRadius = radius
                )
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.62f),
                        size = Size(width = size.width * bufferedFraction, height = size.height),
                        cornerRadius = radius
                    )
                }
            }
            Slider(
                value = seekValue.coerceIn(0f, 1f),
                onValueChange = {
                    pendingSeek = it
                    isUserSeeking = true
                },
                onValueChangeFinished = {
                    player.seekTo((pendingSeek * durationMs).toLong())
                    isUserSeeking = false
                },
                enabled = durationMs > 0L,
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
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${formatPlaybackTime(positionMs)} / ${formatPlaybackTime(durationMs)}",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasSources) {
                    TextButton(onClick = onOpenOptions) {
                        Icon(Icons.Rounded.Translate, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(activeAudioName ?: "Audio", color = PlexohColors.ElectricCyan)
                    }
                }
                TextButton(onClick = onOpenOptions) {
                    Text("${playbackSpeed}x", color = PlexohColors.ElectricCyan)
                }
            }
        }
    }
}

@Composable
private fun PortraitVideoSeekSection(
    playbackManager: YouTubeHubPlaybackManager,
    player: ExoPlayer,
    videoUrl: String,
    isPlaying: Boolean,
    sponsorSegments: List<SponsorSegment>,
    canPlayNext: Boolean,
    onPlayNext: () -> Unit
) {
    val progressTriple by remember(playbackManager) {
        playbackManager.state
            .map { Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = playbackManager.state.value.let {
            Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis)
        }
    )
    val (positionMs, durationMs, bufferedMs) = progressTriple
    var isUserSeeking by remember(videoUrl) { mutableStateOf(false) }
    var pendingSeek by remember(videoUrl) { mutableFloatStateOf(0f) }
    val seekValue = if (isUserSeeking) {
        pendingSeek
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (durationMs > 0L) {
        (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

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
                color = Color.White.copy(alpha = 0.22f),
                cornerRadius = radius
            )
            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.62f),
                    size = Size(width = size.width * bufferedFraction, height = size.height),
                    cornerRadius = radius
                )
            }
        }
        Slider(
            value = seekValue.coerceIn(0f, 1f),
            onValueChange = {
                pendingSeek = it
                isUserSeeking = true
            },
            onValueChangeFinished = {
                player.seekTo((pendingSeek * durationMs).toLong())
                isUserSeeking = false
            },
            enabled = durationMs > 0L,
            colors = SliderDefaults.colors(
                thumbColor = PlexohColors.ElectricCyan,
                activeTrackColor = PlexohColors.ElectricCyan,
                inactiveTrackColor = Color.Transparent,
                disabledInactiveTrackColor = Color.Transparent
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
    if (durationMs > 0L && sponsorSegments.isNotEmpty()) {
        val sponsorMarkerColor = PlexohColors.Success
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .padding(horizontal = 8.dp)
        ) {
            drawRect(color = Color.White.copy(alpha = 0.14f))
            sponsorSegments.forEach { seg ->
                val startFraction = (seg.startMillis.toFloat() / durationMs).coerceIn(0f, 1f)
                val endFraction = (seg.endMillis.toFloat() / durationMs).coerceIn(startFraction, 1f)
                val width = ((endFraction - startFraction) * size.width).coerceAtLeast(3.dp.toPx())
                drawRect(
                    color = sponsorMarkerColor,
                    topLeft = Offset(startFraction * size.width, 0f),
                    size = Size(width, size.height)
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(formatPlaybackTime(positionMs), color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) }) {
                Icon(Icons.Rounded.Replay10, "Retroceder 10 segundos", tint = Color.White)
            }
            IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) {
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    "Reproducir o pausar",
                    tint = PlexohColors.ElectricCyan
                )
            }
            IconButton(onClick = {
                val end = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                player.seekTo((player.currentPosition + 10_000L).coerceAtMost(end))
            }) {
                Icon(Icons.Rounded.Forward10, "Avanzar 10 segundos", tint = Color.White)
            }
            IconButton(onClick = onPlayNext, enabled = canPlayNext) {
                Icon(Icons.Rounded.SkipNext, "Siguiente video", tint = Color.White)
            }
        }
        Text(formatPlaybackTime(durationMs), color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ShortPageProgressRow(
    playbackManager: YouTubeHubPlaybackManager,
    onSeekTo: (Long) -> Unit
) {
    val progressTriple by remember(playbackManager) {
        playbackManager.state
            .map { Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = playbackManager.state.value.let {
            Triple(it.positionMillis, it.durationMillis, it.bufferedPositionMillis)
        }
    )
    val (positionMs, durationMs, bufferedMs) = progressTriple
    if (durationMs <= 0L) return

    Spacer(Modifier.height(8.dp))
    val progress = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "${formatPlaybackTime(positionMs)} / ${formatPlaybackTime(durationMs)}",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.End).padding(bottom = 2.dp)
        )
        Box(
            modifier = Modifier.fillMaxWidth().height(20.dp),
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
                    color = Color.White.copy(alpha = 0.24f),
                    cornerRadius = radius
                )
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.64f),
                        size = Size(width = size.width * bufferedFraction, height = size.height),
                        cornerRadius = radius
                    )
                }
            }
            Slider(
                value = progress,
                onValueChange = { fraction -> onSeekTo((fraction * durationMs).toLong()) },
                colors = SliderDefaults.colors(
                    thumbColor = PlexohColors.ElectricCyan,
                    activeTrackColor = PlexohColors.ElectricCyan,
                    inactiveTrackColor = Color.Transparent,
                    disabledInactiveTrackColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth().height(20.dp)
            )
        }
    }
}

@Composable
private fun YouTubeHubNavigationDrawerSheet(
    activeSection: YouTubeHubDrawerSection,
    followedCount: Int,
    savedCount: Int,
    historyCount: Int,
    onSelectSection: (YouTubeHubDrawerSection) -> Unit,
    onOpenSettings: () -> Unit,
    onExitHub: () -> Unit
) {
    ModalDrawerSheet(
        drawerContainerColor = Color(0xEE121212),
        drawerContentColor = Color.White,
        modifier = Modifier.widthIn(max = 300.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFAEEA00),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFF08141A),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "YouTube Hub",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Menú principal",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFAAAAAA)
                    )
                }
                IconButton(onClick = onExitHub) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Salir de YouTube Hub",
                        tint = Color(0xFFAAAAAA)
                    )
                }
            }

            HorizontalDivider(
                color = Color(0xFF282828),
                modifier = Modifier.padding(vertical = 8.dp)
            )

            val drawerItemColors = NavigationDrawerItemDefaults.colors(
                selectedContainerColor = Color(0xFFAEEA00),
                selectedIconColor = Color(0xFF08141A),
                selectedTextColor = Color(0xFF08141A),
                selectedBadgeColor = Color(0xFF08141A),
                unselectedContainerColor = Color.Transparent,
                unselectedIconColor = Color(0xFFAAAAAA),
                unselectedTextColor = Color.White,
                unselectedBadgeColor = Color(0xFFAAAAAA)
            )

            NavigationDrawerItem(
                label = { Text("Videos", fontWeight = FontWeight.Medium) },
                selected = activeSection == YouTubeHubDrawerSection.VIDEOS,
                onClick = { onSelectSection(YouTubeHubDrawerSection.VIDEOS) },
                icon = { Icon(Icons.Rounded.VideoLibrary, contentDescription = null) },
                colors = drawerItemColors
            )
            NavigationDrawerItem(
                label = { Text("Shorts", fontWeight = FontWeight.Medium) },
                selected = activeSection == YouTubeHubDrawerSection.SHORTS,
                onClick = { onSelectSection(YouTubeHubDrawerSection.SHORTS) },
                icon = { Icon(Icons.Rounded.PlayCircle, contentDescription = null) },
                colors = drawerItemColors
            )
            NavigationDrawerItem(
                label = { Text("Canales", fontWeight = FontWeight.Medium) },
                selected = activeSection == YouTubeHubDrawerSection.CHANNELS,
                onClick = { onSelectSection(YouTubeHubDrawerSection.CHANNELS) },
                icon = { Icon(Icons.Rounded.Subscriptions, contentDescription = null) },
                badge = if (followedCount > 0) {
                    { Text(followedCount.toString(), style = MaterialTheme.typography.labelSmall) }
                } else null,
                colors = drawerItemColors
            )
            NavigationDrawerItem(
                label = { Text("Guardados", fontWeight = FontWeight.Medium) },
                selected = activeSection == YouTubeHubDrawerSection.SAVED,
                onClick = { onSelectSection(YouTubeHubDrawerSection.SAVED) },
                icon = { Icon(Icons.Rounded.Bookmark, contentDescription = null) },
                badge = if (savedCount > 0) {
                    { Text(savedCount.toString(), style = MaterialTheme.typography.labelSmall) }
                } else null,
                colors = drawerItemColors
            )
            NavigationDrawerItem(
                label = { Text("Historial", fontWeight = FontWeight.Medium) },
                selected = activeSection == YouTubeHubDrawerSection.HISTORY,
                onClick = { onSelectSection(YouTubeHubDrawerSection.HISTORY) },
                icon = { Icon(Icons.Rounded.History, contentDescription = null) },
                badge = if (historyCount > 0) {
                    { Text(historyCount.toString(), style = MaterialTheme.typography.labelSmall) }
                } else null,
                colors = drawerItemColors
            )

            Spacer(modifier = Modifier.weight(1f))
            HorizontalDivider(
                color = Color(0xFF282828),
                modifier = Modifier.padding(vertical = 8.dp)
            )

            NavigationDrawerItem(
                label = { Text("Configuración", fontWeight = FontWeight.Medium) },
                selected = false,
                onClick = onOpenSettings,
                icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                colors = drawerItemColors
            )
        }
    }
}

@Composable
private fun YouTubeHubChannelsSectionView(
    channels: List<FollowedYouTubeChannel>,
    hasMiniPlayer: Boolean,
    onSelectChannel: (FollowedYouTubeChannel) -> Unit,
    onUnfollow: (FollowedYouTubeChannel) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0F0F0F)),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (hasMiniPlayer) 96.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "channels_header") {
            Text(
                text = "Canales seguidos (${channels.size})",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
        if (channels.isEmpty()) {
            item(key = "channels_empty") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                    border = BorderStroke(1.dp, Color(0xFF282828)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Aún no sigues ningún canal. Toca Seguir en cualquier Video o Short para añadirlo aquí.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFAAAAAA),
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            itemsIndexed(channels, key = { idx, ch -> "${ch.url}_$idx" }) { _, channel ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                    border = BorderStroke(1.dp, Color(0xFF282828)),
                    onClick = { onSelectChannel(channel) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (!channel.avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = channel.avatarUrl,
                                contentDescription = channel.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(CircleShape)
                            )
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFFAEEA00).copy(alpha = 0.25f),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = channel.name.take(1).uppercase(),
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = channel.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Ver videos del canal",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFAAAAAA)
                            )
                        }
                        IconButton(onClick = { onUnfollow(channel) }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dejar de seguir", tint = Color(0xFFAAAAAA))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeHubSavedSectionView(
    items: List<WatchLaterEntity>,
    hasMiniPlayer: Boolean,
    onPlayItem: (Int) -> Unit,
    onDeleteItem: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0F0F0F)),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (hasMiniPlayer) 96.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "saved_header") {
            Text(
                text = "Guardados en YouTube Hub (${items.size})",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
        if (items.isEmpty()) {
            item(key = "saved_empty") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                    border = BorderStroke(1.dp, Color(0xFF282828)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No tienes videos guardados todavía. Usa Guardar o la playlist en Videos y Shorts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFAAAAAA),
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            itemsIndexed(items, key = { idx, entry -> "${entry.id}_$idx" }) { index, entry ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                    border = BorderStroke(1.dp, Color(0xFF282828)),
                    onClick = { onPlayItem(index) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF212121),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.PlayArrow,
                                    contentDescription = "Reproducir",
                                    tint = PlexohColors.ElectricCyan
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOfNotNull(
                                    entry.playlistName.takeIf { it.isNotBlank() },
                                    entry.resolution?.takeIf { it.isNotBlank() }
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFAAAAAA),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { onDeleteItem(entry.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Eliminar", tint = Color(0xFFAAAAAA))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeHubHistorySectionView(
    history: List<YouTubeHistoryEntity>,
    hasMiniPlayer: Boolean,
    onPlayEntry: (YouTubeHistoryEntity) -> Unit,
    onClearHistory: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0F0F0F)),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (hasMiniPlayer) 96.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "history_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Historial (${history.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                if (history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) {
                        Text("Limpiar todo", color = PlexohColors.ElectricCyan)
                    }
                }
            }
        }
        if (history.isEmpty()) {
            item(key = "history_empty") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                    border = BorderStroke(1.dp, Color(0xFF282828)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tu historial de YouTube Hub está vacío.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFAAAAAA),
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            itemsIndexed(history, key = { idx, entry -> "${entry.sourceUrl}_$idx" }) { _, entry ->
                val durationMs = (entry.durationSeconds * 1000L).coerceAtLeast(1L)
                val progress = if (entry.durationSeconds > 0L) {
                    (entry.positionMillis.toFloat() / durationMs).coerceIn(0f, 1f)
                } else 0f
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF181818)),
                    border = BorderStroke(1.dp, Color(0xFF282828)),
                    onClick = { onPlayEntry(entry) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(110.dp)
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black)
                        ) {
                            AsyncImage(
                                model = entry.thumbnailUrl,
                                contentDescription = entry.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (progress > 0.02f) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                                    color = PlexohColors.ElectricCyan,
                                    trackColor = Color.Black.copy(alpha = 0.6f)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = entry.author,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFAAAAAA),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
