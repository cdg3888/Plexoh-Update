package com.cdgapp.plexoh.data.engines

import com.cdgapp.plexoh.data.cookies.PlexohCookieManager
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.ytdlp.YtDlpDownloadPolicy
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class SocialImagePostResult(
    val sourceUrl: String,
    val title: String,
    val author: String,
    val imageUrls: List<String>,
    val platform: String
)

data class SocialImageDownloadResult(
    val primaryFile: File,
    val totalImages: Int,
    val totalBytes: Long
)

@Singleton
class SocialImageExtractor @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val cookieManager: PlexohCookieManager
) {
    fun isFacebookUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("facebook.com") || lower.contains("fb.watch") || lower.contains("fb.com")
    }

    fun isLikelyFacebookPhotoUrl(url: String): Boolean {
        val uri = runCatching { URI(SocialUrlNormalizer.normalize(url)) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return false
        val path = uri.path.orEmpty().lowercase(Locale.US)
        val query = uri.rawQuery.orEmpty().lowercase(Locale.US)
        if ((host.contains("fbcdn.net") || host.startsWith("scontent")) &&
            (path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp"))
        ) {
            return true
        }
        if (host != "facebook.com" && !host.endsWith(".facebook.com") && host != "fb.com") return false
        return path.contains("/photo") ||
            path.contains("/photos/") ||
            path.contains("/media/set") ||
            (path == "/photo.php" && (query.contains("fbid=") || query.contains("set=")))
    }

    suspend fun extractImages(
        url: String,
        requestHeaders: Map<String, String> = emptyMap()
    ): SocialImagePostResult? = withContext(Dispatchers.IO) {
        val normalized = SocialUrlNormalizer.normalize(url)
        val isInstagram = YtDlpDownloadPolicy.isInstagramUrl(normalized)
        val isFacebook = isFacebookUrl(normalized)
        if (!isInstagram && !isFacebook) return@withContext null

        val cookieHeader = requestHeaders.entries
            .firstOrNull { it.key.equals("Cookie", ignoreCase = true) && it.value.isNotBlank() }
            ?.value
            ?: cookieManager.getCombinedCookieHeader(normalized)

        val userAgent = requestHeaders.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) && it.value.isNotBlank() }
            ?.value
            ?: DESKTOP_USER_AGENT

        val discovered = linkedSetOf<String>()
        var title = ""
        var author = if (isInstagram) "Instagram" else "Facebook"
        var lastNetworkError: Throwable? = null
        var anyPageFetched = false

        val candidatePages = buildCandidatePages(normalized, isInstagram, isFacebook)
        for (pageUrl in candidatePages) {
            val html = try {
                fetchText(
                    url = pageUrl,
                    userAgent = userAgent,
                    cookieHeader = cookieHeader,
                    referer = if (isInstagram) "https://www.instagram.com/" else "https://www.facebook.com/"
                )
            } catch (netErr: IOException) {
                lastNetworkError = netErr
                null
            } ?: continue
            anyPageFetched = true

            if (isInstagram && pageUrl.contains("__a=1")) {
                parseInstagramJson(html, discovered)?.let { (parsedTitle, parsedAuthor) ->
                    if (title.isBlank() && !parsedTitle.isNullOrBlank()) title = parsedTitle
                    if (!parsedAuthor.isNullOrBlank()) author = parsedAuthor
                }
            }

            if (title.isBlank()) {
                title = extractMetaContent(html, "og:title")
                    ?: extractMetaContent(html, "twitter:title")
                    ?: extractHtmlTitle(html)
                    ?: ""
            }
            if (author == "Instagram" || author == "Facebook") {
                extractMetaContent(html, "og:site_name")?.takeIf { it.isNotBlank() }?.let { author = it }
            }

            if (isInstagram) {
                extractInstagramImagesFromHtml(html, discovered)
            } else {
                extractFacebookImagesFromHtml(html, discovered)
            }

            if (discovered.isNotEmpty() && !pageUrl.contains("/embed")) {
                break
            }
        }

        val cleaned = discovered
            .map { unescapeMediaUrl(it) }
            .filter { isAcceptableHighResImage(it, isInstagram) }
            .distinctBy { canonicalImageKey(it) }

        if (cleaned.isEmpty()) {
            if (!anyPageFetched && lastNetworkError != null) {
                val netMsg = lastNetworkError.message.orEmpty()
                throw IllegalStateException(
                    "Error de conexión (sin internet o DNS no disponible). Verifica tu red e inténtalo de nuevo.${if (netMsg.isNotBlank()) " ($netMsg)" else ""}",
                    lastNetworkError
                )
            }
            DiagnosticLogger.record("SocialImageExtractor", "No se encontraron imágenes para $normalized")
            return@withContext null
        }

        val cleanTitle = cleanPostTitle(title, isInstagram, cleaned.size)
        SocialImagePostResult(
            sourceUrl = normalized,
            title = cleanTitle,
            author = author,
            imageUrls = cleaned,
            platform = if (isInstagram) "INSTAGRAM" else "FACEBOOK"
        )
    }

    suspend fun extractAndDownload(
        url: String,
        requestHeaders: Map<String, String>,
        outputDir: File,
        downloadId: String,
        requestedTitle: String,
        onProgress: suspend (downloaded: Long, total: Long) -> Unit
    ): SocialImageDownloadResult = withContext(Dispatchers.IO) {
        val normalized = SocialUrlNormalizer.normalize(url)
        val isDirectImage = isDirectImageAssetUrl(normalized)
        val post = if (isDirectImage) {
            SocialImagePostResult(
                sourceUrl = normalized,
                title = requestedTitle.ifBlank { "Imagen_HD" },
                author = "Web",
                imageUrls = listOf(normalized),
                platform = "WEB"
            )
        } else {
            extractImages(url, requestHeaders)
                ?: if (normalized.startsWith("http://", true) || normalized.startsWith("https://", true)) {
                    SocialImagePostResult(
                        sourceUrl = normalized,
                        title = requestedTitle.ifBlank { "Imagen_HD" },
                        author = "Web",
                        imageUrls = listOf(normalized),
                        platform = "WEB"
                    )
                } else {
                    error("No se encontraron imágenes ni video descargables en este enlace.")
                }
        }

        val baseTitle = YtDlpDownloadPolicy.sanitizeTitle(
            requestedTitle.takeIf {
                it.isNotBlank() &&
                    !it.startsWith("http", true) &&
                    !it.startsWith("MiLote", true) &&
                    !it.startsWith("Cola_Captura", true)
            } ?: post.title
        )

        val cookieHeader = requestHeaders.entries
            .firstOrNull { it.key.equals("Cookie", ignoreCase = true) && it.value.isNotBlank() }
            ?.value
            ?: cookieManager.getCombinedCookieHeader(url)

        val referer = requestHeaders.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) && it.value.isNotBlank() }
            ?.value
            ?: if (YtDlpDownloadPolicy.isInstagramUrl(url)) {
                "https://www.instagram.com/"
            } else if (isFacebookUrl(url)) {
                "https://www.facebook.com/"
            } else {
                normalized
            }

        val userAgent = requestHeaders.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) && it.value.isNotBlank() }
            ?.value
            ?: DESKTOP_USER_AGENT

        var totalBytes = 0L
        var primaryFile: File? = null
        val carouselDir = if (post.imageUrls.size > 1) {
            File(outputDir, ".carousel_$downloadId").apply { mkdirs() }
        } else {
            null
        }

        val totalImages = post.imageUrls.size
        post.imageUrls.forEachIndexed { index, imgUrl ->
            val targetFile = if (index == 0) {
                val suffix = if (totalImages > 1) "_01" else ""
                File(outputDir, "$baseTitle$suffix [${downloadId.take(8)}].jpg")
            } else {
                val num = String.format(Locale.US, "%02d", index + 1)
                File(carouselDir ?: outputDir, "${baseTitle}_$num [${downloadId.take(8)}].jpg")
            }
            val actualFile = downloadBinaryImage(imgUrl, targetFile, cookieHeader, referer, userAgent)
            val len = actualFile.length()
            totalBytes += len
            if (index == 0) {
                primaryFile = actualFile
            }
            onProgress(index + 1L, totalImages.toLong())
        }

        val primary = primaryFile ?: error("No se pudo guardar la imagen descargada.")
        SocialImageDownloadResult(
            primaryFile = primary,
            totalImages = totalImages,
            totalBytes = totalBytes
        )
    }

    private fun buildCandidatePages(url: String, isInstagram: Boolean, isFacebook: Boolean): List<String> {
        val pages = linkedSetOf<String>()
        if (isInstagram) {
            val shortcodeMatch = Regex("""instagram\.com/(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
                .find(url)
            val shortcode = shortcodeMatch?.groupValues?.getOrNull(1)
            if (!shortcode.isNullOrBlank()) {
                pages.add("https://www.instagram.com/p/$shortcode/?__a=1&__d=dis")
                pages.add("https://www.instagram.com/p/$shortcode/")
                pages.add("https://www.instagram.com/p/$shortcode/embed/captioned/")
            } else {
                pages.add(url)
            }
        } else if (isFacebook) {
            pages.add(url)
            val mobile = url
                .replace("://www.facebook.com", "://m.facebook.com", ignoreCase = true)
                .replace("://facebook.com", "://m.facebook.com", ignoreCase = true)
            if (mobile != url) pages.add(mobile)
            val mbasic = url
                .replace("://www.facebook.com", "://mbasic.facebook.com", ignoreCase = true)
                .replace("://facebook.com", "://mbasic.facebook.com", ignoreCase = true)
                .replace("://m.facebook.com", "://mbasic.facebook.com", ignoreCase = true)
            if (mbasic != url) pages.add(mbasic)
        }
        return pages.toList()
    }

    private fun parseInstagramJson(raw: String, out: MutableSet<String>): Pair<String?, String?>? {
        if (!raw.trimStart().startsWith("{")) return null
        return runCatching {
            val root = JSONObject(raw)
            val items = root.optJSONArray("items")
            if (items != null && items.length() > 0) {
                val item = items.optJSONObject(0) ?: return@runCatching null
                extractFromIgItemJson(item, out)
                val caption = item.optJSONObject("caption")?.optString("text")?.takeIf { it.isNotBlank() && it != "null" }
                val user = item.optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() && it != "null" }
                return@runCatching caption to user
            }
            val graphqlMedia = root.optJSONObject("graphql")?.optJSONObject("shortcode_media")
            if (graphqlMedia != null) {
                extractFromGraphqlMedia(graphqlMedia, out)
                val caption = graphqlMedia.optJSONObject("edge_media_to_caption")
                    ?.optJSONArray("edges")
                    ?.optJSONObject(0)
                    ?.optJSONObject("node")
                    ?.optString("text")
                val user = graphqlMedia.optJSONObject("owner")?.optString("username")
                return@runCatching caption to user
            }
            null
        }.getOrNull()
    }

    private fun extractFromIgItemJson(item: JSONObject, out: MutableSet<String>) {
        val carousel = item.optJSONArray("carousel_media")
        if (carousel != null && carousel.length() > 0) {
            for (i in 0 until carousel.length()) {
                val child = carousel.optJSONObject(i) ?: continue
                pickBestCandidate(child.optJSONObject("image_versions2")?.optJSONArray("candidates"))?.let {
                    out.add(it)
                }
            }
        } else {
            pickBestCandidate(item.optJSONObject("image_versions2")?.optJSONArray("candidates"))?.let {
                out.add(it)
            }
        }
    }

    private fun extractFromGraphqlMedia(media: JSONObject, out: MutableSet<String>) {
        val sidecar = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (sidecar != null && sidecar.length() > 0) {
            for (i in 0 until sidecar.length()) {
                val node = sidecar.optJSONObject(i)?.optJSONObject("node") ?: continue
                val url = node.optString("display_url").takeIf { it.isNotBlank() }
                if (url != null) out.add(url)
            }
        } else {
            media.optString("display_url").takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
    }

    private fun pickBestCandidate(candidates: JSONArray?): String? {
        if (candidates == null || candidates.length() == 0) return null
        var bestUrl: String? = null
        var bestArea = -1L
        for (i in 0 until candidates.length()) {
            val obj = candidates.optJSONObject(i) ?: continue
            val url = obj.optString("url").takeIf { it.startsWith("http") } ?: continue
            val area = obj.optLong("width", 0L) * obj.optLong("height", 0L)
            if (area >= bestArea) {
                bestArea = area
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun extractInstagramImagesFromHtml(html: String, out: MutableSet<String>) {
        // 1. Embedded JSON display_url entries (handles carousels and single images)
        Regex(""""display_url"\s*:\s*"(https?:[^"]+)"""").findAll(html).forEach { match ->
            out.add(match.groupValues[1])
        }
        // 2. Embedded image_versions2 candidate URLs
        Regex(""""candidates"\s*:\s*\[\s*\{\s*[^}]*"url"\s*:\s*"(https?:[^"]+)"""").findAll(html).forEach { match ->
            out.add(match.groupValues[1])
        }
        // 3. Embed HTML img tags (EmbeddedMediaImage)
        Regex("""<img[^>]+class="[^"]*EmbeddedMediaImage[^"]*"[^>]+src="([^"]+)"""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEach { match -> out.add(match.groupValues[1]) }
        // 4. General cdninstagram / scontent images in embed pages
        Regex("""https?:\\?/\\?/[^"'\s<>\\]*(?:cdninstagram\.com|fbcdn\.net)[^"'\s<>\\]+\.(?:jpg|jpeg|webp|png)(?:[^"'\s<>\\]*)""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEach { match ->
                val raw = match.value
                if (!raw.contains("s150x150") && !raw.contains("profile_pic")) {
                    out.add(raw)
                }
            }
        // 5. OpenGraph fallback
        if (out.isEmpty()) {
            extractMetaContent(html, "og:image")?.let { out.add(it) }
            extractMetaContent(html, "twitter:image")?.let { out.add(it) }
        }
    }

    private fun extractFacebookImagesFromHtml(html: String, out: MutableSet<String>) {
        val patterns = listOf(
            Regex(""""full_image"\s*:\s*\{\s*"uri"\s*:\s*"(https?:[^"]+)""""),
            Regex(""""photo_image"\s*:\s*\{\s*"uri"\s*:\s*"(https?:[^"]+)""""),
            Regex(""""viewer_image"\s*:\s*\{\s*"uri"\s*:\s*"(https?:[^"]+)""""),
            Regex(""""image"\s*:\s*\{\s*"uri"\s*:\s*"(https?:[^"]+)""""),
            Regex("""data-ploi=["'](https?:[^"']+)["']""", RegexOption.IGNORE_CASE)
        )
        patterns.forEach { regex ->
            regex.findAll(html).forEach { match -> out.add(match.groupValues[1]) }
        }
        // mbasic full size links or large scontent images
        Regex("""<img[^>]+src="(https?://[^"]*(?:scontent|fbcdn\.net)[^"]+)"[^>]*>""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEach { match ->
                val candidate = match.groupValues[1]
                if (!candidate.contains("p50x50") &&
                    !candidate.contains("p40x40") &&
                    !candidate.contains("s60x60") &&
                    !candidate.contains("cp0")
                ) {
                    out.add(candidate)
                }
            }
        if (out.isEmpty()) {
            extractMetaContent(html, "og:image")?.let { out.add(it) }
            extractMetaContent(html, "twitter:image")?.let { out.add(it) }
        }
    }

    private fun fetchText(
        url: String,
        userAgent: String,
        cookieHeader: String?,
        referer: String
    ): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json,*/*;q=0.8")
            .header("Accept-Language", "es-ES,es;q=0.9,en-US;q=0.8,en;q=0.7")
            .header("Referer", referer)
            .apply {
                if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
            }
            .build()
        return try {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        } catch (e: UnknownHostException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw e
        } catch (e: IOException) {
            if (YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(e.message)) {
                throw e
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun downloadBinaryImage(
        imageUrl: String,
        destFile: File,
        cookieHeader: String?,
        referer: String,
        userAgent: String = DESKTOP_USER_AGENT
    ): File {
        val hostCookieHeader = cookieManager.getCombinedCookieHeader(imageUrl)
        val effectiveCookie = listOfNotNull(
            cookieHeader?.takeIf { it.isNotBlank() },
            hostCookieHeader?.takeIf { it.isNotBlank() }
        ).distinct().joinToString("; ").takeIf { it.isNotBlank() }
        val resolvedUa = userAgent.takeIf { it.isNotBlank() } ?: DESKTOP_USER_AGENT

        val req = Request.Builder()
            .url(imageUrl)
            .header("User-Agent", resolvedUa)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .header("Referer", referer)
            .apply {
                if (!effectiveCookie.isNullOrBlank()) header("Cookie", effectiveCookie)
            }
            .build()
        try {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 401 || resp.code == 403) {
                        error("AUTH_REQUIRED: Acceso denegado (HTTP ${resp.code}). Las cookies o sesión de esta red social han expirado.")
                    }
                    error("Error HTTP ${resp.code} descargando imagen")
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (contentType.contains("text/html") ||
                    (!contentType.contains("image") && contentType.contains("html"))
                ) {
                    error("AUTH_REQUIRED: Las cookies o sesión de esta red social han expirado o requieren inicio de sesión (el servidor devolvió una página de acceso HTML).")
                }
                val actualExt = when {
                    contentType.contains("png") -> "png"
                    contentType.contains("webp") -> "webp"
                    contentType.contains("avif") -> "avif"
                    else -> "jpg"
                }
                val finalFile = if (destFile.extension.equals(actualExt, ignoreCase = true)) {
                    destFile
                } else {
                    File(destFile.parentFile, "${destFile.nameWithoutExtension}.$actualExt")
                }
                val body = resp.body ?: error("Respuesta de imagen vacía")
                FileOutputStream(finalFile).use { out ->
                    body.byteStream().use { input -> input.copyTo(out, bufferSize = 32 * 1024) }
                }
                check(finalFile.isFile && finalFile.length() > 0L) { "La imagen descargada está vacía" }
                return finalFile
            }
        } catch (e: UnknownHostException) {
            throw IllegalStateException(
                "Error de conexión (sin internet o DNS no disponible) al descargar la imagen: ${e.message}",
                e
            )
        } catch (e: SocketTimeoutException) {
            throw IllegalStateException(
                "Error de conexión: tiempo de espera agotado al descargar la imagen: ${e.message}",
                e
            )
        } catch (e: IOException) {
            if (YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(e.message)) {
                throw IllegalStateException(
                    "Error de conexión de red al descargar la imagen: ${e.message}",
                    e
                )
            }
            throw e
        }
    }

    private fun isDirectImageAssetUrl(url: String): Boolean {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return cleanPath.endsWith(".jpg") ||
            cleanPath.endsWith(".jpeg") ||
            cleanPath.endsWith(".png") ||
            cleanPath.endsWith(".webp") ||
            cleanPath.endsWith(".avif")
    }

    private fun extractMetaContent(html: String, property: String): String? {
        val p1 = Regex(
            """<meta[^>]+(?:property|name)=["']$property["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val p2 = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$property["']""",
            RegexOption.IGNORE_CASE
        )
        return (p1.find(html) ?: p2.find(html))?.groupValues?.getOrNull(1)
            ?.let(::unescapeHtmlEntities)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun extractHtmlTitle(html: String): String? =
        Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?.let(::unescapeHtmlEntities)
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    private fun unescapeMediaUrl(raw: String): String =
        unescapeHtmlEntities(
            raw.replace("\\/", "/")
                .replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("\\u0025", "%")
        ).trim()

    private fun unescapeHtmlEntities(raw: String): String =
        raw.replace("&amp;", "&")
            .replace("&#x2F;", "/")
            .replace("&#039;", "'")
            .replace("&quot;", "\"")

    private fun isAcceptableHighResImage(url: String, isInstagram: Boolean): Boolean {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        val lower = url.lowercase(Locale.US)
        if (lower.contains("rsrc.php") ||
            lower.contains("static.cdninstagram.com") ||
            lower.contains("static.xx.fbcdn.net") ||
            lower.contains("emoji") ||
            lower.contains("favicon") ||
            lower.contains("profile_pic") ||
            lower.contains("s150x150") ||
            lower.contains("p50x50") ||
            lower.contains("p40x40")
        ) {
            return false
        }
        return if (isInstagram) {
            lower.contains("cdninstagram") || lower.contains("fbcdn") || lower.contains(".jpg") || lower.contains(".webp") || lower.contains(".png")
        } else {
            lower.contains("fbcdn") || lower.contains("scontent") || lower.contains(".jpg") || lower.contains(".webp") || lower.contains(".png")
        }
    }

    private fun canonicalImageKey(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        return "${uri.host.orEmpty()}${uri.path.orEmpty()}"
    }

    private fun cleanPostTitle(raw: String, isInstagram: Boolean, imageCount: Int): String {
        val cleaned = raw
            .replace(Regex("""\s*\|\s*Instagram.*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\|\s*Facebook.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
            .take(80)
        return when {
            cleaned.isNotBlank() &&
                !cleaned.equals("Instagram", ignoreCase = true) &&
                !cleaned.equals("Facebook", ignoreCase = true) &&
                !cleaned.contains("Log in", ignoreCase = true) -> cleaned
            isInstagram -> if (imageCount > 1) "Carrusel Instagram ($imageCount fotos)" else "Imagen Instagram"
            else -> if (imageCount > 1) "Galería Facebook ($imageCount fotos)" else "Imagen Facebook"
        }
    }

    private companion object {
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
