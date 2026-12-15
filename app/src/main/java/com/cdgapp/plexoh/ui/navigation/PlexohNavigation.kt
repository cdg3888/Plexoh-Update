package com.cdgapp.plexoh.ui.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cdgapp.plexoh.capture.CaptureModeService
import com.cdgapp.plexoh.capture.CaptureQueueRepository
import com.cdgapp.plexoh.data.engines.LibraryUpdateManager
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettings
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettingsStore
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.ScreencastProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.BiometricLockMode
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.security.BiometricAuthHelper
import com.cdgapp.plexoh.ui.components.FirstRunSetupDialog
import com.cdgapp.plexoh.ui.components.CastPickerSheet
import com.cdgapp.plexoh.ui.components.FullMusicPlayerSheet
import com.cdgapp.plexoh.ui.components.LibraryUpdatesPromptDialog
import com.cdgapp.plexoh.ui.components.MusicMiniPlayerBar
import com.cdgapp.plexoh.ui.components.PlexohVideoPlayerOverlay
import com.cdgapp.plexoh.ui.components.YouTubeHubMiniBar
import com.cdgapp.plexoh.ui.screens.browser.BrowserScreen
import com.cdgapp.plexoh.ui.screens.bulk.BulkDownloadScreen
import com.cdgapp.plexoh.ui.screens.capture.CaptureQueueScreen
import com.cdgapp.plexoh.ui.screens.home.HomeScreen
import com.cdgapp.plexoh.ui.screens.library.BiometricLockGate
import com.cdgapp.plexoh.ui.screens.library.LibraryFilterTab
import com.cdgapp.plexoh.ui.screens.library.LibraryScreen
import com.cdgapp.plexoh.ui.screens.settings.SettingsScreen
import com.cdgapp.plexoh.ui.screens.shield.ShieldAndEnginesScreen
import com.cdgapp.plexoh.ui.screens.shorts.ShortsScreen
import com.cdgapp.plexoh.ui.screens.sniffer.SnifferScreen
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import com.cdgapp.plexoh.ui.state.PlexohActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohColors
import com.cdgapp.plexoh.ui.theme.PlexohTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@HiltViewModel
class AppShellViewModel @Inject constructor(
    val preferences: PlexohPreferences,
    val libraryUpdateManager: LibraryUpdateManager,
    val libraryRepository: LibraryRepository,
    val streamSnifferEngine: StreamSnifferEngine,
    val musicPlaybackController: MusicPlaybackController,
    val youtubeHubPlaybackManager: YouTubeHubPlaybackManager,
    val youtubeHubSettingsStore: YouTubeHubSettingsStore,
    val activityCoordinator: PlexohActivityCoordinator,
    val captureQueueRepository: CaptureQueueRepository,
    val biometricAuthHelper: BiometricAuthHelper,
    val mediaCache: PlexohMediaCache,
    val screencastProvider: ScreencastProvider
) : ViewModel() {
    fun enqueueMusicDownload(track: MediaMetadata, format: AudioQualityFormat) {
        libraryRepository.enqueueDownload(
            sourceUrl = track.sourceUrl,
            title = track.title,
            format = MediaFormatOption(
                id = "music_${format.name.lowercase()}",
                label = "${format.label} (${format.bitrateHint})",
                extension = format.extension,
                category = MediaCategory.AUDIO,
                resolution = format.bitrateHint,
                estimatedSizeBytes = 0L,
                estimatedSizeLabel = "Audio"
            ),
            thumbnailUrl = track.thumbnailUrl
        )
    }
}

private sealed class TopLevelTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    data object Home : TopLevelTab("home", "Inicio", Icons.Rounded.Home)
    data object Browser : TopLevelTab("browser", "Navegador", Icons.Rounded.Public)
    data object Library : TopLevelTab("library", "Biblioteca", Icons.Rounded.FolderCopy)
    data object Sniffer : TopLevelTab("media_sniffer", "Sniffer", Icons.Rounded.Radar)
}

private const val ROUTE_SHIELD_ENGINES = "shield_engines"
private const val ROUTE_SNIFFER = "media_sniffer"
private const val ROUTE_BULK_DOWNLOAD = "bulk_download"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_SHORTS = "shorts"

@Composable
fun PlexohApp(shellViewModel: AppShellViewModel = hiltViewModel()) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val settings by shellViewModel.preferences.state.collectAsStateWithLifecycle()
    val pendingUpdates by shellViewModel.libraryUpdateManager.pendingUpdatePrompt.collectAsStateWithLifecycle()
    val detectedStreams by shellViewModel.streamSnifferEngine.detectedStreams.collectAsStateWithLifecycle()
    val playbackState by remember(shellViewModel.musicPlaybackController) {
        shellViewModel.musicPlaybackController.state
            .map { it.copy(positionMillis = 0L, durationMillis = 0L) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = shellViewModel.musicPlaybackController.state.value
            .copy(positionMillis = 0L, durationMillis = 0L)
    )
    val youtubePlaybackState by remember(shellViewModel.youtubeHubPlaybackManager) {
        shellViewModel.youtubeHubPlaybackManager.state
            .map { it.copy(positionMillis = 0L, durationMillis = 0L) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = shellViewModel.youtubeHubPlaybackManager.state.value
            .copy(positionMillis = 0L, durationMillis = 0L)
    )
    val youtubeHubSettings by shellViewModel.youtubeHubSettingsStore.settings
        .collectAsStateWithLifecycle(initialValue = YouTubeHubSettings())
    val isInPipMode by shellViewModel.activityCoordinator.isInPipMode.collectAsStateWithLifecycle()
    val activeVideoRequest by shellViewModel.activityCoordinator.activeVideoRequest.collectAsStateWithLifecycle()
    val pendingScreencastRequest by shellViewModel.activityCoordinator.pendingScreencastRequest
        .collectAsStateWithLifecycle()
    val pendingRoute by shellViewModel.activityCoordinator.pendingRoute.collectAsStateWithLifecycle()
    val biometricUnlocked by shellViewModel.activityCoordinator.biometricUnlocked.collectAsStateWithLifecycle()
    val openFullMusicPlayerCounter by shellViewModel.activityCoordinator.openFullMusicPlayerCounter.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingLibraryTab by remember { mutableStateOf(LibraryFilterTab.ALL) }
    var pendingBrowserQuery by remember { mutableStateOf<String?>(null) }
    var showFullMusicPlayer by remember { mutableStateOf(false) }
    var isBrowserFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(currentRoute) {
        if (currentRoute != TopLevelTab.Browser.route) {
            isBrowserFullscreen = false
        }
    }

    LaunchedEffect(openFullMusicPlayerCounter) {
        if (openFullMusicPlayerCounter > 0) {
            showFullMusicPlayer = true
        }
    }

    LaunchedEffect(settings.firstRunCompleted) {
        if (settings.firstRunCompleted) {
            shellViewModel.libraryUpdateManager.checkIfIntervalElapsedAndPrompt()
        }
    }

    LaunchedEffect(settings.captureModeEnabled) {
        if (settings.captureModeEnabled) {
            val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (canNotify) {
                CaptureModeService.start(context)
            }
        }
    }

    LaunchedEffect(pendingRoute) {
        val target = pendingRoute ?: return@LaunchedEffect
        navController.navigate(target) {
            launchSingleTop = true
        }
        shellViewModel.activityCoordinator.consumePendingRoute()
    }

    val requiresFullAppAuth = settings.biometricLockMode == BiometricLockMode.FULL_APP &&
        !biometricUnlocked &&
        !isInPipMode

    fun triggerFullAppUnlock() {
        val hostActivity = activity ?: return
        shellViewModel.biometricAuthHelper.authenticate(
            activity = hostActivity,
            title = "Desbloquear Plexoh",
            subtitle = "Autentícate para acceder a Plexoh",
            onSuccess = { shellViewModel.activityCoordinator.setBiometricUnlocked(true) },
            onError = { err -> scope.launch { snackbarHostState.showSnackbar(err) } }
        )
    }

    LaunchedEffect(requiresFullAppAuth) {
        if (requiresFullAppAuth) {
            triggerFullAppUnlock()
        }
    }

    val topLevelTabs = remember {
        listOf(TopLevelTab.Home, TopLevelTab.Browser, TopLevelTab.Library, TopLevelTab.Sniffer)
    }
    val showBottomBar = !isInPipMode &&
        !isBrowserFullscreen &&
        currentRoute in topLevelTabs.map { it.route }
    val showMusicMini = !isInPipMode &&
        !isBrowserFullscreen &&
        playbackState.currentTrack != null &&
        currentRoute != TopLevelTab.Home.route
    val showYouTubeMini = !isInPipMode &&
        !isBrowserFullscreen &&
        !showMusicMini &&
        youtubePlaybackState.nowPlaying != null &&
        currentRoute != ROUTE_SHORTS &&
        currentRoute != TopLevelTab.Home.route

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    CompositionLocalProvider(LocalActivityCoordinator provides shellViewModel.activityCoordinator) {
        PlexohTheme(accent = settings.themeAccent) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (requiresFullAppAuth) {
                    Scaffold(
                        containerColor = PlexohColors.Background,
                        snackbarHost = { SnackbarHost(snackbarHostState) }
                    ) { inner ->
                        Box(modifier = Modifier.fillMaxSize().padding(inner)) {
                            BiometricLockGate(
                                title = "Plexoh protegido",
                                subtitle = "El bloqueo biométrico global está activo para toda la aplicación.",
                                onUnlock = ::triggerFullAppUnlock
                            )
                        }
                    }
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val useRail = !isInPipMode && showBottomBar && maxWidth >= 600.dp
                        if (useRail) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                NavigationRail(
                                    containerColor = PlexohColors.SurfaceCard,
                                    contentColor = PlexohColors.TextPrimary,
                                    modifier = Modifier.fillMaxHeight()
                                ) {
                                    topLevelTabs.forEach { tab ->
                                        val selected = currentRoute == tab.route
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = {
                                                if (tab == TopLevelTab.Library) {
                                                    pendingLibraryTab = LibraryFilterTab.ALL
                                                }
                                                navigateToTab(tab.route)
                                            },
                                            modifier = Modifier.testTag("nav_rail_${tab.route}"),
                                            icon = {
                                                TabIconWithBadge(
                                                    tab = tab,
                                                    snifferCount = detectedStreams.size
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = tab.label,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                                )
                                            },
                                            colors = NavigationRailItemDefaults.colors(
                                                selectedIconColor = PlexohColors.ElectricCyan,
                                                selectedTextColor = PlexohColors.ElectricCyan,
                                                indicatorColor = PlexohColors.ElectricCyanContainer,
                                                unselectedIconColor = PlexohColors.TextSecondary,
                                                unselectedTextColor = PlexohColors.TextSecondary
                                            )
                                        )
                                    }
                                }
                                Scaffold(
                                    modifier = Modifier.weight(1f),
                                    containerColor = PlexohColors.Background,
                                    snackbarHost = { SnackbarHost(snackbarHostState) },
                                    contentWindowInsets = if (isBrowserFullscreen) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
                                    bottomBar = {
                                        if (showMusicMini || showYouTubeMini) {
                                            Column {
                                                if (showMusicMini) {
                                                    MusicMiniPlayerBar(
                                                        state = playbackState,
                                                        controller = shellViewModel.musicPlaybackController,
                                                        onExpand = { showFullMusicPlayer = true }
                                                    )
                                                } else if (showYouTubeMini) {
                                                    youtubePlaybackState.nowPlaying?.let { activeVideo ->
                                                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                                            YouTubeHubMiniBar(
                                                                nowPlaying = activeVideo,
                                                                isPlaying = youtubePlaybackState.isPlaying,
                                                                allowPictureInPicture = youtubeHubSettings.pictureInPicture ||
                                                                    settings.enableGlobalPictureInPicture,
                                                                onExpand = {
                                                                    navController.navigate(ROUTE_SHORTS) {
                                                                        launchSingleTop = true
                                                                    }
                                                                },
                                                                onTogglePlayPause = shellViewModel.youtubeHubPlaybackManager::togglePlayback,
                                                                onEnterPictureInPicture = {
                                                                    shellViewModel.activityCoordinator.requestEnterPip()
                                                                },
                                                                onClose = shellViewModel.youtubeHubPlaybackManager::clearNowPlaying
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                ) { innerPadding ->
                                    PlexohNavHost(
                                        navController = navController,
                                        pendingLibraryTab = pendingLibraryTab,
                                        pendingBrowserQuery = pendingBrowserQuery,
                                        onConsumeBrowserQuery = { pendingBrowserQuery = null },
                                        onRequestBrowserNavigation = { query ->
                                            pendingBrowserQuery = query
                                            navigateToTab(TopLevelTab.Browser.route)
                                        },
                                        onOpenCastPicker = {
                                            shellViewModel.activityCoordinator.requestScreencast(
                                                streamUrl = "",
                                                title = "Plexoh",
                                                mimeType = "video/mp4"
                                            )
                                        },
                                        onOpenFullMusicPlayer = { showFullMusicPlayer = true },
                                        onBrowserFullscreenChanged = { isBrowserFullscreen = it },
                                        modifier = Modifier.padding(innerPadding)
                                    )
                                }
                            }
                        } else {
                            Scaffold(
                                containerColor = PlexohColors.Background,
                                snackbarHost = { SnackbarHost(snackbarHostState) },
                                contentWindowInsets = if (isBrowserFullscreen) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
                                bottomBar = {
                                    if (showBottomBar || showMusicMini || showYouTubeMini) {
                                        Column(
                                            modifier = if (!showBottomBar) Modifier.navigationBarsPadding() else Modifier
                                        ) {
                                            if (showMusicMini) {
                                                MusicMiniPlayerBar(
                                                    state = playbackState,
                                                    controller = shellViewModel.musicPlaybackController,
                                                    onExpand = { showFullMusicPlayer = true }
                                                )
                                            } else if (showYouTubeMini) {
                                                youtubePlaybackState.nowPlaying?.let { activeVideo ->
                                                    Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                                        YouTubeHubMiniBar(
                                                            nowPlaying = activeVideo,
                                                            isPlaying = youtubePlaybackState.isPlaying,
                                                            allowPictureInPicture = youtubeHubSettings.pictureInPicture ||
                                                                settings.enableGlobalPictureInPicture,
                                                            onExpand = {
                                                                navController.navigate(ROUTE_SHORTS) {
                                                                    launchSingleTop = true
                                                                }
                                                            },
                                                            onTogglePlayPause = shellViewModel.youtubeHubPlaybackManager::togglePlayback,
                                                            onEnterPictureInPicture = {
                                                                shellViewModel.activityCoordinator.requestEnterPip()
                                                            },
                                                            onClose = shellViewModel.youtubeHubPlaybackManager::clearNowPlaying
                                                        )
                                                    }
                                                }
                                            }
                                            if (showBottomBar) {
                                                NavigationBar(
                                                    containerColor = PlexohColors.SurfaceCard,
                                                    contentColor = PlexohColors.TextPrimary
                                                ) {
                                                    topLevelTabs.forEach { tab ->
                                                            val selected = currentRoute == tab.route
                                                            NavigationBarItem(
                                                                selected = selected,
                                                                onClick = {
                                                                    if (tab == TopLevelTab.Library) {
                                                                        pendingLibraryTab = LibraryFilterTab.ALL
                                                                    }
                                                                    navigateToTab(tab.route)
                                                                },
                                                                modifier = Modifier.testTag("nav_bar_${tab.route}"),
                                                                icon = {
                                                                    TabIconWithBadge(
                                                                        tab = tab,
                                                                        snifferCount = detectedStreams.size
                                                                    )
                                                                },
                                                                label = {
                                                                    Text(
                                                                        text = tab.label,
                                                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                                                    )
                                                                },
                                                                colors = NavigationBarItemDefaults.colors(
                                                                    selectedIconColor = PlexohColors.ElectricCyan,
                                                                    selectedTextColor = PlexohColors.ElectricCyan,
                                                                    indicatorColor = PlexohColors.ElectricCyanContainer,
                                                                    unselectedIconColor = PlexohColors.TextSecondary,
                                                                    unselectedTextColor = PlexohColors.TextSecondary
                                                                )
                                                            )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            ) { innerPadding ->
                                PlexohNavHost(
                                    navController = navController,
                                    pendingLibraryTab = pendingLibraryTab,
                                    pendingBrowserQuery = pendingBrowserQuery,
                                    onConsumeBrowserQuery = { pendingBrowserQuery = null },
                                    onRequestBrowserNavigation = { query ->
                                        pendingBrowserQuery = query
                                        navigateToTab(TopLevelTab.Browser.route)
                                    },
                                    onOpenCastPicker = {
                                        shellViewModel.activityCoordinator.requestScreencast(
                                            streamUrl = "",
                                            title = "Plexoh",
                                            mimeType = "video/mp4"
                                        )
                                    },
                                    onOpenFullMusicPlayer = { showFullMusicPlayer = true },
                                    onBrowserFullscreenChanged = { isBrowserFullscreen = it },
                                    modifier = Modifier.padding(innerPadding)
                                )
                            }
                        }
                    }

                    if (!isInPipMode) {
                        if (!settings.firstRunCompleted) {
                            FirstRunSetupDialog(
                                libraryUpdateManager = shellViewModel.libraryUpdateManager,
                                onCompleted = {
                                    shellViewModel.preferences.setFirstRunCompleted(true)
                                }
                            )
                        } else if (pendingUpdates.isNotEmpty()) {
                            LibraryUpdatesPromptDialog(
                                updatableComponents = pendingUpdates,
                                onUpdateNow = { selectedIds ->
                                    scope.launch {
                                        shellViewModel.libraryUpdateManager.applyPromptedUpdates(selectedIds)
                                    }
                                },
                                onDismiss = {
                                    shellViewModel.libraryUpdateManager.dismissUpdatePrompt()
                                }
                            )
                        }

                        if (showFullMusicPlayer && playbackState.currentTrack != null) {
                            FullMusicPlayerSheet(
                                state = playbackState,
                                controller = shellViewModel.musicPlaybackController,
                                onDismiss = { showFullMusicPlayer = false },
                                onDownloadTrack = { track, format ->
                                    shellViewModel.enqueueMusicDownload(track, format)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Descargando ${track.title} en ${format.label}")
                                    }
                                }
                            )
                        }
                    }

                    val videoRequest = activeVideoRequest
                    if (videoRequest != null) {
                        PlexohVideoPlayerOverlay(
                            request = videoRequest,
                            mediaCache = shellViewModel.mediaCache,
                            activityCoordinator = shellViewModel.activityCoordinator,
                            audioEffectsManager = shellViewModel.musicPlaybackController.audioEffectsManager,
                            preferredEngine = settings.videoPlayerEngine
                        )
                    }
                    val castRequest = pendingScreencastRequest
                    if (castRequest != null && !isInPipMode) {
                        CastPickerSheet(
                            streamUrl = castRequest.streamUrl,
                            title = castRequest.title,
                            mimeType = castRequest.mimeType,
                            headers = castRequest.headers,
                            protocolPreference = settings.castProtocolPreference,
                            provider = shellViewModel.screencastProvider,
                            onError = { message ->
                                scope.launch { snackbarHostState.showSnackbar(message) }
                            },
                            onDismiss = shellViewModel.activityCoordinator::dismissScreencastPicker
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIconWithBadge(
    tab: TopLevelTab,
    snifferCount: Int
) {
    if (tab == TopLevelTab.Sniffer && snifferCount > 0) {
        BadgedBox(
            badge = {
                Badge(containerColor = PlexohColors.ElectricCyan) {
                    Text(snifferCount.toString())
                }
            }
        ) {
            Icon(tab.icon, contentDescription = tab.label)
        }
    } else {
        Icon(tab.icon, contentDescription = tab.label)
    }
}

@Composable
private fun PlexohNavHost(
    navController: NavHostController,
    pendingLibraryTab: LibraryFilterTab,
    pendingBrowserQuery: String?,
    onConsumeBrowserQuery: () -> Unit,
    onRequestBrowserNavigation: (String) -> Unit,
    onOpenCastPicker: () -> Unit,
    onOpenFullMusicPlayer: () -> Unit,
    onBrowserFullscreenChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = TopLevelTab.Home.route,
        enterTransition = { fadeIn(animationSpec = tween(180)) },
        exitTransition = { fadeOut(animationSpec = tween(140)) },
        popEnterTransition = { fadeIn(animationSpec = tween(180)) },
        popExitTransition = { fadeOut(animationSpec = tween(140)) },
        modifier = modifier
    ) {
        composable(TopLevelTab.Home.route) {
            HomeScreen(
                onOpenBatchDownloads = { navController.navigate(ROUTE_BULK_DOWNLOAD) },
                onOpenMediaSniffer = { navController.navigate(ROUTE_SNIFFER) },
                onOpenShorts = { navController.navigate(ROUTE_SHORTS) },
                onOpenFullMusicPlayer = onOpenFullMusicPlayer,
                onOpenCaptureQueue = { navController.navigate(CaptureModeService.ROUTE_CAPTURE_QUEUE) },
                onOpenBrowserSearch = onRequestBrowserNavigation,
                onOpenCastPicker = onOpenCastPicker,
                onOpenShieldSettings = { navController.navigate(ROUTE_SHIELD_ENGINES) },
                onOpenSettings = { navController.navigate(ROUTE_SETTINGS) }
            )
        }
        composable(TopLevelTab.Browser.route) {
            BrowserScreen(
                initialQueryOrUrl = pendingBrowserQuery,
                onConsumeInitialQuery = onConsumeBrowserQuery,
                onOpenShieldSettings = { navController.navigate(ROUTE_SHIELD_ENGINES) },
                onOpenSniffer = { navController.navigate(ROUTE_SNIFFER) },
                onFullscreenChanged = onBrowserFullscreenChanged
            )
        }
        composable(TopLevelTab.Library.route) {
            LibraryScreen(
                initialTab = pendingLibraryTab,
                onOpenBulkDownload = { navController.navigate(ROUTE_BULK_DOWNLOAD) },
                onOpenBrowserForAuth = onRequestBrowserNavigation
            )
        }
        composable(TopLevelTab.Sniffer.route) {
            SnifferScreen(
                onBack = null,
                onOpenBrowser = { onRequestBrowserNavigation("") }
            )
        }
        composable(ROUTE_SHIELD_ENGINES) {
            ShieldAndEnginesScreen(onBack = { navController.popBackStack() })
        }
        composable(ROUTE_BULK_DOWNLOAD) {
            BulkDownloadScreen(
                onBack = { navController.popBackStack() },
                onOpenBrowserForAuth = onRequestBrowserNavigation
            )
        }
        composable(ROUTE_SHORTS) {
            ShortsScreen(onBack = { navController.popBackStack() })
        }
        composable(CaptureModeService.ROUTE_CAPTURE_QUEUE) {
            CaptureQueueScreen(onBack = { navController.popBackStack() })
        }
        composable(ROUTE_SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenShieldSettings = { navController.navigate(ROUTE_SHIELD_ENGINES) }
            )
        }
    }
}
