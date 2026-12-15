package com.cdgapp.plexoh.ui.screens.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cdgapp.plexoh.data.preferences.DefaultSearchEngine
import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.DetectedStream
import com.cdgapp.plexoh.domain.model.FavoriteSite
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.ShieldModule
import com.cdgapp.plexoh.domain.model.ShieldProtectionMode
import com.cdgapp.plexoh.ui.components.MediaPlayerDialog
import com.cdgapp.plexoh.ui.components.QualitySelectorSheet
import com.cdgapp.plexoh.ui.components.SnifferFilterSheet
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    initialQueryOrUrl: String? = null,
    onConsumeInitialQuery: () -> Unit = {},
    onOpenShieldSettings: () -> Unit,
    onOpenSniffer: () -> Unit = {},
    onFullscreenChanged: (Boolean) -> Unit = {},
    viewModel: BrowserViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val blockedCount by viewModel.blockedCount.collectAsStateWithLifecycle()
    val detectedStreams by viewModel.filteredStreams.collectAsStateWithLifecycle()
    val snifferFilter by viewModel.snifferFilter.collectAsStateWithLifecycle()
    val shieldConfig by viewModel.shieldConfig.collectAsStateWithLifecycle()
    val searchEngine by viewModel.searchEngine.collectAsStateWithLifecycle()
    val userAgentMode by viewModel.userAgentMode.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isCurrentUrlFavorite.collectAsStateWithLifecycle()
    val isSiteAllowlisted by viewModel.isCurrentSiteAllowlisted.collectAsStateWithLifecycle()
    val currentSiteShieldConfig by viewModel.currentSiteShieldConfig.collectAsStateWithLifecycle()
    val hasCurrentSiteOverrides by viewModel.hasCurrentSiteOverrides.collectAsStateWithLifecycle()
    val isSiteVideoAdsBlocked by viewModel.isCurrentSiteVideoAdsBlocked.collectAsStateWithLifecycle()
    val currentSiteHost by viewModel.currentSiteHost.collectAsStateWithLifecycle()

    val activeTab = uiState.activeTab
    val webController = remember(activeTab.id) { PlexohWebViewController() }
    val snackbarHostState = remember { SnackbarHostState() }
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val view = LocalView.current

    var customVideoView by remember { mutableStateOf<View?>(null) }
    var customVideoCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val isVideoFullscreen = customVideoView != null
    val isEffectiveFullscreen = uiState.isFullscreen || isVideoFullscreen

    fun exitCustomVideoFullscreen() {
        val currentView = customVideoView
        val currentCallback = customVideoCallback
        customVideoView = null
        customVideoCallback = null
        (currentView?.parent as? ViewGroup)?.removeView(currentView)
        runCatching { currentCallback?.onCustomViewHidden() }
    }

    LaunchedEffect(isEffectiveFullscreen) {
        onFullscreenChanged(isEffectiveFullscreen)
    }

    DisposableEffect(Unit) {
        onDispose {
            exitCustomVideoFullscreen()
            context.findActivity()?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            onFullscreenChanged(false)
        }
    }

    DisposableEffect(isVideoFullscreen) {
        val activity = context.findActivity()
        if (isVideoFullscreen) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            if (isVideoFullscreen) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    DisposableEffect(isEffectiveFullscreen, view) {
        val window = context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (controller != null && isEffectiveFullscreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    LaunchedEffect(initialQueryOrUrl) {
        if (!initialQueryOrUrl.isNullOrBlank()) {
            viewModel.navigateTo(initialQueryOrUrl)
            onConsumeInitialQuery()
        }
    }

    LaunchedEffect(uiState.statusMessage, uiState.statusNeedsReloadAction) {
        val msg = uiState.statusMessage ?: return@LaunchedEffect
        val actionLabel = if (uiState.statusNeedsReloadAction && uiState.activeUrl.isNotBlank()) {
            "Recargar"
        } else null
        val result = snackbarHostState.showSnackbar(
            message = msg,
            actionLabel = actionLabel,
            duration = SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed) {
            webController.reload()
        }
        viewModel.consumeStatusMessage()
    }

    BackHandler(enabled = isVideoFullscreen) {
        exitCustomVideoFullscreen()
    }

    BackHandler(enabled = !isVideoFullscreen && uiState.isFullscreen) {
        viewModel.setFullscreen(false)
    }

    BackHandler(enabled = !isEffectiveFullscreen && webController.canGoBack) {
        webController.goBack()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = PlexohColors.Background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = if (isEffectiveFullscreen) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (uiState.isFullscreen) Modifier
                        else Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ),
                verticalArrangement = Arrangement.spacedBy(if (uiState.isFullscreen) 0.dp else 8.dp)
            ) {
                val hasActivePage = uiState.activeUrl.isNotBlank()
                val effectiveShieldActive = if (hasActivePage) {
                    currentSiteShieldConfig.isAnyShieldActive
                } else {
                    shieldConfig.isAnyShieldActive
                }

                if (!uiState.isFullscreen) {
                    BrowserTopBar(
                        urlInput = uiState.urlInput,
                        hasActivePage = hasActivePage,
                        isFavorite = isFavorite,
                        isIncognito = activeTab.isIncognito,
                        isSiteVideoAdsBlocked = isSiteVideoAdsBlocked,
                        tabCount = uiState.tabs.size,
                        blockedCount = blockedCount,
                        isShieldActive = effectiveShieldActive,
                        canGoBack = webController.canGoBack,
                        canGoForward = webController.canGoForward,
                        onUrlInputChange = viewModel::onUrlInputChange,
                        onNavigate = {
                            keyboard?.hide()
                            viewModel.navigateTo(uiState.urlInput)
                        },
                        onBack = webController::goBack,
                        onForward = webController::goForward,
                        onReload = webController::reload,
                        onHome = { viewModel.goHome(webController) },
                        onClosePage = { viewModel.closePage(webController) },
                        onToggleFavorite = viewModel::toggleCurrentFavorite,
                        onToggleVideoAds = {
                            viewModel.toggleCurrentSiteVideoPlayAds {
                                webController.reload()
                            }
                        },
                        onEnterFullscreen = { viewModel.setFullscreen(true) },
                        onOpenTabs = { viewModel.setTabsSheetVisible(true) },
                        onOpenFavorites = { viewModel.setFavoritesSheetVisible(true) },
                        onShieldPillClick = {
                            if (hasActivePage) {
                                viewModel.setSiteShieldSheetVisible(true)
                            } else {
                                onOpenShieldSettings()
                            }
                        }
                    )

                    if (uiState.activeUrl.isNotBlank() && uiState.loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { uiState.loadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = PlexohColors.ElectricCyan,
                            trackColor = PlexohColors.SurfaceElevated
                        )
                    }

                    AnimatedVisibility(visible = uiState.authPromptPlatform != null) {
                        val platform = uiState.authPromptPlatform
                        if (platform != null) {
                            AuthPromptBanner(
                                platform = platform,
                                onLogin = viewModel::openLoginForAuthPrompt,
                                onDismiss = viewModel::dismissAuthPrompt
                            )
                        }
                    }

                    val downloadMeta = uiState.extractedMetadata?.takeIf {
                        it.videoOptions.isNotEmpty() || it.audioOptions.isNotEmpty()
                    }
                    AnimatedVisibility(visible = uiState.isDeepExtracting || downloadMeta != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (uiState.isDeepExtracting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = PlexohColors.ElectricCyan,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Buscando descarga de la publicación...",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PlexohColors.TextSecondary
                                )
                            } else if (downloadMeta != null) {
                                Text(
                                    text = downloadMeta.title,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PlexohColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                AssistChip(
                                    onClick = viewModel::openSocialQualitySheet,
                                    label = { Text("Elegir calidad") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Tune,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = uiState.blockedNotice != null) {
                        val notice = uiState.blockedNotice
                        if (notice != null) {
                            BlockedNoticeBanner(
                                notice = notice,
                                onAllow = viewModel::allowBlockedRedirectAndOpen,
                                onDisableModuleForSite = { module ->
                                    viewModel.setCurrentSiteModuleBlocking(module, false) {
                                        webController.reload()
                                    }
                                },
                                onDismiss = viewModel::dismissBlockedNotice
                            )
                        }
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    shape = if (uiState.isFullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (activeTab.isIncognito) {
                            PlexohColors.SurfaceElevated
                        } else {
                            PlexohColors.SurfaceCard
                        }
                    ),
                    border = if (uiState.isFullscreen) {
                        null
                    } else {
                        BorderStroke(
                            1.dp,
                            if (activeTab.isIncognito) PlexohColors.CyberViolet.copy(alpha = 0.6f)
                            else PlexohColors.BorderSubtle
                        )
                    }
                ) {
                    if (uiState.activeUrl.isBlank()) {
                        BrowserStartLanding(
                            selectedEngine = searchEngine,
                            isIncognito = activeTab.isIncognito,
                            favorites = favorites,
                            onSelectEngine = viewModel::selectSearchEngine,
                            onQuickNavigate = viewModel::navigateTo
                        )
                    } else {
                        key(activeTab.id) {
                            PlexohWebView(
                                targetUrl = activeTab.url,
                                loadNonce = activeTab.loadNonce,
                                savedStateBundle = activeTab.savedState,
                                onSaveState = { bundle -> viewModel.saveTabWebViewState(activeTab.id, bundle) },
                                controller = webController,
                                shieldFilterProvider = viewModel.shieldFilterProvider,
                                streamSnifferEngine = viewModel.streamSnifferEngine,
                                shieldConfig = shieldConfig,
                                siteShieldConfig = currentSiteShieldConfig,
                                userAgentMode = userAgentMode,
                                isIncognito = activeTab.isIncognito,
                                isSiteAllowlisted = isSiteAllowlisted,
                                isVideoPlayAdsBlocked = isSiteVideoAdsBlocked,
                                onUrlChanged = viewModel::onWebViewUrlChanged,
                                onUserAgentChanged = viewModel::onWebViewUserAgentChanged,
                                onTitleChanged = viewModel::onWebViewTitleChanged,
                                onProgressChanged = viewModel::onWebViewProgressChanged,
                                onShieldBlockedNotice = viewModel::onShieldBlockedNotice,
                                onHttpErrorReceived = viewModel::onHttpErrorReceived,
                                onBrowserDownloadRequested = { url, fileName, userAgent, mimeType, cookie, referer ->
                                    viewModel.startBrowserDownload(url, fileName, userAgent, mimeType, cookie, referer)
                                },
                                onBrowserBlobDownloaded = { base64OrDataUrl, fileName, mimeType ->
                                    viewModel.startBlobDownload(base64OrDataUrl, fileName, mimeType)
                                },
                                onBrowserDataUrlRequested = { dataUrl, fileName, mimeType ->
                                    viewModel.startDataUrlDownload(dataUrl, fileName, mimeType)
                                },
                                onOpenUrlInNewTab = viewModel::openUrlInNewTab,
                                onBrowserDownloadStarted = { name ->
                                    viewModel.notifyMessage("Descarga iniciada: $name")
                                },
                                onBrowserDownloadFailed = viewModel::notifyMessage,
                                onShowCustomViewCallback = { videoView, callback ->
                                    if (customVideoView != null && customVideoView !== videoView) {
                                        exitCustomVideoFullscreen()
                                    }
                                    (videoView.parent as? ViewGroup)?.removeView(videoView)
                                    customVideoView = videoView
                                    customVideoCallback = callback
                                },
                                onHideCustomViewCallback = {
                                    exitCustomVideoFullscreen()
                                },
                                onRenderProcessCrashed = { isCrashLoop ->
                                    if (isCrashLoop) {
                                        viewModel.notifyMessage(
                                            "El renderizador falló repetidamente. Desactiva módulos en el Escudo o recarga manualmente."
                                        )
                                    } else {
                                        viewModel.notifyMessage("Renderizador recuperado tras error de la página.")
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            if (uiState.isFullscreen && !isVideoFullscreen) {
                SmallFloatingActionButton(
                    onClick = { viewModel.setFullscreen(false) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(16.dp)
                        .testTag("browser_exit_fullscreen_btn"),
                    shape = CircleShape,
                    containerColor = PlexohColors.SurfaceCard.copy(alpha = 0.88f),
                    contentColor = PlexohColors.ElectricCyan
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FullscreenExit,
                        contentDescription = "Salir de pantalla completa",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    val videoOverlayView = customVideoView
    if (videoOverlayView != null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("browser_video_custom_fullscreen")
        ) {
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { container ->
                    if (videoOverlayView.parent !== container) {
                        (videoOverlayView.parent as? ViewGroup)?.removeView(videoOverlayView)
                        container.removeAllViews()
                        container.addView(
                            videoOverlayView,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
    }

    if (uiState.isSheetVisible) {
        val activeStream = uiState.selectedStream ?: detectedStreams.firstOrNull()
        if (activeStream != null) {
            key(activeStream.url) {
                StreamSheetWithActions(
                    streams = detectedStreams,
                    activeStream = activeStream,
                    onSelectStream = viewModel::selectStream,
                    onPreview = { viewModel.openStreamPreview(activeStream) },
                    onSaveWatchLater = { viewModel.saveStreamToWatchLater(activeStream) },
                    onOpenSniffer = {
                        viewModel.closeStreamsSheet()
                        onOpenSniffer()
                    },
                    onOpenFilters = {
                        viewModel.closeStreamsSheet()
                        viewModel.setSnifferFilterVisible(true)
                    },
                    onSelectOption = { option ->
                        viewModel.downloadStreamOption(activeStream, option)
                    },
                    onDismiss = viewModel::closeStreamsSheet
                )
            }
        }
    }

    if (uiState.isSnifferFilterVisible) {
        SnifferFilterSheet(
            currentFilter = snifferFilter,
            onSelectMediaType = viewModel::setSnifferMediaType,
            onSelectAudioFormat = viewModel::setSnifferAudioFormat,
            onSelectMinQuality = viewModel::setSnifferMinQuality,
            onSelectMinDuration = viewModel::setSnifferMinDuration,
            onToggleHideAudioHls = viewModel::setSnifferHideAudioOnlyHls,
            onDismiss = { viewModel.setSnifferFilterVisible(false) }
        )
    }

    if (uiState.isSocialQualitySheetVisible) {
        uiState.extractedMetadata?.let { metadata ->
            QualitySelectorSheet(
                title = metadata.title,
                subtitle = metadata.authorOrSite,
                audioOptions = metadata.audioOptions,
                videoOptions = metadata.videoOptions,
                onSelectOption = viewModel::downloadSocialOption,
                onDismiss = viewModel::closeSocialQualitySheet
            )
        }
    }

    if (uiState.isFavoritesSheetVisible) {
        FavoritesSheet(
            favorites = favorites,
            onOpenFavorite = { site -> viewModel.navigateTo(site.url) },
            onDeleteFavorite = { site -> viewModel.deleteFavorite(site.id) },
            onDismiss = { viewModel.setFavoritesSheetVisible(false) }
        )
    }

    if (uiState.isTabsSheetVisible) {
        TabsManagerSheet(
            tabs = uiState.tabs,
            activeTabId = uiState.activeTabId,
            onSelectTab = viewModel::selectTab,
            onCloseTab = { tabId -> viewModel.closeTab(tabId, webController) },
            onNewTab = { viewModel.createNewTab(incognito = false) },
            onNewIncognitoTab = { viewModel.createNewTab(incognito = true) },
            onDismiss = { viewModel.setTabsSheetVisible(false) }
        )
    }

    if (uiState.isSiteShieldSheetVisible) {
        SiteShieldSheet(
            siteHost = currentSiteHost.ifBlank { uiState.activeUrl },
            blockedCount = blockedCount,
            siteShieldConfig = currentSiteShieldConfig,
            isSiteAllowlisted = isSiteAllowlisted,
            hasSiteOverrides = hasCurrentSiteOverrides,
            onApplySiteMode = { mode ->
                viewModel.applyCurrentSiteProtectionMode(mode) {
                    webController.reload()
                }
            },
            onToggleModule = { module, enabled ->
                viewModel.setCurrentSiteModuleBlocking(module, enabled) {
                    webController.reload()
                }
            },
            onResetSiteOverrides = {
                viewModel.resetCurrentSiteShieldOverrides {
                    webController.reload()
                }
            },
            onToggleSiteAllowlist = {
                viewModel.toggleCurrentSiteAllowlist {
                    webController.reload()
                }
            },
            onReloadPage = {
                viewModel.setSiteShieldSheetVisible(false)
                webController.reload()
            },
            onOpenGlobalShieldSettings = {
                viewModel.setSiteShieldSheetVisible(false)
                onOpenShieldSettings()
            },
            onDismiss = { viewModel.setSiteShieldSheetVisible(false) }
        )
    }

    val preview = uiState.previewStream
    if (preview != null) {
        MediaPlayerDialog(
            item = LibraryItem(
                id = preview.id,
                title = preview.title,
                category = if (preview.isAudioOnly) MediaCategory.AUDIO else MediaCategory.VIDEO,
                resolutionOrCodec = if (preview.isImage) "IMG" else (preview.resolutionHint ?: preview.protocol.displayBadge),
                sizeLabel = preview.protocol.displayBadge,
                sizeBytes = 0L,
                filePath = preview.url,
                createdAtMillis = preview.detectedAtMillis,
                sourceUrl = preview.url,
                thumbnailPath = preview.thumbnailUrl
            ),
            headers = preview.headers,
            allowExternalShare = false,
            onDismiss = viewModel::closeStreamPreview,
            onError = viewModel::notifyMessage
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamSheetWithActions(
    streams: List<DetectedStream>,
    activeStream: DetectedStream,
    onSelectStream: (DetectedStream) -> Unit,
    onPreview: () -> Unit,
    onSaveWatchLater: () -> Unit,
    onOpenSniffer: () -> Unit,
    onOpenFilters: () -> Unit,
    onSelectOption: (com.cdgapp.plexoh.domain.model.MediaFormatOption) -> Unit,
    onDismiss: () -> Unit
) {
    Column {
        key(activeStream.url) {
            QualitySelectorSheet(
                title = activeStream.title,
                subtitle = activeStream.url,
                audioOptions = emptyList(),
                videoOptions = activeStream.videoOptions,
                onSelectOption = onSelectOption,
                onDismiss = onDismiss,
                headerContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (streams.size > 1) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            streams.take(5).forEach { item ->
                                FilterChip(
                                    selected = item.id == activeStream.id,
                                    onClick = { onSelectStream(item) },
                                    label = {
                                        Text(
                                            text = item.resolutionHint?.let { "${item.protocol.extension.uppercase()} $it" }
                                                ?: item.protocol.displayBadge,
                                            maxLines = 1
                                        )
                                    }
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = onPreview, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Vista previa", maxLines = 1)
                        }
                        OutlinedButton(onClick = onSaveWatchLater, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.BookmarkAdd, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Ver después", maxLines = 1)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = onOpenFilters) {
                            Icon(Icons.Rounded.Tune, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Ajustes de filtros", color = PlexohColors.ElectricCyan)
                        }
                        TextButton(onClick = onOpenSniffer) {
                            Text("Abrir Sniffer completo", color = PlexohColors.TextSecondary)
                        }
                    }
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoritesSheet(
    favorites: List<FavoriteSite>,
    onOpenFavorite: (FavoriteSite) -> Unit,
    onDeleteFavorite: (FavoriteSite) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        contentColor = PlexohColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Sitios Favoritos", style = MaterialTheme.typography.titleLarge)
            if (favorites.isEmpty()) {
                Text(
                    text = "Aún no tienes sitios favoritos guardados. Toca la estrella ★ en la barra del navegador para agregar uno.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlexohColors.TextSecondary
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(favorites, key = { it.id }) { site ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = PlexohColors.SurfaceElevated,
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFavorite(site) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Star, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(site.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(site.url, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { onDeleteFavorite(site) }) {
                                    Icon(Icons.Rounded.Delete, "Eliminar", tint = PlexohColors.TextSecondary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserTopBar(
    urlInput: String,
    hasActivePage: Boolean,
    isFavorite: Boolean,
    isIncognito: Boolean,
    isSiteVideoAdsBlocked: Boolean,
    tabCount: Int,
    blockedCount: Int,
    isShieldActive: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onUrlInputChange: (String) -> Unit,
    onNavigate: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onHome: () -> Unit,
    onClosePage: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleVideoAds: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenFavorites: () -> Unit,
    onShieldPillClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = PlexohColors.SurfaceCard,
                border = BorderStroke(
                    1.dp,
                    if (isIncognito) PlexohColors.CyberViolet else PlexohColors.BorderSubtle
                )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = onUrlInputChange,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("browser_url_input"),
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = if (isIncognito) "Incógnito: buscar o URL..." else "Buscar o escribir URL...",
                                color = PlexohColors.TextSecondary
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isIncognito) Icons.Rounded.VisibilityOff else Icons.Rounded.Search,
                                contentDescription = null,
                                tint = if (isIncognito) PlexohColors.CyberViolet else PlexohColors.ElectricCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            if (hasActivePage) {
                                IconButton(onClick = onToggleFavorite) {
                                    Icon(
                                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                        contentDescription = "Favorito",
                                        tint = if (isFavorite) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                                    )
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { onNavigate() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedTextColor = PlexohColors.TextPrimary,
                            unfocusedTextColor = PlexohColors.TextPrimary,
                            cursorColor = PlexohColors.ElectricCyan
                        )
                    )
                    IconButton(onClick = onNavigate, modifier = Modifier.testTag("browser_go_btn")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Ir",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                }
            }

            Surface(
                onClick = onShieldPillClick,
                modifier = Modifier.testTag("browser_shield_pill"),
                shape = RoundedCornerShape(14.dp),
                color = if (isShieldActive) PlexohColors.ElectricCyanContainer else PlexohColors.SurfaceCard,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isShieldActive) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (isShieldActive) PlexohColors.ElectricCyan else PlexohColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "$blockedCount",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isShieldActive) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, enabled = canGoBack, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Atrás",
                        tint = if (canGoBack) PlexohColors.TextPrimary else PlexohColors.BorderSubtle,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onForward, enabled = canGoForward, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Adelante",
                        tint = if (canGoForward) PlexohColors.TextPrimary else PlexohColors.BorderSubtle,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onReload, enabled = hasActivePage, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Recargar",
                        tint = if (hasActivePage) PlexohColors.TextSecondary else PlexohColors.BorderSubtle,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onHome, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = "Inicio del navegador",
                        tint = PlexohColors.ElectricCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (hasActivePage) {
                    IconButton(onClick = onClosePage, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cerrar página",
                            tint = PlexohColors.Error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(
                    onClick = onOpenTabs,
                    modifier = Modifier.testTag("browser_tabs_btn"),
                    shape = RoundedCornerShape(10.dp),
                    color = if (isIncognito) PlexohColors.CyberVioletContainer else PlexohColors.SurfaceCard,
                    border = BorderStroke(
                        1.dp,
                        if (isIncognito) PlexohColors.CyberViolet else PlexohColors.BorderSubtle
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tab,
                            contentDescription = "Pestañas",
                            tint = if (isIncognito) PlexohColors.CyberViolet else PlexohColors.ElectricCyan,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "$tabCount",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = PlexohColors.TextPrimary
                        )
                    }
                }

                Surface(
                    onClick = onToggleVideoAds,
                    enabled = hasActivePage,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("browser_video_ads_toggle"),
                    shape = RoundedCornerShape(10.dp),
                    color = when {
                        !hasActivePage -> PlexohColors.SurfaceCard.copy(alpha = 0.5f)
                        isSiteVideoAdsBlocked -> PlexohColors.ElectricCyanContainer
                        else -> PlexohColors.SurfaceCard
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            !hasActivePage -> PlexohColors.BorderSubtle.copy(alpha = 0.5f)
                            isSiteVideoAdsBlocked -> PlexohColors.ElectricCyan
                            else -> PlexohColors.BorderSubtle
                        }
                    )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = if (isSiteVideoAdsBlocked) {
                                "Bloqueo de anuncios en video activo"
                            } else {
                                "Bloqueo de anuncios en video desactivado"
                            },
                            tint = when {
                                !hasActivePage -> PlexohColors.BorderSubtle
                                isSiteVideoAdsBlocked -> PlexohColors.ElectricCyan
                                else -> PlexohColors.TextSecondary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onEnterFullscreen,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("browser_fullscreen_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fullscreen,
                        contentDescription = "Pantalla completa",
                        tint = PlexohColors.ElectricCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(onClick = onOpenFavorites, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Bookmarks,
                        contentDescription = "Sitios favoritos",
                        tint = PlexohColors.ElectricCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabsManagerSheet(
    tabs: List<BrowserTabUiState>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    onNewIncognitoTab: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        contentColor = PlexohColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Pestañas abiertas (${tabs.size})", style = MaterialTheme.typography.titleLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onNewTab,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_new_tab_btn")
                ) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Nueva pestaña")
                }
                OutlinedButton(
                    onClick = onNewIncognitoTab,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_new_incognito_btn"),
                    border = BorderStroke(1.dp, PlexohColors.CyberViolet)
                ) {
                    Icon(Icons.Rounded.VisibilityOff, null, tint = PlexohColors.CyberViolet, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Incógnito", color = PlexohColors.CyberViolet)
                }
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabs, key = { it.id }) { tab ->
                    val isSelected = tab.id == activeTabId
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) PlexohColors.ElectricCyanContainer else PlexohColors.SurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            when {
                                isSelected -> PlexohColors.ElectricCyan
                                tab.isIncognito -> PlexohColors.CyberViolet.copy(alpha = 0.5f)
                                else -> PlexohColors.BorderSubtle
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectTab(tab.id) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (tab.isIncognito) Icons.Rounded.VisibilityOff else Icons.Rounded.Language,
                                contentDescription = null,
                                tint = if (tab.isIncognito) PlexohColors.CyberViolet else PlexohColors.ElectricCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.title.ifBlank { "Nueva pestaña" },
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tab.url.ifBlank { "Página de inicio" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlexohColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { onCloseTab(tab.id) }) {
                                Icon(Icons.Rounded.Close, "Cerrar pestaña", tint = PlexohColors.TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthPromptBanner(platform: String, onLogin: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = PlexohColors.SurfaceElevated,
        border = BorderStroke(1.dp, PlexohColors.CyberViolet.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("browser_auth_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = PlexohColors.CyberViolet,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Sesión requerida en $platform para descargas HD",
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onLogin) {
                Text("Iniciar sesión", color = PlexohColors.ElectricCyan, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Close, "Cerrar", tint = PlexohColors.TextSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SiteShieldSheet(
    siteHost: String,
    blockedCount: Int,
    siteShieldConfig: ShieldConfig,
    isSiteAllowlisted: Boolean,
    hasSiteOverrides: Boolean,
    onApplySiteMode: (ShieldProtectionMode) -> Unit,
    onToggleModule: (ShieldModule, Boolean) -> Unit,
    onResetSiteOverrides: () -> Unit,
    onToggleSiteAllowlist: () -> Unit,
    onReloadPage: () -> Unit,
    onOpenGlobalShieldSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val siteMode = if (isSiteAllowlisted) ShieldProtectionMode.OFF else siteShieldConfig.protectionMode
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        contentColor = PlexohColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (isSiteAllowlisted) PlexohColors.TextSecondary else PlexohColors.ElectricCyan,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Escudo de esta página",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = siteHost,
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.ElectricCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = PlexohColors.SurfaceElevated,
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                ) {
                    Text(
                        text = "$blockedCount bloq.",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Quick Mode Presets for this site
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !isSiteAllowlisted && siteMode == ShieldProtectionMode.BALANCED,
                    onClick = { onApplySiteMode(ShieldProtectionMode.BALANCED) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_site_mode_balanced"),
                    label = {
                        Text(
                            text = "Equilibrado",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = PlexohColors.ElectricCyanContainer,
                        selectedLabelColor = PlexohColors.ElectricCyan,
                        containerColor = PlexohColors.SurfaceElevated,
                        labelColor = PlexohColors.TextSecondary
                    )
                )
                FilterChip(
                    selected = !isSiteAllowlisted && siteMode == ShieldProtectionMode.STRICT,
                    onClick = { onApplySiteMode(ShieldProtectionMode.STRICT) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_site_mode_strict"),
                    label = {
                        Text(
                            text = "Estricto",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = PlexohColors.CyberVioletContainer,
                        selectedLabelColor = PlexohColors.CyberViolet,
                        containerColor = PlexohColors.SurfaceElevated,
                        labelColor = PlexohColors.TextSecondary
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Anuncios, Anti-AdBlock y Video",
                    style = MaterialTheme.typography.labelLarge,
                    color = PlexohColors.ElectricCyan
                )
                if (hasSiteOverrides && !isSiteAllowlisted) {
                    TextButton(
                        onClick = onResetSiteOverrides,
                        modifier = Modifier.testTag("browser_site_shield_reset_btn")
                    ) {
                        Text(
                            text = "Usar globales",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.ElectricCyan
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlexohColors.SurfaceElevated,
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SiteShieldModuleRow(
                        title = "Bloquear Anuncios",
                        subtitle = "Filtra hosts publicitarios sin ocultar miniaturas ni reproductores en $siteHost.",
                        checked = siteShieldConfig.blockAds,
                        switchTestTag = "browser_site_ads_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.ADS, enabled) }
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    SiteShieldModuleRow(
                        title = "Defensa Anti-AdBlock",
                        subtitle = "Evita muros de detección anti-bloqueo en $siteHost.",
                        checked = siteShieldConfig.enableAntiAdblockDefuser,
                        switchTestTag = "browser_site_anti_adblock_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.ANTI_ADBLOCK, enabled) }
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    SiteShieldModuleRow(
                        title = "Anuncios al reproducir video (Pre-rolls)",
                        subtitle = "Bloquea pre-rolls, overlays y popups al dar Play.",
                        checked = siteShieldConfig.blockVideoPlayAds,
                        switchTestTag = "browser_site_video_ads_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.VIDEO_PLAY_ADS, enabled) }
                    )
                }
            }

            Text(
                text = "Popups y Redirecciones",
                style = MaterialTheme.typography.labelLarge,
                color = PlexohColors.ElectricCyan
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlexohColors.SurfaceElevated,
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SiteShieldModuleRow(
                        title = "Bloquear Popups (Ventanas emergentes)",
                        subtitle = "Impide window.open() y ventanas emergentes de terceros en esta página.",
                        checked = siteShieldConfig.blockPopups,
                        switchTestTag = "browser_site_popups_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.POPUPS, enabled) }
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    SiteShieldModuleRow(
                        title = "Bloquear Pestañas en Segundo Plano",
                        subtitle = "Evita aperturas ocultas o popunders sin interacción real del usuario.",
                        checked = siteShieldConfig.blockBackgroundTabs,
                        switchTestTag = "browser_site_bg_tabs_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.BACKGROUND_TABS, enabled) }
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    SiteShieldModuleRow(
                        title = "Bloquear Redirecciones por Clic",
                        subtitle = "Detiene desvíos forzados a otros dominios y esquemas externos.",
                        checked = siteShieldConfig.blockClickRedirects,
                        switchTestTag = "browser_site_redirects_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.CLICK_REDIRECTS, enabled) }
                    )
                }
            }

            Text(
                text = "Privacidad y Red",
                style = MaterialTheme.typography.labelLarge,
                color = PlexohColors.ElectricCyan
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlexohColors.SurfaceElevated,
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SiteShieldModuleRow(
                        title = "Bloquear Rastreadores",
                        subtitle = "Detiene scripts de analíticas, píxeles de seguimiento y sendBeacon en $siteHost.",
                        checked = siteShieldConfig.blockTrackers,
                        switchTestTag = "browser_site_trackers_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.TRACKERS, enabled) }
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    SiteShieldModuleRow(
                        title = "Bloquear Cookies de Terceros",
                        subtitle = "Impide cookies de dominios externos para seguimiento entre sitios en $siteHost.",
                        checked = siteShieldConfig.blockThirdPartyCookies,
                        switchTestTag = "browser_site_third_party_cookies_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.THIRD_PARTY_COOKIES, enabled) }
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    SiteShieldModuleRow(
                        title = "Blindaje Estricto de Red",
                        subtitle = "Aísla fetch/XHR externos, clics sintéticos en descargas y popups same-origin en $siteHost.",
                        checked = siteShieldConfig.blockStrictNetwork,
                        switchTestTag = "browser_site_strict_network_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.STRICT_NETWORK, enabled) }
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    SiteShieldModuleRow(
                        title = "Anti-Huella Digital y WebRTC",
                        subtitle = "Evita fugas de IP local por WebRTC, ruido Canvas y lectura de hardware en $siteHost.",
                        checked = siteShieldConfig.blockFingerprinting,
                        switchTestTag = "browser_site_fingerprinting_switch",
                        onCheckedChange = { enabled -> onToggleModule(ShieldModule.FINGERPRINTING, enabled) }
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlexohColors.SurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (isSiteAllowlisted) PlexohColors.ElectricCyan.copy(alpha = 0.5f) else PlexohColors.BorderSubtle
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                SiteShieldModuleRow(
                    title = "Permitir sitio (Lista blanca)",
                    subtitle = "Desactiva todos los módulos a la vez en $siteHost.",
                    checked = isSiteAllowlisted,
                    switchTestTag = "browser_allowlist_toggle",
                    onCheckedChange = { onToggleSiteAllowlist() }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onReloadPage,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_site_shield_reload_btn"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Recargar", maxLines = 1)
                }
                Button(
                    onClick = onOpenGlobalShieldSettings,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_open_global_shield_btn"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Text("Escudo global", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SiteShieldModuleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    switchTestTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = PlexohColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = PlexohColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTestTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = PlexohColors.OnCyan,
                checkedTrackColor = PlexohColors.ElectricCyan,
                uncheckedThumbColor = PlexohColors.TextSecondary,
                uncheckedTrackColor = PlexohColors.SurfaceCard
            )
        )
    }
}

@Composable
private fun BlockedNoticeBanner(
    notice: BlockedNotice,
    onAllow: () -> Unit,
    onDisableModuleForSite: (ShieldModule) -> Unit,
    onDismiss: () -> Unit
) {
    val canManualAllow = (
        notice.reason == BlockReason.CLICK_REDIRECT ||
            notice.reason == BlockReason.POPUP ||
            notice.reason == BlockReason.BACKGROUND_TAB
        ) && (
        notice.targetUrl.startsWith("http://", ignoreCase = true) ||
            notice.targetUrl.startsWith("https://", ignoreCase = true)
        )
    val disableableModule = when (notice.reason) {
        BlockReason.VIDEO_AD -> ShieldModule.VIDEO_PLAY_ADS
        BlockReason.POPUP -> ShieldModule.POPUPS
        BlockReason.BACKGROUND_TAB -> ShieldModule.BACKGROUND_TABS
        BlockReason.STRICT_NETWORK -> ShieldModule.STRICT_NETWORK
        BlockReason.TRACKER -> ShieldModule.TRACKERS
        else -> null
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = PlexohColors.SurfaceElevated,
        border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = PlexohColors.ElectricCyan,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = notice.message,
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (canManualAllow) {
                TextButton(
                    onClick = onAllow,
                    modifier = Modifier.testTag("browser_allow_redirect_banner_btn")
                ) {
                    Text(
                        text = "Permitir",
                        color = PlexohColors.ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (disableableModule != null) {
                TextButton(
                    onClick = { onDisableModuleForSite(disableableModule) },
                    modifier = Modifier.testTag(
                        if (notice.reason == BlockReason.VIDEO_AD) "browser_disable_video_ads_banner_btn"
                        else "browser_disable_module_banner_btn"
                    )
                ) {
                    Text(
                        text = "Desactivar aquí",
                        color = PlexohColors.ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cerrar",
                    tint = PlexohColors.TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowserStartLanding(
    selectedEngine: DefaultSearchEngine,
    isIncognito: Boolean,
    favorites: List<FavoriteSite>,
    onSelectEngine: (DefaultSearchEngine) -> Unit,
    onQuickNavigate: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .background(
                        if (isIncognito) PlexohColors.CyberVioletContainer else PlexohColors.ElectricCyanContainer,
                        RoundedCornerShape(16.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isIncognito) Icons.Rounded.VisibilityOff else Icons.Rounded.Language,
                    contentDescription = null,
                    tint = if (isIncognito) PlexohColors.CyberViolet else PlexohColors.ElectricCyan,
                    modifier = Modifier.size(32.dp)
                )
            }

            Text(
                text = if (isIncognito) "Pestaña Incógnito Plexoh" else "Navegador Blindado Plexoh",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.TextPrimary,
                textAlign = TextAlign.Center
            )

            Text(
                text = if (isIncognito) {
                    "Sin historial local ni pestañas guardadas al cerrar esta pestaña."
                } else {
                    "AdBlock de red, bloqueo de popups, pestañas ocultas y redirecciones activo."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = PlexohColors.TextSecondary,
                textAlign = TextAlign.Center
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DefaultSearchEngine.entries.forEach { engine ->
                    FilterChip(
                        selected = selectedEngine == engine,
                        onClick = { onSelectEngine(engine) },
                        label = { Text(engine.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssistChip(
                    onClick = { onQuickNavigate("https://duckduckgo.com") },
                    label = { Text("DuckDuckGo") },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = PlexohColors.SurfaceElevated,
                        labelColor = PlexohColors.ElectricCyan
                    ),
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                )
                AssistChip(
                    onClick = { onQuickNavigate("https://www.wikipedia.org") },
                    label = { Text("Wikipedia") },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = PlexohColors.SurfaceElevated,
                        labelColor = PlexohColors.TextPrimary
                    ),
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                )
                favorites.take(6).forEach { fav ->
                    AssistChip(
                        onClick = { onQuickNavigate(fav.url) },
                        label = { Text(fav.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.ElectricCyan
                        ),
                        border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.4f))
                    )
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
