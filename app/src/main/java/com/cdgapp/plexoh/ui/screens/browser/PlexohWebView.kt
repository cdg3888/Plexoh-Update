package com.cdgapp.plexoh.ui.screens.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.URLUtil
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.shield.DomainUtils
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.ShieldDohMode
import com.cdgapp.plexoh.domain.model.ShieldResourceType
import com.cdgapp.plexoh.domain.model.UserAgentMode
import java.io.ByteArrayInputStream
import java.net.URISyntaxException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

internal class WebPageState {
    @Volatile var currentUrl: String? = null
    @Volatile var currentHost: String? = null
    @Volatile var currentTitle: String? = null
    @Volatile var currentUserAgent: String? = null
    @Volatile var currentThumbnailUrl: String? = null
}

class PlexohJavascriptBridge internal constructor(
    private val shieldFilterProvider: ShieldFilterProvider,
    private val streamSnifferEngine: StreamSnifferEngine,
    private val pageState: WebPageState,
    private val onShieldBlockedNotice: (BlockReason, String) -> Unit,
    private val onUrlChanged: (String) -> Unit,
    private val onBlobDownloaded: (base64OrDataUrl: String, fileName: String, mimeType: String?) -> Unit,
    private val onBlobDownloadFailedCallback: (String) -> Unit
) {
    private data class PendingBlobTransfer(
        val fileName: String,
        val mimeType: String?,
        val buffer: StringBuilder = StringBuilder()
    )

    private val pendingBlobTransfers = ConcurrentHashMap<String, PendingBlobTransfer>()

    fun clearPendingBlobs() {
        pendingBlobTransfers.clear()
    }

    @JavascriptInterface
    fun onPopupBlocked(attemptedUrl: String?) {
        val target = attemptedUrl?.takeIf { it.isNotBlank() } ?: "window.open()"
        shieldFilterProvider.recordBlockedEvent(BlockReason.POPUP, target)
        onShieldBlockedNotice(BlockReason.POPUP, target)
    }

    @JavascriptInterface
    fun onBackgroundTabBlocked(attemptedUrl: String?) {
        val target = attemptedUrl?.takeIf { it.isNotBlank() } ?: "tab_oculto"
        shieldFilterProvider.recordBlockedEvent(BlockReason.BACKGROUND_TAB, target)
        onShieldBlockedNotice(BlockReason.BACKGROUND_TAB, target)
    }

    @JavascriptInterface
    fun onVideoAdBlocked(detail: String?) {
        val target = detail?.takeIf { it.isNotBlank() } ?: "video_ad"
        shieldFilterProvider.recordBlockedEvent(BlockReason.VIDEO_AD, target)
        onShieldBlockedNotice(BlockReason.VIDEO_AD, target)
    }

    @JavascriptInterface
    fun onStrictNetworkBlocked(detail: String?) {
        val target = detail?.takeIf { it.isNotBlank() } ?: "strict_network"
        shieldFilterProvider.recordBlockedEvent(BlockReason.STRICT_NETWORK, target)
        onShieldBlockedNotice(BlockReason.STRICT_NETWORK, target)
    }

    @JavascriptInterface
    fun onTrackerBlocked(detail: String?) {
        val target = detail?.takeIf { it.isNotBlank() } ?: "tracker"
        shieldFilterProvider.recordBlockedEvent(BlockReason.TRACKER, target)
    }

    @JavascriptInterface
    fun onSpaUrlChanged(newUrl: String?) {
        if (!newUrl.isNullOrBlank() && newUrl != pageState.currentUrl) {
            pageState.currentUrl = newUrl
            pageState.currentHost = DomainUtils.extractHost(newUrl)
            pageState.currentThumbnailUrl = null
            onUrlChanged(newUrl)
            val lower = newUrl.lowercase()
            when {
                lower.contains("youtube.com/shorts/") ->
                    recordSocialPost(newUrl, pageState.currentTitle.orEmpty(), null, "YouTube")
                (lower.contains("instagram.com/") || lower.contains("instagr.am/")) &&
                    SPA_INSTAGRAM_PATH_REGEX.containsMatchIn(lower) ->
                    recordSocialPost(newUrl, pageState.currentTitle.orEmpty(), null, "Instagram")
                (lower.contains("facebook.com/") || lower.contains("fb.watch/")) &&
                    SPA_FACEBOOK_PATH_REGEX.containsMatchIn(lower) ->
                    recordSocialPost(newUrl, pageState.currentTitle.orEmpty(), null, "Facebook")
            }
        }
    }

    @JavascriptInterface
    fun onSocialPostViewed(url: String?, title: String?, author: String?, platform: String?) {
        val postUrl = url?.takeIf { it.isNotBlank() } ?: return
        val site = platform?.takeIf { it.isNotBlank() } ?: return
        title?.takeIf { it.isNotBlank() }?.let { pageState.currentTitle = it }
        recordSocialPost(postUrl, title ?: pageState.currentTitle.orEmpty(), author, site)
    }

    @JavascriptInterface
    fun onPageMetadataDetected(thumbnailUrl: String?) {
        val thumb = thumbnailUrl?.trim()?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        } ?: return
        pageState.currentThumbnailUrl = thumb
        val pageUrl = pageState.currentUrl?.takeIf { it.startsWith("http", true) } ?: return
        streamSnifferEngine.attachPageThumbnail(pageUrl, thumb)
    }

    @JavascriptInterface
    fun onDomMediaDetected(
        url: String?,
        mediaKind: String?,
        title: String?,
        mimeType: String?,
        thumbnailUrl: String?,
        width: Int,
        height: Int,
        durationSeconds: Long
    ) {
        val targetUrl = url?.trim()?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        } ?: return
        val pageUrl = pageState.currentUrl?.takeIf { it.startsWith("http", true) } ?: targetUrl
        val headers = buildHeadersForUrl(targetUrl, pageUrl)
        val resolvedThumb = thumbnailUrl?.trim()?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        } ?: pageState.currentThumbnailUrl

        streamSnifferEngine.recordPassiveMedia(
            url = targetUrl,
            mediaKind = mediaKind.orEmpty().ifBlank { "VIDEO" },
            title = title?.takeIf { it.isNotBlank() } ?: pageState.currentTitle,
            mimeType = mimeType?.takeIf { it.isNotBlank() },
            headers = headers,
            thumbnailUrl = resolvedThumb,
            width = width.takeIf { it > 0 },
            height = height.takeIf { it > 0 },
            durationSeconds = durationSeconds.takeIf { it > 0L }
        )
    }

    private fun buildHeadersForUrl(targetUrl: String, referer: String): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        pageState.currentUserAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        headers["Referer"] = referer
        try {
            CookieManager.getInstance().getCookie(targetUrl)
                ?.takeIf { it.isNotBlank() }
                ?.let { headers["Cookie"] = it }
        } catch (_: SecurityException) {
            // Cookie access can be restricted by the WebView origin.
        }
        return headers
    }

    @JavascriptInterface
    fun onBlobDataDownloaded(base64Data: String?, fileName: String?, mimeType: String?) {
        val payload = base64Data?.takeIf { it.isNotBlank() }
        if (payload == null) {
            onBlobDownloadFailedCallback("El archivo blob descargado está vacío.")
            return
        }
        val safeName = fileName?.trim()?.takeIf { it.isNotBlank() } ?: "descarga"
        onBlobDownloaded(payload, safeName, mimeType?.takeIf { it.isNotBlank() })
    }

    @JavascriptInterface
    fun onBlobChunkStarted(transferId: String?, fileName: String?, mimeType: String?) {
        val id = transferId?.takeIf { it.isNotBlank() } ?: return
        val safeName = fileName?.trim()?.takeIf { it.isNotBlank() } ?: "descarga"
        pendingBlobTransfers[id] = PendingBlobTransfer(
            fileName = safeName,
            mimeType = mimeType?.takeIf { it.isNotBlank() }
        )
    }

    @JavascriptInterface
    fun onBlobChunkPart(transferId: String?, base64Chunk: String?) {
        val id = transferId?.takeIf { it.isNotBlank() } ?: return
        val chunk = base64Chunk ?: return
        val transfer = pendingBlobTransfers[id] ?: return
        synchronized(transfer) {
            if (transfer.buffer.length + chunk.length > MAX_BLOB_BASE64_CHARS) {
                pendingBlobTransfers.remove(id)
                onBlobDownloadFailedCallback("El archivo blob excede el límite permitido (70 MB).")
                return
            }
            transfer.buffer.append(chunk)
        }
    }

    @JavascriptInterface
    fun onBlobChunkCompleted(transferId: String?) {
        val id = transferId?.takeIf { it.isNotBlank() } ?: return
        val transfer = pendingBlobTransfers.remove(id) ?: return
        val payload = synchronized(transfer) { transfer.buffer.toString() }
        if (payload.isBlank()) {
            onBlobDownloadFailedCallback("El archivo blob descargado está vacío.")
            return
        }
        onBlobDownloaded(payload, transfer.fileName, transfer.mimeType)
    }

    @JavascriptInterface
    fun onBlobChunkAborted(transferId: String?, reason: String?) {
        if (!transferId.isNullOrBlank()) {
            pendingBlobTransfers.remove(transferId)
        }
        onBlobDownloadFailedCallback(reason?.takeIf { it.isNotBlank() } ?: "No se pudo leer el archivo blob.")
    }

    @JavascriptInterface
    fun onBlobDownloadFailed(reason: String?) {
        onBlobDownloadFailedCallback(reason?.takeIf { it.isNotBlank() } ?: "No se pudo leer el archivo blob.")
    }

    private companion object {
        const val MAX_BLOB_BASE64_CHARS = 96_000_000
    }

    private fun recordSocialPost(url: String, title: String, author: String?, platform: String) {
        val headers = buildHeadersForUrl(url, url)
        streamSnifferEngine.recordSocialPost(url, title, author, platform, headers)
    }
}

@Stable
class PlexohWebViewController {
    internal var webView: WebView? = null
    internal var pendingUserUrl: String? = null

    var canGoBack by mutableStateOf(false)
        internal set
    var canGoForward by mutableStateOf(false)
        internal set

    fun goBack() {
        webView?.takeIf { it.canGoBack() }?.goBack()
    }

    fun goForward() {
        webView?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reload() {
        webView?.reload()
    }

    fun loadUrl(url: String) {
        pendingUserUrl = url
        webView?.loadUrl(url)
    }

    fun closeCurrentPage() {
        pendingUserUrl = null
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
        }
        canGoBack = false
        canGoForward = false
    }

    internal fun syncNavigationFlags() {
        val wv = webView ?: return
        canGoBack = wv.canGoBack()
        canGoForward = wv.canGoForward()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PlexohWebView(
    targetUrl: String,
    loadNonce: Int,
    savedStateBundle: Bundle?,
    onSaveState: (Bundle) -> Unit,
    controller: PlexohWebViewController,
    shieldFilterProvider: ShieldFilterProvider,
    streamSnifferEngine: StreamSnifferEngine,
    shieldConfig: ShieldConfig,
    siteShieldConfig: ShieldConfig = shieldConfig,
    userAgentMode: UserAgentMode,
    isIncognito: Boolean = false,
    isSiteAllowlisted: Boolean = false,
    isVideoPlayAdsBlocked: Boolean = siteShieldConfig.blockVideoPlayAds,
    onUrlChanged: (String) -> Unit,
    onUserAgentChanged: (String) -> Unit = {},
    onTitleChanged: (String) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onShieldBlockedNotice: (BlockReason, String) -> Unit,
    onHttpErrorReceived: (Int, String) -> Unit = { _, _ -> },
    onBrowserDownloadRequested: (url: String, fileName: String, userAgent: String?, mimeType: String?, cookie: String?, referer: String?) -> Unit = { _, _, _, _, _, _ -> },
    onBrowserBlobDownloaded: (base64OrDataUrl: String, fileName: String, mimeType: String?) -> Unit = { _, _, _ -> },
    onBrowserDataUrlRequested: (dataUrl: String, fileName: String, mimeType: String?) -> Unit = { _, _, _ -> },
    onOpenUrlInNewTab: (String) -> Unit = {},
    onBrowserDownloadStarted: (String) -> Unit = {},
    onBrowserDownloadFailed: (String) -> Unit = {},
    onShowCustomViewCallback: (View, WebChromeClient.CustomViewCallback) -> Unit = { _, cb -> cb.onCustomViewHidden() },
    onHideCustomViewCallback: () -> Unit = {},
    onRenderProcessCrashed: (isCrashLoop: Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val pageState = remember { WebPageState() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRecreateNonce by remember { mutableStateOf(0) }
    val lastRenderCrashAtMillis = remember { mutableStateOf(0L) }
    val isCrashRecovering = remember { mutableStateOf(false) }

    val jsBridge = remember(
        shieldFilterProvider,
        streamSnifferEngine,
        onShieldBlockedNotice,
        onUrlChanged,
        onBrowserBlobDownloaded,
        onBrowserDownloadFailed
    ) {
        PlexohJavascriptBridge(
            shieldFilterProvider = shieldFilterProvider,
            streamSnifferEngine = streamSnifferEngine,
            pageState = pageState,
            onShieldBlockedNotice = onShieldBlockedNotice,
            onUrlChanged = onUrlChanged,
            onBlobDownloaded = onBrowserBlobDownloaded,
            onBlobDownloadFailedCallback = onBrowserDownloadFailed
        )
    }

    val documentStartHandler = remember { mutableStateOf<ScriptHandler?>(null) }

    LaunchedEffect(siteShieldConfig, shieldConfig, isSiteAllowlisted, isVideoPlayAdsBlocked) {
        val effectiveAds = if (isSiteAllowlisted) false else siteShieldConfig.blockAds
        val effectiveAntiAdblock = if (isSiteAllowlisted) false else siteShieldConfig.enableAntiAdblockDefuser
        val effectivePopups = if (isSiteAllowlisted) false else siteShieldConfig.blockPopups
        val effectiveBgTabs = if (isSiteAllowlisted) false else siteShieldConfig.blockBackgroundTabs
        val effectiveVideoAds = if (isSiteAllowlisted) false else (siteShieldConfig.blockVideoPlayAds && isVideoPlayAdsBlocked)
        val effectiveStrictNetwork = if (isSiteAllowlisted) false else siteShieldConfig.blockStrictNetwork
        val effectiveTrackers = if (isSiteAllowlisted) false else siteShieldConfig.blockTrackers
        val effectiveThirdPartyCookies = if (isSiteAllowlisted) false else siteShieldConfig.blockThirdPartyCookies
        val effectiveFingerprinting = if (isSiteAllowlisted) false else siteShieldConfig.blockFingerprinting
        val hostOrUrl = pageState.currentHost ?: pageState.currentUrl ?: targetUrl
        val cosmeticSelectors = if (effectiveAds) {
            shieldFilterProvider.getCosmeticSelectorsForSite(hostOrUrl)
        } else {
            emptyList()
        }
        controller.webView?.let { wv ->
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, !effectiveThirdPartyCookies)
            documentStartHandler.value = registerDocumentStartShieldScripts(
                webView = wv,
                previousHandler = documentStartHandler.value,
                blockAds = effectiveAds,
                blockPopups = effectivePopups,
                blockBgTabs = effectiveBgTabs,
                blockVideoAds = effectiveVideoAds,
                blockStrictNetwork = effectiveStrictNetwork,
                blockTrackers = effectiveTrackers,
                blockFingerprinting = effectiveFingerprinting,
                cosmeticSelectors = cosmeticSelectors,
                enableAntiAdblock = effectiveAntiAdblock
            )
            wv.evaluateJavascript(
                buildFlagSyncScript(
                    blockAds = effectiveAds,
                    blockPopups = effectivePopups,
                    blockBgTabs = effectiveBgTabs,
                    blockVideoAds = effectiveVideoAds,
                    blockStrictNetwork = effectiveStrictNetwork,
                    blockTrackers = effectiveTrackers,
                    blockFingerprinting = effectiveFingerprinting,
                    enableAntiAdblock = effectiveAntiAdblock
                ),
                null
            )
            wv.evaluateJavascript(buildAntiAdBlockScriptlet(effectiveAntiAdblock), null)
            wv.evaluateJavascript(buildCosmeticAdBlockScript(effectiveAds, cosmeticSelectors), null)
        }
    }

    LaunchedEffect(userAgentMode) {
        controller.webView?.let { wv ->
            val ua = resolveUserAgent(
                userAgentMode,
                WebSettings.getDefaultUserAgent(wv.context),
                wv.url
            )
            if (wv.settings.userAgentString != ua) {
                wv.settings.userAgentString = ua
                pageState.currentUserAgent = ua
                onUserAgentChanged(ua)
                if (wv.url != null && wv.url != "about:blank") {
                    wv.reload()
                }
            }
        }
    }

    val lastHandledNonce = remember { mutableStateOf(0) }

    LaunchedEffect(loadNonce) {
        if (targetUrl.isNotBlank() && loadNonce > 0 && loadNonce != lastHandledNonce.value) {
            lastHandledNonce.value = loadNonce
            controller.webView?.let { wv ->
                val ua = resolveUserAgent(
                    userAgentMode,
                    WebSettings.getDefaultUserAgent(wv.context),
                    targetUrl
                )
                wv.settings.userAgentString = ua
                pageState.currentUserAgent = ua
                onUserAgentChanged(ua)
            }
            controller.loadUrl(targetUrl)
        }
    }

    val pendingTempCleanups = remember { mutableListOf<() -> Unit>() }

    DisposableEffect(Unit) {
        onDispose {
            onHideCustomViewCallback()
            jsBridge.clearPendingBlobs()
            mainHandler.removeCallbacksAndMessages(null)
            pendingTempCleanups.toList().forEach { cleanup -> runCatching { cleanup() } }
            pendingTempCleanups.clear()
            runCatching { documentStartHandler.value?.remove() }
            documentStartHandler.value = null
            controller.webView?.let { wv ->
                if (!isIncognito) {
                    runCatching { CookieManager.getInstance().flush() }
                    val bundle = Bundle()
                    wv.saveState(bundle)
                    if (!bundle.isEmpty) {
                        onSaveState(bundle)
                    }
                } else {
                    wv.clearHistory()
                    wv.clearFormData()
                    wv.clearCache(false)
                }
                wv.stopLoading()
                wv.removeJavascriptInterface("PlexohShieldBridge")
                wv.destroy()
            }
            controller.webView = null
        }
    }

    fun dispatchWebViewDownload(
        hostWebView: WebView?,
        rawUrl: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        val downloadUrl = rawUrl?.takeIf { it.isNotBlank() }
        val downloadUri = downloadUrl?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val downloadScheme = downloadUri?.scheme?.lowercase()
        if (downloadUrl == null || downloadUri == null ||
            downloadScheme !in setOf("http", "https", "blob", "data")
        ) {
            onBrowserDownloadFailed("No se pudo iniciar: enlace de descarga no válido.")
            return
        }

        val fileName = resolveDownloadFileName(downloadUrl, contentDisposition, mimeType)

        when (downloadScheme) {
            "data" -> {
                onBrowserDataUrlRequested(downloadUrl, fileName, mimeType)
                return
            }
            "blob" -> {
                val targetWv = hostWebView ?: controller.webView
                if (targetWv == null) {
                    onBrowserDownloadFailed("No se pudo leer el archivo blob.")
                    return
                }
                onBrowserDownloadStarted(fileName)
                val script = buildBlobFetchScript(downloadUrl, fileName, mimeType.orEmpty())
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    targetWv.evaluateJavascript(script, null)
                } else {
                    targetWv.post { targetWv.evaluateJavascript(script, null) }
                }
                return
            }
        }

        val cookie = try {
            CookieManager.getInstance().getCookie(downloadUrl)?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            DiagnosticLogger.record("BrowserDownload", "No fue posible leer cookies para la descarga")
            null
        }
        val referer = pageState.currentUrl?.takeIf { it.isNotBlank() }

        try {
            onBrowserDownloadRequested(
                downloadUrl,
                fileName,
                userAgent,
                mimeType,
                cookie,
                referer
            )
        } catch (error: Exception) {
            DiagnosticLogger.record("BrowserDownload", "Error al procesar solicitud de descarga", error)
            onBrowserDownloadFailed("No se pudo procesar la solicitud de descarga.")
        }
    }

    key(webViewRecreateNonce) {
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )

                    val defaultUa = WebSettings.getDefaultUserAgent(ctx)
                    val resolvedUa = resolveUserAgent(userAgentMode, defaultUa, targetUrl)
                    pageState.currentUserAgent = resolvedUa

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = !isIncognito
                        setSupportMultipleWindows(true)
                        javaScriptCanOpenWindowsAutomatically = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        builtInZoomControls = true
                        displayZoomControls = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        cacheMode = if (isIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
                        userAgentString = resolvedUa
                    }

                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(
                        this,
                        isSiteAllowlisted || !siteShieldConfig.blockThirdPartyCookies
                    )

                    setDownloadListener { rawUrl, userAgent, contentDisposition, mimeType, _ ->
                        dispatchWebViewDownload(
                            hostWebView = this,
                            rawUrl = rawUrl,
                            userAgent = userAgent,
                            contentDisposition = contentDisposition,
                            mimeType = mimeType
                        )
                    }

                    addJavascriptInterface(jsBridge, "PlexohShieldBridge")
                    documentStartHandler.value = registerDocumentStartShieldScripts(
                        webView = this,
                        previousHandler = documentStartHandler.value,
                        blockAds = !isSiteAllowlisted && siteShieldConfig.blockAds,
                        blockPopups = !isSiteAllowlisted && siteShieldConfig.blockPopups,
                        blockBgTabs = !isSiteAllowlisted && siteShieldConfig.blockBackgroundTabs,
                        blockVideoAds = !isSiteAllowlisted && siteShieldConfig.blockVideoPlayAds && isVideoPlayAdsBlocked,
                        blockStrictNetwork = !isSiteAllowlisted && siteShieldConfig.blockStrictNetwork,
                        blockTrackers = !isSiteAllowlisted && siteShieldConfig.blockTrackers,
                        blockFingerprinting = !isSiteAllowlisted && siteShieldConfig.blockFingerprinting,
                        cosmeticSelectors = if (!isSiteAllowlisted && siteShieldConfig.blockAds) {
                            shieldFilterProvider.getCosmeticSelectorsForSite(targetUrl)
                        } else {
                            emptyList()
                        },
                        enableAntiAdblock = !isSiteAllowlisted && siteShieldConfig.enableAntiAdblockDefuser
                    )

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            val safeUrl = url.orEmpty()
                            if (safeUrl != pageState.currentUrl) {
                                pageState.currentThumbnailUrl = null
                            }
                            pageState.currentUrl = safeUrl
                            pageState.currentHost = DomainUtils.extractHost(safeUrl)
                            view?.settings?.userAgentString
                                ?.takeIf(String::isNotBlank)
                                ?.let {
                                    pageState.currentUserAgent = it
                                    onUserAgentChanged(it)
                                }
                            onUrlChanged(safeUrl)
                            controller.syncNavigationFlags()
                            val hostOrUrl = pageState.currentHost ?: safeUrl
                            val siteAllowlisted = shieldFilterProvider.isHostAllowlisted(hostOrUrl)
                            val siteShield = shieldFilterProvider.getEffectiveConfigForSite(hostOrUrl)
                            val effectiveAds = !siteAllowlisted && siteShield.blockAds
                            val effectiveAntiAdblock = !siteAllowlisted && siteShield.enableAntiAdblockDefuser
                            val effectivePopups = !siteAllowlisted && siteShield.blockPopups
                            val effectiveBgTabs = !siteAllowlisted && siteShield.blockBackgroundTabs
                            val effectiveVideoAds = !siteAllowlisted && siteShield.blockVideoPlayAds
                            val effectiveStrictNetwork = !siteAllowlisted && siteShield.blockStrictNetwork
                            val effectiveTrackers = !siteAllowlisted && siteShield.blockTrackers
                            val effectiveFingerprinting = !siteAllowlisted && siteShield.blockFingerprinting
                            val cosmeticSelectors = if (effectiveAds) {
                                shieldFilterProvider.getCosmeticSelectorsForSite(hostOrUrl)
                            } else {
                                emptyList()
                            }
                            if (view != null) {
                                CookieManager.getInstance().setAcceptThirdPartyCookies(
                                    view,
                                    siteAllowlisted || !siteShield.blockThirdPartyCookies
                                )
                                documentStartHandler.value = registerDocumentStartShieldScripts(
                                    webView = view,
                                    previousHandler = documentStartHandler.value,
                                    blockAds = effectiveAds,
                                    blockPopups = effectivePopups,
                                    blockBgTabs = effectiveBgTabs,
                                    blockVideoAds = effectiveVideoAds,
                                    blockStrictNetwork = effectiveStrictNetwork,
                                    blockTrackers = effectiveTrackers,
                                    blockFingerprinting = effectiveFingerprinting,
                                    cosmeticSelectors = cosmeticSelectors,
                                    enableAntiAdblock = effectiveAntiAdblock
                                )
                            }
                            view?.evaluateJavascript(
                                buildFlagSyncScript(
                                    blockAds = effectiveAds,
                                    blockPopups = effectivePopups,
                                    blockBgTabs = effectiveBgTabs,
                                    blockVideoAds = effectiveVideoAds,
                                    blockStrictNetwork = effectiveStrictNetwork,
                                    blockTrackers = effectiveTrackers,
                                    blockFingerprinting = effectiveFingerprinting,
                                    enableAntiAdblock = effectiveAntiAdblock
                                ),
                                null
                            )
                            view?.evaluateJavascript(
                                buildAntiAdBlockScriptlet(effectiveAntiAdblock),
                                null
                            )
                            view?.evaluateJavascript(
                                buildAntiPopupScript(
                                    blockPopups = effectivePopups,
                                    blockBgTabs = effectiveBgTabs,
                                    blockVideoAds = effectiveVideoAds,
                                    blockStrictNetwork = effectiveStrictNetwork
                                ),
                                null
                            )
                            view?.evaluateJavascript(
                                buildPrivacyShieldScript(
                                    blockTrackers = effectiveTrackers,
                                    blockFingerprinting = effectiveFingerprinting
                                ),
                                null
                            )
                            view?.evaluateJavascript(
                                buildVideoPlayAdBlockerScript(effectiveVideoAds),
                                null
                            )
                            view?.evaluateJavascript(
                                buildCosmeticAdBlockScript(effectiveAds, cosmeticSelectors),
                                null
                            )
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (!isIncognito) {
                                runCatching { CookieManager.getInstance().flush() }
                            }
                            controller.syncNavigationFlags()
                            val hostOrUrl = pageState.currentHost ?: url
                            val siteAllowlisted = shieldFilterProvider.isHostAllowlisted(hostOrUrl)
                            val siteShield = shieldFilterProvider.getEffectiveConfigForSite(hostOrUrl)
                            val effectiveAds = !siteAllowlisted && siteShield.blockAds
                            val effectiveAntiAdblock = !siteAllowlisted && siteShield.enableAntiAdblockDefuser
                            val effectivePopups = !siteAllowlisted && siteShield.blockPopups
                            val effectiveBgTabs = !siteAllowlisted && siteShield.blockBackgroundTabs
                            val effectiveVideoAds = !siteAllowlisted && siteShield.blockVideoPlayAds
                            val effectiveStrictNetwork = !siteAllowlisted && siteShield.blockStrictNetwork
                            val effectiveTrackers = !siteAllowlisted && siteShield.blockTrackers
                            val effectiveFingerprinting = !siteAllowlisted && siteShield.blockFingerprinting
                            val cosmeticSelectors = if (effectiveAds) {
                                shieldFilterProvider.getCosmeticSelectorsForSite(hostOrUrl)
                            } else {
                                emptyList()
                            }
                            view?.evaluateJavascript(
                                buildAntiAdBlockScriptlet(effectiveAntiAdblock),
                                null
                            )
                            view?.evaluateJavascript(
                                buildAntiPopupScript(
                                    blockPopups = effectivePopups,
                                    blockBgTabs = effectiveBgTabs,
                                    blockVideoAds = effectiveVideoAds,
                                    blockStrictNetwork = effectiveStrictNetwork
                                ),
                                null
                            )
                            view?.evaluateJavascript(
                                buildPrivacyShieldScript(
                                    blockTrackers = effectiveTrackers,
                                    blockFingerprinting = effectiveFingerprinting
                                ),
                                null
                            )
                            view?.evaluateJavascript(
                                buildVideoPlayAdBlockerScript(effectiveVideoAds),
                                null
                            )
                            view?.evaluateJavascript(
                                buildCosmeticAdBlockScript(effectiveAds, cosmeticSelectors),
                                null
                            )
                            view?.evaluateJavascript(buildSpaObserverScript(), null)
                            view?.evaluateJavascript(buildSocialPostObserverScript(), null)
                            view?.evaluateJavascript(buildPassiveMediaObserverScript(), null)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: android.webkit.WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                val classification = if (error?.errorCode == -6) {
                                    "conexión remota rechazada"
                                } else {
                                    "error de carga WebView"
                                }
                                DiagnosticLogger.record(
                                    "WebView",
                                    "$classification (${error?.errorCode ?: -1}) en ${request.url}: ${error?.description ?: "desconocido"}"
                                )
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            super.onReceivedHttpError(view, request, errorResponse)
                            if (request?.isForMainFrame == true && errorResponse != null) {
                                onHttpErrorReceived(errorResponse.statusCode, request.url.toString())
                            }
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            val didCrash = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                detail?.didCrash() == true
                            DiagnosticLogger.record(
                                "WebView",
                                "El proceso de renderizado terminó (crash=$didCrash)"
                            )
                            onHideCustomViewCallback()
                            jsBridge.clearPendingBlobs()
                            pendingTempCleanups.toList().forEach { cleanup -> runCatching { cleanup() } }
                            pendingTempCleanups.clear()
                            runCatching { documentStartHandler.value?.remove() }
                            documentStartHandler.value = null
                            runCatching {
                                view?.stopLoading()
                                view?.removeJavascriptInterface("PlexohShieldBridge")
                                (view?.parent as? ViewGroup)?.removeView(view)
                                view?.destroy()
                            }
                            if (controller.webView === view) {
                                controller.webView = null
                            }

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastRenderCrashAtMillis.value
                            lastRenderCrashAtMillis.value = now
                            val canAutoRecover = elapsed >= 10_000L
                            onRenderProcessCrashed(!canAutoRecover)
                            if (canAutoRecover) {
                                mainHandler.post {
                                    isCrashRecovering.value = true
                                    webViewRecreateNonce += 1
                                }
                            }
                            return true
                        }

                        override fun doUpdateVisitedHistory(
                            view: WebView?,
                            url: String?,
                            isReload: Boolean
                        ) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            controller.syncNavigationFlags()
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString() ?: return null
                            val scheme = request.url.scheme?.lowercase()
                            if (scheme != "http" && scheme != "https") {
                                return null
                            }

                            val refererOrOriginUrl = request.requestHeaders?.entries
                                ?.firstOrNull { it.key.equals("Referer", ignoreCase = true) || it.key.equals("Origin", ignoreCase = true) }
                                ?.value
                            val pageHost = pageState.currentHost
                                ?: DomainUtils.extractHost(pageState.currentUrl)
                                ?: DomainUtils.extractHost(refererOrOriginUrl)
                            val reqHost = DomainUtils.extractHost(reqUrl)
                            val isThirdParty = pageHost != null && reqHost != null &&
                                DomainUtils.registrableDomain(pageHost) != DomainUtils.registrableDomain(reqHost)
                            val siteAllowlisted = shieldFilterProvider.isHostAllowlisted(pageHost)
                            val acceptHeader = request.requestHeaders?.entries
                                ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
                                ?.value?.lowercase().orEmpty()
                            val secFetchDest = request.requestHeaders?.entries
                                ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
                                ?.value?.lowercase().orEmpty()
                            val secFetchMode = request.requestHeaders?.entries
                                ?.firstOrNull { it.key.equals("Sec-Fetch-Mode", ignoreCase = true) }
                                ?.value?.lowercase().orEmpty()
                            val xRequestedWith = request.requestHeaders?.entries
                                ?.firstOrNull { it.key.equals("X-Requested-With", ignoreCase = true) }
                                ?.value?.lowercase().orEmpty()
                            val reqPathLower = request.url.encodedPath?.lowercase().orEmpty()
                            val expectsJson = acceptHeader.contains("application/json") ||
                                acceptHeader.contains("+json") ||
                                reqPathLower.endsWith(".json")
                            val isIframeSubdocument = secFetchDest == "iframe" ||
                                secFetchDest == "frame" ||
                                secFetchDest == "fencedframe"
                            val isXhrOrFetch = secFetchDest == "empty" ||
                                secFetchMode == "cors" ||
                                secFetchMode == "same-origin" ||
                                xRequestedWith == "xmlhttprequest"
                            val resourceType = when {
                                isIframeSubdocument -> ShieldResourceType.SUBDOCUMENT
                                secFetchDest == "script" || reqPathLower.endsWith(".js") || reqPathLower.endsWith(".mjs") ->
                                    ShieldResourceType.SCRIPT
                                secFetchDest == "style" || reqPathLower.endsWith(".css") ->
                                    ShieldResourceType.STYLESHEET
                                secFetchDest == "font" ||
                                    reqPathLower.endsWith(".woff") ||
                                    reqPathLower.endsWith(".woff2") ||
                                    reqPathLower.endsWith(".ttf") ||
                                    reqPathLower.endsWith(".otf") ||
                                    reqPathLower.endsWith(".eot") ->
                                    ShieldResourceType.FONT
                                secFetchDest == "video" || secFetchDest == "audio" || isMediaAssetForShieldProtection(reqPathLower) ->
                                    ShieldResourceType.MEDIA
                                secFetchDest == "image" ||
                                    reqPathLower.endsWith(".png") ||
                                    reqPathLower.endsWith(".jpg") ||
                                    reqPathLower.endsWith(".jpeg") ||
                                    reqPathLower.endsWith(".gif") ||
                                    reqPathLower.endsWith(".webp") ||
                                    reqPathLower.endsWith(".svg") ||
                                    reqPathLower.endsWith(".avif") ->
                                    ShieldResourceType.IMAGE
                                isXhrOrFetch -> ShieldResourceType.XMLHTTPREQUEST
                                else -> ShieldResourceType.OTHER
                            }
                            val isStreamingMediaAsset = resourceType == ShieldResourceType.MEDIA ||
                                isMediaAssetForShieldProtection(reqPathLower)
                            val isSameSiteApiOrJson = !isThirdParty && (expectsJson || isXhrOrFetch || reqPathLower.contains("/api/"))

                            val siteShield = shieldFilterProvider.getEffectiveConfigForSite(pageHost)
                            val isExternalFetchOrXhr = isThirdParty && (isXhrOrFetch || expectsJson)
                            val bypassExternalFetchXhr = isExternalFetchOrXhr && !siteShield.blockStrictNetwork

                            if (!request.isForMainFrame && !siteAllowlisted && !isSameSiteApiOrJson && !bypassExternalFetchXhr) {
                                // 1. VIDEO-PLAY AD-BLOCK (per-page toggleable)
                                if (siteShield.blockVideoPlayAds) {
                                    val videoAdEvaluation = shieldFilterProvider.evaluateVideoAdRequest(
                                        url = reqUrl,
                                        pageHost = pageHost,
                                        isThirdParty = isThirdParty
                                    )
                                    if (videoAdEvaluation.shouldBlock) {
                                        shieldFilterProvider.recordBlockedEvent(BlockReason.VIDEO_AD, reqUrl)
                                        val lowerReq = reqUrl.lowercase()
                                        val isVastOrXml = lowerReq.contains("vast") ||
                                            lowerReq.contains("vmap") ||
                                            lowerReq.endsWith(".xml")
                                        return buildBlockedResponse(
                                            resourceType = resourceType,
                                            expectsJson = expectsJson,
                                            isIframeSubdocument = isIframeSubdocument,
                                            isVastOrXml = isVastOrXml
                                        )
                                    }
                                }

                                if (!isStreamingMediaAsset) {
                                    // 2. AD-BLOCK (includes $third-party, $script, $image, $subdocument, $xmlhttprequest)
                                    if (siteShield.blockAds) {
                                        val evaluation = shieldFilterProvider.evaluateRequest(
                                            url = reqUrl,
                                            pageHost = pageHost,
                                            isThirdParty = isThirdParty,
                                            resourceType = resourceType
                                        )
                                        val blockAdIframe = !evaluation.shouldBlock &&
                                            isIframeSubdocument &&
                                            isThirdParty &&
                                            isLikelyAdIframeUrl(reqUrl, reqPathLower)
                                        if (evaluation.shouldBlock || blockAdIframe) {
                                            val recordedReason = if (isExternalFetchOrXhr) {
                                                BlockReason.STRICT_NETWORK
                                            } else {
                                                evaluation.reason.takeIf { it != BlockReason.ALLOWED } ?: BlockReason.AD_HOST
                                            }
                                            shieldFilterProvider.recordBlockedEvent(recordedReason, reqUrl)
                                            return buildBlockedResponse(
                                                resourceType = resourceType,
                                                expectsJson = expectsJson,
                                                isIframeSubdocument = isIframeSubdocument,
                                                isVastOrXml = false
                                            )
                                        }
                                    }

                                    // 3. TRACKER BLOCKER & STRICT NETWORK FETCH/XHR
                                    if (siteShield.blockTrackers) {
                                        val trackerEvaluation = shieldFilterProvider.evaluateTrackerRequest(
                                            url = reqUrl,
                                            pageHost = pageHost,
                                            isThirdParty = isThirdParty
                                        )
                                        if (trackerEvaluation.shouldBlock) {
                                            val recordedReason = if (isExternalFetchOrXhr) {
                                                BlockReason.STRICT_NETWORK
                                            } else {
                                                BlockReason.TRACKER
                                            }
                                            shieldFilterProvider.recordBlockedEvent(recordedReason, reqUrl)
                                            return buildBlockedResponse(
                                                resourceType = resourceType,
                                                expectsJson = expectsJson,
                                                isIframeSubdocument = isIframeSubdocument,
                                                isVastOrXml = false
                                            )
                                        }
                                    }

                                    if (isExternalFetchOrXhr &&
                                        siteShield.blockStrictNetwork &&
                                        !isSocialInternalCdn(reqUrl, pageState.currentUrl) &&
                                        isStrictExternalFetchOrXhr(reqUrl, reqPathLower)
                                    ) {
                                        shieldFilterProvider.recordBlockedEvent(BlockReason.STRICT_NETWORK, reqUrl)
                                        return buildBlockedResponse(
                                            resourceType = resourceType,
                                            expectsJson = expectsJson,
                                            isIframeSubdocument = isIframeSubdocument,
                                            isVastOrXml = false
                                        )
                                    }

                                    // 4. ADGUARD DNS-OVER-HTTPS (DoH) THIRD-PARTY HOST CHECK
                                    if (siteShield.dohMode == ShieldDohMode.ADGUARD_DOH &&
                                        isThirdParty &&
                                        shieldFilterProvider.isHostBlockedByDoh(reqHost, pageHost, isThirdParty)
                                    ) {
                                        shieldFilterProvider.recordBlockedEvent(BlockReason.AD_HOST, reqUrl)
                                        return buildBlockedResponse(
                                            resourceType = resourceType,
                                            expectsJson = expectsJson,
                                            isIframeSubdocument = isIframeSubdocument,
                                            isVastOrXml = false
                                        )
                                    }
                                }
                            }

                            // 4. Pre-filter static assets & media segments before CookieManager IPC & Sniffer
                            val reqPath = request.url.encodedPath?.lowercase().orEmpty()
                            if (isStaticAssetPath(reqPath) ||
                                isSnifferSkippedSegmentPath(reqPath) ||
                                isLikelyUiImageAsset(reqUrl, reqPath) ||
                                isSocialInternalCdn(reqUrl, pageState.currentUrl)
                            ) {
                                return super.shouldInterceptRequest(view, request)
                            }

                            // 5. STREAM SNIFFER (Parallel, enriched with Referer, Origin, User-Agent, and Cookie)
                            val enrichedHeaders = LinkedHashMap<String, String>()
                            request.requestHeaders?.forEach { (k, v) ->
                                val lower = k.lowercase()
                                val isVolatile = lower == "range" || lower == "host" ||
                                    lower == "content-length" || lower == "connection" ||
                                    lower == "accept-encoding" || lower == "transfer-encoding" ||
                                    lower == "upgrade-insecure-requests" || lower == "priority" ||
                                    lower.startsWith("if-") || lower.startsWith("sec-")
                                if (!isVolatile && v.isNotBlank()) {
                                    enrichedHeaders[k] = v
                                }
                            }
                            pageState.currentUrl?.takeIf { it.isNotBlank() && it != "about:blank" }?.let { ref ->
                                if (enrichedHeaders.keys.none { it.equals("Referer", ignoreCase = true) }) {
                                    enrichedHeaders["Referer"] = ref
                                }
                                if (enrichedHeaders.keys.none { it.equals("Origin", ignoreCase = true) }) {
                                    runCatching { java.net.URI(ref) }.getOrNull()?.let { uri ->
                                        if (!uri.scheme.isNullOrBlank() && !uri.authority.isNullOrBlank()) {
                                            enrichedHeaders["Origin"] = "${uri.scheme}://${uri.authority}"
                                        }
                                    }
                                }
                            }
                            pageState.currentUserAgent?.takeIf { it.isNotBlank() }?.let { ua ->
                                if (enrichedHeaders.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                                    enrichedHeaders["User-Agent"] = ua
                                }
                            }
                            try {
                                CookieManager.getInstance().getCookie(reqUrl)
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let { cookie ->
                                        if (enrichedHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                                            enrichedHeaders["Cookie"] = cookie
                                        }
                                    }
                            } catch (_: SecurityException) {
                                // Ignore cookie access errors on restricted origins
                            }

                            streamSnifferEngine.inspectNetworkRequest(
                                url = reqUrl,
                                mimeType = enrichedHeaders["Content-Type"]
                                    ?: enrichedHeaders["content-type"],
                                headers = enrichedHeaders,
                                sourceTitle = pageState.currentTitle
                            )

                            return super.shouldInterceptRequest(view, request)
                        }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val req = request ?: return false
                        if (!req.isForMainFrame) return false

                        val nextUrl = req.url.toString()
                        val scheme = req.url.scheme?.lowercase().orEmpty()
                        if (scheme == "http" || scheme == "https") {
                            val webContext = view?.context ?: controller.webView?.context ?: return false
                            val desiredUserAgent = resolveUserAgent(
                                userAgentMode,
                                WebSettings.getDefaultUserAgent(webContext),
                                nextUrl
                            )
                            if (view?.settings?.userAgentString != desiredUserAgent) {
                                view?.settings?.userAgentString = desiredUserAgent
                                pageState.currentUserAgent = desiredUserAgent
                            }
                        }

                        val siteSourceUrl = pageState.currentUrl ?: pageState.currentHost
                        if (shieldFilterProvider.consumeTemporaryRedirectIfAllowed(nextUrl) ||
                            shieldFilterProvider.isPersistentRedirectAllowed(siteSourceUrl, nextUrl)
                        ) {
                            return false
                        }

                        val pendingBar = controller.pendingUserUrl
                        if (pendingBar != null &&
                            DomainUtils.extractHost(pendingBar) == DomainUtils.extractHost(nextUrl)
                        ) {
                            return false
                        }

                        val siteShield = shieldFilterProvider.getEffectiveConfigForSite(pageState.currentHost ?: pageState.currentUrl)

                        if (scheme != "http" && scheme != "https" && scheme != "about") {
                            if (siteShield.blockClickRedirects) {
                                shieldFilterProvider.recordBlockedEvent(BlockReason.CLICK_REDIRECT, nextUrl)
                                onShieldBlockedNotice(BlockReason.CLICK_REDIRECT, nextUrl)
                                return true
                            }
                            try {
                                val intent = if (scheme == "intent") {
                                    Intent.parseUri(nextUrl, Intent.URI_INTENT_SCHEME)
                                } else {
                                    Intent(Intent.ACTION_VIEW, req.url)
                                }
                                view?.context?.startActivity(intent)
                            } catch (_: ActivityNotFoundException) {
                                // Ignore unhandled external schemes
                            } catch (_: URISyntaxException) {
                                // Ignore malformed intent URIs
                            }
                            return true
                        }

                        if (siteShield.blockClickRedirects) {
                            val currentRoot = DomainUtils.registrableDomain(pageState.currentHost)
                            val targetRoot = DomainUtils.registrableDomain(DomainUtils.extractHost(nextUrl))
                            val isCrossDomain = currentRoot != null && targetRoot != null && currentRoot != targetRoot
                            val matchesBlacklist = shieldFilterProvider.evaluateRedirect(
                                sourceUrl = pageState.currentUrl.orEmpty(),
                                targetUrl = nextUrl,
                                hasUserGesture = req.hasGesture()
                            )

                            if (matchesBlacklist || (isCrossDomain && (req.isRedirect || !req.hasGesture()))) {
                                shieldFilterProvider.recordBlockedEvent(BlockReason.CLICK_REDIRECT, nextUrl)
                                onShieldBlockedNotice(BlockReason.CLICK_REDIRECT, nextUrl)
                                return true
                            }
                        }

                        return false
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgressChanged(newProgress)
                    }

                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        pageState.currentTitle = title
                        onTitleChanged(title.orEmpty())
                    }

                    override fun onShowCustomView(
                        customView: View?,
                        callback: CustomViewCallback?
                    ) {
                        if (customView == null || callback == null) {
                            callback?.onCustomViewHidden()
                            return
                        }
                        onShowCustomViewCallback(customView, callback)
                    }

                    override fun onHideCustomView() {
                        onHideCustomViewCallback()
                    }

                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: Message?
                    ): Boolean {
                        if (resultMsg == null) return false

                        val ctx = view?.context ?: return false
                        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                        var tempDestroyed = false
                        lateinit var tempWebView: WebView
                        lateinit var timeoutRunnable: Runnable
                        lateinit var cleanup: () -> Unit
                        cleanup = {
                            if (!tempDestroyed) {
                                tempDestroyed = true
                                tempWebView.removeCallbacks(timeoutRunnable)
                                pendingTempCleanups.remove(cleanup)
                                runCatching {
                                    tempWebView.stopLoading()
                                    tempWebView.destroy()
                                }
                            }
                        }
                        timeoutRunnable = Runnable { cleanup() }
                        tempWebView = WebView(ctx).apply {
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            settings.javaScriptEnabled = true
                            view.settings.userAgentString?.let { settings.userAgentString = it }
                            setDownloadListener { rawUrl, userAgent, contentDisposition, mimeType, _ ->
                                dispatchWebViewDownload(
                                    hostWebView = view,
                                    rawUrl = rawUrl,
                                    userAgent = userAgent,
                                    contentDisposition = contentDisposition,
                                    mimeType = mimeType
                                )
                                cleanup()
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    wv: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val urlToOpen = request?.url?.toString()?.trim().orEmpty()
                                    if (urlToOpen.isBlank()) {
                                        cleanup()
                                        return true
                                    }

                                    val hostOrUrl = pageState.currentHost ?: pageState.currentUrl
                                    val siteAllowlisted = shieldFilterProvider.isHostAllowlisted(hostOrUrl)
                                    val redirectPersistentlyAllowed =
                                        shieldFilterProvider.consumeTemporaryRedirectIfAllowed(urlToOpen) ||
                                            shieldFilterProvider.isPersistentRedirectAllowed(hostOrUrl, urlToOpen)
                                    val siteShield = shieldFilterProvider.getEffectiveConfigForSite(hostOrUrl)
                                    val targetScheme = request?.url?.scheme?.lowercase().orEmpty()
                                    val isBlankWindow = urlToOpen.equals("about:blank", ignoreCase = true)
                                    val isSameOriginOrLocal = isSameSiteOrLocalUrl(urlToOpen, pageState.currentHost)
                                    val isDirectDownload = targetScheme == "blob" ||
                                        targetScheme == "data" ||
                                        isLikelyDownloadTarget(urlToOpen)

                                    if (isBlankWindow &&
                                        !siteAllowlisted &&
                                        (siteShield.blockPopups || siteShield.blockStrictNetwork || siteShield.blockBackgroundTabs)
                                    ) {
                                        val reason = if (isUserGesture) BlockReason.POPUP else BlockReason.BACKGROUND_TAB
                                        shieldFilterProvider.recordBlockedEvent(reason, urlToOpen)
                                        onShieldBlockedNotice(reason, urlToOpen)
                                        cleanup()
                                        return true
                                    }

                                    if (!siteAllowlisted &&
                                        !redirectPersistentlyAllowed &&
                                        isSameOriginOrLocal &&
                                        !isDirectDownload
                                    ) {
                                        val isBlockableSameOrigin =
                                            (siteShield.blockStrictNetwork && !isUserGesture) ||
                                                (!isUserGesture && (siteShield.blockPopups || siteShield.blockBackgroundTabs)) ||
                                                shieldFilterProvider.evaluateRedirect(
                                                    sourceUrl = hostOrUrl.orEmpty(),
                                                    targetUrl = urlToOpen,
                                                    hasUserGesture = isUserGesture
                                                )
                                        if (isBlockableSameOrigin) {
                                            val reason = when {
                                                siteShield.blockStrictNetwork && !isUserGesture -> BlockReason.STRICT_NETWORK
                                                isUserGesture -> BlockReason.POPUP
                                                else -> BlockReason.BACKGROUND_TAB
                                            }
                                            shieldFilterProvider.recordBlockedEvent(reason, urlToOpen)
                                            onShieldBlockedNotice(reason, urlToOpen)
                                            cleanup()
                                            return true
                                        }
                                    }

                                    if (!siteAllowlisted &&
                                        !redirectPersistentlyAllowed &&
                                        !isSameOriginOrLocal &&
                                        !isDirectDownload &&
                                        (siteShield.blockPopups || (!isUserGesture && siteShield.blockBackgroundTabs))
                                    ) {
                                        val reason = if (isUserGesture) BlockReason.POPUP else BlockReason.BACKGROUND_TAB
                                        shieldFilterProvider.recordBlockedEvent(reason, urlToOpen)
                                        onShieldBlockedNotice(reason, urlToOpen)
                                        cleanup()
                                        return true
                                    }

                                    if (isDirectDownload) {
                                        dispatchWebViewDownload(
                                            hostWebView = view,
                                            rawUrl = urlToOpen,
                                            userAgent = wv?.settings?.userAgentString ?: pageState.currentUserAgent,
                                            contentDisposition = null,
                                            mimeType = null
                                        )
                                    } else {
                                        onOpenUrlInNewTab(urlToOpen)
                                    }
                                    cleanup()
                                    return true
                                }
                            }
                        }
                        pendingTempCleanups.add(cleanup)
                        tempWebView.postDelayed(timeoutRunnable, 10_000L)
                        transport.webView = tempWebView
                        resultMsg.sendToTarget()
                        return true
                    }
                }

                controller.webView = this
                val recoverUrl = if (isCrashRecovering.value) {
                    isCrashRecovering.value = false
                    pageState.currentUrl?.takeIf { it.startsWith("http", true) } ?: targetUrl
                } else {
                    null
                }
                if (recoverUrl != null) {
                    lastHandledNonce.value = loadNonce
                    controller.loadUrl(recoverUrl)
                } else if (savedStateBundle != null && !savedStateBundle.isEmpty) {
                    restoreState(savedStateBundle)
                    lastHandledNonce.value = loadNonce
                    controller.syncNavigationFlags()
                } else if (targetUrl.isNotBlank()) {
                    lastHandledNonce.value = loadNonce
                    controller.loadUrl(targetUrl)
                }
            }
        }
        )
    }
}

private fun resolveUserAgent(
    mode: UserAgentMode,
    defaultMobileUa: String,
    targetUrl: String? = null
): String = when (mode) {
    UserAgentMode.MOBILE -> if (isYouTubeShortUrl(targetUrl)) {
        defaultMobileUa.replace("; wv", "").replace(" Version/4.0", "")
    } else {
        defaultMobileUa
    }
    UserAgentMode.DESKTOP ->
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
}

private fun isYouTubeShortUrl(url: String?): Boolean =
    url?.contains("youtube.com/shorts/", ignoreCase = true) == true

private fun isStaticAssetPath(path: String): Boolean =
    STATIC_ASSET_EXTENSIONS.any { ext -> path.endsWith(ext) }

private fun isSnifferSkippedSegmentPath(path: String): Boolean =
    SNIFFER_SKIP_EXTENSIONS.any { ext -> path.endsWith(ext) }

private fun isLikelyUiImageAsset(url: String, path: String): Boolean {
    val isImg = path.endsWith(".jpg") || path.endsWith(".jpeg") ||
        path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".avif")
    if (!isImg) return false
    val lower = url.lowercase()
    return UI_IMAGE_NOISE_TOKENS.any { lower.contains(it) }
}

private val STATIC_ASSET_EXTENSIONS = listOf(
    ".css", ".js", ".mjs", ".map",
    ".gif", ".svg", ".ico",
    ".woff", ".woff2", ".ttf", ".otf", ".eot"
)

private val SNIFFER_SKIP_EXTENSIONS = listOf(
    ".ts", ".m4s", ".cmfv", ".cmfa", ".vtt", ".srt"
)

private val UI_IMAGE_NOISE_TOKENS = listOf(
    "favicon", "apple-touch-icon", "sprite", "emoji", "twemoji",
    "16x16", "24x24", "32x32", "48x48", "64x64", "96x96",
    "s150x150", "p50x50", "p40x40", "profile_pic", "/avatar",
    "tracking", "analytics", "pixel"
)

private val SPA_INSTAGRAM_PATH_REGEX = Regex("""/(reel|reels|p|tv)/""")
private val SPA_FACEBOOK_PATH_REGEX = Regex("""/(reel|reels|watch|videos|share)/|fb\.watch/""")

private fun isSocialInternalCdn(resourceUrl: String, pageUrl: String?): Boolean {
    val pageHost = runCatching { java.net.URI(pageUrl).host?.lowercase() }.getOrNull().orEmpty()
    val resourceHost = runCatching { java.net.URI(resourceUrl).host?.lowercase() }.getOrNull().orEmpty()
    val isSocialPage = listOf("youtube.com", "youtu.be", "instagram.com", "facebook.com", "fb.watch")
        .any { pageHost == it || pageHost.endsWith(".$it") }
    if (!isSocialPage) return false
    return listOf("googlevideo.com", "fbcdn.net", "cdninstagram.com").any {
        resourceHost == it || resourceHost.endsWith(".$it")
    }
}

private fun isLikelyAdIframeUrl(url: String, pathLower: String): Boolean {
    val lower = url.lowercase(Locale.ROOT)
    return AD_IFRAME_URL_REGEX.containsMatchIn(lower) ||
        pathLower.contains("/adframe") ||
        pathLower.contains("/adbox") ||
        pathLower.contains("/popunder")
}

private fun isStrictExternalFetchOrXhr(url: String, pathLower: String): Boolean {
    if (SNIFFER_SKIP_EXTENSIONS.any { pathLower.endsWith(it) } ||
        pathLower.endsWith(".m3u8") ||
        pathLower.endsWith(".mpd") ||
        pathLower.endsWith(".mp4") ||
        pathLower.endsWith(".webm") ||
        pathLower.endsWith(".mp3") ||
        pathLower.endsWith(".m4a")
    ) {
        return false
    }
    val lower = url.lowercase(Locale.ROOT)
    return STRICT_FETCH_XHR_REGEX.containsMatchIn(lower)
}

private val AD_IFRAME_URL_REGEX = Regex(
    """(?:doubleclick\.net|googlesyndication\.com|popads\.net|popcash\.net|propellerads\.com|exoclick\.com|adsterra\.com|taboola\.com|outbrain\.com|mgid\.com|realsrv\.com|trafficjunky\.net|juicyads\.com|/(?:adframe|adbox|ads|banner|popunder|vast)[/?._-])"""
)

private val STRICT_FETCH_XHR_REGEX = Regex(
    """(?:doubleclick\.net|googlesyndication\.com|google-analytics\.com|googletagmanager\.com|hotjar\.|mixpanel\.com|segment\.(?:io|com)|amplitude\.com|clarity\.ms|popads\.net|popcash\.net|propellerads\.com|exoclick\.com|adsterra\.com|taboola\.com|outbrain\.com|mgid\.com|criteo\.|pubmatic\.com|rubiconproject\.com|openx\.net|adnxs\.com|/(?:collect|beacon|telemetry|pixel|prebid|adserver|pagead|popunder|vast)(?:[/?#._-]|$))"""
)

private val TRANSPARENT_GIF_BYTES = byteArrayOf(
    0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00,
    0x01, 0x00, 0x80.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00,
    0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x21, 0xF9.toByte(), 0x04,
    0x01, 0x00, 0x00, 0x00, 0x00, 0x2C, 0x00, 0x00,
    0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02,
    0x01, 0x44, 0x00, 0x3B
)

private val SHIELD_PROTECTED_MEDIA_EXTENSIONS = listOf(
    ".m3u8", ".mpd", ".mp4", ".webm", ".mkv", ".ts", ".m4s",
    ".cmfv", ".cmfa", ".key", ".vtt", ".srt", ".mp3", ".m4a",
    ".aac", ".flac", ".wav", ".ogg", ".opus"
)

private fun isMediaAssetForShieldProtection(pathLower: String): Boolean =
    SHIELD_PROTECTED_MEDIA_EXTENSIONS.any { pathLower.endsWith(it) }

private fun buildBlockedResponse(
    resourceType: ShieldResourceType,
    expectsJson: Boolean,
    isIframeSubdocument: Boolean,
    isVastOrXml: Boolean
): WebResourceResponse = when {
    expectsJson -> WebResourceResponse(
        "application/json",
        "utf-8",
        ByteArrayInputStream("{}".toByteArray(Charsets.UTF_8))
    )
    isIframeSubdocument || resourceType == ShieldResourceType.SUBDOCUMENT -> WebResourceResponse(
        "text/html",
        "utf-8",
        ByteArrayInputStream("<!doctype html><html><head></head><body></body></html>".toByteArray(Charsets.UTF_8))
    )
    isVastOrXml -> WebResourceResponse(
        "application/xml",
        "utf-8",
        ByteArrayInputStream("<VAST version=\"3.0\"></VAST>".toByteArray(Charsets.UTF_8))
    )
    resourceType == ShieldResourceType.SCRIPT -> WebResourceResponse(
        "application/javascript",
        "utf-8",
        ByteArrayInputStream("/* blocked by Plexoh Shield */".toByteArray(Charsets.UTF_8))
    )
    resourceType == ShieldResourceType.IMAGE -> WebResourceResponse(
        "image/gif",
        null,
        ByteArrayInputStream(TRANSPARENT_GIF_BYTES)
    )
    resourceType == ShieldResourceType.STYLESHEET -> WebResourceResponse(
        "text/css",
        "utf-8",
        ByteArrayInputStream("/* blocked by Plexoh Shield */".toByteArray(Charsets.UTF_8))
    )
    else -> WebResourceResponse(
        "text/plain",
        "utf-8",
        ByteArrayInputStream(ByteArray(0))
    )
}

private fun registerDocumentStartShieldScripts(
    webView: WebView,
    previousHandler: ScriptHandler?,
    blockAds: Boolean,
    blockPopups: Boolean,
    blockBgTabs: Boolean,
    blockVideoAds: Boolean,
    blockStrictNetwork: Boolean,
    blockTrackers: Boolean,
    blockFingerprinting: Boolean,
    cosmeticSelectors: List<String>,
    enableAntiAdblock: Boolean = true
): ScriptHandler? {
    runCatching { previousHandler?.remove() }
    val supported = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }.getOrDefault(false)
    if (!supported) return null
    val combinedScript = buildDocumentStartShieldScript(
        blockAds = blockAds,
        blockPopups = blockPopups,
        blockBgTabs = blockBgTabs,
        blockVideoAds = blockVideoAds,
        blockStrictNetwork = blockStrictNetwork,
        blockTrackers = blockTrackers,
        blockFingerprinting = blockFingerprinting,
        cosmeticSelectors = cosmeticSelectors,
        enableAntiAdblock = enableAntiAdblock
    )
    return runCatching {
        WebViewCompat.addDocumentStartJavaScript(webView, combinedScript, setOf("*"))
    }.getOrNull()
}

internal fun buildDocumentStartShieldScript(
    blockAds: Boolean,
    blockPopups: Boolean,
    blockBgTabs: Boolean,
    blockVideoAds: Boolean,
    blockStrictNetwork: Boolean,
    blockTrackers: Boolean,
    blockFingerprinting: Boolean,
    cosmeticSelectors: List<String> = emptyList(),
    enableAntiAdblock: Boolean = true
): String = buildString {
    appendLine(
        buildFlagSyncScript(
            blockAds = blockAds,
            blockPopups = blockPopups,
            blockBgTabs = blockBgTabs,
            blockVideoAds = blockVideoAds,
            blockStrictNetwork = blockStrictNetwork,
            blockTrackers = blockTrackers,
            blockFingerprinting = blockFingerprinting,
            enableAntiAdblock = enableAntiAdblock
        )
    )
    appendLine(buildAntiAdBlockScriptlet(enableAntiAdblock))
    appendLine(
        buildAntiPopupScript(
            blockPopups = blockPopups,
            blockBgTabs = blockBgTabs,
            blockVideoAds = blockVideoAds,
            blockStrictNetwork = blockStrictNetwork
        )
    )
    appendLine(
        buildPrivacyShieldScript(
            blockTrackers = blockTrackers,
            blockFingerprinting = blockFingerprinting
        )
    )
    appendLine(buildVideoPlayAdBlockerScript(blockVideoAds))
    appendLine(buildCosmeticAdBlockScript(blockAds, cosmeticSelectors))
}

internal fun buildFlagSyncScript(
    blockAds: Boolean = true,
    blockPopups: Boolean,
    blockBgTabs: Boolean,
    blockVideoAds: Boolean,
    blockStrictNetwork: Boolean,
    blockTrackers: Boolean,
    blockFingerprinting: Boolean,
    enableAntiAdblock: Boolean = true
): String = """
    (function() {
        window.__plexohBlockAds = $blockAds;
        window.__plexohEnableAntiAdblock = $enableAntiAdblock;
        window.__plexohBlockPopups = $blockPopups;
        window.__plexohBlockBgTabs = $blockBgTabs;
        window.__plexohBlockVideoAds = $blockVideoAds;
        window.__plexohBlockStrictNetwork = $blockStrictNetwork;
        window.__plexohBlockTrackers = $blockTrackers;
        window.__plexohBlockFingerprinting = $blockFingerprinting;
        var cosmeticStyle = document.getElementById('__plexoh_cosmetic_style');
        if (cosmeticStyle) {
            cosmeticStyle.disabled = !$blockAds;
        }
        if (!window.__plexohBlockAds && typeof window.__plexohRestoreCosmeticHidden === 'function') {
            window.__plexohRestoreCosmeticHidden();
        }
        if (!window.__plexohBlockVideoAds && typeof window.__plexohRestoreVideoOverlays === 'function') {
            window.__plexohRestoreVideoOverlays();
        }
    })();
""".trimIndent()

internal fun buildAntiAdBlockScriptlet(enableAntiAdblock: Boolean): String = """
    (function() {
        window.__plexohEnableAntiAdblock = $enableAntiAdblock;
        if (!window.__plexohEnableAntiAdblock || window.__plexohAntiAdblockInstalled) return;
        window.__plexohAntiAdblockInstalled = true;

        try {
            window.canRunAds = true;
            window.isAdBlockActive = false;
            window.adblockDetected = false;
            window.hasAdBlock = false;
            window.adsEnabled = true;
        } catch (e) {}

        try {
            var noop = function() {};
            var createBlockAdBlockStub = function() {
                return {
                    on: function(detected, fn) {
                        if (!detected && typeof fn === 'function') {
                            try { setTimeout(fn, 0); } catch (e) {}
                        }
                        return this;
                    },
                    onDetected: function() { return this; },
                    onNotDetected: function(fn) {
                        if (typeof fn === 'function') {
                            try { setTimeout(fn, 0); } catch (e) {}
                        }
                        return this;
                    },
                    check: function() { return false; },
                    emitEvent: function() { return this; },
                    clearEvent: noop,
                    setOption: noop
                };
            };
            if (!window.blockAdBlock) window.blockAdBlock = createBlockAdBlockStub();
            if (!window.fuckAdBlock) window.fuckAdBlock = createBlockAdBlockStub();
            if (!window.sniffAdBlock) window.sniffAdBlock = createBlockAdBlockStub();
            if (typeof window.BlockAdBlock !== 'function') {
                window.BlockAdBlock = function() { return createBlockAdBlockStub(); };
            }
            if (typeof window.FuckAdBlock !== 'function') {
                window.FuckAdBlock = function() { return createBlockAdBlockStub(); };
            }
        } catch (e) {}

        try {
            if (!window.adsbygoogle) {
                var adsStub = [];
                adsStub.loaded = true;
                adsStub.push = function() { return 0; };
                window.adsbygoogle = adsStub;
            }
        } catch (e) {}

        try {
            if (!window.googletag) {
                var slotStub = {
                    addService: function() { return slotStub; },
                    setTargeting: function() { return slotStub; },
                    setCollapseEmptyDiv: function() { return slotStub; },
                    defineSizeMapping: function() { return slotStub; },
                    clearTargeting: function() { return slotStub; }
                };
                var pubadsStub = {
                    addEventListener: function() {},
                    removeEventListener: function() {},
                    enableSingleRequest: function() {},
                    collapseEmptyDivs: function() {},
                    setTargeting: function() { return pubadsStub; },
                    refresh: function() {},
                    disableInitialLoad: function() {},
                    getSlots: function() { return []; }
                };
                var gt = {
                    apiReady: true,
                    pubadsReady: true,
                    cmd: {
                        push: function(fn) {
                            if (typeof fn === 'function') {
                                try { fn(); } catch (e) {}
                            }
                            return 0;
                        }
                    },
                    pubads: function() { return pubadsStub; },
                    sizeMapping: function() {
                        var sm = { addSize: function() { return sm; }, build: function() { return []; } };
                        return sm;
                    },
                    defineSlot: function() { return slotStub; },
                    defineOutOfPageSlot: function() { return slotStub; },
                    enableServices: function() {},
                    display: function() {},
                    destroySlots: function() {}
                };
                window.googletag = gt;
            }
        } catch (e) {}
    })();
""".trimIndent()

internal fun buildCosmeticAdBlockScript(
    blockAds: Boolean,
    extraSelectors: List<String> = emptyList()
): String {
    val strictAdSelectors = listOf(
        "ins.adsbygoogle",
        ".adsbygoogle",
        "[id^=\"google_ads_\"]",
        "[id^=\"div-gpt-ad\"]",
        "[data-ad-slot]",
        ".taboola-widget",
        "[id*=\"taboola\"]",
        ".OUTBRAIN",
        ".ob-widget",
        "[class*=\"mgbox\"]",
        ".popunder-overlay",
        "iframe[src*=\"doubleclick.net\"]",
        "iframe[src*=\"googlesyndication.com\"]",
        "iframe[src*=\"popads.net\"]",
        "iframe[src*=\"exoclick.com\"]"
    )
    val sanitizedExtraSelectors = extraSelectors
        .map { it.trim() }
        .filter {
            it.isNotEmpty() &&
                !it.contains("{") &&
                !it.contains("}") &&
                !it.contains("</") &&
                !it.contains("main-content", ignoreCase = true) &&
                !it.contains("article", ignoreCase = true)
        }
        .distinct()
        .take(250)
    val cssRule = "${strictAdSelectors.joinToString(", ")} { display: none !important; }"
    val escapedCss = cssRule
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\r", "\\r")
        .replace("\n", "\\n")
    val guardedSelectorsJson = org.json.JSONArray(sanitizedExtraSelectors).toString()
    return """
    (function() {
        window.__plexohBlockAds = $blockAds;
        var styleId = '__plexoh_cosmetic_style';
        var cssText = '$escapedCss';
        var guardedSelectors = $guardedSelectorsJson;

        function containsProtectedMediaOrPlayer(el) {
            if (!el || !el.tagName) return true;
            var tag = el.tagName.toUpperCase();
            if (tag === 'BODY' || tag === 'HTML' || tag === 'MAIN' || tag === 'HEADER' || tag === 'NAV' ||
                tag === 'ARTICLE' || tag === 'SECTION' || tag === 'VIDEO' || tag === 'AUDIO' || tag === 'PICTURE') {
                return true;
            }
            if (el.id && /main-content|player|video|movie|stream/i.test(el.id)) return true;
            var cls = typeof el.className === 'string' ? el.className : '';
            if (cls && /player|video-js|jwplayer|plyr|artplayer|dplayer|thumb|poster|card|grid|episode/i.test(cls)) {
                return true;
            }
            if (el.querySelector && el.querySelector('video,audio,iframe[src*="player"],iframe[src*="embed"],.video-js,.jwplayer,.plyr,.artplayer-app,.dplayer,[poster],[class*="player" i],[id*="player" i]')) {
                return true;
            }
            if (el.querySelectorAll) {
                var imgs = el.querySelectorAll('img');
                for (var i = 0; i < imgs.length && i < 6; i++) {
                    var rect = imgs[i].getBoundingClientRect ? imgs[i].getBoundingClientRect() : null;
                    if ((rect && rect.width >= 90 && rect.height >= 60) || imgs[i].naturalWidth >= 120) {
                        return true;
                    }
                }
            }
            return false;
        }

        window.__plexohRestoreCosmeticHidden = function() {
            var hiddenNodes = document.querySelectorAll('[data-plexoh-hidden="1"]');
            for (var i = 0; i < hiddenNodes.length; i++) {
                try {
                    hiddenNodes[i].style.removeProperty('display');
                    hiddenNodes[i].removeAttribute('data-plexoh-hidden');
                } catch (e) {}
            }
        };

        function applyGuardedExtraSelectors() {
            if (!window.__plexohBlockAds || !guardedSelectors || !guardedSelectors.length) return;
            for (var i = 0; i < guardedSelectors.length; i++) {
                try {
                    var nodes = document.querySelectorAll(guardedSelectors[i]);
                    for (var j = 0; j < nodes.length; j++) {
                        var el = nodes[j];
                        if (el.getAttribute('data-plexoh-hidden') === '1') continue;
                        if (!containsProtectedMediaOrPlayer(el)) {
                            el.setAttribute('data-plexoh-hidden', '1');
                            el.style.setProperty('display', 'none', 'important');
                        }
                    }
                } catch (e) {}
            }
        }

        function applyCosmeticStyle() {
            var existing = document.getElementById(styleId);
            if (!window.__plexohBlockAds) {
                if (existing) existing.disabled = true;
                window.__plexohRestoreCosmeticHidden();
                return false;
            }
            if (!existing) {
                existing = document.createElement('style');
                existing.id = styleId;
                existing.type = 'text/css';
                existing.textContent = cssText;
                var host = document.head || document.documentElement;
                if (host) {
                    host.appendChild(existing);
                } else {
                    return false;
                }
            } else if (existing.textContent !== cssText) {
                existing.textContent = cssText;
            }
            if (existing) existing.disabled = false;
            applyGuardedExtraSelectors();
            return true;
        }

        if (!$blockAds) {
            var existingDisabled = document.getElementById(styleId);
            if (existingDisabled) existingDisabled.disabled = true;
            window.__plexohRestoreCosmeticHidden();
            return;
        }
        if (!applyCosmeticStyle()) {
            var onEarlyReady = function() {
                if (applyCosmeticStyle()) {
                    document.removeEventListener('readystatechange', onEarlyReady);
                }
            };
            document.addEventListener('readystatechange', onEarlyReady);
            document.addEventListener('DOMContentLoaded', applyCosmeticStyle, { once: true });
        }
        if (guardedSelectors.length > 0 && !window.__plexohCosmeticObserverInstalled && document.documentElement) {
            window.__plexohCosmeticObserverInstalled = true;
            var cosmeticTimer = null;
            new MutationObserver(function(mutations) {
                if (!window.__plexohBlockAds || cosmeticTimer !== null) return;
                for (var m = 0; m < mutations.length; m++) {
                    if (mutations[m].addedNodes && mutations[m].addedNodes.length > 0) {
                        cosmeticTimer = window.setTimeout(function() {
                            cosmeticTimer = null;
                            applyGuardedExtraSelectors();
                        }, 300);
                        break;
                    }
                }
            }).observe(document.documentElement, { subtree: true, childList: true });
        }
    })();
    """.trimIndent()
}

private fun buildSpaObserverScript(): String = """
    (function() {
        if (window.__plexohSpaObserverActive) return;
        window.__plexohSpaObserverActive = true;
        var lastHref = window.location.href;
        function notifyUrlChanged() {
            if (lastHref === window.location.href) return;
            lastHref = window.location.href;
            if (window.PlexohShieldBridge) {
                window.PlexohShieldBridge.onSpaUrlChanged(lastHref);
            }
        }
        ['pushState', 'replaceState'].forEach(function(method) {
            var original = window.history[method];
            window.history[method] = function() {
                var result = original.apply(this, arguments);
                notifyUrlChanged();
                return result;
            };
        });
        window.addEventListener('popstate', notifyUrlChanged);
        window.addEventListener('hashchange', notifyUrlChanged);
        window.addEventListener('yt-navigate-finish', notifyUrlChanged);
    })();
""".trimIndent()

private fun buildSocialPostObserverScript(): String = """
    (function() {
        function platformForHost(host) {
            host = (host || '').toLowerCase();
            if (host === 'youtube.com' || host.endsWith('.youtube.com') || host === 'youtu.be') return 'YouTube';
            if (host === 'instagram.com' || host.endsWith('.instagram.com')) return 'Instagram';
            if (host === 'facebook.com' || host.endsWith('.facebook.com') || host === 'fb.watch') return 'Facebook';
            if (host === 'tiktok.com' || host.endsWith('.tiktok.com')) return 'TikTok';
            return '';
        }

        if (!platformForHost(window.location.hostname)) return;
        if (window.__plexohSocialCollectorActive) return;
        window.__plexohSocialCollectorActive = true;
        var lastSentByUrl = new Map();

        function cleanPostUrl(raw, platform) {
            try {
                var url = new URL(raw, window.location.href);
                var path = url.pathname;
                var valid = false;
                if (platform === 'YouTube') {
                    if (url.hostname === 'youtu.be') valid = path.length > 1;
                    else if (/\/shorts\/[^/]+/i.test(path)) valid = true;
                    else if (/\/watch$/i.test(path) && url.searchParams.has('v')) valid = true;
                    if (valid && /\/watch$/i.test(path)) {
                        return 'https://www.youtube.com/watch?v=' + encodeURIComponent(url.searchParams.get('v'));
                    }
                } else if (platform === 'Instagram') {
                    valid = /\/(reel|reels|p|tv)\/[^/]+/i.test(path);
                } else if (platform === 'Facebook') {
                    valid = (url.hostname === 'fb.watch' && path.length > 1) ||
                        /\/(reel|reels|videos|posts|watch|share\/[rv]|share)\/[^/]+/i.test(path) ||
                        (/\/watch$/i.test(path) && url.searchParams.has('v')) ||
                        (/\/story\.php$/i.test(path) && url.searchParams.has('story_fbid'));
                } else if (platform === 'TikTok') {
                    valid = /\/video\/\d+/i.test(path) || /^\/t\/[^/]+/i.test(path);
                }
                if (!valid) return '';
                url.hash = '';
                ['fqnt', 'mibextid', 'rdid', 'share_url', 'ref', 'ref_src', 's', 'app', '__tn__', 'fbclid', 'igsh', 'igshid', 'feature', 'si', 'range', 'bytestart', 'byteend', '__cft__'].forEach(function(key) {
                    url.searchParams.delete(key);
                });
                Array.from(url.searchParams.keys()).forEach(function(key) {
                    if (key.toLowerCase().startsWith('utm_') || key.toLowerCase().startsWith('__cft__')) {
                        url.searchParams.delete(key);
                    }
                });
                return url.origin + url.pathname + (url.searchParams.toString() ? '?' + url.searchParams.toString() : '');
            } catch (e) {
                return '';
            }
        }

        function usefulText(value, maxLength) {
            value = (value || '').replace(/\s+/g, ' ').trim();
            if (!value || value.length > maxLength) return '';
            if (/^(facebook|instagram|youtube|tiktok)(\s+\d+)?$/i.test(value)) return '';
            if (/^video by /i.test(value)) return '';
            return value;
        }

        function titleFor(article, platform) {
            var meta = document.querySelector('meta[property="og:title"]');
            var candidates = [
                article && article.querySelector('h1,h2,[data-ad-preview="message"]') &&
                    article.querySelector('h1,h2,[data-ad-preview="message"]').innerText,
                document.querySelector('h1') && document.querySelector('h1').innerText,
                meta && meta.content,
                document.title
            ];
            for (var i = 0; i < candidates.length; i++) {
                var candidate = usefulText(candidates[i], 240);
                if (candidate) return candidate;
            }
            return platform;
        }

        function authorFor(article) {
            if (!article) return '';
            var anchors = Array.from(article.querySelectorAll('a[href]'));
            for (var i = 0; i < anchors.length; i++) {
                var text = usefulText(anchors[i].innerText || anchors[i].getAttribute('aria-label'), 80);
                if (text && !/^(like|comment|share|follow|more)$/i.test(text)) return text;
            }
            return '';
        }

        function send(rawUrl, article) {
            var platform = platformForHost(window.location.hostname);
            if (!platform || !window.PlexohShieldBridge) return;
            var canonical = cleanPostUrl(rawUrl, platform);
            if (!canonical) return;
            var resolvedTitle = titleFor(article, platform);
            var resolvedAuthor = authorFor(article);
            var sig = resolvedTitle + '|' + resolvedAuthor;
            if (lastSentByUrl.get(canonical) === sig) return;
            if (lastSentByUrl.size > 120) {
                var firstKey = lastSentByUrl.keys().next().value;
                if (firstKey !== undefined) lastSentByUrl.delete(firstKey);
            }
            lastSentByUrl.set(canonical, sig);
            window.PlexohShieldBridge.onSocialPostViewed(
                canonical,
                resolvedTitle,
                resolvedAuthor,
                platform
            );
        }

        function collectVisiblePosts() {
            var platform = platformForHost(window.location.hostname);
            if (!platform) return;
            send(
                window.location.href,
                document.querySelector('article,[role="article"],ytd-watch-metadata,#shorts-container')
            );
            var selector = platform === 'Instagram'
                ? 'a[href*="/reel/"],a[href*="/reels/"],a[href*="/p/"],a[href*="/tv/"]'
                : platform === 'Facebook'
                    ? 'a[href*="/reel/"],a[href*="/reels/"],a[href*="/videos/"],a[href*="/posts/"],a[href*="/watch/"],a[href*="/share/"]'
                    : platform === 'YouTube'
                        ? 'a#video-title[href],a[href*="/shorts/"]'
                        : 'a[href*="/video/"],a[href^="/t/"]';
            var links = document.querySelectorAll(selector);
            var count = 0;
            for (var i = 0; i < links.length && count < 30; i++) {
                var link = links[i];
                var rect = link.getBoundingClientRect();
                if (rect.bottom < 0 || rect.top > window.innerHeight) continue;
                var article = link.closest('article,[role="article"],ytd-rich-item-renderer,ytd-reel-item-renderer') || link;
                send(link.href, article);
                count++;
            }
        }

        var timer = null;
        var rafScheduled = false;
        function scheduleCollection() {
            if (timer !== null || rafScheduled) return;
            rafScheduled = true;
            var run = function() {
                rafScheduled = false;
                timer = window.setTimeout(function() {
                    timer = null;
                    collectVisiblePosts();
                }, 550);
            };
            if (typeof window.requestAnimationFrame === 'function') {
                window.requestAnimationFrame(run);
            } else {
                run();
            }
        }
        window.addEventListener('scroll', scheduleCollection, { passive: true, capture: true });
        document.addEventListener('scroll', scheduleCollection, { passive: true, capture: true });
        window.addEventListener('yt-navigate-finish', scheduleCollection);
        if (document.documentElement) {
            new MutationObserver(function(mutations) {
                for (var i = 0; i < mutations.length; i++) {
                    if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
                        scheduleCollection();
                        break;
                    }
                }
            }).observe(document.documentElement, { subtree: true, childList: true });
        }
        scheduleCollection();
    })();
""".trimIndent()

private fun resolveDownloadFileName(
    downloadUrl: String,
    contentDisposition: String?,
    mimeType: String?
): String {
    val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        ?: if (downloadUrl.startsWith("data:", ignoreCase = true)) {
            downloadUrl.substringAfter("data:", "")
                .substringBefore(',')
                .substringBefore(';')
                .trim()
                .lowercase(Locale.ROOT)
                .takeIf { it.contains('/') }
        } else {
            null
        }
    val guessed = if (downloadUrl.startsWith("data:", ignoreCase = true)) {
        val ext = cleanMime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        if (!ext.isNullOrBlank()) "descarga.$ext" else "descarga.bin"
    } else {
        URLUtil.guessFileName(downloadUrl, contentDisposition, cleanMime)
    }
    val sanitized = guessed
        .substringAfterLast('/')
        .replace(Regex("""[\\/:*?"<>|]"""), "_")
        .take(180)
        .let { if (it.isBlank() || it in setOf(".", "..")) "descarga" else it }

    val mimeExt = cleanMime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
    if (!mimeExt.isNullOrBlank() &&
        (sanitized.endsWith(".bin", ignoreCase = true) || !sanitized.contains('.'))
    ) {
        val base = sanitized.substringBeforeLast('.').ifBlank { "descarga" }
        return "$base.$mimeExt"
    }
    return sanitized
}

private fun isSameSiteOrLocalUrl(targetUrl: String, currentHost: String?): Boolean {
    val lower = targetUrl.trim().lowercase(Locale.ROOT)
    if (lower.startsWith("blob:") || lower.startsWith("data:")) return true
    if (currentHost.isNullOrBlank()) return false
    val targetHost = DomainUtils.extractHost(targetUrl) ?: return false
    val currentDomain = DomainUtils.registrableDomain(currentHost) ?: currentHost.lowercase(Locale.ROOT)
    val targetDomain = DomainUtils.registrableDomain(targetHost) ?: targetHost.lowercase(Locale.ROOT)
    return currentDomain == targetDomain
}

private fun isLikelyDownloadTarget(url: String): Boolean {
    val clean = url.substringBefore('#').lowercase(Locale.ROOT)
    if (clean.startsWith("blob:") || clean.startsWith("data:")) return true
    val path = clean.substringBefore('?')
    val hasDownloadExt = DOWNLOAD_FILE_EXTENSIONS.any { path.endsWith(it) }
    if (hasDownloadExt) return true
    return clean.contains("response-content-disposition=attachment") ||
        clean.contains("content-disposition=attachment") ||
        clean.contains("&download=") ||
        clean.contains("?download=")
}

private val DOWNLOAD_FILE_EXTENSIONS = listOf(
    ".mp3", ".m4a", ".flac", ".wav", ".ogg", ".opus", ".aac",
    ".mp4", ".mkv", ".webm", ".mov", ".avi", ".zip", ".rar", ".7z",
    ".tar", ".gz", ".pdf", ".apk", ".json", ".txt", ".csv"
)

private fun buildBlobFetchScript(
    blobUrl: String,
    fallbackFileName: String,
    fallbackMimeType: String
): String {
    val quotedUrl = JSONObject.quote(blobUrl)
    val quotedName = JSONObject.quote(fallbackFileName)
    val quotedMime = JSONObject.quote(fallbackMimeType)
    return """
        (function() {
            var targetUrl = $quotedUrl;
            var resolvedName = $quotedName;
            var fallbackMime = $quotedMime;
            try {
                var anchors = document.querySelectorAll('a[download]');
                for (var i = 0; i < anchors.length; i++) {
                    var href = anchors[i].href || anchors[i].getAttribute('href') || '';
                    if (href === targetUrl) {
                        var attrName = (anchors[i].getAttribute('download') || '').trim();
                        if (attrName && (!resolvedName || resolvedName === 'descarga' || /^downloadfile(\.bin)?$/i.test(resolvedName))) {
                            resolvedName = attrName;
                        }
                        break;
                    }
                }
            } catch (e) {}

            fetch(targetUrl)
                .then(function(resp) {
                    if (!resp.ok) throw new Error('HTTP ' + resp.status);
                    return resp.blob();
                })
                .then(function(blob) {
                    var resolvedMime = (blob && blob.type) ? blob.type : fallbackMime;
                    var reader = new FileReader();
                    reader.onloadend = function() {
                        var dataUrl = reader.result ? String(reader.result) : '';
                        var bridge = window.PlexohShieldBridge;
                        if (!bridge) return;
                        var commaIdx = dataUrl.indexOf(',');
                        var payload = commaIdx >= 0 ? dataUrl.substring(commaIdx + 1) : dataUrl;
                        if (!payload) {
                            if (bridge.onBlobDownloadFailed) bridge.onBlobDownloadFailed('El archivo blob está vacío.');
                            return;
                        }
                        if (payload.length <= 150000 || !bridge.onBlobChunkStarted || !bridge.onBlobChunkPart || !bridge.onBlobChunkCompleted) {
                            if (bridge.onBlobDataDownloaded) {
                                bridge.onBlobDataDownloaded(dataUrl, resolvedName, resolvedMime);
                            }
                            return;
                        }
                        var transferId = 'blob_' + Date.now() + '_' + Math.floor(Math.random() * 100000);
                        try {
                            bridge.onBlobChunkStarted(transferId, resolvedName, resolvedMime);
                            var chunkSize = 120000;
                            for (var offset = 0; offset < payload.length; offset += chunkSize) {
                                bridge.onBlobChunkPart(transferId, payload.substring(offset, offset + chunkSize));
                            }
                            bridge.onBlobChunkCompleted(transferId);
                        } catch (chunkErr) {
                            if (bridge.onBlobChunkAborted) {
                                bridge.onBlobChunkAborted(transferId, (chunkErr && chunkErr.message) ? String(chunkErr.message) : 'Error transfiriendo blob');
                            }
                        }
                    };
                    reader.onerror = function() {
                        if (window.PlexohShieldBridge && window.PlexohShieldBridge.onBlobDownloadFailed) {
                            window.PlexohShieldBridge.onBlobDownloadFailed('No se pudo leer el archivo blob.');
                        }
                    };
                    reader.readAsDataURL(blob);
                })
                .catch(function(err) {
                    if (window.PlexohShieldBridge && window.PlexohShieldBridge.onBlobDownloadFailed) {
                        var msg = (err && err.message) ? String(err.message) : 'Error al procesar descarga blob';
                        window.PlexohShieldBridge.onBlobDownloadFailed(msg);
                    }
                });
        })();
    """.trimIndent()
}

private fun buildPrivacyShieldScript(
    blockTrackers: Boolean,
    blockFingerprinting: Boolean
): String = """
    (function() {
        window.__plexohBlockTrackers = $blockTrackers;
        window.__plexohBlockFingerprinting = $blockFingerprinting;
        if (window.__plexohPrivacyShieldInstalled) return;
        window.__plexohPrivacyShieldInstalled = true;

        var TRACKER_RE = /(?:google-analytics\.com|analytics\.google\.com|googletagmanager\.com|hotjar\.|mixpanel\.com|segment\.(?:io|com)|amplitude\.com|clarity\.ms|sentry\.io|newrelic\.com|connect\.facebook\.net|mc\.yandex\.ru|onesignal\.com|scorecardresearch\.com|quantserve\.com|fingerprintjs\.com|fpjs\.io|analytics\.tiktok\.com|\/(?:collect|beacon|telemetry|pixel)(?:[/?#]|$))/i;

        try {
            if (typeof navigator.sendBeacon === 'function') {
                var origBeacon = navigator.sendBeacon.bind(navigator);
                navigator.sendBeacon = function(url, data) {
                    if (window.__plexohBlockTrackers && url && TRACKER_RE.test(String(url))) {
                        try {
                            if (window.PlexohShieldBridge && window.PlexohShieldBridge.onTrackerBlocked) {
                                window.PlexohShieldBridge.onTrackerBlocked(String(url));
                            }
                        } catch (e) {}
                        return true;
                    }
                    return origBeacon(url, data);
                };
            }
        } catch (e) {}

        var noiseSeed = ((Math.random() * 6) | 0) + 1;

        function isBlockedIceCandidateString(candStr) {
            if (!candStr) return false;
            var s = String(candStr);
            if (s.indexOf(' typ host') !== -1 || s.indexOf('.local') !== -1) return true;
            return /\b(?:10\.\d+\.\d+\.\d+|192\.168\.\d+\.\d+|172\.(?:1[6-9]|2\d|3[01])\.\d+\.\d+|127\.\d+\.\d+\.\d+)\b/.test(s);
        }

        function sanitizeSdpDescription(desc) {
            if (!desc || !desc.sdp || !window.__plexohBlockFingerprinting) return desc;
            try {
                var lines = String(desc.sdp).split(/\r?\n/);
                var filtered = [];
                for (var i = 0; i < lines.length; i++) {
                    var line = lines[i];
                    if (line.indexOf('a=candidate:') === 0 && isBlockedIceCandidateString(line)) {
                        continue;
                    }
                    filtered.push(line);
                }
                return { type: desc.type, sdp: filtered.join('\r\n') };
            } catch (e) {
                return desc;
            }
        }

        try {
            var NativeRTCPC = window.RTCPeerConnection || window.webkitRTCPeerConnection;
            if (NativeRTCPC) {
                var WrappedRTCPC = function(config, constraints) {
                    var nextConfig = config;
                    if (window.__plexohBlockFingerprinting && config && Array.isArray(config.iceServers)) {
                        var hasTurn = config.iceServers.some(function(srv) {
                            var urls = srv && srv.urls ? (Array.isArray(srv.urls) ? srv.urls : [srv.urls]) : [];
                            return urls.some(function(u) {
                                return typeof u === 'string' && (u.indexOf('turn:') === 0 || u.indexOf('turns:') === 0);
                            });
                        });
                        if (hasTurn) {
                            nextConfig = Object.assign({}, config);
                            nextConfig.iceTransportPolicy = 'relay';
                        }
                    }
                    var pc = constraints !== undefined ? new NativeRTCPC(nextConfig, constraints) : new NativeRTCPC(nextConfig);
                    if (window.__plexohBlockFingerprinting) {
                        var origAddEvent = pc.addEventListener.bind(pc);
                        pc.addEventListener = function(type, listener, options) {
                            if (type === 'icecandidate' && typeof listener === 'function') {
                                var filtered = function(ev) {
                                    if (window.__plexohBlockFingerprinting && ev && ev.candidate && ev.candidate.candidate) {
                                        if (isBlockedIceCandidateString(ev.candidate.candidate)) {
                                            return;
                                        }
                                    }
                                    return listener.call(this, ev);
                                };
                                return origAddEvent(type, filtered, options);
                            }
                            return origAddEvent(type, listener, options);
                        };

                        try {
                            var userOnIce = null;
                            var onIceDesc = Object.getOwnPropertyDescriptor(NativeRTCPC.prototype, 'onicecandidate');
                            if (onIceDesc && typeof onIceDesc.set === 'function') {
                                Object.defineProperty(pc, 'onicecandidate', {
                                    configurable: true,
                                    get: function() { return userOnIce; },
                                    set: function(fn) {
                                        userOnIce = typeof fn === 'function' ? fn : null;
                                        var wrappedHandler = userOnIce ? function(ev) {
                                            if (window.__plexohBlockFingerprinting && ev && ev.candidate && ev.candidate.candidate) {
                                                if (isBlockedIceCandidateString(ev.candidate.candidate)) {
                                                    return;
                                                }
                                            }
                                            return userOnIce.call(this, ev);
                                        } : null;
                                        onIceDesc.set.call(pc, wrappedHandler);
                                    }
                                });
                            }
                        } catch (e) {}

                        if (typeof pc.createOffer === 'function') {
                            var origCreateOffer = pc.createOffer.bind(pc);
                            pc.createOffer = function() {
                                return origCreateOffer.apply(pc, arguments).then(sanitizeSdpDescription);
                            };
                        }
                        if (typeof pc.createAnswer === 'function') {
                            var origCreateAnswer = pc.createAnswer.bind(pc);
                            pc.createAnswer = function() {
                                return origCreateAnswer.apply(pc, arguments).then(sanitizeSdpDescription);
                            };
                        }
                        ['localDescription', 'currentLocalDescription', 'pendingLocalDescription'].forEach(function(propName) {
                            try {
                                var descProp = Object.getOwnPropertyDescriptor(NativeRTCPC.prototype, propName);
                                if (descProp && typeof descProp.get === 'function') {
                                    Object.defineProperty(pc, propName, {
                                        configurable: true,
                                        get: function() {
                                            return sanitizeSdpDescription(descProp.get.call(pc));
                                        }
                                    });
                                }
                            } catch (e) {}
                        });
                    }
                    return pc;
                };
                WrappedRTCPC.prototype = NativeRTCPC.prototype;
                window.RTCPeerConnection = WrappedRTCPC;
                if (window.webkitRTCPeerConnection) {
                    window.webkitRTCPeerConnection = WrappedRTCPC;
                }
            }
        } catch (e) {}

        try {
            if (window.navigator) {
                var hwDesc = Object.getOwnPropertyDescriptor(Navigator.prototype, 'hardwareConcurrency');
                if (!hwDesc || hwDesc.configurable) {
                    var origHw = navigator.hardwareConcurrency;
                    Object.defineProperty(navigator, 'hardwareConcurrency', {
                        configurable: true,
                        get: function() { return window.__plexohBlockFingerprinting ? 4 : origHw; }
                    });
                }
                if ('deviceMemory' in navigator) {
                    var dmDesc = Object.getOwnPropertyDescriptor(Navigator.prototype, 'deviceMemory');
                    if (!dmDesc || dmDesc.configurable) {
                        var origDm = navigator.deviceMemory;
                        Object.defineProperty(navigator, 'deviceMemory', {
                            configurable: true,
                            get: function() { return window.__plexohBlockFingerprinting ? 4 : origDm; }
                        });
                    }
                }
                if (typeof navigator.getBattery === 'function') {
                    var origGetBattery = navigator.getBattery.bind(navigator);
                    navigator.getBattery = function() {
                        if (window.__plexohBlockFingerprinting) {
                            return Promise.resolve({
                                charging: true,
                                chargingTime: 0,
                                dischargingTime: Infinity,
                                level: 1.0,
                                addEventListener: function() {},
                                removeEventListener: function() {}
                            });
                        }
                        return origGetBattery();
                    };
                }
            }
        } catch (e) {}

        function applySubtleCanvasNoise(canvas) {
            if (!window.__plexohBlockFingerprinting || !canvas) return;
            if (canvas.width <= 0 || canvas.height <= 0 || (canvas.width * canvas.height) > 262144) return;
            try {
                var ctx = canvas.getContext('2d');
                if (ctx) {
                    var img = ctx.getImageData(0, 0, 1, 1);
                    if (img && img.data && img.data.length >= 4) {
                        img.data[0] = (img.data[0] ^ (noiseSeed & 1));
                        ctx.putImageData(img, 0, 0);
                    }
                }
            } catch (e) {}
        }

        try {
            var origToDataURL = HTMLCanvasElement.prototype.toDataURL;
            HTMLCanvasElement.prototype.toDataURL = function() {
                applySubtleCanvasNoise(this);
                return origToDataURL.apply(this, arguments);
            };
            if (typeof HTMLCanvasElement.prototype.toBlob === 'function') {
                var origToBlob = HTMLCanvasElement.prototype.toBlob;
                HTMLCanvasElement.prototype.toBlob = function() {
                    applySubtleCanvasNoise(this);
                    return origToBlob.apply(this, arguments);
                };
            }
            if (window.CanvasRenderingContext2D && typeof CanvasRenderingContext2D.prototype.getImageData === 'function') {
                var origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
                CanvasRenderingContext2D.prototype.getImageData = function(sx, sy, sw, sh) {
                    var imgData = origGetImageData.apply(this, arguments);
                    if (window.__plexohBlockFingerprinting && imgData && imgData.data && imgData.data.length >= 4 && (sw * sh) <= 262144) {
                        imgData.data[0] = (imgData.data[0] ^ (noiseSeed & 1));
                    }
                    return imgData;
                };
            }
        } catch (e) {}

        try {
            [window.WebGLRenderingContext, window.WebGL2RenderingContext].forEach(function(GLCtx) {
                if (!GLCtx || !GLCtx.prototype) return;
                if (typeof GLCtx.prototype.getParameter === 'function') {
                    var origGetParam = GLCtx.prototype.getParameter;
                    GLCtx.prototype.getParameter = function(pname) {
                        if (window.__plexohBlockFingerprinting) {
                            if (pname === 0x9245) return 'Google Inc.';
                            if (pname === 0x9246) return 'ANGLE (Generic Renderer)';
                        }
                        return origGetParam.apply(this, arguments);
                    };
                }
                if (typeof GLCtx.prototype.readPixels === 'function') {
                    var origReadPixels = GLCtx.prototype.readPixels;
                    GLCtx.prototype.readPixels = function(x, y, w, h, format, type, pixels) {
                        var res = origReadPixels.apply(this, arguments);
                        if (window.__plexohBlockFingerprinting && pixels && pixels.length > 0 && (w * h) <= 262144) {
                            try { pixels[0] = pixels[0] ^ (noiseSeed & 1); } catch (e) {}
                        }
                        return res;
                    };
                }
            });
        } catch (e) {}

        try {
            if (window.AudioBuffer && typeof AudioBuffer.prototype.getChannelData === 'function') {
                var origGetChannelData = AudioBuffer.prototype.getChannelData;
                AudioBuffer.prototype.getChannelData = function() {
                    var data = origGetChannelData.apply(this, arguments);
                    if (window.__plexohBlockFingerprinting && data && data.length > 0 && !data.__plexohNoised) {
                        data.__plexohNoised = true;
                        data[0] = data[0] + (noiseSeed * 1e-7);
                    }
                    return data;
                };
            }
            if (window.AnalyserNode && typeof AnalyserNode.prototype.getFloatFrequencyData === 'function') {
                var origGetFreq = AnalyserNode.prototype.getFloatFrequencyData;
                AnalyserNode.prototype.getFloatFrequencyData = function(array) {
                    var res = origGetFreq.apply(this, arguments);
                    if (window.__plexohBlockFingerprinting && array && array.length > 0) {
                        array[0] = array[0] + (noiseSeed * 1e-4);
                    }
                    return res;
                };
            }
        } catch (e) {}
    })();
""".trimIndent()

private fun buildAntiPopupScript(
    blockPopups: Boolean,
    blockBgTabs: Boolean,
    blockVideoAds: Boolean,
    blockStrictNetwork: Boolean
): String = """
    (function() {
        window.__plexohBlockPopups = $blockPopups;
        window.__plexohBlockBgTabs = $blockBgTabs;
        window.__plexohBlockVideoAds = $blockVideoAds;
        window.__plexohBlockStrictNetwork = $blockStrictNetwork;
        if (window.__plexohShieldInstalled) return;
        window.__plexohShieldInstalled = true;
        window.__plexohLastVideoPlayAt = 0;

        function isLocalBlobOrData(rawUrl) {
            if (!rawUrl || typeof rawUrl !== 'string') return false;
            var trimmed = rawUrl.trim().toLowerCase();
            return trimmed.indexOf('blob:') === 0 || trimmed.indexOf('data:') === 0;
        }

        function isBlankOrAbout(rawUrl) {
            if (rawUrl === undefined || rawUrl === null) return true;
            var trimmed = String(rawUrl).trim().toLowerCase();
            return !trimmed || trimmed === 'about:blank' || trimmed === 'about:srcdoc';
        }

        function isSameOriginResource(rawUrl) {
            if (!rawUrl || typeof rawUrl !== 'string') return false;
            var trimmed = rawUrl.trim();
            if (!trimmed || isLocalBlobOrData(trimmed) || trimmed.indexOf('javascript:') === 0 || trimmed.indexOf('about:') === 0) {
                return false;
            }
            try {
                var target = new URL(trimmed, window.location.href);
                if (target.protocol !== 'http:' && target.protocol !== 'https:') return false;
                return target.origin === window.location.origin;
            } catch (e) {
                return false;
            }
        }

        function isMediaStreamAsset(rawUrl) {
            return /\.(?:m3u8|mpd|mp4|webm|mkv|ts|m4s|mp3|m4a|flac|wav|ogg)(?:[?#]|$)/i.test(rawUrl) ||
                /(?:googlevideo\.com|fbcdn\.net|cdninstagram\.com)/i.test(rawUrl);
        }

        var STRICT_NET_JS_RE = /(?:doubleclick\.net|googlesyndication\.com|google-analytics\.com|googletagmanager\.com|hotjar\.|mixpanel\.com|segment\.(?:io|com)|amplitude\.com|clarity\.ms|popads\.net|popcash\.net|propellerads\.com|exoclick\.com|adsterra\.com|taboola\.com|outbrain\.com|mgid\.com|criteo\.|pubmatic\.com|rubiconproject\.com|openx\.net|adnxs\.com|imasdk\.googleapis\.com|springserve\.com|spotx|teads\.tv|vidazoo\.com|connatix\.com|aniview\.com|innovid\.com|\/(?:collect|beacon|telemetry|pixel|prebid|adserver|pagead|popunder|vast|vmap)(?:[/?#._-]|$))/i;

        function shouldBlockStrictFetchOrXhr(rawUrl) {
            if (!window.__plexohBlockStrictNetwork || !rawUrl) return false;
            try {
                var resolved = new URL(String(rawUrl), window.location.href);
                if (resolved.protocol !== 'http:' && resolved.protocol !== 'https:') return false;
                if (resolved.origin === window.location.origin) return false;
                if (isMediaStreamAsset(resolved.href)) return false;
                return STRICT_NET_JS_RE.test(resolved.href);
            } catch (e) {
                return false;
            }
        }

        try {
            if (typeof window.fetch === 'function') {
                var origFetch = window.fetch.bind(window);
                window.fetch = function(input, init) {
                    var reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                    if (shouldBlockStrictFetchOrXhr(reqUrl)) {
                        try {
                            if (window.PlexohShieldBridge && window.PlexohShieldBridge.onStrictNetworkBlocked) {
                                window.PlexohShieldBridge.onStrictNetworkBlocked(String(reqUrl));
                            }
                        } catch (e) {}
                        if (typeof Response === 'function') {
                            return Promise.resolve(new Response('', { status: 204, statusText: 'No Content' }));
                        }
                        return Promise.reject(new Error('Blocked by Plexoh Shield'));
                    }
                    return origFetch.apply(window, arguments);
                };
            }
        } catch (e) {}

        try {
            if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
                var origXhrOpen = XMLHttpRequest.prototype.open;
                var origXhrSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__plexohXhrUrl = url ? String(url) : '';
                    this.__plexohXhrBlocked = shouldBlockStrictFetchOrXhr(this.__plexohXhrUrl);
                    return origXhrOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    if (this.__plexohXhrBlocked) {
                        try {
                            if (window.PlexohShieldBridge && window.PlexohShieldBridge.onStrictNetworkBlocked) {
                                window.PlexohShieldBridge.onStrictNetworkBlocked(this.__plexohXhrUrl || 'xhr_blocked');
                            }
                        } catch (e) {}
                        try { this.abort(); } catch (e) {}
                        return;
                    }
                    return origXhrSend.apply(this, arguments);
                };
            }
        } catch (e) {}

        function reportBlockedNavigation(kind, detail) {
            try {
                if (!window.PlexohShieldBridge) return;
                if (kind === 'video') {
                    window.PlexohShieldBridge.onVideoAdBlocked(detail || 'popup_on_play');
                } else if (kind === 'strict' && window.PlexohShieldBridge.onStrictNetworkBlocked) {
                    window.PlexohShieldBridge.onStrictNetworkBlocked(detail || window.location.origin);
                } else if (kind === 'bg') {
                    window.PlexohShieldBridge.onBackgroundTabBlocked(detail || '');
                } else {
                    window.PlexohShieldBridge.onPopupBlocked(detail || '');
                }
            } catch (e) {}
        }

        var originalOpen = window.open;
        window.open = function(url, target, features) {
            var rawStr = (url === undefined || url === null) ? '' : String(url);
            var hasActivation = navigator.userActivation ? navigator.userActivation.isActive : false;
            var recentVideoTap = window.__plexohBlockVideoAds &&
                (Date.now() - (window.__plexohLastVideoPlayAt || 0) < 1800);

            if (isLocalBlobOrData(rawStr)) {
                if (!window.__plexohBlockStrictNetwork || (hasActivation && !recentVideoTap)) {
                    return originalOpen ? originalOpen.apply(window, arguments) : null;
                }
                reportBlockedNavigation('strict', rawStr);
                return null;
            }

            if (isBlankOrAbout(rawStr)) {
                if (window.__plexohBlockPopups || recentVideoTap || (!hasActivation && window.__plexohBlockBgTabs) || (window.__plexohBlockStrictNetwork && !hasActivation)) {
                    reportBlockedNavigation(recentVideoTap ? 'video' : (hasActivation ? 'popup' : 'bg'), rawStr || 'about:blank');
                    return null;
                }
                return originalOpen ? originalOpen.apply(window, arguments) : null;
            }

            if (isSameOriginResource(rawStr)) {
                if (!window.__plexohBlockStrictNetwork || (hasActivation && !recentVideoTap)) {
                    return originalOpen ? originalOpen.apply(window, arguments) : null;
                }
                reportBlockedNavigation(recentVideoTap ? 'video' : 'strict', rawStr);
                return null;
            }

            if (recentVideoTap || window.__plexohBlockPopups || (!hasActivation && window.__plexohBlockBgTabs)) {
                reportBlockedNavigation(recentVideoTap ? 'video' : (!hasActivation && window.__plexohBlockBgTabs ? 'bg' : 'popup'), rawStr);
                return null;
            }
            return originalOpen ? originalOpen.apply(window, arguments) : null;
        };

        function evaluateAnchorAction(anchor, isTrustedClick) {
            if (!anchor) return false;
            var hasDownload = anchor.hasAttribute && anchor.hasAttribute('download');
            var rawHref = (anchor.getAttribute && anchor.getAttribute('href')) || anchor.href || '';
            var targetAttr = ((anchor.getAttribute && anchor.getAttribute('target')) || anchor.target || '').toLowerCase();
            var isNewTabTarget = targetAttr === '_blank' || targetAttr === '_new';
            var isDetached = !anchor.isConnected;
            var recentVideoTap = window.__plexohBlockVideoAds &&
                (Date.now() - (window.__plexohLastVideoPlayAt || 0) < 1800);
            var hasActivation = navigator.userActivation ? navigator.userActivation.isActive : false;

            if (hasDownload) {
                if (window.__plexohBlockStrictNetwork && (!isTrustedClick || isDetached)) {
                    reportBlockedNavigation('strict', rawHref || 'synthetic_download');
                    return true;
                }
                return false;
            }

            if (!isNewTabTarget && !isDetached) return false;

            if (isBlankOrAbout(rawHref)) {
                if (window.__plexohBlockPopups || recentVideoTap || !hasActivation) {
                    reportBlockedNavigation(recentVideoTap ? 'video' : 'popup', rawHref || 'about:blank');
                    return true;
                }
                return false;
            }

            var isSameOrigin = isSameOriginResource(rawHref) || isLocalBlobOrData(rawHref);
            if (isSameOrigin) {
                if (window.__plexohBlockStrictNetwork && (!isTrustedClick || isDetached || !hasActivation)) {
                    reportBlockedNavigation('strict', anchor.href || rawHref);
                    return true;
                }
                return false;
            }

            if (recentVideoTap ||
                (isDetached && (window.__plexohBlockPopups || window.__plexohBlockBgTabs)) ||
                ((window.__plexohBlockBgTabs || window.__plexohBlockPopups) && (!isTrustedClick || !hasActivation))
            ) {
                reportBlockedNavigation(recentVideoTap ? 'video' : (hasActivation ? 'popup' : 'bg'), anchor.href || rawHref);
                return true;
            }
            return false;
        }

        try {
            if (window.HTMLAnchorElement && HTMLAnchorElement.prototype && typeof HTMLAnchorElement.prototype.click === 'function') {
                var origAnchorClick = HTMLAnchorElement.prototype.click;
                HTMLAnchorElement.prototype.click = function() {
                    if (evaluateAnchorAction(this, false)) {
                        return;
                    }
                    return origAnchorClick.apply(this, arguments);
                };
            }
        } catch (e) {}

        function evaluateBlankFormSubmit(form, isTrustedSubmit) {
            if (!form) return false;
            var targetAttr = ((form.getAttribute && form.getAttribute('target')) || form.target || '').toLowerCase();
            if (targetAttr !== '_blank' && targetAttr !== '_new') return false;
            var actionUrl = (form.getAttribute && form.getAttribute('action')) || form.action || window.location.href;
            var recentVideoTap = window.__plexohBlockVideoAds &&
                (Date.now() - (window.__plexohLastVideoPlayAt || 0) < 1800);
            var hasActivation = navigator.userActivation ? navigator.userActivation.isActive : false;
            var isSameOrigin = isSameOriginResource(actionUrl);

            if ((!isSameOrigin && (recentVideoTap || window.__plexohBlockPopups || (!hasActivation && window.__plexohBlockBgTabs))) ||
                (isSameOrigin && window.__plexohBlockStrictNetwork && (!isTrustedSubmit || !hasActivation))
            ) {
                reportBlockedNavigation(!isSameOrigin && recentVideoTap ? 'video' : (hasActivation ? 'popup' : 'bg'), actionUrl);
                return true;
            }
            return false;
        }

        try {
            if (window.HTMLFormElement && HTMLFormElement.prototype && typeof HTMLFormElement.prototype.submit === 'function') {
                var origFormSubmit = HTMLFormElement.prototype.submit;
                HTMLFormElement.prototype.submit = function() {
                    if (evaluateBlankFormSubmit(this, false)) {
                        return;
                    }
                    return origFormSubmit.apply(this, arguments);
                };
            }
        } catch (e) {}

        document.addEventListener('submit', function(ev) {
            if (evaluateBlankFormSubmit(ev.target, !!ev.isTrusted)) {
                ev.preventDefault();
                ev.stopPropagation();
            }
        }, true);

        document.addEventListener('click', function(ev) {
            var anchor = ev.target && ev.target.closest ? ev.target.closest('a[target="_blank"], a[download]') : null;
            if (!anchor) return;
            if (evaluateAnchorAction(anchor, !!ev.isTrusted)) {
                ev.preventDefault();
                ev.stopPropagation();
            }
        }, true);
    })();
""".trimIndent()

private fun buildVideoPlayAdBlockerScript(blockVideoAds: Boolean): String = """
    (function() {
        window.__plexohBlockVideoAds = $blockVideoAds;
        if (!window.__plexohBlockVideoAds && typeof window.__plexohRestoreVideoOverlays === 'function') {
            window.__plexohRestoreVideoOverlays();
        }
        if (window.__plexohVideoAdBlockerActive) return;
        window.__plexohVideoAdBlockerActive = true;

        var neutralizedOverlays = [];
        var lastNoticeAt = 0;
        var __plexohMutating = false;

        window.__plexohRestoreVideoOverlays = function() {
            __plexohMutating = true;
            try {
                for (var i = 0; i < neutralizedOverlays.length; i++) {
                    try {
                        neutralizedOverlays[i].style.pointerEvents = '';
                        neutralizedOverlays[i].removeAttribute('data-plexoh-neutralized');
                    } catch (e) {}
                }
                neutralizedOverlays = [];
            } finally {
                __plexohMutating = false;
            }
        };

        function reportVideoAdBlocked(detail) {
            var now = Date.now();
            if (now - lastNoticeAt < 2500) return;
            lastNoticeAt = now;
            try {
                if (window.PlexohShieldBridge && window.PlexohShieldBridge.onVideoAdBlocked) {
                    window.PlexohShieldBridge.onVideoAdBlocked(detail || 'video_ad');
                }
            } catch (e) {}
        }

        function isNearVideoPlayer(target) {
            if (!target || !target.closest) return false;
            if (target.closest('video,[class*="player" i],[id*="player" i],.video-js,.jwplayer,.plyr')) {
                return true;
            }
            var videos = document.querySelectorAll('video');
            if (!videos.length || !target.getBoundingClientRect) return false;
            var tr = target.getBoundingClientRect();
            for (var i = 0; i < videos.length; i++) {
                var vr = videos[i].getBoundingClientRect();
                if (vr.width < 40 || vr.height < 40) continue;
                if (tr.right >= vr.left && tr.left <= vr.right && tr.bottom >= vr.top && tr.top <= vr.bottom) {
                    return true;
                }
            }
            return false;
        }

        function isTransparentOverlayOverVideo(el) {
            if (!el || el.tagName === 'VIDEO' || el.tagName === 'BUTTON' || el.tagName === 'INPUT' || el.tagName === 'SVG' || el.tagName === 'PATH') return false;
            if (el.getAttribute && el.getAttribute('data-plexoh-neutralized') === '1') return false;
            if (el.closest && el.closest('button,[role="button"],[class*="control" i],[class*="ytp-"],[class*="play" i],[id*="play" i],[class*="poster" i],[class*="thumb" i],[class*="vjs-"],[class*="jw-"],[class*="plyr"],[class*="art-"],[class*="dplayer"],[class*="shaka"],[aria-label],svg')) return false;
            if (typeof el.onclick === 'function' || (el.hasAttribute && (el.hasAttribute('onclick') || el.getAttribute('tabindex') === '0'))) return false;
            if (el.querySelector && el.querySelector('video,button,input,svg,img,[class*="play" i]')) return false;
            var videos = document.querySelectorAll('video');
            if (!videos.length || !el.getBoundingClientRect) return false;
            var er = el.getBoundingClientRect();
            if (er.width < 60 || er.height < 60) return false;

            var overlapsVideo = false;
            for (var i = 0; i < videos.length; i++) {
                var vr = videos[i].getBoundingClientRect();
                if (vr.width < 60 || vr.height < 60) continue;
                var overlapW = Math.min(er.right, vr.right) - Math.max(er.left, vr.left);
                var overlapH = Math.min(er.bottom, vr.bottom) - Math.max(er.top, vr.top);
                if (overlapW > vr.width * 0.65 && overlapH > vr.height * 0.65) {
                    overlapsVideo = true;
                    break;
                }
            }
            if (!overlapsVideo) return false;

            if (el.tagName === 'A') {
                var href = el.getAttribute('href') || '';
                if (!href || href === '#' || el.getAttribute('target') === '_blank' || href.indexOf('javascript:') === 0) {
                    return true;
                }
                try {
                    var linkHost = new URL(href, window.location.href).hostname;
                    if (linkHost && linkHost !== window.location.hostname) return true;
                } catch (e) {}
            }

            var style = window.getComputedStyle ? window.getComputedStyle(el) : null;
            var text = (el.innerText || '').trim();
            if (style && !text) {
                var bg = style.backgroundColor || '';
                var transparent = style.opacity === '0' || bg === 'transparent' || bg === 'rgba(0, 0, 0, 0)';
                if (transparent && (style.position === 'absolute' || style.position === 'fixed')) {
                    return true;
                }
            }
            return false;
        }

        function handlePlayerInteraction(ev) {
            if (!window.__plexohBlockVideoAds) return;
            var target = ev.target;
            if (isNearVideoPlayer(target)) {
                window.__plexohLastVideoPlayAt = Date.now();
            }
            if (isTransparentOverlayOverVideo(target)) {
                ev.preventDefault();
                ev.stopPropagation();
                ev.stopImmediatePropagation();
                __plexohMutating = true;
                try {
                    target.setAttribute('data-plexoh-neutralized', '1');
                    target.style.pointerEvents = 'none';
                    neutralizedOverlays.push(target);
                } catch (e) {}
                __plexohMutating = false;
                reportVideoAdBlocked('overlay_on_play');
                var videos = document.querySelectorAll('video');
                for (var i = 0; i < videos.length; i++) {
                    var vr = videos[i].getBoundingClientRect();
                    if (vr.width >= 60 && vr.height >= 60 && videos[i].paused) {
                        try { videos[i].play(); } catch (e) {}
                        break;
                    }
                }
            }
        }

        document.addEventListener('pointerdown', handlePlayerInteraction, true);
        document.addEventListener('touchstart', handlePlayerInteraction, true);
        document.addEventListener('click', handlePlayerInteraction, true);

        var AD_VIDEO_URL_RE = /(?:doubleclick\.net|googlesyndication\.com|2mdn\.net|imasdk\.googleapis\.com|springserve\.com|spotx|teads\.tv|vidazoo\.com|connatix\.com|aniview\.com|innovid\.com|vidoomy\.com|exoclick\.com|adsterra\.com|propellerads\.com|trafficjunky\.net|juicyads\.com|\/(?:vast|vmap|preroll|midroll|postroll|advideo|ads)\/|[&?](?:adformat|oad|ad_type=video))/i;

        function isAdVideoElement(video) {
            if (!video) return false;
            var ytPlayer = document.getElementById('movie_player');
            if (ytPlayer && (ytPlayer.classList.contains('ad-showing') || ytPlayer.classList.contains('ad-interrupting')) && ytPlayer.contains(video)) {
                return true;
            }
            if (video.closest && video.closest('.ima-ad-container,[class*="vast-" i],[class*="preroll" i],[id*="ima_" i],[data-ad-slot]')) {
                return true;
            }
            var src = video.currentSrc || video.getAttribute('src') || '';
            return !!(src && AD_VIDEO_URL_RE.test(src));
        }

        var lastSkipCheckAt = 0;
        function clickSkipButtons() {
            if (!window.__plexohBlockVideoAds) return;
            var now = Date.now();
            if (now - lastSkipCheckAt < 350) return;
            lastSkipCheckAt = now;
            var selectors = [
                '.ytp-ad-skip-button',
                '.ytp-ad-skip-button-modern',
                '.ytp-skip-ad-button',
                '.vjs-ad-skip',
                '.jw-skip',
                '[class*="skip-ad" i]',
                '[class*="skipAd" i]'
            ];
            for (var s = 0; s < selectors.length; s++) {
                var btn = document.querySelector(selectors[s]);
                if (btn && btn.offsetParent !== null) {
                    try {
                        btn.click();
                        reportVideoAdBlocked('skip_button');
                    } catch (e) {}
                }
            }
        }

        function handleAdVideo(video, fromTimeUpdate) {
            if (!window.__plexohBlockVideoAds || !video) return;
            var now = Date.now();
            if (fromTimeUpdate && video.__plexohLastAdCheckAt && (now - video.__plexohLastAdCheckAt < 450)) {
                return;
            }
            video.__plexohLastAdCheckAt = now;
            if (!isAdVideoElement(video)) return;
            try {
                video.muted = true;
                if (isFinite(video.duration) && video.duration > 0 && video.duration <= 180) {
                    if (video.currentTime < video.duration - 0.15) {
                        video.currentTime = video.duration;
                    }
                } else if (!video.closest || !video.closest('#movie_player')) {
                    video.pause();
                }
                clickSkipButtons();
                reportVideoAdBlocked(video.currentSrc || 'preroll_video_ad');
            } catch (e) {}
        }

        ['play', 'playing', 'loadedmetadata', 'timeupdate'].forEach(function(evt) {
            var isTimeUpdate = (evt === 'timeupdate');
            document.addEventListener(evt, function(e) {
                if (e.target && e.target.tagName === 'VIDEO') {
                    handleAdVideo(e.target, isTimeUpdate);
                }
            }, true);
        });

        var ytObserverTimer = null;
        var ytRafScheduled = false;
        function scheduleAdCheck() {
            if (!window.__plexohBlockVideoAds || ytObserverTimer !== null || ytRafScheduled) return;
            ytRafScheduled = true;
            var run = function() {
                ytRafScheduled = false;
                ytObserverTimer = window.setTimeout(function() {
                    ytObserverTimer = null;
                    var vids = document.querySelectorAll('video');
                    if (!vids.length) return;
                    clickSkipButtons();
                    for (var i = 0; i < vids.length; i++) {
                        handleAdVideo(vids[i], false);
                    }
                }, 400);
            };
            if (typeof window.requestAnimationFrame === 'function') {
                window.requestAnimationFrame(run);
            } else {
                run();
            }
        }

        function isRelevantAdMutation(mutation) {
            var t = mutation.target;
            if (t && t.getAttribute && t.getAttribute('data-plexoh-neutralized') === '1') return false;
            if (mutation.type === 'attributes') {
                if (!t || !t.tagName) return false;
                var tag = t.tagName;
                if (tag === 'VIDEO' || tag === 'IFRAME' || t.id === 'movie_player') return true;
                var cls = typeof t.className === 'string' ? t.className : '';
                return /(?:ad|vast|preroll|skip|player|ima)/i.test(cls);
            }
            if (mutation.type === 'childList' && mutation.addedNodes && mutation.addedNodes.length > 0) {
                for (var i = 0; i < mutation.addedNodes.length; i++) {
                    var node = mutation.addedNodes[i];
                    if (node.nodeType === 1) return true;
                }
            }
            return false;
        }

        if (document.documentElement) {
            new MutationObserver(function(mutations) {
                if (__plexohMutating || !window.__plexohBlockVideoAds) return;
                for (var i = 0; i < mutations.length; i++) {
                    if (isRelevantAdMutation(mutations[i])) {
                        scheduleAdCheck();
                        break;
                    }
                }
            }).observe(document.documentElement, {
                subtree: true,
                childList: true,
                attributes: true,
                attributeFilter: ['class', 'src']
            });
        }
    })();
""".trimIndent()

private fun buildPassiveMediaObserverScript(): String = """
    (function() {
        if (window.__plexohPassiveScannerActive) return;
        window.__plexohPassiveScannerActive = true;
        var reported = new Set();

        function toAbsUrl(raw) {
            if (!raw || typeof raw !== 'string') return '';
            var trimmed = raw.trim();
            if (!trimmed || trimmed.startsWith('data:') || trimmed.startsWith('blob:') || trimmed.startsWith('javascript:')) return '';
            try {
                var u = new URL(trimmed, window.location.href);
                if (u.protocol !== 'http:' && u.protocol !== 'https:') return '';
                return u.href;
            } catch (e) {
                return '';
            }
        }

        function resolveBestFromSrcset(srcset) {
            if (!srcset) return '';
            var parts = srcset.split(',');
            var bestUrl = '';
            var bestScore = 0;
            for (var i = 0; i < parts.length; i++) {
                var tokens = parts[i].trim().split(/\s+/);
                if (!tokens[0]) continue;
                var candidate = toAbsUrl(tokens[0]);
                if (!candidate) continue;
                var descriptor = tokens[1] || '';
                var score = 1;
                if (/(\d+)w$/i.test(descriptor)) {
                    score = parseInt(descriptor, 10) || 1;
                } else if (/([\d.]+)x$/i.test(descriptor)) {
                    score = Math.round((parseFloat(descriptor) || 1) * 1000);
                }
                if (score >= bestScore) {
                    bestScore = score;
                    bestUrl = candidate;
                }
            }
            return bestUrl;
        }

        function emit(url, kind, title, mime, thumb, w, h, durationSec) {
            var abs = toAbsUrl(url);
            if (!abs || !window.PlexohShieldBridge) return;
            var key = kind + '|' + abs + '|' + (w || 0) + 'x' + (h || 0) + '|' + (durationSec || 0);
            if (reported.has(key)) return;
            reported.add(key);
            if (reported.size > 400) {
                var trimmed = 0;
                for (var iter = reported.values(), step = iter.next(); !step.done && trimmed < 150; step = iter.next()) {
                    reported.delete(step.value);
                    trimmed++;
                }
            }
            window.PlexohShieldBridge.onDomMediaDetected(
                abs,
                kind,
                title || document.title || '',
                mime || '',
                toAbsUrl(thumb) || '',
                w || 0,
                h || 0,
                durationSec || 0
            );
        }

        function getPagePoster() {
            var ogImg = document.querySelector('meta[property="og:image"],meta[name="twitter:image"],link[rel="image_src"]');
            var ogUrl = ogImg ? (ogImg.content || ogImg.href || '') : '';
            var firstVideo = document.querySelector('video[poster]');
            var vPoster = firstVideo ? (firstVideo.getAttribute('poster') || '') : '';
            var resolved = toAbsUrl(vPoster) || toAbsUrl(ogUrl);
            if (resolved && window.PlexohShieldBridge) {
                window.PlexohShieldBridge.onPageMetadataDetected(resolved);
            }
            return resolved;
        }

        var passiveTimer = null;
        var passiveRaf = false;
        function scheduleScan() {
            if (passiveTimer !== null || passiveRaf) return;
            passiveRaf = true;
            var run = function() {
                passiveRaf = false;
                passiveTimer = window.setTimeout(function() {
                    passiveTimer = null;
                    scanDomMedia();
                }, 700);
            };
            if (typeof window.requestAnimationFrame === 'function') {
                window.requestAnimationFrame(run);
            } else {
                run();
            }
        }

        function scanDomMedia() {
            var pagePoster = getPagePoster();

            // 1. OpenGraph & Twitter video meta tags
            var videoMetas = document.querySelectorAll('meta[property="og:video"],meta[property="og:video:url"],meta[property="og:video:secure_url"],meta[name="twitter:player:stream"]');
            for (var i = 0; i < videoMetas.length; i++) {
                var content = videoMetas[i].content;
                if (content) emit(content, 'VIDEO', document.title, '', pagePoster, 0, 0, 0);
            }

            // 2. HTML5 <video> elements & nested <source> tags (even before clicking Play!)
            var videos = document.querySelectorAll('video');
            for (var vIdx = 0; vIdx < videos.length; vIdx++) {
                var v = videos[vIdx];
                if (!v.__plexohBound) {
                    v.__plexohBound = true;
                    v.addEventListener('loadedmetadata', scheduleScan);
                }
                var vTitle = v.getAttribute('title') || v.getAttribute('aria-label') || document.title;
                var vPoster = v.getAttribute('poster') || pagePoster;
                var vW = v.videoWidth || parseInt(v.getAttribute('width') || '0', 10) || 0;
                var vH = v.videoHeight || parseInt(v.getAttribute('height') || '0', 10) || 0;
                var vDur = (isFinite(v.duration) && v.duration > 0) ? Math.round(v.duration) : 0;

                var directSources = [v.currentSrc, v.getAttribute('src'), v.getAttribute('data-src')];
                for (var sIdx = 0; sIdx < directSources.length; sIdx++) {
                    if (directSources[sIdx]) {
                        emit(directSources[sIdx], 'VIDEO', vTitle, '', vPoster, vW, vH, vDur);
                    }
                }
                var childSources = v.querySelectorAll('source');
                for (var cIdx = 0; cIdx < childSources.length; cIdx++) {
                    var cs = childSources[cIdx];
                    var cSrc = cs.getAttribute('src') || cs.getAttribute('data-src');
                    if (cSrc) {
                        emit(cSrc, 'VIDEO', vTitle, cs.getAttribute('type') || '', vPoster, vW, vH, vDur);
                    }
                }
            }

            // 3. HTML5 <audio> elements
            var audios = document.querySelectorAll('audio');
            for (var aIdx = 0; aIdx < audios.length; aIdx++) {
                var a = audios[aIdx];
                var aDur = (isFinite(a.duration) && a.duration > 0) ? Math.round(a.duration) : 0;
                var aSrc = a.currentSrc || a.getAttribute('src') || a.getAttribute('data-src');
                if (aSrc) emit(aSrc, 'AUDIO', a.getAttribute('title') || document.title, '', pagePoster, 0, 0, aDur);
                var aChildren = a.querySelectorAll('source');
                for (var ac = 0; ac < aChildren.length; ac++) {
                    var acSrc = aChildren[ac].getAttribute('src');
                    if (acSrc) emit(acSrc, 'AUDIO', document.title, aChildren[ac].getAttribute('type') || '', pagePoster, 0, 0, aDur);
                }
            }

            // 4. JSON-LD & inline player manifests (.m3u8, .mpd, .mp4)
            var jsonLds = document.querySelectorAll('script[type="application/ld+json"]');
            for (var j = 0; j < jsonLds.length; j++) {
                var ldNode = jsonLds[j];
                if (ldNode.__plexohJsonScanned) continue;
                ldNode.__plexohJsonScanned = true;
                try {
                    var rawJson = ldNode.textContent || '';
                    if (rawJson.length > 120000) continue;
                    var urlMatches = rawJson.match(/https?:\/\/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4a|mp3)(?:\?[^"'\s<>\\]*)?/gi);
                    if (urlMatches) {
                        for (var m = 0; m < Math.min(urlMatches.length, 10); m++) {
                            emit(urlMatches[m], 'VIDEO', document.title, '', pagePoster, 0, 0, 0);
                        }
                    }
                } catch (e) {}
            }

            // 5. High-resolution <img>, srcset & <picture> images
            var imgs = document.querySelectorAll('img');
            var imgCount = 0;
            for (var imIdx = 0; imIdx < imgs.length && imgCount < 60; imIdx++) {
                var img = imgs[imIdx];
                if (!img.__plexohImgBound) {
                    img.__plexohImgBound = true;
                    img.addEventListener('load', scheduleScan);
                }
                var nw = img.naturalWidth || parseInt(img.getAttribute('width') || '0', 10) || 0;
                var nh = img.naturalHeight || parseInt(img.getAttribute('height') || '0', 10) || 0;
                var bestSrc = resolveBestFromSrcset(img.getAttribute('srcset') || img.getAttribute('data-srcset')) ||
                    img.getAttribute('data-original') ||
                    img.getAttribute('data-full-url') ||
                    img.getAttribute('data-src') ||
                    img.currentSrc ||
                    img.getAttribute('src') || '';
                if (!bestSrc) continue;
                var maxSide = Math.max(nw, nh);
                var minSide = Math.min(nw, nh);
                if (nw > 0 && nh > 0 && (maxSide < 320 || minSide < 220)) continue;
                var imgTitle = (img.getAttribute('alt') || img.getAttribute('title') || document.title || '').trim();
                emit(bestSrc, 'IMAGE', imgTitle, '', bestSrc, nw, nh, 0);
                imgCount++;
            }
        }

        function isMediaMutation(mutation) {
            if (mutation.type === 'attributes') {
                var t = mutation.target;
                return !!(t && (t.tagName === 'VIDEO' || t.tagName === 'AUDIO' || t.tagName === 'SOURCE' || t.tagName === 'IMG'));
            }
            if (mutation.addedNodes && mutation.addedNodes.length > 0) {
                for (var i = 0; i < mutation.addedNodes.length; i++) {
                    var n = mutation.addedNodes[i];
                    if (n.nodeType === 1) return true;
                }
            }
            return false;
        }

        window.addEventListener('scroll', scheduleScan, { passive: true, capture: true });
        window.addEventListener('yt-navigate-finish', scheduleScan);
        if (document.documentElement) {
            new MutationObserver(function(mutations) {
                for (var i = 0; i < mutations.length; i++) {
                    if (isMediaMutation(mutations[i])) {
                        scheduleScan();
                        break;
                    }
                }
            }).observe(document.documentElement, {
                subtree: true,
                childList: true,
                attributes: true,
                attributeFilter: ['src', 'srcset', 'poster']
            });
        }
        scanDomMedia();
    })();
""".trimIndent()
