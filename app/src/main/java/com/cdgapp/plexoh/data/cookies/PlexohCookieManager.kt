package com.cdgapp.plexoh.data.cookies

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URI
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class CookieImportResult(
    val importedCount: Int,
    val domainsCount: Int,
    val message: String,
    val detectedSessions: List<String> = emptyList(),
    val totalCookiesCount: Int = importedCount
)

data class CookieSessionSummary(
    val totalCookiesCount: Int = 0,
    val domainsCount: Int = 0,
    val detectedPlatforms: List<String> = emptyList(),
    val hasMissingSessionTokensWarning: Boolean = false
)

@Singleton
class PlexohCookieManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PlexohPreferences
) {
    private val cookiesDir = File(context.filesDir, "cookies").apply { mkdirs() }
    private val netscapeCookiesFile = File(cookiesDir, "imported_cookies.txt")

    private val _sessionState = MutableStateFlow(CookieSessionSummary())
    val sessionState: StateFlow<CookieSessionSummary> = _sessionState.asStateFlow()

    init {
        refreshSessionState()
    }

    fun getCookiesFileIfAvailable(): File? =
        netscapeCookiesFile.takeIf { it.exists() && it.length() > 0L }

    fun createTemporaryYtDlpCookiesFile(url: String): File? {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
        val candidateUrls = buildCookieLookupUrls(url, host)
        val mergedWebCookies = linkedMapOf<String, Pair<String, String>>() // name -> (domain, value)
        candidateUrls.forEach { lookupUrl ->
            val lookupHost = runCatching { URI(lookupUrl).host?.lowercase() }.getOrNull() ?: host
            val rawHeader = getWebViewCookieHeader(lookupUrl).orEmpty()
            rawHeader.split(';').forEach { cookie ->
                val separator = cookie.indexOf('=')
                if (separator > 0) {
                    val name = cookie.substring(0, separator).trim()
                    val value = cookie.substring(separator + 1).trim()
                    if (name.isNotBlank() && lookupHost != null) {
                        val rootDomain = rootCookieDomain(lookupHost)
                        mergedWebCookies.putIfAbsent(name, rootDomain to value)
                    }
                }
            }
        }

        if (mergedWebCookies.isEmpty() && getCookiesFileIfAvailable() == null) return null
        if (host == null) return getCookiesFileIfAvailable()

        val importedCookiesFile = getCookiesFileIfAvailable()
        val importedLines = importedCookiesFile?.readLines()
            ?.filterNot { it.isBlank() || it.startsWith("#") }
            .orEmpty()

        val isYouTubeHost = host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
        if (isYouTubeHost) {
            val hasWebAuth = hasYouTubeAuthCookie(mergedWebCookies.keys)
            val hasImportedAuth = hasDomainAuthCookie(
                importedLines,
                listOf("youtube.com", "youtu.be", "google.com"),
                YOUTUBE_AUTH_COOKIE_NAMES
            )
            if (!hasWebAuth && !hasImportedAuth) {
                return null
            }
        }

        val isInstagramHost = host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am"
        if (isInstagramHost) {
            val hasWebAuth = hasInstagramAuthCookie(mergedWebCookies.keys)
            val hasImportedAuth = hasDomainAuthCookie(
                importedLines,
                listOf("instagram.com", "instagr.am"),
                INSTAGRAM_AUTH_COOKIE_NAMES
            )
            if (!hasWebAuth && !hasImportedAuth) {
                return null
            }
        }

        val expiry = System.currentTimeMillis() / 1000L + 31_536_000L
        val mergedNetscapeLines = linkedMapOf<String, String>()
        importedLines.forEach { line ->
            val parts = line.split('\t')
            if (parts.size >= 7) {
                val rawDomain = parts[0].trim()
                val name = parts[5].trim()
                if (rawDomain.isNotBlank() && name.isNotBlank()) {
                    val isHostOnly = name.startsWith("__Host-")
                    val normalizedDomain = when {
                        isHostOnly -> rawDomain.trimStart('.')
                        rawDomain.startsWith(".") -> rawDomain
                        else -> ".$rawDomain"
                    }
                    val includeSubdomains = if (isHostOnly) "FALSE" else "TRUE"
                    val rawExp = parts[4].trim().toLongOrNull() ?: 0L
                    val effectiveExp = if (rawExp > 0L) rawExp else expiry
                    val key = "${rootCookieDomain(rawDomain.trimStart('.').lowercase())}:$name"
                    mergedNetscapeLines[key] =
                        "$normalizedDomain\t$includeSubdomains\t${parts[2]}\t${parts[3]}\t$effectiveExp\t$name\t${parts[6]}"
                }
            }
        }
        mergedWebCookies.forEach { (name, domainAndValue) ->
            val (cookieDomain, value) = domainAndValue
            val isHostOnly = name.startsWith("__Host-")
            val domainField = if (isHostOnly) cookieDomain else ".$cookieDomain"
            val subField = if (isHostOnly) "FALSE" else "TRUE"
            mergedNetscapeLines["$cookieDomain:$name"] =
                "$domainField\t$subField\t/\tTRUE\t$expiry\t$name\t$value"
        }

        val tempFile = File.createTempFile("plexoh_ytdlp_", ".txt", context.cacheDir)
        var completed = false
        try {
            tempFile.bufferedWriter().use { writer ->
                writer.appendLine("# Netscape HTTP Cookie File")
                mergedNetscapeLines.values.forEach { writer.appendLine(it) }
            }
            completed = true
            return tempFile
        } finally {
            if (!completed) {
                tempFile.delete()
            }
        }
    }

    internal fun hasYouTubeAuthCookie(cookieNames: Collection<String>): Boolean =
        cookieNames.any { it in YOUTUBE_AUTH_COOKIE_NAMES }

    internal fun hasInstagramAuthCookie(cookieNames: Collection<String>): Boolean =
        cookieNames.any { it in INSTAGRAM_AUTH_COOKIE_NAMES }

    private fun hasDomainAuthCookie(
        netscapeLines: List<String>,
        domainSuffixes: List<String>,
        authCookieNames: Set<String>
    ): Boolean = netscapeLines.any { line ->
        val parts = line.split('\t')
        if (parts.size < 7) return@any false
        val domain = parts[0].trim().trimStart('.').lowercase()
        val name = parts[5].trim()
        name in authCookieNames && domainSuffixes.any { suffix ->
            domain == suffix || domain.endsWith(".$suffix")
        }
    }

    private fun buildCookieLookupUrls(originalUrl: String, host: String?): List<String> {
        val urls = linkedSetOf(originalUrl)
        val cleanHost = host?.removePrefix("www.") ?: return urls.toList()
        when {
            cleanHost == "instagram.com" || cleanHost.endsWith(".instagram.com") || cleanHost == "instagr.am" -> {
                urls.add("https://www.instagram.com/")
                urls.add("https://instagram.com/")
                urls.add("https://i.instagram.com/")
            }
            cleanHost == "facebook.com" || cleanHost.endsWith(".facebook.com") || cleanHost == "fb.watch" -> {
                urls.add("https://www.facebook.com/")
                urls.add("https://m.facebook.com/")
                urls.add("https://facebook.com/")
            }
            cleanHost == "youtube.com" || cleanHost.endsWith(".youtube.com") || cleanHost == "youtu.be" -> {
                urls.add("https://www.youtube.com/")
                urls.add("https://m.youtube.com/")
            }
        }
        return urls.toList()
    }

    private fun rootCookieDomain(host: String): String {
        val clean = host.removePrefix("www.").removePrefix("m.").removePrefix("l.").removePrefix("lm.")
        return when {
            clean.endsWith("instagram.com") -> "instagram.com"
            clean.endsWith("facebook.com") || clean == "fb.watch" || clean == "fb.com" -> "facebook.com"
            clean.endsWith("youtube.com") -> "youtube.com"
            clean.endsWith("google.com") -> "google.com"
            clean.endsWith("tiktok.com") -> "tiktok.com"
            clean.endsWith("x.com") || clean.endsWith("twitter.com") -> "x.com"
            else -> host
        }
    }

    fun getWebViewCookieHeader(url: String): String? =
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()

    fun getAuthenticatedYouTubeWebViewCookieHeader(url: String): String? {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
        val lookupUrl = if (host == "youtubei.googleapis.com") "https://www.youtube.com/" else url
        val raw = (getCombinedCookieHeader(lookupUrl) ?: getWebViewCookieHeader(lookupUrl))
            ?.takeIf { it.isNotBlank() } ?: return null
        val names = raw.split(';')
            .mapNotNull { it.substringBefore('=').trim().takeIf(String::isNotBlank) }
        return raw.takeIf { hasYouTubeAuthCookie(names) }
    }

    fun getCombinedCookieHeader(url: String): String? {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
        val candidateUrls = buildCookieLookupUrls(url, host)
        val merged = linkedMapOf<String, String>()
        candidateUrls.forEach { lookupUrl ->
            getWebViewCookieHeader(lookupUrl).orEmpty().split(';').forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isNotBlank()) merged.putIfAbsent(name, value)
                }
            }
        }
        val cleanHost = host?.removePrefix("www.")?.removePrefix("m.")
        getCookiesFileIfAvailable()?.let { file ->
            runCatching {
                file.readLines().forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                    val parts = trimmed.split('\t')
                    if (parts.size >= 7 && cleanHost != null) {
                        val cookieDomain = parts[0].trim().trimStart('.').lowercase()
                        if (cleanHost == cookieDomain || cleanHost.endsWith(".$cookieDomain")) {
                            val name = parts[5].trim()
                            val value = parts[6].trim()
                            if (name.isNotBlank()) merged.putIfAbsent(name, value)
                        }
                    }
                }
            }
        }
        if (merged.isEmpty()) return null
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    suspend fun importFromUri(uri: Uri): Result<CookieImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                it.readText()
            } ?: error("No se pudo leer el archivo de cookies")
            importRawCookies(content, requireNetscapeFormat = true).getOrThrow()
        }
    }

    suspend fun importFromUris(uris: List<Uri>): Result<CookieImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (uris.isEmpty()) error("No se seleccionaron archivos de cookies")
            var totalImportedFromBatch = 0
            var filesImported = 0
            var lastError: Throwable? = null
            uris.forEach { uri ->
                val fileResult = runCatching {
                    val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText()
                    } ?: error("No se pudo leer el archivo seleccionado")
                    importRawCookies(content, requireNetscapeFormat = true).getOrThrow()
                }
                fileResult.onSuccess { res ->
                    filesImported++
                    totalImportedFromBatch += res.importedCount
                }.onFailure { err ->
                    lastError = err
                }
            }
            if (filesImported == 0) {
                throw (lastError ?: IllegalStateException("No se pudo importar ningún archivo de cookies válido"))
            }
            val currentSummary = refreshSessionState()
            val sessionsLabel = if (currentSummary.detectedPlatforms.isNotEmpty()) {
                "Sesiones: ${currentSummary.detectedPlatforms.joinToString(", ")}"
            } else {
                "Sin tokens de sesión activos"
            }
            CookieImportResult(
                importedCount = totalImportedFromBatch,
                domainsCount = currentSummary.domainsCount,
                detectedSessions = currentSummary.detectedPlatforms,
                totalCookiesCount = currentSummary.totalCookiesCount,
                message = if (filesImported > 1) {
                    "$filesImported archivos fusionados ($totalImportedFromBatch nuevas cookies, total: ${currentSummary.totalCookiesCount}). $sessionsLabel"
                } else {
                    "Importadas $totalImportedFromBatch cookies (total activo: ${currentSummary.totalCookiesCount}). $sessionsLabel"
                }
            )
        }
    }

    suspend fun importRawCookies(
        rawText: String,
        targetDomainFallback: String = "",
        requireNetscapeFormat: Boolean = false
    ): Result<CookieImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawText.trim()
            if (trimmed.isBlank()) error("El contenido de cookies está vacío")

            val mustValidateNetscape = requireNetscapeFormat || targetDomainFallback.isBlank()
            if (mustValidateNetscape && !isValidNetscapeCookieContent(trimmed)) {
                error("Formato inválido: el archivo debe tener formato Netscape HTTP Cookie File ('# Netscape HTTP Cookie File' o líneas tabuladas de 7 columnas)")
            }

            val parsedEntries = parseCookies(trimmed, targetDomainFallback)
            if (parsedEntries.isEmpty()) {
                error("No se detectaron cookies válidas (usa formato Netscape cookies.txt o nombre=valor)")
            }

            val existingEntries = readMasterCookies()
            val mergedEntries = mergeCookiesByDomain(existingEntries, parsedEntries)

            // Persist unified master Netscape file for yt-dlp (--cookies) and SocialImageExtractor
            val netscapeContent = buildString {
                appendLine("# Netscape HTTP Cookie File")
                mergedEntries.forEach { entry ->
                    val isHostOnly = entry.name.startsWith("__Host-")
                    val normalizedDomain = when {
                        isHostOnly -> entry.domain.trimStart('.')
                        entry.domain.startsWith(".") -> entry.domain
                        else -> ".${entry.domain}"
                    }
                    val includeSubdomains = if (isHostOnly) "FALSE" else "TRUE"
                    val secureFlag = if (entry.secure) "TRUE" else "FALSE"
                    appendLine(
                        "$normalizedDomain\t$includeSubdomains\t${entry.path}\t$secureFlag\t${entry.expiry}\t${entry.name}\t${entry.value}"
                    )
                }
            }
            netscapeCookiesFile.writeText(netscapeContent)

            // Inject merged entries into Android WebView CookieManager
            val webCookieManager = CookieManager.getInstance()
            webCookieManager.setAcceptCookie(true)
            val newDistinctDomains = linkedSetOf<String>()
            parsedEntries.forEach { entry ->
                val cleanHost = entry.domain.trimStart('.')
                if (cleanHost.isNotBlank()) {
                    newDistinctDomains.add(cleanHost)
                }
            }
            mergedEntries.forEach { entry ->
                val cleanHost = entry.domain.trimStart('.')
                if (cleanHost.isNotBlank()) {
                    val scheme = if (entry.secure) "https" else "http"
                    val cookieHeader = buildString {
                        append("${entry.name}=${entry.value}; Domain=${entry.domain}; Path=${entry.path}")
                        if (entry.secure) append("; Secure")
                    }
                    webCookieManager.setCookie("$scheme://$cleanHost", cookieHeader)
                }
            }
            webCookieManager.flush()

            preferences.setImportedCookiesCount(mergedEntries.size)
            val summary = analyzeSessions(mergedEntries)
            _sessionState.value = summary

            val sessionNotice = if (summary.detectedPlatforms.isNotEmpty()) {
                "Sesiones: ${summary.detectedPlatforms.joinToString(", ")}"
            } else {
                "Sin tokens de sesión activos"
            }
            CookieImportResult(
                importedCount = parsedEntries.size,
                domainsCount = newDistinctDomains.size,
                detectedSessions = summary.detectedPlatforms,
                totalCookiesCount = mergedEntries.size,
                message = "Importadas ${parsedEntries.size} cookies (total: ${mergedEntries.size}). $sessionNotice"
            )
        }
    }

    suspend fun exportToUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val content = if (netscapeCookiesFile.exists() && netscapeCookiesFile.length() > 0L) {
                netscapeCookiesFile.readText()
            } else {
                val expiry = System.currentTimeMillis() / 1000L + 31_536_000L
                val domains = listOf(
                    "https://www.youtube.com/",
                    "https://www.instagram.com/",
                    "https://www.facebook.com/"
                )
                val lines = buildList {
                    domains.forEach { domainUrl ->
                        val host = URI(domainUrl).host?.removePrefix("www.") ?: return@forEach
                        getWebViewCookieHeader(domainUrl).orEmpty().split(';').forEach { pair ->
                            val idx = pair.indexOf('=')
                            if (idx > 0) {
                                val name = pair.substring(0, idx).trim()
                                val value = pair.substring(idx + 1).trim()
                                if (name.isNotBlank()) {
                                    val isHostOnly = name.startsWith("__Host-")
                                    val dom = if (isHostOnly) "www.$host" else ".$host"
                                    val sub = if (isHostOnly) "FALSE" else "TRUE"
                                    add("$dom\t$sub\t/\tTRUE\t$expiry\t$name\t$value")
                                }
                            }
                        }
                    }
                }
                if (lines.isEmpty()) error("No hay cookies importadas ni sesiones activas para exportar")
                "# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n"
            }
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                it.write(content)
            } ?: error("No se pudo escribir el archivo de cookies")
            "Cookies exportadas correctamente"
        }
    }

    suspend fun clearAllCookies() = withContext(Dispatchers.IO) {
        if (netscapeCookiesFile.exists()) {
            check(netscapeCookiesFile.delete()) { "No se pudo eliminar el archivo de cookies" }
        }
        context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("plexoh_ytdlp_") && it.extension == "txt" }
            ?.forEach { file ->
                check(file.delete()) { "No se pudo eliminar un archivo temporal de cookies" }
            }
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }.onFailure {
            throw IllegalStateException("No se pudieron eliminar las cookies del WebView", it)
        }
        preferences.setImportedCookiesCount(0)
        _sessionState.value = CookieSessionSummary()
    }

    fun refreshSessionState(): CookieSessionSummary {
        val entries = readMasterCookies()
        val summary = analyzeSessions(entries)
        _sessionState.value = summary
        return summary
    }

    private fun readMasterCookies(): List<ParsedCookie> {
        val file = getCookiesFileIfAvailable() ?: return emptyList()
        return runCatching { parseCookies(file.readText(), "") }.getOrDefault(emptyList())
    }

    private fun isValidNetscapeCookieContent(raw: String): Boolean {
        var hasNetscapeHeader = false
        var hasValidTabRow = false
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            if (trimmed.startsWith("#")) {
                if (trimmed.contains("Netscape HTTP Cookie File", ignoreCase = true) ||
                    trimmed.contains("HTTP Cookie File", ignoreCase = true)
                ) {
                    hasNetscapeHeader = true
                }
                return@forEach
            }
            val parts = trimmed.split('\t')
            if (parts.size >= 7 && parts[0].isNotBlank() && parts[5].isNotBlank()) {
                hasValidTabRow = true
            }
        }
        return hasValidTabRow || (hasNetscapeHeader && raw.lines().any { it.contains('\t') })
    }

    private fun mergeCookiesByDomain(
        existing: List<ParsedCookie>,
        incoming: List<ParsedCookie>
    ): List<ParsedCookie> {
        if (existing.isEmpty()) return deduplicateCookies(incoming)
        val replacedDomains = incoming.map { canonicalMergeDomain(it.domain) }.toSet()
        val preserved = existing.filterNot { canonicalMergeDomain(it.domain) in replacedDomains }
        return deduplicateCookies(preserved + incoming)
    }

    private fun deduplicateCookies(entries: List<ParsedCookie>): List<ParsedCookie> {
        val map = linkedMapOf<String, ParsedCookie>()
        entries.forEach { entry ->
            val key = "${entry.domain.trim().lowercase(Locale.ROOT)}|${entry.path}|${entry.name}"
            map[key] = entry
        }
        return map.values.toList()
    }

    private fun canonicalMergeDomain(rawDomain: String): String {
        val clean = rawDomain.trim().trimStart('.').lowercase(Locale.ROOT)
        return when {
            clean == "instagram.com" || clean.endsWith(".instagram.com") || clean == "instagr.am" -> "instagram.com"
            clean == "facebook.com" || clean.endsWith(".facebook.com") || clean == "fb.watch" || clean == "fb.com" -> "facebook.com"
            clean == "youtube.com" || clean.endsWith(".youtube.com") || clean == "youtu.be" -> "youtube.com"
            clean == "google.com" || clean.endsWith(".google.com") -> "google.com"
            clean == "tiktok.com" || clean.endsWith(".tiktok.com") -> "tiktok.com"
            clean == "x.com" || clean.endsWith(".x.com") || clean == "twitter.com" || clean.endsWith(".twitter.com") -> "x.com"
            else -> clean
        }
    }

    private fun analyzeSessions(entries: List<ParsedCookie>): CookieSessionSummary {
        if (entries.isEmpty()) return CookieSessionSummary()

        val validDomains = entries.mapNotNull { entry ->
            entry.domain.trim().trimStart('.').lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
        }.toSet()

        fun cookiesForDomain(vararg domainTokens: String): Map<String, String> {
            val map = linkedMapOf<String, String>()
            entries.forEach { entry ->
                val dom = entry.domain.trim().trimStart('.').lowercase(Locale.ROOT)
                if (domainTokens.any { token -> dom.contains(token) } &&
                    entry.name.isNotBlank() &&
                    entry.value.isNotBlank()
                ) {
                    map[entry.name] = entry.value
                }
            }
            return map
        }

        val detected = buildList {
            val ig = cookiesForDomain("instagram.com")
            if (ig.containsKey("sessionid")) {
                add("Instagram")
            }

            val fb = cookiesForDomain("facebook.com")
            if (fb.containsKey("c_user") && fb.containsKey("xs")) {
                add("Facebook")
            }

            val yt = cookiesForDomain("youtube.com", "google.com")
            if (yt.containsKey("SID") || yt.containsKey("__Secure-1PSID") || yt.containsKey("LOGIN_INFO")) {
                add("YouTube / Google")
            }

            val tt = cookiesForDomain("tiktok.com")
            if (tt.containsKey("sessionid")) {
                add("TikTok")
            }

            val xCookies = cookiesForDomain("x.com", "twitter.com")
            if (xCookies.containsKey("auth_token")) {
                add("X (Twitter)")
            }
        }

        return CookieSessionSummary(
            totalCookiesCount = entries.size,
            domainsCount = validDomains.size,
            detectedPlatforms = detected,
            hasMissingSessionTokensWarning = detected.isEmpty()
        )
    }

    private data class ParsedCookie(
        val domain: String,
        val path: String,
        val secure: Boolean,
        val expiry: Long,
        val name: String,
        val value: String
    )

    private fun parseCookies(raw: String, fallbackDomain: String): List<ParsedCookie> {
        val entries = mutableListOf<ParsedCookie>()
        val cleanFallback = fallbackDomain.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')

        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach

            val tabParts = trimmed.split('\t')
            if (tabParts.size >= 7) {
                val domain = tabParts[0].trim()
                val path = tabParts[2].trim().ifBlank { "/" }
                val secure = tabParts[3].equals("TRUE", ignoreCase = true)
                val futureExpiry = System.currentTimeMillis() / 1000L + 31_536_000L
                val rawExpiry = tabParts[4].trim().toLongOrNull() ?: 0L
                val expiry = if (rawExpiry > 0L) rawExpiry else futureExpiry
                val name = tabParts[5].trim()
                val value = tabParts[6].trim()
                if (domain.isNotBlank() && name.isNotBlank()) {
                    entries.add(ParsedCookie(domain, path, secure, expiry, name, value))
                }
            } else if (trimmed.contains("=") && cleanFallback.isNotBlank()) {
                trimmed.split(';').forEach { pair ->
                    val eqIdx = pair.indexOf('=')
                    if (eqIdx > 0) {
                        val name = pair.substring(0, eqIdx).trim()
                        val value = pair.substring(eqIdx + 1).trim()
                        if (name.isNotBlank()) {
                            entries.add(
                                ParsedCookie(
                                    domain = cleanFallback,
                                    path = "/",
                                    secure = true,
                                    expiry = System.currentTimeMillis() / 1000L + 31_536_000L,
                                    name = name,
                                    value = value
                                )
                            )
                        }
                    }
                }
            }
        }
        return entries
    }

    private companion object {
        val YOUTUBE_AUTH_COOKIE_NAMES = setOf(
            "SID",
            "HSID",
            "SSID",
            "APISID",
            "SAPISID",
            "__Secure-1PSID",
            "__Secure-3PSID",
            "LOGIN_INFO"
        )

        val INSTAGRAM_AUTH_COOKIE_NAMES = setOf(
            "sessionid",
            "ds_user_id"
        )
    }
}
