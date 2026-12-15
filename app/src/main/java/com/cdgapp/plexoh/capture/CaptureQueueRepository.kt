package com.cdgapp.plexoh.capture

import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.local.CapturedLinkDao
import com.cdgapp.plexoh.data.local.CapturedLinkEntity
import com.cdgapp.plexoh.data.local.DownloadDao
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.model.BulkBatchMediaType
import com.cdgapp.plexoh.domain.model.BulkQualityOption
import com.cdgapp.plexoh.domain.model.CapturedLinkItem
import com.cdgapp.plexoh.domain.model.DuplicateMediaMatch
import com.cdgapp.plexoh.domain.model.ExistingMediaLocation
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaMetadata
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

data class CaptureInsertResult(
    val addedCount: Int,
    val duplicateCount: Int,
    val totalPendingCount: Int,
    val firstDetectedSocialMetadata: MediaMetadata? = null,
    val alreadyInLibraryCount: Int = 0
)

@Singleton
class CaptureQueueRepository @Inject constructor(
    private val capturedLinkDao: CapturedLinkDao,
    private val downloadDao: DownloadDao,
    private val watchLaterDao: WatchLaterDao,
    private val libraryRepository: LibraryRepository,
    private val mediaExtractorEngine: MediaExtractorEngine,
    private val preferences: PlexohPreferences,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                DiagnosticLogger.record("CaptureQueue", "Error en cola de captura", throwable)
            }
        }
    )
    private val analysisSemaphore = Semaphore(2)
    private val socialExtractionMutex = Mutex()
    @Volatile
    private var lastSocialExtractionAtMillis = 0L
    private val analysisAttempts = mutableMapOf<String, Int>()

    init {
        scope.launch {
            runCatching {
                capturedLinkDao.getAllSnapshot()
                    .filter { entity ->
                        entity.status == "PENDING" &&
                            entity.analysisStatus in setOf("PENDING", "FAILED", "ANALYZING")
                    }
                    .take(20)
                    .forEach { entity ->
                        launchLinkAnalysis(entity.id, entity.normalizedUrl, entity.platform)
                    }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                DiagnosticLogger.record("CaptureQueue", "Error leyendo enlaces pendientes", err)
            }
        }
    }

    fun release() {
        scope.cancel()
    }

    private val _socialDetectionEvents = MutableSharedFlow<MediaMetadata>()
    val socialDetectionEvents: SharedFlow<MediaMetadata> = _socialDetectionEvents.asSharedFlow()

    private val completedDedupSignatures = downloadDao.observeCompletedDownloads()
        .catch { emit(emptyList()) }
        .map { completed ->
            completed.flatMapTo(HashSet()) { item ->
                val norm = SocialUrlNormalizer.normalize(item.sourceUrl)
                val dedupNorm = SocialUrlNormalizer.normalizeForDeduplication(item.sourceUrl)
                val key = item.canonicalMediaKey
                    ?: SocialUrlNormalizer.extractCanonicalMediaKey(item.sourceUrl)
                listOfNotNull(norm, dedupNorm, key)
            }
        }
        .distinctUntilChanged()

    val items: StateFlow<List<CapturedLinkItem>> = combine(
        capturedLinkDao.observeAll().catch { emit(emptyList()) },
        completedDedupSignatures
    ) { captured, completedKeys ->
        captured.map { entity ->
            val entityKey = entity.canonicalMediaKey
                ?: SocialUrlNormalizer.extractCanonicalMediaKey(entity.normalizedUrl)
            val entityDedup = SocialUrlNormalizer.normalizeForDeduplication(entity.normalizedUrl)
            val isDuplicate = entity.normalizedUrl in completedKeys ||
                entityDedup in completedKeys ||
                (entityKey != null && entityKey in completedKeys)
            CapturedLinkItem(
                id = entity.id,
                rawUrl = entity.rawUrl,
                normalizedUrl = entity.normalizedUrl,
                platform = entity.platform,
                titleHint = entity.titleHint,
                source = entity.source,
                status = entity.status,
                capturedAtMillis = entity.capturedAtMillis,
                isDuplicateInLibrary = isDuplicate,
                thumbnailUrl = entity.thumbnailUrl,
                author = entity.author,
                durationSeconds = entity.durationSeconds,
                maxQualityLabel = entity.maxQualityLabel,
                availableQualities = decodeQualitiesJson(entity.availableQualitiesJson),
                analysisStatus = entity.analysisStatus,
                analysisError = entity.analysisError
            )
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingCount: StateFlow<Int> = capturedLinkDao.observePendingCount()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)

    suspend fun findDuplicateInCaptureQueue(rawUrl: String): DuplicateMediaMatch? = withContext(Dispatchers.IO) {
        val normalized = SocialUrlNormalizer.normalize(rawUrl)
        if (normalized.isBlank()) return@withContext null
        val canonicalKey = SocialUrlNormalizer.extractCanonicalMediaKey(normalized)
        val direct = capturedLinkDao.findByUrlOrCanonicalKey(normalized, canonicalKey)
        val matched = direct ?: findCapturedLegacyMatch(normalized, canonicalKey) ?: return@withContext null

        DuplicateMediaMatch(
            location = ExistingMediaLocation.CAPTURE_QUEUE,
            title = matched.titleHint?.takeIf { it.isNotBlank() } ?: "${matched.platform} en Cola de Captura",
            normalizedUrl = matched.normalizedUrl
        )
    }

    suspend fun captureFromText(
        rawText: String,
        source: String,
        titleHint: String? = null,
        analyzeSocial: Boolean = true
    ): CaptureInsertResult = withContext(Dispatchers.IO) {
        val urls = SocialUrlNormalizer.extractAllHttpUrls(rawText)
        if (urls.isEmpty()) {
            return@withContext CaptureInsertResult(
                addedCount = 0,
                duplicateCount = 0,
                totalPendingCount = capturedLinkDao.countPending()
            )
        }

        var added = 0
        var dupes = 0
        var alreadyInLibrary = 0
        val seenTokens = HashSet<String>()
        val cleanHint = titleHint?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("http", true) }

        for (rawNormalized in urls) {
            val resolvedUrl = if (SocialUrlNormalizer.isShortShareRedirectCandidate(rawNormalized)) {
                SocialUrlNormalizer.resolveShortShareUrl(rawNormalized, okHttpClient)
            } else {
                rawNormalized
            }
            val canonicalKey = SocialUrlNormalizer.extractCanonicalMediaKey(resolvedUrl)
            val dedupToken = canonicalKey ?: SocialUrlNormalizer.normalizeForDeduplication(resolvedUrl)
            if (!seenTokens.add(dedupToken)) {
                dupes += 1
                continue
            }

            if (libraryRepository.findExistingDownloadOrQueueMatch(resolvedUrl) != null) {
                alreadyInLibrary += 1
                continue
            }

            val existing = capturedLinkDao.findByUrlOrCanonicalKey(resolvedUrl, canonicalKey)
                ?: findCapturedLegacyMatch(resolvedUrl, canonicalKey)
            if (existing != null) {
                dupes += 1
                if (analyzeSocial && (existing.analysisStatus == "PENDING" || existing.analysisStatus == "FAILED")) {
                    launchLinkAnalysis(existing.id, existing.normalizedUrl, existing.platform)
                }
                continue
            }

            val platform = SocialUrlNormalizer.detectPlatform(resolvedUrl)
            val entity = CapturedLinkEntity(
                id = UUID.randomUUID().toString(),
                rawUrl = rawText.trim(),
                normalizedUrl = resolvedUrl,
                platform = platform,
                titleHint = cleanHint,
                source = source,
                status = "PENDING",
                analysisStatus = if (analyzeSocial) "ANALYZING" else "PENDING",
                canonicalMediaKey = canonicalKey
            )
            val rowId = capturedLinkDao.insertIgnore(entity)
            if (rowId != -1L) {
                added += 1
                if (analyzeSocial) {
                    launchLinkAnalysis(entity.id, resolvedUrl, platform)
                }
            } else {
                dupes += 1
                val fallback = capturedLinkDao.findByNormalizedUrl(resolvedUrl)
                if (fallback != null && analyzeSocial && (fallback.analysisStatus == "PENDING" || fallback.analysisStatus == "FAILED")) {
                    launchLinkAnalysis(fallback.id, fallback.normalizedUrl, fallback.platform)
                }
            }
        }

        CaptureInsertResult(
            addedCount = added,
            duplicateCount = dupes,
            totalPendingCount = capturedLinkDao.countPending(),
            firstDetectedSocialMetadata = null,
            alreadyInLibraryCount = alreadyInLibrary
        )
    }

    private suspend fun findCapturedLegacyMatch(
        normalized: String,
        canonicalKey: String?
    ): CapturedLinkEntity? {
        val inputDedup = SocialUrlNormalizer.normalizeForDeduplication(normalized)
        return capturedLinkDao.getAllSnapshot().firstOrNull { entity ->
            val entityDedup = SocialUrlNormalizer.normalizeForDeduplication(entity.normalizedUrl)
            val entityKey = entity.canonicalMediaKey
                ?: SocialUrlNormalizer.extractCanonicalMediaKey(entity.normalizedUrl)
            entityDedup == inputDedup || (canonicalKey != null && entityKey == canonicalKey)
        }
    }

    fun reanalyzeItem(id: String) {
        scope.launch {
            val entity = capturedLinkDao.getById(id) ?: return@launch
            launchLinkAnalysis(entity.id, entity.normalizedUrl, entity.platform)
        }
    }

    private fun launchLinkAnalysis(id: String, normalizedUrl: String, platform: String) {
        scope.launch {
            analysisSemaphore.withPermit {
                capturedLinkDao.markAnalyzing(id)
                val attempt = synchronized(analysisAttempts) {
                    if ((analysisAttempts[id] ?: 0) >= MAX_ANALYSIS_ATTEMPTS) {
                        -1
                    } else {
                        val next = (analysisAttempts[id] ?: 0) + 1
                        analysisAttempts[id] = next
                        next
                    }
                }
                if (attempt == -1) {
                    capturedLinkDao.updateAnalysisFailure(
                        id = id,
                        error = "Análisis agotado después de $MAX_ANALYSIS_ATTEMPTS intentos"
                    )
                    return@launch
                }
                val runExtract: suspend () -> Result<MediaMetadata> = {
                    withTimeoutOrNull(35_000L) {
                        mediaExtractorEngine.extractMetadata(normalizedUrl)
                    } ?: Result.failure(IllegalStateException("Tiempo de espera agotado al analizar"))
                }
                val result = if (platform == "YOUTUBE" || platform == "WEB") {
                    runExtract()
                } else {
                    socialExtractionMutex.withLock {
                        val elapsed = System.currentTimeMillis() - lastSocialExtractionAtMillis
                        val targetCooldownMs = META_EXTRACTION_COOLDOWN_MS + Random.nextLong(0L, 701L)
                        val waitMs = targetCooldownMs - elapsed
                        if (lastSocialExtractionAtMillis > 0L && waitMs > 0L) {
                            delay(waitMs)
                        }
                        try {
                            runExtract()
                        } finally {
                            lastSocialExtractionAtMillis = System.currentTimeMillis()
                        }
                    }
                }
                result.onSuccess { metadata ->
                    synchronized(analysisAttempts) {
                        analysisAttempts.remove(id)
                    }
                    val maxQuality = resolveMaxQualityLabel(metadata)
                    val encodedOptions = encodeQualitiesJson(metadata.videoOptions)
                    capturedLinkDao.updateAnalysisResult(
                        id = id,
                        title = metadata.title.takeIf { it.isNotBlank() } ?: "$platform Video",
                        thumbnailUrl = metadata.thumbnailUrl,
                        author = metadata.authorOrSite.takeIf { it.isNotBlank() },
                        durationSeconds = metadata.durationSeconds.coerceAtLeast(0L),
                        maxQualityLabel = maxQuality,
                        availableQualitiesJson = encodedOptions
                    )
                    _socialDetectionEvents.emit(metadata)
                }.onFailure { err ->
                    val exhausted = synchronized(analysisAttempts) {
                        (analysisAttempts[id] ?: attempt) >= MAX_ANALYSIS_ATTEMPTS
                    }
                    capturedLinkDao.updateAnalysisFailure(
                        id = id,
                        error = if (exhausted) {
                            "Análisis agotado después de $MAX_ANALYSIS_ATTEMPTS intentos: ${err.message ?: "No se pudieron obtener metadatos"}"
                        } else {
                            err.message ?: "No se pudieron obtener metadatos"
                        }
                    )
                }
            }
        }
    }

    suspend fun enqueueSingleItem(
        id: String,
        audioOnly: Boolean,
        selectedFormat: MediaFormatOption? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val single = capturedLinkDao.getById(id) ?: return@withContext false
        val option = selectedFormat ?: buildDefaultFormatOption(
            audioOnly = audioOnly,
            quality = preferences.state.value.defaultBulkQuality
        )
        libraryRepository.enqueueDownload(
            sourceUrl = single.normalizedUrl,
            title = single.titleHint?.takeIf { it.isNotBlank() } ?: "${single.platform} Video",
            format = option,
            isBatch = false
        )
        capturedLinkDao.updateStatusForIds(listOf(single.id), "QUEUED")
        true
    }

    suspend fun enqueueSelectedForDownload(
        ids: List<String>,
        audioOnly: Boolean,
        quality: BulkQualityOption = preferences.state.value.defaultBulkQuality
    ): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        val snapshot = capturedLinkDao.getAllSnapshot().filter { it.id in ids }
        if (snapshot.isEmpty()) return@withContext 0

        if (snapshot.size == 1) {
            val single = snapshot.first()
            val option = buildDefaultFormatOption(audioOnly = audioOnly, quality = quality)
            libraryRepository.enqueueDownload(
                sourceUrl = single.normalizedUrl,
                title = single.titleHint?.takeIf { it.isNotBlank() } ?: "${single.platform} Video",
                format = option,
                isBatch = false
            )
            capturedLinkDao.updateStatusForIds(listOf(single.id), "QUEUED")
            1
        } else {
            val titlesMap = snapshot.associate { link ->
                link.normalizedUrl to (link.titleHint?.takeIf { it.isNotBlank() } ?: "${link.platform} Video")
            }
            val thumbsMap = snapshot.associate { link ->
                link.normalizedUrl to link.thumbnailUrl
            }
            val result = libraryRepository.enqueueBulkBatch(
                folderName = "Cola_Captura",
                rawUrls = snapshot.map { it.normalizedUrl },
                quality = quality,
                mediaType = if (audioOnly) BulkBatchMediaType.AUDIO else BulkBatchMediaType.VIDEO,
                audioFormat = preferences.state.value.defaultMusicAudioFormat,
                itemTitles = titlesMap,
                itemThumbnails = thumbsMap
            )
            capturedLinkDao.updateStatusForIds(snapshot.map { it.id }, "QUEUED")
            result.newQueuedCount
        }
    }

    private fun buildDefaultFormatOption(audioOnly: Boolean, quality: BulkQualityOption): MediaFormatOption {
        val audioFmt = preferences.state.value.defaultMusicAudioFormat
        return if (audioOnly) {
            MediaFormatOption(
                id = "cap_audio_${audioFmt.extension}",
                label = audioFmt.label,
                extension = audioFmt.extension,
                category = MediaCategory.AUDIO,
                resolution = audioFmt.bitrateHint,
                estimatedSizeBytes = 6_000_000L,
                estimatedSizeLabel = "~6.0 MB",
                requiresMuxing = true
            )
        } else {
            val resolvedRes = when (quality) {
                BulkQualityOption.BEST -> "BEST"
                BulkQualityOption.P1080 -> "1080p"
                BulkQualityOption.P720 -> "720p"
            }
            MediaFormatOption(
                id = "cap_video_${quality.tag}",
                label = if (quality == BulkQualityOption.BEST) "Máxima calidad MP4" else "${quality.tag} MP4",
                extension = "mp4",
                category = MediaCategory.VIDEO,
                resolution = resolvedRes,
                estimatedSizeBytes = 25_000_000L,
                estimatedSizeLabel = "~25.0 MB",
                requiresMuxing = true
            )
        }
    }

    suspend fun saveSelectedToWatchLater(
        ids: List<String>,
        playlistName: String = "Ver Después"
    ): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        val snapshot = capturedLinkDao.getAllSnapshot().filter { it.id in ids }
        if (snapshot.isEmpty()) return@withContext 0
        val cleanPlaylist = playlistName.trim().ifBlank { "Ver Después" }
        val entities = snapshot.map { link ->
            WatchLaterEntity(
                id = UUID.randomUUID().toString(),
                title = link.titleHint?.takeIf { it.isNotBlank() }
                    ?: "${link.platform} • ${link.normalizedUrl.substringAfterLast('/').take(28)}",
                streamUrl = link.normalizedUrl,
                pageUrl = link.normalizedUrl,
                protocol = "URL",
                resolution = link.maxQualityLabel,
                playlistName = cleanPlaylist,
                platform = link.platform,
                durationSeconds = link.durationSeconds
            )
        }
        watchLaterDao.upsertAll(entities)
        capturedLinkDao.updateStatusForIds(snapshot.map { it.id }, "SAVED")
        entities.size
    }

    suspend fun buildTxtExport(ids: List<String>): String = withContext(Dispatchers.IO) {
        val snapshot = capturedLinkDao.getAllSnapshot()
        val chosen = if (ids.isEmpty()) snapshot else snapshot.filter { it.id in ids }
        chosen.joinToString("\n") { it.normalizedUrl }
    }

    suspend fun removeIds(ids: List<String>) = withContext(Dispatchers.IO) {
        if (ids.isNotEmpty()) {
            capturedLinkDao.deleteByIds(ids)
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        capturedLinkDao.clearAll()
    }

    private fun resolveMaxQualityLabel(metadata: MediaMetadata): String? {
        val maxHeight = metadata.videoOptions.mapNotNull { opt ->
            DIGITS_REGEX.find(opt.resolution ?: opt.label)?.value?.toIntOrNull()
        }.maxOrNull()
        return when {
            maxHeight == null -> metadata.videoOptions.firstOrNull()?.label
            maxHeight >= 2160 -> "4K (${maxHeight}p)"
            else -> "${maxHeight}p"
        }
    }

    private fun encodeQualitiesJson(options: List<MediaFormatOption>): String? {
        if (options.isEmpty()) return null
        val arr = JSONArray()
        options.take(8).forEach { opt ->
            arr.put(
                JSONObject().apply {
                    put("id", opt.id)
                    put("label", opt.label)
                    put("extension", opt.extension)
                    put("category", opt.category.name)
                    put("resolution", opt.resolution ?: opt.label)
                    put("estimatedSizeBytes", opt.estimatedSizeBytes)
                    put("estimatedSizeLabel", opt.estimatedSizeLabel)
                    put("requiresMuxing", opt.requiresMuxing)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeQualitiesJson(raw: String?): List<MediaFormatOption> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                val cat = runCatching {
                    MediaCategory.valueOf(obj.optString("category", MediaCategory.VIDEO.name))
                }.getOrDefault(MediaCategory.VIDEO)
                MediaFormatOption(
                    id = obj.optString("id"),
                    label = obj.optString("label"),
                    extension = obj.optString("extension", "mp4"),
                    category = cat,
                    resolution = obj.optString("resolution").takeIf { it.isNotBlank() },
                    estimatedSizeBytes = obj.optLong("estimatedSizeBytes", 0L),
                    estimatedSizeLabel = obj.optString("estimatedSizeLabel"),
                    requiresMuxing = obj.optBoolean("requiresMuxing", true)
                )
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val META_EXTRACTION_COOLDOWN_MS = 3_800L
        const val MAX_ANALYSIS_ATTEMPTS = 3
        val DIGITS_REGEX = Regex("""\d+""")
    }
}
