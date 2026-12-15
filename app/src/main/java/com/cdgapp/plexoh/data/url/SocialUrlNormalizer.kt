package com.cdgapp.plexoh.data.url

import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

object SocialUrlNormalizer {

    private val TRACKING_QUERY_PARAMS = setOf(
        "fqnt", "mibextid", "rdid", "share_url", "ref", "ref_src",
        "s", "app", "si", "fbclid", "igsh", "igshid", "feature",
        "__tn__", "range", "bytestart", "byteend", "utm_source",
        "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "cnvx", "pp", "ab_channel", "is_from_webapp", "sender_device"
    )

    private val DEDUP_STRIP_PARAMS = TRACKING_QUERY_PARAMS + setOf("t", "time_continue", "start")

    private val URL_EXTRACT_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val YOUTUBE_PATH_ID_REGEX = Regex("""^/(?:shorts|live|embed|v)/([^/?#]+)""", RegexOption.IGNORE_CASE)
    private val INSTAGRAM_POST_REGEX = Regex("""^/(?:reel|reels|p|tv)/([^/?#]+)""", RegexOption.IGNORE_CASE)
    private val INSTAGRAM_SHARE_REGEX = Regex("""^/share/[^/?#]+""", RegexOption.IGNORE_CASE)
    private val INSTAGRAM_CANONICAL_POST_REGEX = Regex("""^/(?:reel|p)/[^/?#]+/?$""", RegexOption.IGNORE_CASE)
    private val INSTAGRAM_STORY_REGEX = Regex("""^/stories/[^/?#]+/(\d+)""", RegexOption.IGNORE_CASE)
    private val TIKTOK_VIDEO_REGEX = Regex("""/(?:@[^/?#]+/)?video/(\d+)""", RegexOption.IGNORE_CASE)
    private val TIKTOK_SHORT_PATH_REGEX = Regex("""^/t/([^/?#]+)""", RegexOption.IGNORE_CASE)
    private val FACEBOOK_MEDIA_PATH_REGEX = Regex("""/(?:reel|reels|videos)/(?:[^/?#]+/)?(\d+)""", RegexOption.IGNORE_CASE)
    private val FACEBOOK_NAMED_REEL_REGEX = Regex("""^/(?:reel|reels)/([^/?#]+)""", RegexOption.IGNORE_CASE)
    private val FACEBOOK_SHARE_REGEX = Regex("""^/share/(r|v|p)/([^/?#]+)""", RegexOption.IGNORE_CASE)

    fun normalize(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() ||
            trimmed.startsWith("ytsearch", ignoreCase = true) ||
            trimmed.startsWith("ytmsearch", ignoreCase = true)
        ) {
            return trimmed
        }
        val withoutFragment = trimmed.substringBefore('#')
        val unwrapped = canonicalizeSocialHost(unwrapFacebookRedirect(withoutFragment))
        val queryIdx = unwrapped.indexOf('?')
        if (queryIdx < 0) return unwrapped.trimEnd('/')
        val base = unwrapped.substring(0, queryIdx)
        val retained = unwrapped.substring(queryIdx + 1)
            .split('&')
            .filter { it.isNotBlank() }
            .filter { param ->
                val key = param.substringBefore('=').lowercase()
                key !in TRACKING_QUERY_PARAMS &&
                    !key.startsWith("utm_") &&
                    !key.startsWith("__cft__")
            }
        return if (retained.isEmpty()) base else "$base?${retained.joinToString("&")}"
    }

    fun normalizeForDeduplication(rawUrl: String): String {
        val normalized = normalize(rawUrl)
        val queryIdx = normalized.indexOf('?')
        if (queryIdx < 0) return normalized
        val base = normalized.substring(0, queryIdx)
        val retained = normalized.substring(queryIdx + 1)
            .split('&')
            .filter { it.isNotBlank() }
            .filter { param ->
                val key = param.substringBefore('=').lowercase(Locale.US)
                key !in DEDUP_STRIP_PARAMS
            }
        return if (retained.isEmpty()) base else "$base?${retained.joinToString("&")}"
    }

    fun extractCanonicalMediaKey(rawUrl: String): String? {
        val normalized = normalizeForDeduplication(rawUrl)
        if (normalized.isBlank() ||
            normalized.startsWith("ytsearch", ignoreCase = true) ||
            normalized.startsWith("ytmsearch", ignoreCase = true)
        ) {
            return null
        }
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return null
        val path = uri.path.orEmpty().trimEnd('/')
        val queryMap = parseQueryParams(uri.rawQuery)

        return when {
            host == "youtu.be" -> {
                val id = path.trim('/').substringBefore('/')
                id.takeIf { it.isNotBlank() }?.let { "yt:$it" }
            }
            host == "youtube.com" || host.endsWith(".youtube.com") -> {
                when {
                    path.equals("/watch", ignoreCase = true) -> {
                        queryMap["v"]?.takeIf { it.isNotBlank() }?.let { "yt:$it" }
                    }
                    else -> {
                        YOUTUBE_PATH_ID_REGEX.find(path)?.groupValues?.getOrNull(1)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { "yt:$it" }
                    }
                }
            }
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" -> {
                when {
                    host == "instagr.am" -> path.trim('/').takeIf { it.isNotBlank() }?.let { "ig:$it" }
                    else -> {
                        INSTAGRAM_POST_REGEX.find(path)?.groupValues?.getOrNull(1)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { "ig:$it" }
                            ?: INSTAGRAM_STORY_REGEX.find(path)?.groupValues?.getOrNull(1)
                                ?.takeIf { it.isNotBlank() }
                                ?.let { "ig:story:$it" }
                    }
                }
            }
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> {
                TIKTOK_VIDEO_REGEX.find(path)?.groupValues?.getOrNull(1)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "tt:$it" }
                    ?: TIKTOK_SHORT_PATH_REGEX.find(path)?.groupValues?.getOrNull(1)
                        ?.takeIf { it.isNotBlank() }
                        ?.let { "tt:short:$it" }
                    ?: if ((host == "vm.tiktok.com" || host == "vt.tiktok.com") && path.trim('/').isNotBlank()) {
                        "tt:short:${path.trim('/').substringBefore('/')}"
                    } else {
                        null
                    }
            }
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.com" -> {
                when {
                    host == "fb.watch" -> {
                        path.trim('/').substringBefore('/').takeIf { it.isNotBlank() }?.let { "fb:watch:$it" }
                    }
                    path.equals("/watch", ignoreCase = true) || path.equals("/video.php", ignoreCase = true) -> {
                        queryMap["v"]?.takeIf { it.isNotBlank() }?.let { "fb:$it" }
                    }
                    path.equals("/story.php", ignoreCase = true) -> {
                        queryMap["story_fbid"]?.takeIf { it.isNotBlank() }?.let { "fb:$it" }
                    }
                    path.equals("/photo", ignoreCase = true) || path.equals("/photo.php", ignoreCase = true) -> {
                        queryMap["fbid"]?.takeIf { it.isNotBlank() }?.let { "fb:photo:$it" }
                            ?: queryMap["v"]?.takeIf { it.isNotBlank() }?.let { "fb:$it" }
                    }
                    else -> {
                        FACEBOOK_SHARE_REGEX.find(path)?.let { match ->
                            "fb:share:${match.groupValues[1].lowercase(Locale.US)}:${match.groupValues[2]}"
                        } ?: FACEBOOK_MEDIA_PATH_REGEX.find(path)?.groupValues?.getOrNull(1)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { "fb:$it" }
                            ?: FACEBOOK_NAMED_REEL_REGEX.find(path)?.groupValues?.getOrNull(1)
                                ?.takeIf { it.isNotBlank() }
                                ?.let { "fb:$it" }
                    }
                }
            }
            else -> null
        }
    }

    fun isShortShareRedirectCandidate(rawUrl: String): Boolean {
        val normalized = normalize(rawUrl)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return false
        val path = uri.path.orEmpty().lowercase(Locale.US)
        return when {
            host == "fb.watch" -> true
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.com" ->
                FACEBOOK_SHARE_REGEX.containsMatchIn(path)
            isInstagramShareRedirectCandidate(normalized) -> true
            host == "vm.tiktok.com" || host == "vt.tiktok.com" -> true
            host == "tiktok.com" || host.endsWith(".tiktok.com") ->
                TIKTOK_SHORT_PATH_REGEX.containsMatchIn(path)
            else -> false
        }
    }

    private fun isInstagramShareRedirectCandidate(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return false
        return (host == "instagram.com" || host.endsWith(".instagram.com")) &&
            INSTAGRAM_SHARE_REGEX.containsMatchIn(uri.path.orEmpty().lowercase(Locale.US))
    }

    suspend fun resolveShortShareUrl(
        rawUrl: String,
        okHttpClient: OkHttpClient
    ): String {
        val normalized = normalize(rawUrl)
        if (!isShortShareRedirectCandidate(normalized)) return normalized
        return withContext(Dispatchers.IO) {
            try {
                val client = okHttpClient.newBuilder()
                    .connectTimeout(2_500L, TimeUnit.MILLISECONDS)
                    .readTimeout(2_500L, TimeUnit.MILLISECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()
                if (isInstagramShareRedirectCandidate(normalized)) {
                    val getReq = Request.Builder()
                        .url(normalized)
                        .get()
                        .header("User-Agent", REDIRECT_PROBE_USER_AGENT)
                        .build()
                    val finalUrl = client.newCall(getReq).execute().use { resp ->
                        if (resp.isSuccessful) normalize(resp.request.url.toString()) else null
                    }
                    return@withContext finalUrl?.takeIf(::isCanonicalInstagramPostUrl) ?: normalized
                }
                val headReq = Request.Builder()
                    .url(normalized)
                    .head()
                    .header("User-Agent", REDIRECT_PROBE_USER_AGENT)
                    .build()
                val headFinal = client.newCall(headReq).execute().use { resp ->
                    resp.request.url.toString()
                }
                val normalizedHead = normalize(headFinal)
                if (!isShortShareRedirectCandidate(normalizedHead) && !isLoginWallRedirect(normalizedHead)) {
                    return@withContext normalizedHead
                }
                val getReq = Request.Builder()
                    .url(normalized)
                    .get()
                    .header("User-Agent", REDIRECT_PROBE_USER_AGENT)
                    .header("Range", "bytes=0-1023")
                    .build()
                val getFinal = client.newCall(getReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.request.url.toString() else normalized
                }
                val normalizedGet = normalize(getFinal)
                if (!isLoginWallRedirect(normalizedGet)) normalizedGet else normalized
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                normalized
            }
        }
    }

    private fun isLoginWallRedirect(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("/login") ||
            lower.contains("/checkpoint") ||
            lower.contains("/accounts/login")
    }

    private fun isCanonicalInstagramPostUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return false
        return (host == "instagram.com" || host.endsWith(".instagram.com")) &&
            INSTAGRAM_CANONICAL_POST_REGEX.matches(uri.path.orEmpty())
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        rawQuery.split('&').forEach { part ->
            if (part.isBlank()) return@forEach
            val idx = part.indexOf('=')
            if (idx > 0) {
                val key = part.substring(0, idx).lowercase(Locale.US)
                val value = runCatching {
                    URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                }.getOrDefault(part.substring(idx + 1))
                if (value.isNotBlank()) {
                    result[key] = value
                }
            }
        }
        return result
    }

    internal fun canonicalizeSocialHost(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val host = uri.host?.lowercase() ?: return url
        val replacementHost = when (host) {
            "m.facebook.com", "mbasic.facebook.com", "touch.facebook.com", "web.facebook.com" -> "www.facebook.com"
            "m.instagram.com" -> "www.instagram.com"
            "m.youtube.com" -> "www.youtube.com"
            else -> return url
        }
        return runCatching {
            URI(
                uri.scheme,
                uri.rawUserInfo,
                replacementHost,
                uri.port,
                uri.rawPath,
                uri.rawQuery,
                uri.rawFragment
            ).toASCIIString()
        }.getOrDefault(url)
    }

    fun extractAllHttpUrls(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        return URL_EXTRACT_REGEX.findAll(rawText)
            .map { match ->
                match.value.trimEnd('.', ',', ';', ':', '!', ')', ']', '}')
            }
            .map(::normalize)
            .filter { url ->
                val uri = runCatching { URI(url) }.getOrNull()
                (uri?.scheme.equals("http", ignoreCase = true) ||
                    uri?.scheme.equals("https", ignoreCase = true)) &&
                    !uri?.host.isNullOrBlank()
            }
            .filter { getNonDownloadableReason(it) == null }
            .distinctBy { extractCanonicalMediaKey(it) ?: normalizeForDeduplication(it) }
            .toList()
    }

    fun getNonDownloadableReason(url: String): String? {
        val normalized = normalize(url)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return "Enlace inválido"
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return "Enlace inválido"
        val path = uri.path.orEmpty().trimEnd('/').lowercase()

        if (host == "github.com" && path.startsWith("/yt-dlp/yt-dlp")) {
            return "Enlace interno de diagnóstico de yt-dlp ignorado; pega el enlace del video."
        }

        return when {
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" -> {
                val isStoryItem = Regex("""/stories/[^/]+/\d+""").containsMatchIn(path)
                when {
                    path.startsWith("/share/") -> null
                    path.startsWith("/accounts/") ||
                        path.startsWith("/direct") ||
                        path.startsWith("/challenge") ||
                        path.startsWith("/checkpoint") ->
                        "Los enlaces de inicio de sesión o mensajes de Instagram no son descargables; inicia sesión desde el Navegador de Plexoh."
                    !isSupportedSocialPostUrl(normalized) && !isStoryItem ->
                        "Los perfiles, inicio o secciones de Instagram no son descargables directamente; comparte o copia el enlace de un Reel o publicación específica."
                    else -> null
                }
            }
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.com" -> {
                when {
                    path.isBlank() ||
                        path == "/login" ||
                        path.startsWith("/login/") ||
                        path.startsWith("/checkpoint") ||
                        path.startsWith("/recover") ->
                        "Los enlaces de inicio de sesión o portada de Facebook no son descargables; abre el video o reel específico."
                    else -> null
                }
            }
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> {
                when {
                    path.isBlank() || path == "/login" || path == "/explore" || path == "/foryou" || path == "/following" ->
                        "Pega el enlace específico de un video de TikTok para descargarlo."
                    else -> null
                }
            }
            host == "youtube.com" || host.endsWith(".youtube.com") -> {
                when {
                    path.isBlank() || path.startsWith("/accounts") || path.startsWith("/feed") ->
                        "Pega el enlace de un video, Short o playlist de YouTube."
                    else -> null
                }
            }
            else -> null
        }
    }

    fun detectPlatform(url: String): String {
        val host = runCatching { URI(normalize(url)).host?.lowercase()?.removePrefix("www.") }
            .getOrNull()
            .orEmpty()
        return when {
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" -> "INSTAGRAM"
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.com" -> "FACEBOOK"
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" -> "YOUTUBE"
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> "TIKTOK"
            else -> "WEB"
        }
    }

    fun isSupportedSocialPostUrl(url: String): Boolean {
        val normalized = normalize(url)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        val path = uri.path.orEmpty().trimEnd('/').lowercase()
        val query = uri.rawQuery.orEmpty().split('&')
        fun hasQuery(name: String): Boolean = query.any {
            it.startsWith("$name=", ignoreCase = true) && it.substringAfter('=').isNotBlank()
        }

        return when {
            host == "youtube.com" || host.endsWith(".youtube.com") ->
                (path == "/watch" && hasQuery("v")) ||
                    Regex("""/(shorts|live|embed)/[^/]+""").containsMatchIn(path)
            host == "youtu.be" -> path.trim('/').isNotBlank()
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" ->
                (host == "instagr.am" && path.trim('/').isNotBlank()) ||
                    INSTAGRAM_SHARE_REGEX.containsMatchIn(path) ||
                    Regex("""/(reel|reels|p|tv)/[^/]+""").containsMatchIn(path) ||
                    Regex("""/stories/[^/]+/\d+""").containsMatchIn(path)
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" ->
                (host == "fb.watch" && path.trim('/').isNotBlank()) ||
                    Regex("""/(reel|reels|videos|posts|watch|photo|photos|media|share/r|share/v|share/p|share)/[^/]+""").containsMatchIn(path) ||
                    (path == "/watch" && hasQuery("v")) ||
                    (path == "/story.php" && hasQuery("story_fbid")) ||
                    (path == "/video.php" && hasQuery("v")) ||
                    ((path == "/photo" || path == "/photo.php") && (hasQuery("fbid") || hasQuery("v") || hasQuery("set")))
            host == "tiktok.com" || host.endsWith(".tiktok.com") ->
                Regex("""/(video/[^/]+|@[^/]+/video/\d+|t/[^/]+)""").containsMatchIn(path)
            else -> false
        }
    }

    fun isExpandableYouTubeCollectionUrl(url: String): Boolean {
        val normalized = normalize(url)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        if (host != "youtube.com" && !host.endsWith(".youtube.com") && host != "music.youtube.com") {
            return false
        }
        val path = uri.path.orEmpty().trimEnd('/').lowercase()
        val queryParams = uri.rawQuery.orEmpty().split('&')
        val hasList = queryParams.any {
            it.startsWith("list=", ignoreCase = true) && it.substringAfter('=').isNotBlank()
        }
        return path == "/playlist" ||
            (path == "/watch" && hasList) ||
            path.startsWith("/@") ||
            path.startsWith("/channel/") ||
            path.startsWith("/c/") ||
            path.startsWith("/user/")
    }

    fun unwrapFacebookRedirect(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return url
        if ((host == "l.facebook.com" || host == "lm.facebook.com") &&
            uri.path?.equals("/l.php", ignoreCase = true) == true
        ) {
            val target = uri.rawQuery.orEmpty().split('&')
                .firstOrNull { it.startsWith("u=") }
                ?.substringAfter('=')
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            if (!target.isNullOrBlank()) return target
        }
        return url
    }

    private const val REDIRECT_PROBE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
}
