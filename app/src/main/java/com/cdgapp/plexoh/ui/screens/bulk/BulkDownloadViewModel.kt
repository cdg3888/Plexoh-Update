package com.cdgapp.plexoh.ui.screens.bulk

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.data.cookies.PlexohCookieManager
import com.cdgapp.plexoh.data.engines.SocialImageExtractor
import com.cdgapp.plexoh.data.engines.ytdlp.YoutubeDLMediaEngine
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.BulkBatchMediaType
import com.cdgapp.plexoh.domain.model.BulkBatchSummary
import com.cdgapp.plexoh.domain.model.BulkQualityOption
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.InputStreamReader
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

enum class BulkLinkAccessStatus {
    CHECKING,
    PUBLIC_READY,
    PRIVATE_AUTH_REQUIRED,
    ALREADY_IN_LIBRARY
}

data class BulkLinkAnalysis(
    val url: String,
    val platform: String,
    val status: BulkLinkAccessStatus,
    val mediaKindLabel: String,
    val reason: String
)

data class BulkDownloadUiState(
    val folderName: String = "MiLote",
    val linksText: String = "",
    val mediaType: BulkBatchMediaType = BulkBatchMediaType.VIDEO,
    val selectedQuality: BulkQualityOption = BulkQualityOption.BEST,
    val selectedAudioFormat: AudioQualityFormat = AudioQualityFormat.MP3,
    val duplicateUrls: Set<String> = emptySet(),
    val linkAnalyses: List<BulkLinkAnalysis> = emptyList(),
    val isAnalyzingLinks: Boolean = false,
    val isExpandingPlaylists: Boolean = false,
    val excludePrivateLinks: Boolean = true,
    val importedItemTitles: Map<String, String> = emptyMap(),
    val importedItemThumbnails: Map<String, String?> = emptyMap(),
    val isSubmitting: Boolean = false,
    val feedbackMessage: String? = null
) {
    val parsedUrls: List<String>
        get() = SocialUrlNormalizer.extractAllHttpUrls(linksText)

    val expandablePlaylistUrls: List<String>
        get() = parsedUrls.filter(SocialUrlNormalizer::isExpandableYouTubeCollectionUrl)

    val publicLinks: List<BulkLinkAnalysis>
        get() = linkAnalyses.filter { it.status == BulkLinkAccessStatus.PUBLIC_READY }

    val privateLinks: List<BulkLinkAnalysis>
        get() = linkAnalyses.filter { it.status == BulkLinkAccessStatus.PRIVATE_AUTH_REQUIRED }

    val duplicateLinks: List<BulkLinkAnalysis>
        get() = linkAnalyses.filter { it.status == BulkLinkAccessStatus.ALREADY_IN_LIBRARY }

    val checkingLinksCount: Int
        get() = linkAnalyses.count { it.status == BulkLinkAccessStatus.CHECKING }
}

@HiltViewModel
class BulkDownloadViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val cookieManager: PlexohCookieManager,
    private val okHttpClient: OkHttpClient,
    private val socialImageExtractor: SocialImageExtractor,
    private val youtubeDLMediaEngine: YoutubeDLMediaEngine,
    preferences: PlexohPreferences
) : ViewModel() {

    val bulkBatches: StateFlow<List<BulkBatchSummary>> = libraryRepository.bulkBatches

    private val _uiState = MutableStateFlow(
        BulkDownloadUiState(selectedQuality = preferences.state.value.defaultBulkQuality)
    )
    val uiState: StateFlow<BulkDownloadUiState> = _uiState.asStateFlow()

    private var lastAutoFilledFolderName: String? = null
    private var analysisJob: Job? = null

    fun onFolderNameChange(value: String) {
        _uiState.update { it.copy(folderName = value) }
    }

    fun onLinksTextChange(value: String) {
        _uiState.update { it.copy(linksText = value) }
        refreshDuplicatePreview()
        scheduleLinkAnalysis(debounceMs = 450L)
    }

    fun selectQuality(quality: BulkQualityOption) {
        _uiState.update { it.copy(selectedQuality = quality) }
    }

    fun selectMediaType(type: BulkBatchMediaType) {
        _uiState.update { it.copy(mediaType = type) }
    }

    fun selectAudioFormat(format: AudioQualityFormat) {
        _uiState.update { it.copy(selectedAudioFormat = format) }
    }

    fun setExcludePrivateLinks(exclude: Boolean) {
        _uiState.update { it.copy(excludePrivateLinks = exclude) }
    }

    fun reanalyzeLinks() {
        scheduleLinkAnalysis(debounceMs = 0L)
    }

    fun importTxtUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val (content, resolvedName) = withContext(Dispatchers.IO) {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                val rawDisplayName = resolveTxtDisplayName(context, uri)
                text to rawDisplayName
            }
            if (content.isNullOrBlank()) {
                _uiState.update { it.copy(feedbackMessage = "El archivo .txt está vacío o no se pudo leer") }
                return@launch
            }
            val current = _uiState.value.linksText.trim()
            val merged = if (current.isBlank()) content.trim() else "$current\n${content.trim()}"
            val cleanFolderFromFile = sanitizeFolderNameFromTxt(resolvedName)
            _uiState.update { state ->
                val currentFolder = state.folderName.trim()
                val autoFolder = cleanFolderFromFile?.takeIf {
                    currentFolder.isBlank() ||
                        currentFolder == "MiLote" ||
                        currentFolder == lastAutoFilledFolderName
                }
                val nextFolder = if (autoFolder != null) {
                    lastAutoFilledFolderName = autoFolder
                    autoFolder
                } else {
                    state.folderName
                }
                state.copy(
                    folderName = nextFolder,
                    linksText = merged,
                    feedbackMessage = if (autoFolder != null) {
                        "Enlaces importados • Carpeta: $autoFolder"
                    } else {
                        "Enlaces importados desde .txt"
                    }
                )
            }
            refreshDuplicatePreview()
            scheduleLinkAnalysis(debounceMs = 0L)
        }
    }

    fun expandPlaylistsAndChannels() {
        val snapshot = _uiState.value
        val collectionUrls = snapshot.expandablePlaylistUrls
        if (collectionUrls.isEmpty() || snapshot.isExpandingPlaylists || snapshot.isSubmitting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExpandingPlaylists = true) }
            val outcome = expandCollectionUrls(snapshot.parsedUrls, collectionUrls)
            val mergedTitles = snapshot.importedItemTitles + outcome.titles
            val mergedThumbs = snapshot.importedItemThumbnails + outcome.thumbnails
            val cleanFolderFromCollection = sanitizeFolderNameFromTxt(outcome.firstCollectionTitle)
            _uiState.update { state ->
                val currentFolder = state.folderName.trim()
                val autoFolder = cleanFolderFromCollection?.takeIf {
                    currentFolder.isBlank() ||
                        currentFolder == "MiLote" ||
                        currentFolder == lastAutoFilledFolderName
                }
                val nextFolder = if (autoFolder != null) {
                    lastAutoFilledFolderName = autoFolder
                    autoFolder
                } else {
                    state.folderName
                }
                val message = when {
                    outcome.addedVideosCount > 0 && outcome.failedCount > 0 ->
                        "Importados ${outcome.addedVideosCount} videos (${outcome.failedCount} enlace(s) sin expandir)"
                    outcome.addedVideosCount > 0 && autoFolder != null ->
                        "Importados ${outcome.addedVideosCount} videos • Carpeta: $autoFolder"
                    outcome.addedVideosCount > 0 ->
                        "Importados ${outcome.addedVideosCount} videos de playlist/canal"
                    else ->
                        outcome.lastError ?: "No se pudieron extraer videos de la playlist o canal"
                }
                state.copy(
                    isExpandingPlaylists = false,
                    folderName = nextFolder,
                    linksText = outcome.expandedUrls.joinToString("\n"),
                    importedItemTitles = mergedTitles,
                    importedItemThumbnails = mergedThumbs,
                    feedbackMessage = message
                )
            }
            refreshDuplicatePreview()
            scheduleLinkAnalysis(debounceMs = 0L)
        }
    }

    fun startBulkDownload() {
        val snapshot = _uiState.value
        val urls = snapshot.parsedUrls
        if (urls.isEmpty()) {
            _uiState.update { it.copy(feedbackMessage = "Agrega al menos un enlace válido (http/https)") }
            return
        }

        val privateUrlSet = snapshot.privateLinks.mapTo(HashSet()) { it.url }
        val filteredUrls = if (snapshot.excludePrivateLinks && privateUrlSet.isNotEmpty()) {
            urls.filterNot { it in privateUrlSet }
        } else {
            urls
        }

        if (filteredUrls.isEmpty()) {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Todos los enlaces detectados requieren inicio de sesión. Inicia sesión o desactiva el filtro para intentar descargarlos."
                )
            }
            return
        }

        viewModelScope.launch {
            val pendingCollections = filteredUrls.filter(SocialUrlNormalizer::isExpandableYouTubeCollectionUrl)
            _uiState.update {
                it.copy(
                    isSubmitting = true,
                    isExpandingPlaylists = pendingCollections.isNotEmpty()
                )
            }

            val expansion = if (pendingCollections.isNotEmpty()) {
                expandCollectionUrls(filteredUrls, pendingCollections)
            } else {
                PlaylistExpansionOutcome(
                    expandedUrls = filteredUrls,
                    titles = emptyMap(),
                    thumbnails = emptyMap(),
                    firstCollectionTitle = null,
                    addedVideosCount = 0,
                    failedCount = 0,
                    lastError = null
                )
            }

            val rawReadyUrls = expansion.expandedUrls.filterNot(SocialUrlNormalizer::isExpandableYouTubeCollectionUrl)
            if (rawReadyUrls.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        isExpandingPlaylists = false,
                        feedbackMessage = expansion.lastError
                            ?: "No se encontraron videos descargables en la playlist o canal."
                    )
                }
                return@launch
            }

            val resolvedPairs = withContext(Dispatchers.IO) {
                val semaphore = Semaphore(4)
                coroutineScope {
                    rawReadyUrls.map { rawUrl ->
                        async {
                            semaphore.withPermit {
                                val resolved = if (SocialUrlNormalizer.isShortShareRedirectCandidate(rawUrl)) {
                                    SocialUrlNormalizer.resolveShortShareUrl(rawUrl, okHttpClient)
                                } else {
                                    rawUrl
                                }
                                rawUrl to resolved
                            }
                        }
                    }.awaitAll()
                }
            }
            val readyUrls = resolvedPairs.map { it.second }

            val cleanFolderFromCollection = sanitizeFolderNameFromTxt(expansion.firstCollectionTitle)
            val currentFolder = snapshot.folderName.trim()
            val resolvedFolder = if (cleanFolderFromCollection != null && (
                    currentFolder.isBlank() ||
                        currentFolder == "MiLote" ||
                        currentFolder == lastAutoFilledFolderName
                    )
            ) {
                lastAutoFilledFolderName = cleanFolderFromCollection
                cleanFolderFromCollection
            } else {
                snapshot.folderName
            }

            val baseTitles = snapshot.importedItemTitles + expansion.titles
            val baseThumbs = snapshot.importedItemThumbnails + expansion.thumbnails
            val mergedTitles = LinkedHashMap<String, String>(baseTitles).apply {
                resolvedPairs.forEach { (raw, resolved) ->
                    if (raw != resolved && !containsKey(resolved)) {
                        baseTitles[raw]?.let { put(resolved, it) }
                    }
                }
            }
            val mergedThumbs = LinkedHashMap<String, String?>(baseThumbs).apply {
                resolvedPairs.forEach { (raw, resolved) ->
                    if (raw != resolved && !containsKey(resolved)) {
                        baseThumbs[raw]?.let { put(resolved, it) }
                    }
                }
            }
            val result = libraryRepository.enqueueBulkBatch(
                folderName = resolvedFolder,
                rawUrls = readyUrls,
                quality = snapshot.selectedQuality,
                mediaType = snapshot.mediaType,
                audioFormat = snapshot.selectedAudioFormat,
                itemTitles = mergedTitles,
                itemThumbnails = mergedThumbs
            )
            val skippedPrivateCount = if (snapshot.excludePrivateLinks) {
                urls.size - filteredUrls.size
            } else {
                0
            }
            _uiState.update {
                it.copy(
                    isSubmitting = false,
                    isExpandingPlaylists = false,
                    folderName = resolvedFolder,
                    linksText = "",
                    duplicateUrls = emptySet(),
                    linkAnalyses = emptyList(),
                    importedItemTitles = emptyMap(),
                    importedItemThumbnails = emptyMap(),
                    isAnalyzingLinks = false,
                    feedbackMessage = buildString {
                        append("Lote en cola: ${result.newQueuedCount} nuevos")
                        if (result.skippedDuplicateCount > 0) {
                            append(" • ${result.skippedDuplicateCount} ya descargadas")
                        }
                        if (skippedPrivateCount > 0) {
                            append(" • $skippedPrivateCount privados omitidos")
                        }
                    }
                )
            }
        }
    }

    private suspend fun expandCollectionUrls(
        currentUrls: List<String>,
        collectionUrls: List<String>
    ): PlaylistExpansionOutcome {
        val collectionSet = collectionUrls.toHashSet()
        val expandedEntriesByCollection = linkedMapOf<String, List<com.cdgapp.plexoh.data.engines.ytdlp.FlatPlaylistEntry>>()
        val titles = linkedMapOf<String, String>()
        val thumbnails = linkedMapOf<String, String?>()
        var firstCollectionTitle: String? = null
        var addedVideosCount = 0
        var failedCount = 0
        var lastError: String? = null

        for (collectionUrl in collectionUrls) {
            youtubeDLMediaEngine.extractFlatPlaylist(collectionUrl)
                .onSuccess { res ->
                    expandedEntriesByCollection[collectionUrl] = res.entries
                    addedVideosCount += res.entries.size
                    if (firstCollectionTitle.isNullOrBlank() && !res.title.isNullOrBlank()) {
                        firstCollectionTitle = res.title
                    }
                    res.entries.forEach { entry ->
                        if (entry.title.isNotBlank()) titles[entry.url] = entry.title
                        if (!entry.thumbnailUrl.isNullOrBlank()) thumbnails[entry.url] = entry.thumbnailUrl
                    }
                }
                .onFailure { err ->
                    failedCount++
                    lastError = err.message
                }
        }

        val combinedUrls = buildList {
            currentUrls.forEach { url ->
                if (url in collectionSet) {
                    val entries = expandedEntriesByCollection[url]
                    if (!entries.isNullOrEmpty()) {
                        entries.forEach { add(it.url) }
                    } else {
                        add(url)
                    }
                } else {
                    add(url)
                }
            }
        }.distinct()

        return PlaylistExpansionOutcome(
            expandedUrls = combinedUrls,
            titles = titles,
            thumbnails = thumbnails,
            firstCollectionTitle = firstCollectionTitle,
            addedVideosCount = addedVideosCount,
            failedCount = failedCount,
            lastError = lastError
        )
    }

    private data class PlaylistExpansionOutcome(
        val expandedUrls: List<String>,
        val titles: Map<String, String>,
        val thumbnails: Map<String, String?>,
        val firstCollectionTitle: String?,
        val addedVideosCount: Int,
        val failedCount: Int,
        val lastError: String?
    )

    fun retryBatchFailed(batchId: String) {
        libraryRepository.retryBatchFailed(batchId)
        _uiState.update { it.copy(feedbackMessage = "Reintentando enlaces fallidos del lote") }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun refreshDuplicatePreview() {
        val urls = _uiState.value.parsedUrls
        viewModelScope.launch {
            val dupes = libraryRepository.findAlreadyDownloadedUrls(urls)
            _uiState.update { it.copy(duplicateUrls = dupes) }
        }
    }

    private fun scheduleLinkAnalysis(debounceMs: Long) {
        analysisJob?.cancel()
        val urls = _uiState.value.parsedUrls
        if (urls.isEmpty()) {
            _uiState.update { it.copy(linkAnalyses = emptyList(), isAnalyzingLinks = false) }
            return
        }

        val initial = urls.map { url ->
            val platform = SocialUrlNormalizer.detectPlatform(url)
            BulkLinkAnalysis(
                url = url,
                platform = platform,
                status = BulkLinkAccessStatus.CHECKING,
                mediaKindLabel = guessMediaKindLabel(url, platform),
                reason = "Verificando disponibilidad..."
            )
        }
        _uiState.update { it.copy(linkAnalyses = initial, isAnalyzingLinks = true) }

        analysisJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val semaphore = Semaphore(4)
            val (resolvedByRaw, alreadyDownloadedResolved, results) = withContext(Dispatchers.IO) {
                val resolvedMap = coroutineScope {
                    urls.map { rawUrl ->
                        async {
                            semaphore.withPermit {
                                val resolved = if (SocialUrlNormalizer.isShortShareRedirectCandidate(rawUrl)) {
                                    SocialUrlNormalizer.resolveShortShareUrl(rawUrl, okHttpClient)
                                } else {
                                    rawUrl
                                }
                                rawUrl to resolved
                            }
                        }
                    }.awaitAll().toMap()
                }
                val alreadyInDb = libraryRepository.findAlreadyDownloadedUrls(resolvedMap.values.distinct())
                val analyzed = coroutineScope {
                    urls.map { rawUrl ->
                        async {
                            val resolvedUrl = resolvedMap[rawUrl] ?: rawUrl
                            if (resolvedUrl in alreadyInDb) {
                                val platform = SocialUrlNormalizer.detectPlatform(resolvedUrl)
                                BulkLinkAnalysis(
                                    url = rawUrl,
                                    platform = platform,
                                    status = BulkLinkAccessStatus.ALREADY_IN_LIBRARY,
                                    mediaKindLabel = guessMediaKindLabel(resolvedUrl, platform),
                                    reason = "Ya está en tu Biblioteca o cola de descargas."
                                )
                            } else {
                                semaphore.withPermit {
                                    analyzeSingleLink(resolvedUrl).copy(url = rawUrl)
                                }
                            }
                        }
                    }.awaitAll()
                }
                Triple(resolvedMap, alreadyInDb, analyzed)
            }
            val duplicateRawUrls = urls.filter { rawUrl ->
                val resolvedUrl = resolvedByRaw[rawUrl] ?: rawUrl
                resolvedUrl in alreadyDownloadedResolved
            }.toSet()
            _uiState.update { current ->
                if (current.parsedUrls == urls) {
                    current.copy(
                        duplicateUrls = duplicateRawUrls,
                        linkAnalyses = results,
                        isAnalyzingLinks = false
                    )
                } else {
                    current
                }
            }
        }
    }

    private fun analyzeSingleLink(url: String): BulkLinkAnalysis {
        val platform = SocialUrlNormalizer.detectPlatform(url)
        val initialKind = guessMediaKindLabel(url, platform)
        val lowerUrl = url.lowercase(Locale.US)
        val cookieHeader = cookieManager.getCombinedCookieHeader(url)
        val hasIgSession = hasInstagramCookie(cookieHeader)
        val hasFbSession = hasFacebookCookie(cookieHeader)

        if (platform == "INSTAGRAM" && lowerUrl.contains("/stories/") && !hasIgSession) {
            return BulkLinkAnalysis(
                url = url,
                platform = platform,
                status = BulkLinkAccessStatus.PRIVATE_AUTH_REQUIRED,
                mediaKindLabel = "Historia IG",
                reason = "Las historias de Instagram requieren iniciar sesión."
            )
        }

        if (platform == "YOUTUBE" || platform == "TIKTOK") {
            return BulkLinkAnalysis(
                url = url,
                platform = platform,
                status = BulkLinkAccessStatus.PUBLIC_READY,
                mediaKindLabel = initialKind,
                reason = "Enlace público listo para descargar."
            )
        }

        return try {
            val referer = when (platform) {
                "INSTAGRAM" -> "https://www.instagram.com/"
                "FACEBOOK" -> "https://www.facebook.com/"
                else -> url
            }
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "es-ES,es;q=0.9,en-US;q=0.8,en;q=0.7")
                .header("Referer", referer)
                .apply {
                    if (!cookieHeader.isNullOrBlank()) {
                        header("Cookie", cookieHeader)
                    }
                }
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val finalUrl = response.request.url.toString().lowercase(Locale.US)
                val code = response.code
                val snippet = readSnippet(response)
                val lowerHtml = snippet.lowercase(Locale.US)

                if (code == 401 || code == 403 || isLoginRedirect(finalUrl)) {
                    return BulkLinkAnalysis(
                        url = url,
                        platform = platform,
                        status = BulkLinkAccessStatus.PRIVATE_AUTH_REQUIRED,
                        mediaKindLabel = initialKind,
                        reason = when (platform) {
                            "INSTAGRAM" -> "Requiere inicio de sesión en Instagram."
                            "FACEBOOK" -> "Requiere inicio de sesión en Facebook."
                            else -> "Acceso restringido (HTTP $code); requiere sesión."
                        }
                    )
                }

                if (platform == "INSTAGRAM") {
                    val igPrivate = lowerHtml.contains("this account is private") ||
                        lowerHtml.contains("esta cuenta es privada") ||
                        lowerHtml.contains("\"is_private\":true") ||
                        lowerHtml.contains("login_required") ||
                        lowerHtml.contains("accounts/login") ||
                        lowerHtml.contains("sorry, this page isn't available")
                    val hasMediaMarkers = lowerHtml.contains("og:video") ||
                        lowerHtml.contains("og:image") ||
                        lowerHtml.contains("display_url") ||
                        lowerHtml.contains("video_url") ||
                        lowerHtml.contains("cdninstagram")
                    val refinedKind = when {
                        lowerHtml.contains("og:video") || lowerHtml.contains("video_url") || lowerUrl.contains("/reel") -> "Video / Reel IG"
                        hasMediaMarkers && lowerUrl.contains("/p/") -> "Foto / Carrusel IG"
                        else -> initialKind
                    }
                    return if (igPrivate || (!hasMediaMarkers && !hasIgSession)) {
                        BulkLinkAnalysis(
                            url = url,
                            platform = platform,
                            status = BulkLinkAccessStatus.PRIVATE_AUTH_REQUIRED,
                            mediaKindLabel = refinedKind,
                            reason = if (hasIgSession) {
                                "Publicación privada o no disponible para esta cuenta."
                            } else {
                                "Requiere inicio de sesión o cookies de Instagram."
                            }
                        )
                    } else {
                        BulkLinkAnalysis(
                            url = url,
                            platform = platform,
                            status = BulkLinkAccessStatus.PUBLIC_READY,
                            mediaKindLabel = refinedKind,
                            reason = if (hasIgSession) "Accesible con tu sesión de Instagram." else "Enlace público listo para descargar."
                        )
                    }
                }

                if (platform == "FACEBOOK") {
                    val fbPrivate = lowerHtml.contains("id=\"login_form\"") ||
                        lowerHtml.contains("you must log in to continue") ||
                        lowerHtml.contains("log into facebook") ||
                        lowerHtml.contains("tienes que iniciar sesión") ||
                        lowerHtml.contains("inicia sesión para continuar") ||
                        lowerHtml.contains("this content isn't available right now") ||
                        lowerHtml.contains("content isn't available") ||
                        lowerHtml.contains("esta publicación no está disponible") ||
                        lowerHtml.contains("attachment may have been removed")
                    val hasFbMedia = lowerHtml.contains("og:video") ||
                        lowerHtml.contains("playable_url") ||
                        lowerHtml.contains("full_image") ||
                        lowerHtml.contains("photo_image") ||
                        lowerHtml.contains("viewer_image") ||
                        (lowerHtml.contains("og:image") && lowerHtml.contains("scontent"))
                    val isLikelyPhoto = socialImageExtractor.isLikelyFacebookPhotoUrl(url) ||
                        (!lowerHtml.contains("og:video") && !lowerHtml.contains("playable_url") &&
                            (lowerHtml.contains("full_image") || lowerHtml.contains("photo_image") || lowerHtml.contains("viewer_image")))
                    val refinedKind = if (isLikelyPhoto) "Foto / Imagen FB" else initialKind
                    return if (fbPrivate || (!hasFbMedia && !hasFbSession && lowerUrl.contains("/stories/"))) {
                        BulkLinkAnalysis(
                            url = url,
                            platform = platform,
                            status = BulkLinkAccessStatus.PRIVATE_AUTH_REQUIRED,
                            mediaKindLabel = refinedKind,
                            reason = if (hasFbSession) {
                                "Contenido privado o restringido en Facebook."
                            } else {
                                "Requiere inicio de sesión en Facebook."
                            }
                        )
                    } else {
                        BulkLinkAnalysis(
                            url = url,
                            platform = platform,
                            status = BulkLinkAccessStatus.PUBLIC_READY,
                            mediaKindLabel = refinedKind,
                            reason = if (hasFbSession) "Accesible con tu sesión de Facebook." else "Enlace público listo para descargar."
                        )
                    }
                }

                BulkLinkAnalysis(
                    url = url,
                    platform = platform,
                    status = BulkLinkAccessStatus.PUBLIC_READY,
                    mediaKindLabel = initialKind,
                    reason = "Enlace público listo para descargar."
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            val requiresCookieFallback = (platform == "INSTAGRAM" && !hasIgSession && lowerUrl.contains("/stories/")) ||
                (platform == "FACEBOOK" && !hasFbSession && lowerUrl.contains("/stories/"))
            BulkLinkAnalysis(
                url = url,
                platform = platform,
                status = if (requiresCookieFallback) {
                    BulkLinkAccessStatus.PRIVATE_AUTH_REQUIRED
                } else {
                    BulkLinkAccessStatus.PUBLIC_READY
                },
                mediaKindLabel = initialKind,
                reason = if (requiresCookieFallback) {
                    "Requiere inicio de sesión para acceder."
                } else {
                    "Listo para intentar descarga."
                }
            )
        }
    }

    private fun readSnippet(response: okhttp3.Response): String {
        val body = response.body ?: return ""
        val reader = InputStreamReader(body.byteStream(), Charsets.UTF_8)
        val buf = CharArray(96 * 1024)
        var total = 0
        while (total < buf.size) {
            val read = reader.read(buf, total, buf.size - total)
            if (read <= 0) break
            total += read
        }
        return String(buf, 0, total)
    }

    private fun isLoginRedirect(finalUrl: String): Boolean =
        finalUrl.contains("/accounts/login") ||
            finalUrl.contains("/login.php") ||
            finalUrl.contains("facebook.com/login") ||
            finalUrl.contains("/checkpoint/") ||
            finalUrl.contains("/challenge/")

    private fun hasInstagramCookie(cookieHeader: String?): Boolean {
        val raw = cookieHeader.orEmpty().lowercase(Locale.US)
        return raw.contains("sessionid=") || raw.contains("ds_user_id=")
    }

    private fun hasFacebookCookie(cookieHeader: String?): Boolean {
        val raw = cookieHeader.orEmpty().lowercase(Locale.US)
        return raw.contains("c_user=") && raw.contains("xs=")
    }

    private fun guessMediaKindLabel(url: String, platform: String): String {
        val lower = url.lowercase(Locale.US)
        return when {
            socialImageExtractor.isLikelyFacebookPhotoUrl(url) -> "Foto FB"
            platform == "FACEBOOK" && (lower.contains("/reel") || lower.contains("/watch") || lower.contains("/videos")) -> "Video / Reel FB"
            platform == "FACEBOOK" -> "Post / Media FB"
            platform == "INSTAGRAM" && (lower.contains("/reel") || lower.contains("/tv/")) -> "Reel / Video IG"
            platform == "INSTAGRAM" && lower.contains("/p/") -> "Foto / Post IG"
            platform == "INSTAGRAM" -> "Instagram"
            platform == "YOUTUBE" && SocialUrlNormalizer.isExpandableYouTubeCollectionUrl(url) -> "Playlist / Canal YT"
            platform == "YOUTUBE" -> "YouTube"
            platform == "TIKTOK" -> "TikTok"
            else -> "Enlace"
        }
    }

    private fun resolveTxtDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        return uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
    }

    private fun sanitizeFolderNameFromTxt(rawFileName: String?): String? {
        val trimmed = rawFileName?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val withoutExt = trimmed.replace(TXT_EXTENSION_REGEX, "")
        val sanitized = withoutExt
            .replace(INVALID_FOLDER_CHARS_REGEX, "_")
            .trim()
        return sanitized.takeIf { it.isNotBlank() }
    }

    private companion object {
        val TXT_EXTENSION_REGEX = Regex("""\.txt$""", RegexOption.IGNORE_CASE)
        val INVALID_FOLDER_CHARS_REGEX = Regex("""[\\/:*?"<>|]""")
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
