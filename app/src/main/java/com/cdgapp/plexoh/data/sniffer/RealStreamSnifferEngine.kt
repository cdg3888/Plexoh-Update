package com.cdgapp.plexoh.data.sniffer

import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.shield.DomainUtils
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import com.cdgapp.plexoh.domain.model.DetectedStream
import com.cdgapp.plexoh.domain.model.SnifferAudioFormatFilter
import com.cdgapp.plexoh.domain.model.SnifferFilterConfig
import com.cdgapp.plexoh.domain.model.SnifferMediaTypeFilter
import com.cdgapp.plexoh.domain.model.StreamProtocol
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.absoluteValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class RealStreamSnifferEngine @Inject constructor(
    private val shieldFilterProvider: ShieldFilterProvider,
    baseHttpClient: OkHttpClient
) : StreamSnifferEngine {

    constructor(shieldFilterProvider: ShieldFilterProvider) : this(
        shieldFilterProvider = shieldFilterProvider,
        baseHttpClient = OkHttpClient()
    )

    internal data class HlsVariant(
        val url: String,
        val bandwidth: Long?,
        val width: Int?,
        val height: Int?,
        val hasVideoCodec: Boolean
    )

    private val inspectScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                DiagnosticLogger.record("StreamSniffer", "Error en inspección de manifiesto", throwable)
            }
        }
    )

    fun release() {
        inspectScope.cancel()
    }
    private val manifestSemaphore = Semaphore(3)
    private val inFlightManifestUrls = ConcurrentHashMap.newKeySet<String>()
    private val manifestClient = baseHttpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _detectedStreams = MutableStateFlow<List<DetectedStream>>(emptyList())
    override val detectedStreams: StateFlow<List<DetectedStream>> = _detectedStreams.asStateFlow()
    private val knownHlsVariantUrls = ConcurrentHashMap.newKeySet<String>()
    private val pageThumbnailsByUrl = ConcurrentHashMap<String, String>()

    private val resolutionRegex =
        Regex("""(?i)(2160p|1440p|1080p|840p|720p|480p|360p|\b\d{3,4}x\d{3,4}\b)""")
    private val segmentPathRegex =
        Regex("""(?i)(^|[/_\-])(seg|segment|chunk|frag|fragment|part|init)[\-_]?\d*""")

    override fun inspectNetworkRequest(
        url: String,
        mimeType: String?,
        headers: Map<String, String>,
        sourceTitle: String?
    ): DetectedStream? {
        val streamUrl = stripTrackingAndRangeParams(url)
        val dedupeKey = normalizeUrl(url)
        if (streamUrl.isBlank() || dedupeKey in knownHlsVariantUrls ||
            isFilteredSegment(streamUrl, mimeType)
        ) {
            return null
        }

        // INTEGRACIÓN SHIELD: No procesar si el escudo lo bloquea
        val pageHost = headers["Referer"]?.let { DomainUtils.extractHost(it) }
        val evaluation = shieldFilterProvider.evaluateRequest(
            url = streamUrl,
            pageHost = pageHost,
            isThirdParty = true
        )
        if (evaluation.shouldBlock) {
            return null
        }

        val contentTypeHeader = headers["Content-Type"] ?: headers["content-type"]
        val effectiveMime = contentTypeHeader ?: mimeType
        val protocol = detectProtocol(streamUrl, effectiveMime) ?: return null
        if (protocol == StreamProtocol.IMAGE && isNoiseImageAsset(streamUrl)) {
            return null
        }

        val metaPage = isMetaPage(headers)
        val parsedUrlDims = if (protocol == StreamProtocol.IMAGE) parseImageDimensionsFromUrl(streamUrl) else null
        val resolution = when {
            parsedUrlDims != null -> "${parsedUrlDims.first}x${parsedUrlDims.second}"
            else -> resolutionRegex.find(streamUrl)?.value?.lowercase()
        }
        val initialHeights = when {
            parsedUrlDims != null -> listOf(minOf(parsedUrlDims.first, parsedUrlDims.second))
            else -> parseHeightFromText(resolution)?.let { listOf(it) } ?: emptyList()
        }
        val isAudio = protocol != StreamProtocol.IMAGE && (
            isAudioStream(streamUrl, protocol, effectiveMime) ||
                (metaPage && protocol == StreamProtocol.HLS && initialHeights.isEmpty())
            )

        val seed = dedupeKey.hashCode().absoluteValue
        val cleanFileName = streamUrl
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
            .takeIf { it.isNotBlank() && it.length <= 64 }

        val displayTitle = sourceTitle?.takeIf { it.isNotBlank() }
            ?: cleanFileName
            ?: "Flujo ${protocol.displayBadge}"

        val refererThumb = findCachedPageThumbnail(headers)
        val stream = DetectedStream(
            id = stableId(dedupeKey),
            url = streamUrl,
            title = displayTitle,
            protocol = protocol,
            mimeType = effectiveMime,
            resolutionHint = resolution,
            availableHeights = initialHeights,
            headers = headers,
            isAudioOnly = isAudio,
            isMetaSocial = metaPage,
            thumbnailUrl = if (protocol == StreamProtocol.IMAGE) streamUrl else refererThumb,
            imageWidth = parsedUrlDims?.first,
            imageHeight = parsedUrlDims?.second,
            audioOptions = if (protocol == StreamProtocol.IMAGE) emptyList() else MediaOptionFactory.defaultAudioOptions(seed),
            videoOptions = when {
                protocol == StreamProtocol.IMAGE -> MediaOptionFactory.imageOptions(
                    extension = extensionFromUrl(streamUrl),
                    width = parsedUrlDims?.first,
                    height = parsedUrlDims?.second
                )
                isAudio -> emptyList()
                protocol == StreamProtocol.HLS || protocol == StreamProtocol.DASH ->
                    listOf(MediaOptionFactory.bestVideoOption().copy(resolution = "1080p"))
                else -> MediaOptionFactory.defaultVideoOptions(seed)
            }
        )

        var added = false
        _detectedStreams.update { current ->
            if (current.any { normalizeUrl(it.url) == dedupeKey }) {
                current
            } else {
                added = true
                val next = (listOf(stream) + current).take(MAX_DETECTED_STREAMS)
                pairMetaTracks(next)
            }
        }

        if (added && (protocol == StreamProtocol.HLS || protocol == StreamProtocol.DASH) &&
            streamUrl.startsWith("http", ignoreCase = true)
        ) {
            inspectManifestResolutionsAsync(stream.id, streamUrl, headers, protocol)
        }

        return _detectedStreams.value.firstOrNull { normalizeUrl(it.url) == dedupeKey } ?: stream
    }

    override fun recordPassiveMedia(
        url: String,
        mediaKind: String,
        title: String?,
        mimeType: String?,
        headers: Map<String, String>,
        thumbnailUrl: String?,
        width: Int?,
        height: Int?,
        durationSeconds: Long?
    ): DetectedStream? {
        val raw = url.trim()
        if (!raw.startsWith("http://", true) && !raw.startsWith("https://", true)) return null
        val streamUrl = stripTrackingAndRangeParams(raw)
        val dedupeKey = normalizeUrl(raw)
        if (streamUrl.isBlank() || dedupeKey in knownHlsVariantUrls ||
            isFilteredSegment(streamUrl, mimeType)
        ) {
            return null
        }
        val pageHost = headers["Referer"]?.let { DomainUtils.extractHost(it) }
        if (shieldFilterProvider.evaluateRequest(streamUrl, pageHost, isThirdParty = true).shouldBlock) {
            return null
        }

        val kindUpper = mediaKind.uppercase()
        val protocol = when {
            kindUpper == "IMAGE" -> StreamProtocol.IMAGE
            else -> detectProtocol(streamUrl, mimeType) ?: when (kindUpper) {
                "VIDEO" -> StreamProtocol.MP4
                "AUDIO" -> StreamProtocol.M4A
                else -> return null
            }
        }
        if (protocol == StreamProtocol.IMAGE) {
            if (isNoiseImageAsset(streamUrl)) return null
            val maxDim = maxOf(width ?: 0, height ?: 0)
            val minDim = minOf(width ?: 0, height ?: 0)
            if (width != null && height != null && width > 0 && height > 0 &&
                (maxDim < 300 || minDim < 200)
            ) {
                return null
            }
        }

        val cleanW = width?.takeIf { it > 0 }
        val cleanH = height?.takeIf { it > 0 }
        val effectiveHeight = when {
            cleanW != null && cleanH != null -> minOf(cleanW, cleanH)
            else -> cleanH ?: cleanW
        }
        val cleanDuration = durationSeconds?.takeIf { it > 0L }
        val cleanThumb = thumbnailUrl?.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        } ?: if (protocol == StreamProtocol.IMAGE) streamUrl else findCachedPageThumbnail(headers)

        val resolutionText = when {
            cleanW != null && cleanH != null -> "${cleanW}x${cleanH}"
            effectiveHeight != null -> "${effectiveHeight}p"
            else -> resolutionRegex.find(streamUrl)?.value?.lowercase()
        }
        val heights = effectiveHeight?.let { listOf(it) }
            ?: parseHeightFromText(resolutionText)?.let { listOf(it) }
            ?: emptyList()
        val isAudio = protocol != StreamProtocol.IMAGE && (
            kindUpper == "AUDIO" || isAudioStream(streamUrl, protocol, mimeType)
            )
        val cleanFileName = streamUrl.substringBefore('?').substringAfterLast('/')
            .takeIf { it.isNotBlank() && it.length <= 64 }
        val cleanTitle = title?.trim()?.replace(WHITESPACE_REGEX, " ")?.take(180)
            ?.takeIf { it.isNotBlank() }
            ?: cleanFileName
            ?: "Flujo ${protocol.displayBadge}"
        val seed = dedupeKey.hashCode().absoluteValue

        var added = false
        _detectedStreams.update { current ->
            val existingIndex = current.indexOfFirst { normalizeUrl(it.url) == dedupeKey }
            if (existingIndex >= 0) {
                current.mapIndexed { idx, existing ->
                    if (idx != existingIndex) existing
                    else {
                        val mergedHeights = (existing.availableHeights + heights).distinct().sorted()
                        val mergedW = cleanW ?: existing.imageWidth
                        val mergedH = cleanH ?: existing.imageHeight
                        val shouldKeepVideo = existing.protocol == StreamProtocol.HLS &&
                            (cleanThumb != null || mergedHeights.isNotEmpty() || kindUpper == "VIDEO")
                        existing.copy(
                            title = if (existing.title.startsWith("Flujo ") || existing.title == cleanFileName) {
                                cleanTitle
                            } else existing.title,
                            resolutionHint = resolutionText ?: existing.resolutionHint,
                            availableHeights = mergedHeights,
                            thumbnailUrl = cleanThumb ?: existing.thumbnailUrl,
                            imageWidth = mergedW,
                            imageHeight = mergedH,
                            durationSeconds = cleanDuration ?: existing.durationSeconds,
                            isAudioOnly = if (shouldKeepVideo) false else existing.isAudioOnly,
                            videoOptions = when {
                                protocol == StreamProtocol.IMAGE -> MediaOptionFactory.imageOptions(
                                    extension = extensionFromUrl(streamUrl),
                                    width = mergedW,
                                    height = mergedH
                                )
                                shouldKeepVideo && existing.videoOptions.isEmpty() ->
                                    listOf(MediaOptionFactory.bestVideoOption().copy(resolution = "1080p"))
                                else -> existing.videoOptions
                            }
                        )
                    }
                }
            } else {
                added = true
                val newStream = DetectedStream(
                    id = stableId(dedupeKey),
                    url = streamUrl,
                    title = cleanTitle,
                    protocol = protocol,
                    mimeType = mimeType,
                    resolutionHint = resolutionText,
                    availableHeights = heights,
                    headers = headers,
                    isAudioOnly = isAudio,
                    isMetaSocial = isMetaPage(headers),
                    thumbnailUrl = cleanThumb,
                    imageWidth = cleanW,
                    imageHeight = cleanH,
                    durationSeconds = cleanDuration,
                    audioOptions = if (protocol == StreamProtocol.IMAGE) emptyList() else MediaOptionFactory.defaultAudioOptions(seed),
                    videoOptions = when {
                        protocol == StreamProtocol.IMAGE -> MediaOptionFactory.imageOptions(
                            extension = extensionFromUrl(streamUrl),
                            width = cleanW,
                            height = cleanH
                        )
                        isAudio -> emptyList()
                        protocol == StreamProtocol.HLS || protocol == StreamProtocol.DASH ->
                            listOf(MediaOptionFactory.bestVideoOption().copy(resolution = "1080p"))
                        else -> MediaOptionFactory.defaultVideoOptions(seed)
                    }
                )
                pairMetaTracks((listOf(newStream) + current).take(MAX_DETECTED_STREAMS))
            }
        }

        if (added && (protocol == StreamProtocol.HLS || protocol == StreamProtocol.DASH)) {
            inspectManifestResolutionsAsync(stableId(dedupeKey), streamUrl, headers, protocol)
        }
        return _detectedStreams.value.firstOrNull { normalizeUrl(it.url) == dedupeKey }
    }

    override fun attachPageThumbnail(pageUrl: String, thumbnailUrl: String) {
        val cleanPage = pageUrl.trim().substringBefore('#')
        val cleanThumb = thumbnailUrl.trim()
        if (!cleanPage.startsWith("http", true) || !cleanThumb.startsWith("http", true)) return
        if (isNoiseImageAsset(cleanThumb)) return

        pageThumbnailsByUrl[cleanPage] = cleanThumb
        pageThumbnailsByUrl[cleanPage.substringBefore('?')] = cleanThumb
        if (pageThumbnailsByUrl.size > 120) {
            val firstKey = pageThumbnailsByUrl.keys.firstOrNull()
            if (firstKey != null) pageThumbnailsByUrl.remove(firstKey)
        }

        val pageBase = cleanPage.substringBefore('?')
        _detectedStreams.update { streams ->
            streams.map { stream ->
                val ref = stream.headers["Referer"]?.trim()?.substringBefore('#').orEmpty()
                val matchesPage = ref == cleanPage || ref.substringBefore('?') == pageBase
                if (!stream.isImage && stream.thumbnailUrl.isNullOrBlank() && matchesPage) {
                    stream.copy(thumbnailUrl = cleanThumb)
                } else {
                    stream
                }
            }
        }
    }

    override fun recordYouTubeShortVisit(pageUrl: String, title: String, headers: Map<String, String>) {
        recordSocialPost(pageUrl, title, null, "YouTube", headers)
    }

    override fun recordSocialPost(
        postUrl: String,
        title: String,
        author: String?,
        platform: String,
        headers: Map<String, String>
    ) {
        val canonicalUrl = normalizeSocialPostUrl(postUrl) ?: return
        val uri = runCatching { URI(canonicalUrl) }.getOrNull() ?: return
        val fallbackTitle = uri.path.substringAfterLast('/').ifBlank { platform }
        val cleanTitle = title.trim()
            .replace(WHITESPACE_REGEX, " ")
            .take(240)
            .takeIf { it.isNotBlank() && !isGenericSocialTitle(it, platform) }
            ?: fallbackTitle
        val cleanAuthor = author?.trim()
            ?.replace(WHITESPACE_REGEX, " ")
            ?.take(120)
            ?.takeIf { it.isNotBlank() && !isGenericSocialTitle(it, platform) }
        val stream = DetectedStream(
            id = stableId(canonicalUrl),
            url = canonicalUrl,
            title = cleanTitle,
            protocol = StreamProtocol.MP4,
            mimeType = "video/mp4",
            resolutionHint = "1080p",
            availableHeights = listOf(1080, 840, 720),
            headers = headers,
            isMetaSocial = platform.equals("Instagram", true) || platform.equals("Facebook", true),
            isYouTubeShort = platform.equals("YouTube", true) && uri.path.contains("/shorts/"),
            isPageSource = true,
            authorOrSite = cleanAuthor ?: platform,
            audioOptions = emptyList(),
            videoOptions = MediaOptionFactory.defaultVideoOptions(canonicalUrl.hashCode().absoluteValue)
        )
        _detectedStreams.update { current ->
            if (current.none { normalizeUrl(it.url) == canonicalUrl }) {
                (listOf(stream) + current).take(MAX_DETECTED_STREAMS)
            } else {
                current.map { existing ->
                    if (normalizeUrl(existing.url) == canonicalUrl) {
                        existing.copy(
                            title = if (cleanTitle == fallbackTitle) existing.title else cleanTitle,
                            authorOrSite = cleanAuthor ?: existing.authorOrSite ?: platform,
                            headers = headers.ifEmpty { existing.headers }
                        )
                    } else existing
                }
            }
        }
    }

    private fun stripTrackingAndRangeParams(rawUrl: String): String {
        val clean = rawUrl.trim().substringBefore('#')
        val qIdx = clean.indexOf('?')
        if (qIdx < 0) return clean
        val base = clean.substring(0, qIdx)
        val retained = clean.substring(qIdx + 1).split('&').filter { param ->
            val key = param.substringBefore('=').lowercase()
            !key.startsWith("__cft__") &&
                key !in TRACKING_AND_RANGE_PARAMETERS &&
                !key.startsWith("utm_")
        }
        return if (retained.isEmpty()) base else "$base?${retained.joinToString("&")}"
    }

    internal fun normalizeUrl(rawUrl: String): String {
        val trimmed = SocialUrlNormalizer.canonicalizeSocialHost(rawUrl.trim().substringBefore('#'))
        val queryIndex = trimmed.indexOf('?')
        if (queryIndex < 0) return trimmed.trimEnd('/')
        val base = trimmed.substring(0, queryIndex).trimEnd('/')
        val retained = trimmed.substring(queryIndex + 1)
            .split('&')
            .filter { parameter ->
                val key = parameter.substringBefore('=').lowercase()
                !key.startsWith("__cft__") &&
                    key !in TRACKING_AND_RANGE_PARAMETERS &&
                    !key.startsWith("utm_")
            }
        return if (retained.isEmpty()) base else "$base?${retained.joinToString("&")}"
    }

    private fun normalizeSocialPostUrl(rawUrl: String): String? {
        val normalized = normalizeUrl(rawUrl)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        if (uri.scheme !in setOf("http", "https")) return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val path = uri.path.orEmpty()
        val lowerPath = path.lowercase()
        val queryParams = uri.rawQuery.orEmpty().split('&')
        fun hasQueryParam(name: String): Boolean = queryParams.any {
            it.startsWith("$name=", ignoreCase = true) && it.substringAfter('=').isNotBlank()
        }
        val isYouTube = host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
        val isInstagram = host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am"
        val isFacebook = host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch"
        val isTikTok = host == "tiktok.com" || host.endsWith(".tiktok.com")
        val validPath = when {
            isYouTube -> (lowerPath.contains("/shorts/") && lowerPath.substringAfter("/shorts/").isNotBlank()) ||
                (lowerPath.endsWith("/watch") && hasQueryParam("v")) ||
                (host == "youtu.be" && lowerPath.trim('/').isNotBlank())
            isInstagram -> (host == "instagr.am" && lowerPath.trim('/').isNotBlank()) ||
                INSTAGRAM_POST_PATH_REGEX.containsMatchIn(lowerPath)
            isFacebook -> (host == "fb.watch" && lowerPath.trim('/').isNotBlank()) ||
                FACEBOOK_POST_PATH_REGEX.containsMatchIn(lowerPath) ||
                (lowerPath.endsWith("/watch") && hasQueryParam("v")) ||
                (lowerPath.endsWith("/story.php") && hasQueryParam("story_fbid")) ||
                (lowerPath.endsWith("/video.php") && hasQueryParam("v"))
            isTikTok -> lowerPath.contains("/video/") || lowerPath.startsWith("/t/")
            else -> false
        }
        return normalized.takeIf { validPath }
    }

    private fun isGenericSocialTitle(title: String, platform: String): Boolean {
        val normalized = title.lowercase()
        val platformLower = platform.lowercase()
        return normalized == platformLower ||
            (normalized.startsWith("$platformLower ") &&
                normalized.substring(platformLower.length + 1).let { tail ->
                    tail.isNotEmpty() && tail.all(Char::isDigit)
                }) ||
            normalized.startsWith("video by ") ||
            normalized.startsWith("video de ") ||
            normalized == "watch" ||
            normalized == "reel"
    }

    override suspend fun scanPageStreams(pageUrl: String): Result<List<DetectedStream>> {
        val detected = inspectNetworkRequest(url = pageUrl)
        if (detected != null) return Result.success(listOf(detected))

        val socialUrl = normalizeSocialPostUrl(pageUrl)
        if (socialUrl != null) {
            val lower = socialUrl.lowercase()
            val platform = when {
                lower.contains("instagram.com") || lower.contains("instagr.am") -> "Instagram"
                lower.contains("facebook.com") || lower.contains("fb.watch") -> "Facebook"
                lower.contains("tiktok.com") -> "TikTok"
                else -> "YouTube"
            }
            recordSocialPost(
                postUrl = socialUrl,
                title = "",
                author = null,
                platform = platform,
                headers = mapOf("Referer" to socialUrl)
            )
            val recorded = _detectedStreams.value.firstOrNull { normalizeUrl(it.url) == socialUrl }
            return Result.success(listOfNotNull(recorded))
        }
        return Result.success(emptyList())
    }

    override fun clearDetectedStreams(preserveYouTubeShorts: Boolean) {
        knownHlsVariantUrls.clear()
        _detectedStreams.update { current ->
            if (preserveYouTubeShorts) current.filter { it.isYouTubeShort } else emptyList()
        }
    }

    private fun inspectManifestResolutionsAsync(
        streamId: String,
        manifestUrl: String,
        headers: Map<String, String>,
        protocol: StreamProtocol
    ) {
        if (!inFlightManifestUrls.add(manifestUrl)) return
        inspectScope.launch {
            try {
                val result = manifestSemaphore.withPermit {
                    runCatching {
                        val reqBuilder = Request.Builder().url(manifestUrl)
                        headers.forEach { (k, v) ->
                            if (!isUnsafeManifestHeader(k)) {
                                reqBuilder.header(k, v)
                            }
                        }
                        manifestClient.newCall(reqBuilder.build()).execute().use { resp ->
                            check(resp.isSuccessful) { "Respuesta HTTP ${resp.code} al leer el manifiesto" }
                            val body = readBodyBounded(resp.body, 131_072)
                            if (protocol == StreamProtocol.HLS) {
                                val parsed = parseHlsManifest(body, manifestUrl).also { manifest ->
                                    rememberHlsVariants(manifest.variants)
                                }
                                val best = parsed.variants.bestVariant()
                                var (durationSec, estimatedBytes) = StreamManifestEstimator.estimateHlsMetadata(
                                    manifestBody = body,
                                    fallbackBandwidthBps = best?.bandwidth
                                )
                                if (durationSec == null && best != null) {
                                    val variantMeta = fetchHlsVariantMetadata(best.url, headers, best.bandwidth)
                                    durationSec = variantMeta.first
                                    estimatedBytes = variantMeta.second
                                }
                                parsed.copy(
                                    durationSeconds = durationSec,
                                    estimatedBytes = estimatedBytes
                                )
                            } else {
                                val (durationSec, estimatedBytes) = StreamManifestEstimator.estimateDashMetadata(body)
                                ManifestInfo(
                                    heights = extractManifestHeights(body, protocol),
                                    durationSeconds = durationSec,
                                    estimatedBytes = estimatedBytes
                                )
                            }
                        }
                    }
                }
                val manifest = result.getOrElse { error ->
                    DiagnosticLogger.record("MediaSniffer/Manifest", "No se pudo analizar $protocol", error)
                    return@launch
                }

            val heights = manifest.heights.distinct()
                .filter { it in 1..MAX_DOWNLOAD_HEIGHT }
                .sorted()
            val refererThumb = findCachedPageThumbnail(headers)
            val resolvedManifestThumb = manifest.manifestThumbnailUrl ?: refererThumb

            val isMetaAudio = protocol == StreamProtocol.HLS && isMetaPage(headers) && isAudioOnlyMetaHls(manifest)
            val isGenericHlsAudio = protocol == StreamProtocol.HLS &&
                !manifest.hasResolution &&
                !manifest.hasVideoCodec &&
                manifest.manifestThumbnailUrl == null &&
                (manifest.isAudioOnlyPlaylist || (manifest.hasAudioCodec && manifest.variants.isNotEmpty()))

            if (isMetaAudio || isGenericHlsAudio) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                isAudioOnly = true,
                                videoOptions = emptyList(),
                                thumbnailUrl = resolvedManifestThumb ?: item.thumbnailUrl,
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes
                            )
                        } else item
                    }
                }
            } else if (heights.isNotEmpty() || manifest.variants.isNotEmpty()) {
                val best = manifest.variants.bestVariant()
                val bestHeight = best?.height?.takeIf { it <= MAX_DOWNLOAD_HEIGHT }
                    ?: heights.maxOrNull()
                _detectedStreams.update { list ->
                    val variantUrls = manifest.variants.map { normalizeUrl(it.url) }.toSet()
                    list.mapNotNull { item ->
                        if (item.id != streamId && normalizeUrl(item.url) in variantUrls) {
                            return@mapNotNull null
                        }
                        if (item.id == streamId) {
                            item.copy(
                                availableHeights = heights,
                                resolutionHint = bestHeight?.let { "${it}p" } ?: item.resolutionHint,
                                preferredDownloadUrl = manifestUrl,
                                isAudioOnly = if (manifest.hasResolution || manifest.hasVideoCodec || resolvedManifestThumb != null) false else item.isAudioOnly,
                                thumbnailUrl = resolvedManifestThumb ?: item.thumbnailUrl,
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes,
                                videoOptions = listOf(
                                    MediaOptionFactory.bestVideoOption().copy(resolution = bestHeight?.let { "${it}p" } ?: "1080p")
                                )
                            )
                        } else {
                            item
                        }
                    }
                }
            } else if (protocol == StreamProtocol.HLS &&
                (manifest.hasResolution || manifest.hasVideoCodec || manifest.manifestThumbnailUrl != null)
            ) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                isAudioOnly = false,
                                thumbnailUrl = resolvedManifestThumb ?: item.thumbnailUrl,
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes,
                                videoOptions = item.videoOptions.ifEmpty {
                                    MediaOptionFactory.defaultVideoOptions()
                                }
                            )
                        } else item
                    }
                }
            } else if (protocol == StreamProtocol.HLS && isMetaPage(headers)) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                isAudioOnly = true,
                                videoOptions = emptyList(),
                                thumbnailUrl = resolvedManifestThumb ?: item.thumbnailUrl,
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes
                            )
                        } else item
                    }
                }
            } else if (manifest.durationSeconds != null || manifest.estimatedBytes != null || resolvedManifestThumb != null) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                thumbnailUrl = resolvedManifestThumb ?: item.thumbnailUrl,
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes
                            )
                        } else item
                    }
                }
            }
            } finally {
                inFlightManifestUrls.remove(manifestUrl)
            }
        }
    }

    private fun fetchHlsVariantMetadata(
        variantUrl: String,
        headers: Map<String, String>,
        bandwidthBps: Long?
    ): Pair<Long?, Long?> = runCatching {
        val reqBuilder = Request.Builder().url(variantUrl)
        headers.forEach { (k, v) ->
            if (!isUnsafeManifestHeader(k)) {
                reqBuilder.header(k, v)
            }
        }
        manifestClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null to null
            val body = readBodyBounded(resp.body, 131_072)
            StreamManifestEstimator.estimateHlsMetadata(body, bandwidthBps)
        }
    }.getOrDefault(null to null)

    internal fun extractManifestHeights(manifestBody: String, protocol: StreamProtocol): List<Int> {
        val heights = sortedSetOf<Int>()
        if (protocol == StreamProtocol.HLS) {
            HLS_RESOLUTION_REGEX
                .findAll(manifestBody)
                .forEach { match ->
                    val w = match.groupValues.getOrNull(1)?.toIntOrNull()
                    val h = match.groupValues.getOrNull(2)?.toIntOrNull()
                    val effective = if (w != null && h != null) minOf(w, h) else h
                    effective?.let(heights::add)
                }
        } else if (protocol == StreamProtocol.DASH) {
            var matchedRepresentation = false
            DASH_REPRESENTATION_REGEX.findAll(manifestBody).forEach { match ->
                val attrs = match.groupValues[1]
                val h = DASH_HEIGHT_ATTR_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return@forEach
                matchedRepresentation = true
                val w = DASH_WIDTH_ATTR_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val effective = if (w != null && w > 0) minOf(w, h) else h
                heights.add(effective)
            }
            if (!matchedRepresentation) {
                DASH_HEIGHT_ATTR_REGEX.findAll(manifestBody).forEach { match ->
                    match.groupValues.getOrNull(1)?.toIntOrNull()?.let(heights::add)
                }
            }
        }
        return heights.toList()
    }

    internal fun isAudioOnlyMetaHls(manifestBody: String): Boolean {
        val manifest = parseHlsManifest(manifestBody, "https://localhost/master.m3u8")
        return isAudioOnlyMetaHls(manifest)
    }

    private fun isAudioOnlyMetaHls(manifest: ManifestInfo): Boolean =
        !manifest.hasResolution && !manifest.hasVideoCodec

    private data class ManifestInfo(
        val heights: List<Int> = emptyList(),
        val variants: List<HlsVariant> = emptyList(),
        val hasResolution: Boolean = false,
        val hasVideoCodec: Boolean = false,
        val hasAudioCodec: Boolean = false,
        val isAudioOnlyPlaylist: Boolean = false,
        val manifestThumbnailUrl: String? = null,
        val durationSeconds: Long? = null,
        val estimatedBytes: Long? = null
    )

    internal fun extractHlsVariants(manifestBody: String, manifestUrl: String): List<HlsVariant> =
        parseHlsManifest(manifestBody, manifestUrl).variants

    internal fun registerHlsVariants(manifestBody: String, manifestUrl: String): List<HlsVariant> =
        extractHlsVariants(manifestBody, manifestUrl).also(::rememberHlsVariants)

    private fun rememberHlsVariants(variants: List<HlsVariant>) {
        variants.forEach { knownHlsVariantUrls.add(normalizeUrl(it.url)) }
        if (knownHlsVariantUrls.size > MAX_KNOWN_HLS_VARIANTS) {
            val overflow = knownHlsVariantUrls.size - MAX_KNOWN_HLS_VARIANTS
            val iterator = knownHlsVariantUrls.iterator()
            var removed = 0
            while (removed < overflow && iterator.hasNext()) {
                iterator.next()
                iterator.remove()
                removed++
            }
        }
    }

    internal fun selectBestHlsVariant(manifestBody: String, manifestUrl: String): HlsVariant? =
        extractHlsVariants(manifestBody, manifestUrl).bestVariant()

    private fun List<HlsVariant>.bestVariant(): HlsVariant? {
        val capped = filter { it.height == null || it.height <= MAX_DOWNLOAD_HEIGHT }
        return (capped.ifEmpty { this })
            .maxWithOrNull(compareBy<HlsVariant> { it.height ?: 0 }.thenBy { it.bandwidth ?: 0L })
    }

    internal fun analyzeHlsAudioOnlyAndThumbnail(manifestBody: String, manifestUrl: String): Pair<Boolean, String?> {
        val manifest = parseHlsManifest(manifestBody, manifestUrl)
        val isAudioOnly = !manifest.hasResolution &&
            !manifest.hasVideoCodec &&
            manifest.manifestThumbnailUrl == null &&
            (manifest.isAudioOnlyPlaylist || (manifest.hasAudioCodec && manifest.variants.isNotEmpty()))
        return isAudioOnly to manifest.manifestThumbnailUrl
    }

    private fun parseHlsManifest(manifestBody: String, manifestUrl: String): ManifestInfo {
        val variants = mutableListOf<HlsVariant>()
        val lines = manifestBody.lineSequence().map(String::trim).toList()
        val videoCodecs = listOf("avc", "hev", "hvc", "vp8", "vp9", "vp09", "av01")
        var manifestThumbUrl: String? = null

        lines.forEachIndexed { index, line ->
            if (manifestThumbUrl == null && (line.startsWith("#EXT-X-IMAGE-STREAM-INF", true) ||
                    line.startsWith("#EXT-X-MEDIA:TYPE=CLOSED-CAPTIONS", true) == false && line.contains("IMAGE", true))
            ) {
                val uriAttr = Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)
                val nextLine = uriAttr ?: lines.drop(index + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (!nextLine.isNullOrBlank()) {
                    val lowerNext = nextLine.lowercase()
                    if (lowerNext.endsWith(".jpg") || lowerNext.endsWith(".jpeg") ||
                        lowerNext.endsWith(".png") || lowerNext.endsWith(".webp") ||
                        line.startsWith("#EXT-X-IMAGE-STREAM-INF", true)
                    ) {
                        manifestThumbUrl = runCatching { URI(manifestUrl).resolve(nextLine).toString() }.getOrNull()
                    }
                }
            }

            val infoLine = EXT_X_STREAM_INF_REGEX.find(line)?.groupValues?.getOrNull(1) ?: return@forEachIndexed
            val attrs = HLS_ATTRIBUTE_REGEX.findAll(infoLine).associate {
                it.groupValues[1].uppercase() to it.groupValues[2].trim('"')
            }
            val resolution = attrs["RESOLUTION"]
            val dimensions = resolution?.split('x', 'X')?.mapNotNull(String::toIntOrNull)
            val width = dimensions?.getOrNull(0)
            val rawHeight = dimensions?.getOrNull(1)
            val height = if (width != null && rawHeight != null && width > 0 && rawHeight > 0) {
                minOf(width, rawHeight)
            } else {
                rawHeight
            }
            val codecs = attrs["CODECS"].orEmpty().split(',')
            val hasVideoCodec = codecs.any { codec ->
                videoCodecs.any { prefix -> codec.trim().startsWith(prefix, ignoreCase = true) }
            }
            val variantLine = lines.drop(index + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                ?: return@forEachIndexed
            val variantUrl = runCatching { URI(manifestUrl).resolve(variantLine).toString() }
                .getOrNull() ?: return@forEachIndexed
            variants += HlsVariant(
                url = variantUrl,
                bandwidth = attrs["BANDWIDTH"]?.toLongOrNull(),
                width = width,
                height = height,
                hasVideoCodec = hasVideoCodec
            )
        }

        val hasResolution = HLS_RESOLUTION_REGEX.containsMatchIn(manifestBody)
        val hasVideoCodec = variants.any { it.hasVideoCodec } ||
            HLS_CODEC_VIDEO_REGEX.containsMatchIn(manifestBody)
        val hasAudioCodec = HLS_CODEC_AUDIO_REGEX.containsMatchIn(manifestBody)
        val mediaSegments = lines.filter { it.isNotBlank() && !it.startsWith("#") }
        val isAudioOnlyPlaylist = variants.isEmpty() &&
            mediaSegments.isNotEmpty() &&
            mediaSegments.all { seg ->
                val cleanSeg = seg.substringBefore('?').lowercase()
                cleanSeg.endsWith(".aac") ||
                    cleanSeg.endsWith(".m4a") ||
                    cleanSeg.endsWith(".mp3") ||
                    cleanSeg.endsWith(".flac") ||
                    cleanSeg.endsWith(".wav") ||
                    cleanSeg.endsWith(".ogg") ||
                    cleanSeg.endsWith(".opus") ||
                    cleanSeg.endsWith(".oga") ||
                    cleanSeg.contains("/audio")
            }

        return ManifestInfo(
            heights = variants.mapNotNull { it.height }.distinct().sorted(),
            variants = variants,
            hasResolution = hasResolution,
            hasVideoCodec = hasVideoCodec,
            hasAudioCodec = hasAudioCodec,
            isAudioOnlyPlaylist = isAudioOnlyPlaylist,
            manifestThumbnailUrl = manifestThumbUrl
        )
    }

    private fun isAudioStream(url: String, protocol: StreamProtocol, mimeType: String?): Boolean =
        protocol in setOf(
            StreamProtocol.MP3,
            StreamProtocol.M4A,
            StreamProtocol.AAC,
            StreamProtocol.FLAC,
            StreamProtocol.WAV
        ) ||
            url.contains("/m78/", ignoreCase = true) ||
            mimeType?.startsWith("audio/", ignoreCase = true) == true

    private fun pairMetaTracks(streams: List<DetectedStream>): List<DetectedStream> {
        val metaTracks = streams.filter { it.isMetaSocial && metaPairKey(it.url) != null }
        val audioTracks = metaTracks.filter { it.isAudioOnly }
        if (audioTracks.isEmpty() || metaTracks.none { !it.isAudioOnly }) return streams

        val audioByKey = audioTracks.associateBy { metaPairKey(it.url) }
        return streams.map { stream ->
            if (!stream.isMetaSocial || stream.isAudioOnly) return@map stream
            val audio = audioByKey[metaPairKey(stream.url)] ?: return@map stream
            stream.copy(
                pairedAudioUrl = audio.url,
                videoOptions = stream.videoOptions.map { it.copy(requiresMuxing = true) }
            )
        }
    }

    private fun metaPairKey(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val path = uri.rawPath ?: return null
        val trackMarker = META_PAIR_MARKER_REGEX.find(path) ?: return null
        val mediaKeyPrefix = path.substring(0, trackMarker.range.first)
        return "${uri.host.orEmpty().lowercase()}$mediaKeyPrefix"
    }

    private fun stableId(value: String): String =
        UUID.nameUUIDFromBytes(value.toByteArray(Charsets.UTF_8)).toString()

    internal fun isFilteredSegment(url: String, mimeType: String?): Boolean {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        val mime = mimeType?.lowercase().orEmpty()

        if (cleanPath.endsWith(".ts") || cleanPath.endsWith(".m4s") || cleanPath.endsWith(".cmfv") ||
            cleanPath.endsWith(".cmfa") || mime.contains("mp2t")
        ) {
            return true
        }
        val fileName = cleanPath.substringAfterLast('/')
        if (segmentPathRegex.containsMatchIn(fileName) &&
            !cleanPath.endsWith(".m3u8") && !cleanPath.endsWith(".mpd")
        ) {
            return true
        }
        return false
    }

    private fun detectProtocol(url: String, mimeType: String?): StreamProtocol? {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        val query = url.substringAfter('?', "").lowercase()
        val mime = mimeType?.lowercase().orEmpty()

        return when {
            cleanPath.contains("/m86/") -> StreamProtocol.MP4
            cleanPath.contains("/m78/") -> StreamProtocol.AAC

            cleanPath.endsWith(".m3u8") || query.contains(".m3u8") ||
                mime.contains("mpegurl") || mime.contains("x-mpegurl") -> StreamProtocol.HLS

            cleanPath.endsWith(".mpd") || query.contains(".mpd") ||
                mime.contains("dash+xml") -> StreamProtocol.DASH

            cleanPath.endsWith(".mp4") || mime.contains("video/mp4") -> StreamProtocol.MP4
            cleanPath.endsWith(".webm") || mime.contains("video/webm") -> StreamProtocol.WEBM
            cleanPath.endsWith(".mkv") || mime.contains("x-matroska") -> StreamProtocol.MKV
            cleanPath.endsWith(".mp3") || mime.contains("audio/mpeg") ||
                mime.contains("audio/mp3") || mime.contains("audio/x-mp3") -> StreamProtocol.MP3
            cleanPath.endsWith(".m4a") || mime.contains("audio/mp4") || mime.contains("audio/x-m4a") -> StreamProtocol.M4A
            cleanPath.endsWith(".aac") || mime.contains("audio/aac") -> StreamProtocol.AAC
            cleanPath.endsWith(".flac") || mime.contains("audio/flac") || mime.contains("audio/x-flac") -> StreamProtocol.FLAC
            cleanPath.endsWith(".wav") || mime.contains("audio/wav") || mime.contains("audio/x-wav") ||
                mime.contains("audio/wave") || mime.contains("audio/vnd.wave") -> StreamProtocol.WAV
            cleanPath.endsWith(".jpg") || cleanPath.endsWith(".jpeg") ||
                cleanPath.endsWith(".png") || cleanPath.endsWith(".webp") ||
                cleanPath.endsWith(".avif") || mime.startsWith("image/") -> StreamProtocol.IMAGE
            else -> null
        }
    }

    private fun extensionFromUrl(url: String): String {
        val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
        return if (ext in setOf("jpg", "jpeg", "png", "webp", "avif")) ext else "jpg"
    }

    private fun parseImageDimensionsFromUrl(url: String): Pair<Int, Int>? {
        val dimMatch = IMAGE_URL_DIM_REGEX.find(url)
        if (dimMatch != null) {
            val w = dimMatch.groupValues.getOrNull(1)?.toIntOrNull()
            val h = dimMatch.groupValues.getOrNull(2)?.toIntOrNull()
            if (w != null && h != null && w >= 100 && h >= 100) return w to h
        }
        return null
    }

    private fun isNoiseImageAsset(url: String): Boolean {
        val lower = url.lowercase()
        return NOISE_IMAGE_MARKERS.any { lower.contains(it) } ||
            lower.substringBefore('?').endsWith(".svg") ||
            lower.substringBefore('?').endsWith(".ico")
    }

    private fun findCachedPageThumbnail(headers: Map<String, String>): String? {
        val ref = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value?.trim()?.substringBefore('#') ?: return null
        return pageThumbnailsByUrl[ref] ?: pageThumbnailsByUrl[ref.substringBefore('?')]
    }

    private fun isMetaPage(headers: Map<String, String>): Boolean {
        val referer = headers.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            ?.lowercase()
            .orEmpty()
        return referer.contains("instagram.com") ||
            referer.contains("facebook.com") ||
            referer.contains("fb.watch")
    }

    companion object {
        private const val MAX_DOWNLOAD_HEIGHT = 1080
        private const val MAX_DETECTED_STREAMS = 200
        private const val MAX_KNOWN_HLS_VARIANTS = 1000
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val INSTAGRAM_POST_PATH_REGEX = Regex("""/(reel|reels|p|tv)/[^/]+""")
        private val FACEBOOK_POST_PATH_REGEX = Regex("""/(reel|reels|videos|posts|watch|share/r|share/v|share)/[^/]+""")
        private val HLS_RESOLUTION_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)
        private val DASH_REPRESENTATION_REGEX = Regex("""<Representation\b([^>]*)>""", RegexOption.IGNORE_CASE)
        private val DASH_WIDTH_ATTR_REGEX = Regex("""\bwidth=["'](\d+)["']""", RegexOption.IGNORE_CASE)
        private val DASH_HEIGHT_ATTR_REGEX = Regex("""\bheight=["'](\d+)["']""", RegexOption.IGNORE_CASE)
        private val EXT_X_STREAM_INF_REGEX = Regex("""^#EXT-X-STREAM-INF:(.*)$""", RegexOption.IGNORE_CASE)
        private val HLS_ATTRIBUTE_REGEX = Regex("""(?:^|,)\s*([A-Z0-9-]+)=("[^"]*"|[^,]*)""", RegexOption.IGNORE_CASE)
        private val HLS_CODEC_VIDEO_REGEX = Regex("""CODECS=["'][^"']*(?:avc|hev|hvc|vp0?9|av01)[^"']*["']""", RegexOption.IGNORE_CASE)
        private val HLS_CODEC_AUDIO_REGEX = Regex("""CODECS=["'][^"']*(?:mp4a|opus|mp3|aac|ac-3|ec-3|vorbis|flac)[^"']*["']""", RegexOption.IGNORE_CASE)
        private val META_PAIR_MARKER_REGEX = Regex("""/m(?:86|78)/""", RegexOption.IGNORE_CASE)
        private val HEIGHT_P_REGEX = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)
        private val HEIGHT_DIM_REGEX = Regex("""\d{3,4}x(\d{3,4})""", RegexOption.IGNORE_CASE)
        private val IMAGE_URL_DIM_REGEX = Regex("""\b(\d{3,4})x(\d{3,4})\b""")
        private val NOISE_IMAGE_MARKERS = listOf(
            "favicon", "apple-touch-icon", "sprite", "emoji", "twemoji",
            "16x16", "24x24", "32x32", "48x48", "64x64", "96x96",
            "s150x150", "p50x50", "p40x40", "profile_pic", "/avatar",
            "doubleclick", "pixel.gif", "blank.gif", "spacer.gif", "1x1."
        )
        private val TRACKING_AND_RANGE_PARAMETERS = setOf(
            "range", "bytestart", "byteend", "fbclid", "igsh", "igshid", "feature", "si",
            "fqnt", "mibextid", "rdid", "share_url", "ref_src", "__tn__"
        )

        private fun readBodyBounded(body: okhttp3.ResponseBody?, maxChars: Int): String {
            if (body == null || maxChars <= 0) return ""
            return body.charStream().buffered().use { reader ->
                val sb = StringBuilder(minOf(maxChars, 16_384))
                val buffer = CharArray(4096)
                var remaining = maxChars
                while (remaining > 0) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, remaining))
                    if (read == -1) break
                    sb.append(buffer, 0, read)
                    remaining -= read
                }
                sb.toString()
            }
        }

        private fun isUnsafeManifestHeader(name: String): Boolean {
            val lower = name.lowercase()
            return lower == "accept" || lower == "range" || lower == "host" ||
                lower == "content-length" || lower == "connection" || lower == "accept-encoding" ||
                lower == "transfer-encoding" || lower == "priority" ||
                lower.startsWith("if-") || lower.startsWith("sec-")
        }

        fun filterStreams(
            streams: List<DetectedStream>,
            config: SnifferFilterConfig
        ): List<DetectedStream> = streams.filter { stream ->
            val matchesType = when (config.mediaType) {
                SnifferMediaTypeFilter.ALL -> true
                SnifferMediaTypeFilter.VIDEO_ONLY -> !stream.isAudioOnly && !stream.isImage
                SnifferMediaTypeFilter.AUDIO_ONLY -> stream.isAudioOnly
                SnifferMediaTypeFilter.IMAGES_ONLY -> stream.isImage
            }
            if (!matchesType) return@filter false

            if (stream.isAudioOnly && config.audioFormat != SnifferAudioFormatFilter.ALL) {
                val cleanPath = stream.url.substringBefore('?').substringBefore('#').lowercase()
                val mime = stream.mimeType?.lowercase().orEmpty()
                val matchesAudioFormat = when (config.audioFormat) {
                    SnifferAudioFormatFilter.ALL -> true
                    SnifferAudioFormatFilter.MP3 ->
                        stream.protocol == StreamProtocol.MP3 || cleanPath.endsWith(".mp3") ||
                            mime.contains("audio/mpeg") || mime.contains("audio/mp3") ||
                            mime.contains("audio/x-mp3")
                    SnifferAudioFormatFilter.FLAC ->
                        stream.protocol == StreamProtocol.FLAC || cleanPath.endsWith(".flac") ||
                            mime.contains("audio/flac") || mime.contains("audio/x-flac")
                    SnifferAudioFormatFilter.WAV ->
                        stream.protocol == StreamProtocol.WAV || cleanPath.endsWith(".wav") ||
                            mime.contains("audio/wav") || mime.contains("audio/x-wav") ||
                            mime.contains("audio/wave") || mime.contains("audio/vnd.wave")
                }
                if (!matchesAudioFormat) return@filter false
            }

            if (config.hideAudioOnlyHls &&
                config.mediaType != SnifferMediaTypeFilter.AUDIO_ONLY &&
                stream.protocol == StreamProtocol.HLS &&
                stream.isAudioOnly
            ) {
                return@filter false
            }

            if (config.minDuration.minSeconds > 0L && !stream.isImage) {
                val dur = stream.durationSeconds
                if (dur != null && dur > 0L && dur < config.minDuration.minSeconds) {
                    return@filter false
                }
            }

            val minHeight = config.minQuality.minHeight ?: return@filter true
            if (stream.isAudioOnly) return@filter config.mediaType == SnifferMediaTypeFilter.AUDIO_ONLY

            if (stream.isImage) {
                val imgMinDim = if (stream.imageWidth != null && stream.imageHeight != null &&
                    stream.imageWidth > 0 && stream.imageHeight > 0
                ) {
                    minOf(stream.imageWidth, stream.imageHeight)
                } else {
                    stream.availableHeights.maxOrNull() ?: parseHeightFromText(stream.resolutionHint)
                }
                return@filter imgMinDim != null && imgMinDim >= minHeight
            }

            val maxDetectedHeight = stream.availableHeights.maxOrNull()
                ?: parseHeightFromText(stream.resolutionHint)
            // Keep if height meets threshold or is unknown (raw MP4 without tag); drop lower qualities
            maxDetectedHeight == null || maxDetectedHeight >= minHeight
        }.sortedWith(
            compareByDescending<DetectedStream> { stream ->
                val height = stream.availableHeights.maxOrNull()
                    ?: parseHeightFromText(stream.resolutionHint)
                    ?: 0
                when {
                    stream.isMetaSocial && stream.protocol in setOf(StreamProtocol.HLS, StreamProtocol.DASH) &&
                        height >= 720 -> 3
                    stream.isMetaSocial && stream.protocol in setOf(StreamProtocol.HLS, StreamProtocol.DASH) -> 2
                    stream.isMetaSocial -> 1
                    else -> 0
                }
            }.thenByDescending {
                it.availableHeights.maxOrNull() ?: parseHeightFromText(it.resolutionHint) ?: 0
            }.thenByDescending {
                it.protocol == StreamProtocol.HLS || it.protocol == StreamProtocol.DASH
            }
        )

        private fun parseHeightFromText(text: String?): Int? {
            if (text.isNullOrBlank()) return null
            val pMatch = HEIGHT_P_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (pMatch != null) return pMatch
            return HEIGHT_DIM_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
    }
}
