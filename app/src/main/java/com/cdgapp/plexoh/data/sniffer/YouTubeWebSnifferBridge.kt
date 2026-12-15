package com.cdgapp.plexoh.data.sniffer

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.cdgapp.plexoh.data.cookies.PlexohCookieManager
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.newpipe.ShortPlaybackSources
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeVideoVariant
import com.cdgapp.plexoh.domain.model.StreamProtocol
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

@Singleton
class YouTubeWebSnifferBridge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookieManager: PlexohCookieManager,
    private val streamSnifferEngine: RealStreamSnifferEngine,
    baseHttpClient: OkHttpClient
) {
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val webViewMutex = Mutex()

    private data class SniffedManifest(
        val url: String,
        val protocol: StreamProtocol
    )

    private class BridgeJsHook(
        private val onManifestFound: (String, StreamProtocol) -> Unit,
        private val onNoManifestReady: () -> Unit
    ) {
        @JavascriptInterface
        fun onPlayerManifestsFound(hlsUrl: String?, dashUrl: String?) {
            val hls = hlsUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
            if (hls != null) {
                onManifestFound(hls, StreamProtocol.HLS)
                return
            }
            val dash = dashUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
            if (dash != null) {
                onManifestFound(dash, StreamProtocol.DASH)
            }
        }

        @JavascriptInterface
        fun onPlayerResponseReadyNoManifest() {
            onNoManifestReady()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun captureManifestStreams(
        videoUrl: String,
        existing: ShortPlaybackSources? = null,
        maxHeight: Int = 1080,
        timeoutMs: Long = DEFAULT_SNIFF_TIMEOUT_MS
    ): ShortPlaybackSources? {
        val cleanUrl = videoUrl.trim()
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            return null
        }

        val sniffedManifest: SniffedManifest? = try {
            withTimeoutOrNull(timeoutMs) {
                captureInOffscreenWebView(cleanUrl)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            DiagnosticLogger.record("YouTubeHub/WebSniffer", "WebView sniffer falló para $cleanUrl", err)
            null
        }
        if (sniffedManifest == null) return null

        val manifestUrl = sniffedManifest.url
        val snifferHeaders = buildSnifferHeaders(cleanUrl)
        val resolvedVariants = withContext(Dispatchers.IO) {
            buildVariantsFromManifest(cleanUrl, manifestUrl, sniffedManifest.protocol, maxHeight, snifferHeaders)
        }
        if (resolvedVariants.isEmpty()) return null

        val mergedVariants = mergeVariants(existing?.availableVariants.orEmpty(), resolvedVariants)
        val bestVariant = mergedVariants.firstOrNull() ?: return null

        return ShortPlaybackSources(
            videoUrl = bestVariant.videoUrl,
            audioUrl = if (bestVariant.videoOnly) existing?.audioUrl else null,
            resolutionLabel = bestVariant.resolutionLabel,
            availableVariants = mergedVariants,
            videoOnly = bestVariant.videoOnly,
            availableAudioTracks = existing?.availableAudioTracks.orEmpty(),
            subtitles = existing?.subtitles.orEmpty(),
            chapters = existing?.chapters.orEmpty(),
            description = existing?.description.orEmpty(),
            likeCount = existing?.likeCount,
            viewCount = existing?.viewCount,
            uploaderUrl = existing?.uploaderUrl,
            relatedItems = existing?.relatedItems.orEmpty(),
            httpHeaders = bestVariant.httpHeaders.ifEmpty { existing?.httpHeaders.orEmpty() }
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun captureInOffscreenWebView(targetUrl: String): SniffedManifest? =
        webViewMutex.withLock {
            withContext(Dispatchers.Main.immediate) {
                val resultDeferred = CompletableDeferred<SniffedManifest?>()
                var webView: WebView? = null
                var noManifestJob: Job? = null
                val noManifestScheduled = AtomicBoolean(false)
                val probeJob = launch {
                    delay(800L)
                    while (!resultDeferred.isCompleted) {
                        webView?.evaluateJavascript(PLAYER_RESPONSE_PROBE_JS, null)
                        delay(900L)
                    }
                }
                try {
                    syncCookiesToWebView(targetUrl)
                    val headers = buildSnifferHeaders(targetUrl)
                    val acceptManifest: (String, StreamProtocol) -> Unit = { url, protocol ->
                        if (!resultDeferred.isCompleted) {
                            noManifestJob?.cancel()
                            streamSnifferEngine.inspectNetworkRequest(
                                url = url,
                                mimeType = if (protocol == StreamProtocol.HLS) MIME_HLS else MIME_DASH,
                                headers = headers,
                                sourceTitle = "YouTube Hub Sniffer"
                            )
                            resultDeferred.complete(SniffedManifest(url, protocol))
                        }
                    }
                    val onNoManifestReady: () -> Unit = {
                        if (!resultDeferred.isCompleted && noManifestScheduled.compareAndSet(false, true)) {
                            noManifestJob = launch {
                                delay(600L)
                                resultDeferred.complete(null)
                            }
                        }
                    }

                    webView = WebView(context).apply {
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            cacheMode = WebSettings.LOAD_DEFAULT
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            userAgentString = DESKTOP_USER_AGENT
                        }
                        addJavascriptInterface(BridgeJsHook(acceptManifest, onNoManifestReady), "PlexohYtSniffer")
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                if (reqUrl.isNotBlank()) {
                                    classifyYouTubeManifestUrl(reqUrl)?.let { protocol ->
                                        acceptManifest(reqUrl, protocol)
                                    }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript(PLAYER_RESPONSE_PROBE_JS, null)
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                resultDeferred.complete(null)
                                return true
                            }
                        }
                        loadUrl(targetUrl, mapOf("Referer" to "https://www.youtube.com/"))
                    }
                    resultDeferred.await()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                } finally {
                    probeJob.cancel()
                    noManifestJob?.cancel()
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        runCatching {
                            webView?.apply {
                                stopLoading()
                                loadUrl("about:blank")
                                removeJavascriptInterface("PlexohYtSniffer")
                                destroy()
                            }
                        }
                    }
                }
            }
        }

    private fun syncCookiesToWebView(targetUrl: String) {
        runCatching {
            val webCookieManager = CookieManager.getInstance()
            webCookieManager.setAcceptCookie(true)
            val combined = cookieManager.getCombinedCookieHeader(targetUrl).orEmpty()
            if (combined.isNotBlank()) {
                combined.split(';').forEach { pair ->
                    val trimmed = pair.trim()
                    if (trimmed.contains('=')) {
                        webCookieManager.setCookie("https://www.youtube.com/", "$trimmed; Path=/; Secure")
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    webCookieManager.flush()
                }
            }
        }
    }

    private fun buildVariantsFromManifest(
        pageUrl: String,
        manifestUrl: String,
        protocol: StreamProtocol,
        maxHeight: Int,
        snifferHeaders: Map<String, String> = buildSnifferHeaders(pageUrl)
    ): List<YouTubeVideoVariant> {
        val cookieHeader = cookieManager.getCombinedCookieHeader(pageUrl)
        val body = runCatching {
            val request = Request.Builder()
                .url(manifestUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Referer", "https://www.youtube.com/")
                .apply {
                    if (!cookieHeader.isNullOrBlank()) {
                        header("Cookie", cookieHeader)
                    }
                }
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) "" else resp.body?.string()?.take(262_144).orEmpty()
            }
        }.getOrDefault("")

        return when (protocol) {
            StreamProtocol.HLS -> {
                val hlsVariants = if (body.isNotBlank()) {
                    streamSnifferEngine.registerHlsVariants(body, manifestUrl)
                } else {
                    emptyList()
                }
                val parsedHeights = hlsVariants.mapNotNull { it.height }
                    .ifEmpty {
                        if (body.isNotBlank()) {
                            streamSnifferEngine.extractManifestHeights(body, StreamProtocol.HLS)
                        } else {
                            emptyList()
                        }
                    }
                val bestHlsHeight = parsedHeights
                    .filter { it <= maxHeight }
                    .maxOrNull()
                    ?: parsedHeights.minOrNull()
                    ?: 720
                listOf(
                    YouTubeVideoVariant(
                        videoUrl = manifestUrl,
                        height = bestHlsHeight,
                        videoOnly = false,
                        mimeType = MIME_HLS,
                        isAvc = true,
                        videoOnlyUrl = null,
                        httpHeaders = snifferHeaders
                    )
                )
            }
            StreamProtocol.DASH -> {
                val parsedHeights = if (body.isNotBlank()) {
                    streamSnifferEngine.extractManifestHeights(body, StreamProtocol.DASH)
                } else {
                    emptyList()
                }
                val bestDashHeight = parsedHeights
                    .filter { it <= maxHeight }
                    .maxOrNull()
                    ?: parsedHeights.minOrNull()
                    ?: 720
                listOf(
                    YouTubeVideoVariant(
                        videoUrl = manifestUrl,
                        height = bestDashHeight,
                        videoOnly = false,
                        mimeType = MIME_DASH,
                        isAvc = true,
                        videoOnlyUrl = null,
                        httpHeaders = snifferHeaders
                    )
                )
            }
            else -> emptyList()
        }
    }

    private fun buildSnifferHeaders(pageUrl: String): Map<String, String> = buildMap {
        put("Referer", pageUrl)
        put("Origin", "https://www.youtube.com")
        put("User-Agent", DESKTOP_USER_AGENT)
        cookieManager.getCombinedCookieHeader(pageUrl)?.let { put("Cookie", it) }
    }

    private fun mergeVariants(
        existing: List<YouTubeVideoVariant>,
        incoming: List<YouTubeVideoVariant>
    ): List<YouTubeVideoVariant> {
        if (existing.isEmpty()) return incoming
        if (incoming.isEmpty()) return existing
        val byHeight = linkedMapOf<Int, YouTubeVideoVariant>()
        (existing + incoming).forEach { variant ->
            val current = byHeight[variant.height]
            if (current == null ||
                (current.videoOnly && !variant.videoOnly) ||
                (current.videoOnlyUrl == null && variant.videoOnlyUrl != null) ||
                (!current.isAvc && variant.isAvc)
            ) {
                byHeight[variant.height] = variant
            }
        }
        return byHeight.values.sortedByDescending { it.height }
    }

    internal fun classifyYouTubeManifestUrl(url: String): StreamProtocol? {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        return when {
            lower.contains(".m3u8") || lower.contains("/api/manifest/hls") -> StreamProtocol.HLS
            lower.contains(".mpd") || lower.contains("/api/manifest/dash") -> StreamProtocol.DASH
            else -> null
        }
    }

    internal fun extractManifestUrlsFromPlayerJson(playerJsonRaw: String): Pair<String?, String?> =
        runCatching {
            val root = JSONObject(playerJsonRaw)
            val streaming = root.optJSONObject("streamingData") ?: root
            val hls = streaming.optString("hlsManifestUrl").trim().takeIf { it.startsWith("http", true) }
            val dash = streaming.optString("dashManifestUrl").trim().takeIf { it.startsWith("http", true) }
            hls to dash
        }.getOrDefault(null to null)

    companion object {
        private const val DEFAULT_SNIFF_TIMEOUT_MS = 5_500L
        private const val MIME_HLS = "application/x-mpegURL"
        private const val MIME_DASH = "application/dash+xml"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val PLAYER_RESPONSE_PROBE_JS = """
            (function() {
              try {
                document.querySelectorAll('video,audio').forEach(function(el) {
                  el.muted = true;
                  el.volume = 0;
                });
                var sd = window.ytInitialPlayerResponse && window.ytInitialPlayerResponse.streamingData;
                if (sd) {
                  if (sd.hlsManifestUrl || sd.dashManifestUrl) {
                    PlexohYtSniffer.onPlayerManifestsFound(sd.hlsManifestUrl || '', sd.dashManifestUrl || '');
                  } else {
                    PlexohYtSniffer.onPlayerResponseReadyNoManifest();
                  }
                }
              } catch (e) {}
            })();
        """.trimIndent()
    }
}
