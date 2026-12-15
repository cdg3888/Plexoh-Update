package com.cdgapp.plexoh.data.repository

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.room.withTransaction
import androidx.work.*
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.memory.MemoryCache
import com.cdgapp.plexoh.data.local.*
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.data.worker.MediaDownloadWorker
import com.cdgapp.plexoh.data.worker.VideoThumbnailExtractor
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.model.*
import com.yausername.youtubedl_android.YoutubeDL
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class RoomLibraryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: PlexohDatabase,
    private val downloadDao: DownloadDao,
    private val bulkBatchDao: BulkBatchDao,
    private val preferences: PlexohPreferences
) : LibraryRepository {

    private val repoExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        if (throwable !is CancellationException) {
            Log.w("RoomLibraryRepository", "Error en operación en segundo plano", throwable)
        }
    }
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + repoExceptionHandler)
    private val workManager by lazy { WorkManager.getInstance(context) }
    private val folderScanMutex = Mutex()

    private val missingLocalIds = MutableStateFlow<Set<String>>(emptySet())
    private val _needsDownloadsFolderAccess = MutableStateFlow(false)
    override val needsDownloadsFolderAccess: StateFlow<Boolean> = _needsDownloadsFolderAccess.asStateFlow()

    init {
        repoScope.launch {
            runCatching { recoverInterruptedDownloads() }
            runCatching { scanAndImportDownloadsFolderInternal(treeUriString = null) }
        }
    }

    internal fun release() {
        repoScope.cancel()
    }

    internal suspend fun recoverInterruptedDownloads() = withContext(Dispatchers.IO) {
        val activeOrProcessing = downloadDao.getActiveOrCompletedSnapshot().filter {
            it.status == MediaDownloadWorker.STATUS_DOWNLOADING ||
                it.status == MediaDownloadWorker.STATUS_PROCESSING
        }
        if (activeOrProcessing.isEmpty()) return@withContext
        for (item in activeOrProcessing) {
            val isScheduledOrRunning = runCatching {
                workManager.getWorkInfosForUniqueWork("plexoh_dl_${item.id}").get().any { info ->
                    info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED
                }
            }.getOrDefault(false)
            if (!isScheduledOrRunning) {
                downloadDao.updateStatus(
                    id = item.id,
                    status = MediaDownloadWorker.STATUS_PAUSED,
                    errorMessage = "Descarga interrumpida; toca reintentar"
                )
            }
        }
    }

    override val activeDownloads: StateFlow<List<DownloadProgress>> =
        downloadDao.observeActiveDownloads()
            .distinctUntilChanged()
            .map { entities ->
                entities
                    .map(::entityToProgress)
                    .distinctBy { it.downloadId }
            }
            .stateIn(repoScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override val completedItems: StateFlow<List<LibraryItem>> =
        combine(
            downloadDao.observeCompletedDownloads().distinctUntilChanged(),
            missingLocalIds
        ) { entities, missingIds ->
            entities
                .map { entity -> entityToLibraryItem(entity, isAvailable = entity.id !in missingIds && !entity.localFilePath.isNullOrBlank()) }
                .distinctBy { it.id }
        }.stateIn(repoScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override val bulkBatches: StateFlow<List<BulkBatchSummary>> =
        bulkBatchDao.observeAllBatches()
            .map { list -> list.map(::entityToBatchSummary).distinctBy { it.id } }
            .stateIn(repoScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override fun enqueueDownload(
        sourceUrl: String,
        title: String,
        format: MediaFormatOption,
        isBatch: Boolean,
        headers: Map<String, String>,
        secondarySourceUrl: String?,
        thumbnailUrl: String?
    ) {
        val id = UUID.randomUUID().toString()
        val baseDir = resolvePlexohBaseDir()
        val normalizedUrl = SocialUrlNormalizer.normalize(sourceUrl)
        val entity = DownloadItemEntity(
            id = id,
            sourceUrl = normalizedUrl,
            title = title,
            localFilePath = null,
            format = format.extension,
            resolution = format.resolution ?: format.extension.uppercase(),
            sizeBytes = format.estimatedSizeBytes,
            category = if (format.category == MediaCategory.AUDIO) "MUSIC" else "VIDEO",
            status = MediaDownloadWorker.STATUS_QUEUED,
            progress = 0,
            batchId = if (isBatch) "manual_batch" else null,
            outputDirectory = baseDir.absolutePath,
            headersJson = HeaderJsonCodec.encode(headers),
            secondarySourceUrl = secondarySourceUrl,
            platform = SocialUrlNormalizer.detectPlatform(normalizedUrl),
            thumbnailPath = thumbnailUrl?.takeIf { it.isNotBlank() },
            canonicalMediaKey = SocialUrlNormalizer.extractCanonicalMediaKey(normalizedUrl)
        )
        repoScope.launch {
            downloadDao.upsert(entity)
            enqueueWork(id)
        }
    }

    override suspend fun saveLocalDownloadBytes(
        bytes: ByteArray,
        fileName: String,
        mimeType: String?,
        sourceUrl: String
    ): Result<LibraryItem> = withContext(Dispatchers.IO) {
        runCatching {
            require(bytes.isNotEmpty()) { "El archivo descargado está vacío" }

            val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
            val mimeExt = cleanMime.takeIf { it.isNotBlank() }?.let {
                MimeTypeMap.getSingleton().getExtensionFromMimeType(it)?.lowercase(Locale.US)
            }.orEmpty()

            val sanitizedRaw = fileName.trim()
                .substringAfterLast('/')
                .replace(Regex("""[\\/:*?"<>|]"""), "_")
                .ifBlank { "descarga" }

            val rawExt = sanitizedRaw.substringAfterLast('.', "").lowercase(Locale.US)
            val resolvedExt = when {
                rawExt.isNotBlank() && rawExt != "bin" && rawExt.length <= 10 -> rawExt
                mimeExt.isNotBlank() -> mimeExt
                rawExt.isNotBlank() && rawExt.length <= 10 -> rawExt
                else -> "bin"
            }

            val baseTitle = if (sanitizedRaw.contains('.')) {
                sanitizedRaw.substringBeforeLast('.').ifBlank { "descarga" }
            } else {
                sanitizedRaw
            }.take(160)

            val baseDir = resolvePlexohBaseDir()
            var targetFile = File(baseDir, "$baseTitle.$resolvedExt")
            var suffix = 1
            while (targetFile.exists()) {
                targetFile = File(baseDir, "${baseTitle}_$suffix.$resolvedExt")
                suffix++
            }
            targetFile.writeBytes(bytes)

            val resolvedMime = cleanMime.ifBlank {
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(resolvedExt) ?: "application/octet-stream"
            }
            val exportedUri = exportLocalFileToPublicDownloads(targetFile, resolvedMime)
            val finalLocation = exportedUri?.toString() ?: targetFile.absolutePath

            val category = when {
                resolvedMime.startsWith("audio/") || resolvedExt in AUDIO_EXTENSIONS -> "MUSIC"
                resolvedMime.startsWith("image/") || resolvedExt in IMAGE_EXTENSIONS -> "IMAGE"
                resolvedMime.startsWith("video/") || resolvedExt in setOf("mp4", "mkv", "webm", "avi", "mov", "flv", "3gp") -> "VIDEO"
                else -> "OTHERS"
            }
            val id = UUID.randomUUID().toString()
            val safeSourceUrl = when {
                sourceUrl.startsWith("data:", ignoreCase = true) ->
                    "data:${resolvedMime.ifBlank { "application/octet-stream" }};id=$id"
                sourceUrl.isBlank() -> "local://$id/$baseTitle.$resolvedExt"
                else -> sourceUrl.take(512)
            }
            val entity = DownloadItemEntity(
                id = id,
                sourceUrl = safeSourceUrl,
                title = baseTitle,
                localFilePath = finalLocation,
                format = resolvedExt,
                resolution = if (category == "IMAGE") "IMG" else resolvedExt.uppercase(Locale.US),
                sizeBytes = bytes.size.toLong(),
                category = category,
                status = MediaDownloadWorker.STATUS_COMPLETED,
                progress = 100,
                speedLabel = "Completado",
                outputDirectory = baseDir.absolutePath,
                platform = "WEB",
                downloadedBytes = bytes.size.toLong(),
                thumbnailPath = if (category == "IMAGE") finalLocation else null
            )
            downloadDao.upsert(entity)
            entityToLibraryItem(entity, isAvailable = true)
        }
    }

    private fun exportLocalFileToPublicDownloads(file: File, mimeType: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        var inserted: Uri? = null
        return try {
            val baseFolder = preferences.state.value.downloadSubfolder
                .trim()
                .replace(Regex("""[\\/:*?"<>|]"""), "_")
                .ifBlank { "Plexoh" }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$baseFolder")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return null
            inserted = uri
            val out = context.contentResolver.openOutputStream(uri)
                ?: error("No se pudo abrir flujo de salida MediaStore para ${file.name}")
            out.use { stream ->
                file.inputStream().use { input -> input.copyTo(stream, bufferSize = 64 * 1024) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            file.delete()
            uri
        } catch (_: Exception) {
            inserted?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            null
        }
    }

    override suspend fun findAlreadyDownloadedUrls(urls: List<String>): Set<String> = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext emptySet()
        val normalizedInputs = urls.map { SocialUrlNormalizer.normalize(it) }.filter { it.isNotBlank() }
        if (normalizedInputs.isEmpty()) return@withContext emptySet()

        val matchedUrls = normalizedInputs.chunked(500)
            .flatMap { downloadDao.findExistingOrQueuedUrls(it) }
            .toHashSet()

        val inputKeyPairs = normalizedInputs.mapNotNull { url ->
            SocialUrlNormalizer.extractCanonicalMediaKey(url)?.let { key -> url to key }
        }
        val keys = inputKeyPairs.map { it.second }.distinct()
        val matchedKeys = if (keys.isNotEmpty()) {
            keys.chunked(500)
                .flatMap { downloadDao.findExistingOrQueuedCanonicalKeys(it) }
                .toHashSet()
        } else {
            hashSetOf()
        }

        // Legacy fallback for rows saved prior to canonicalMediaKey column
        if (keys.any { it !in matchedKeys } || normalizedInputs.any { it !in matchedUrls }) {
            val activeOrCompleted = downloadDao.getActiveOrCompletedSnapshot()
            for (entity in activeOrCompleted) {
                val entityNorm = SocialUrlNormalizer.normalize(entity.sourceUrl)
                if (entityNorm in normalizedInputs) {
                    matchedUrls.add(entityNorm)
                }
                val entityKey = entity.canonicalMediaKey
                    ?: SocialUrlNormalizer.extractCanonicalMediaKey(entity.sourceUrl)
                if (entityKey != null && entityKey in keys) {
                    matchedKeys.add(entityKey)
                }
            }
        }

        val result = HashSet<String>(matchedUrls)
        inputKeyPairs.forEach { (url, key) ->
            if (key in matchedKeys) result.add(url)
        }
        result
    }

    override suspend fun findExistingDownloadOrQueueMatch(rawUrl: String): DuplicateMediaMatch? = withContext(Dispatchers.IO) {
        val normalized = SocialUrlNormalizer.normalize(rawUrl)
        if (normalized.isBlank()) return@withContext null
        val canonicalKey = SocialUrlNormalizer.extractCanonicalMediaKey(normalized)
        val directMatch = downloadDao.findActiveOrCompletedMatch(normalized, canonicalKey)
        val matchedEntity = directMatch ?: downloadDao.getActiveOrCompletedSnapshot().firstOrNull { entity ->
            val entityNorm = SocialUrlNormalizer.normalizeForDeduplication(entity.sourceUrl)
            val inputDedup = SocialUrlNormalizer.normalizeForDeduplication(normalized)
            val entityKey = entity.canonicalMediaKey
                ?: SocialUrlNormalizer.extractCanonicalMediaKey(entity.sourceUrl)
            entityNorm == inputDedup || (canonicalKey != null && entityKey == canonicalKey)
        } ?: return@withContext null

        val location = if (matchedEntity.status == MediaDownloadWorker.STATUS_COMPLETED) {
            ExistingMediaLocation.LIBRARY_COMPLETED
        } else {
            ExistingMediaLocation.DOWNLOAD_QUEUE
        }
        DuplicateMediaMatch(
            location = location,
            title = matchedEntity.title,
            normalizedUrl = matchedEntity.sourceUrl
        )
    }

    override suspend fun enqueueBulkBatch(
        folderName: String,
        rawUrls: List<String>,
        quality: BulkQualityOption,
        mediaType: BulkBatchMediaType,
        audioFormat: AudioQualityFormat,
        itemTitles: Map<String, String>,
        itemThumbnails: Map<String, String?>
    ): BulkEnqueueResult = database.withTransaction {
        val normalizedUrls = rawUrls
            .map { SocialUrlNormalizer.normalize(it) }
            .filter { it.isNotBlank() }
            .distinctBy { SocialUrlNormalizer.extractCanonicalMediaKey(it) ?: SocialUrlNormalizer.normalizeForDeduplication(it) }
        val existingCompleted = findAlreadyDownloadedUrls(normalizedUrls)
        val newUrls = normalizedUrls.filterNot { it in existingCompleted }

        val safeFolder = folderName.trim().replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "Lote_${System.currentTimeMillis() / 1000}" }
        val batchDir = File(resolvePlexohBaseDir(), "Bulk/$safeFolder").apply { mkdirs() }
        val batchId = UUID.randomUUID().toString()
        
        val batchEntity = BulkBatchEntity(
            id = batchId,
            folderName = safeFolder,
            quality = if (mediaType == BulkBatchMediaType.AUDIO) audioFormat.label else quality.tag,
            totalLinks = normalizedUrls.size,
            downloadedCount = 0,
            skippedDuplicateCount = existingCompleted.size,
            failedCount = 0
        )
        bulkBatchDao.upsert(batchEntity)

        if (newUrls.isNotEmpty()) {
            val items = newUrls.mapIndexed { index, url ->
                val resolvedTitle = itemTitles[url]?.takeIf { it.isNotBlank() }
                    ?: "$safeFolder #${index + 1}"
                val resolvedThumb = itemThumbnails[url]?.takeIf { it.isNotBlank() }
                DownloadItemEntity(
                    id = UUID.randomUUID().toString(),
                    sourceUrl = url,
                    title = resolvedTitle,
                    localFilePath = null,
                    format = if (mediaType == BulkBatchMediaType.AUDIO) audioFormat.extension else "mp4",
                    resolution = if (mediaType == BulkBatchMediaType.AUDIO) audioFormat.bitrateHint else quality.tag,
                    sizeBytes = 0L,
                    category = if (mediaType == BulkBatchMediaType.AUDIO) "MUSIC" else "VIDEO",
                    status = MediaDownloadWorker.STATUS_QUEUED,
                    progress = 0,
                    batchId = batchId,
                    outputDirectory = batchDir.absolutePath,
                    platform = SocialUrlNormalizer.detectPlatform(url),
                    thumbnailPath = resolvedThumb,
                    canonicalMediaKey = SocialUrlNormalizer.extractCanonicalMediaKey(url)
                )
            }
            downloadDao.upsertAll(items)
            items.forEach { enqueueWork(it.id, isBulk = true) }
        }
        BulkEnqueueResult(batchId, newUrls.size, existingCompleted.size)
    }

    override fun retryBatchFailed(batchId: String) {
        repoScope.launch {
            val failed = downloadDao.getFailedItemsForBatch(batchId)
            failed.forEach { item ->
                downloadDao.updateStatus(item.id, MediaDownloadWorker.STATUS_QUEUED)
                enqueueWork(item.id, isBulk = true)
            }
        }
    }

    override fun pauseDownload(downloadId: String) {
        repoScope.launch {
            downloadDao.updateStatus(downloadId, MediaDownloadWorker.STATUS_PAUSED, "Pausado")
            workManager.cancelAllWorkByTag("plexoh_dl_$downloadId")
            runCatching { YoutubeDL.getInstance().destroyProcessById(downloadId) }
        }
    }

    override fun retryDownload(downloadId: String) {
        repoScope.launch {
            downloadDao.updateStatus(downloadId, MediaDownloadWorker.STATUS_QUEUED, null)
            enqueueWork(downloadId)
        }
    }

    override fun retryDownloadWithAlternateEngine(downloadId: String) {
        repoScope.launch {
            val existing = downloadDao.getById(downloadId) ?: return@launch
            val nextEngine = if (existing.enginePreference == YouTubeEnginePreference.NEWPIPE.name) 
                YouTubeEnginePreference.YTDLP.name else YouTubeEnginePreference.NEWPIPE.name
            downloadDao.updateEnginePreference(downloadId, nextEngine)
            downloadDao.updateStatus(downloadId, MediaDownloadWorker.STATUS_QUEUED)
            enqueueWork(downloadId)
        }
    }

    override fun cancelDownload(downloadId: String) {
        repoScope.launch {
            val existing = downloadDao.getById(downloadId)
            downloadDao.deleteById(downloadId)
            workManager.cancelAllWorkByTag("plexoh_dl_$downloadId")
            runCatching { YoutubeDL.getInstance().destroyProcessById(downloadId) }
            if (existing != null) {
                val baseDir = existing.outputDirectory?.let { File(it) } ?: resolvePlexohBaseDir()
                val targetFile = File(baseDir, "${existing.title}.${existing.format}")
                val partFile = File("${targetFile.absolutePath}.part")
                val metaFile = File("${targetFile.absolutePath}.part.json")
                if (partFile.exists()) runCatching { partFile.delete() }
                if (metaFile.exists()) runCatching { metaFile.delete() }
            }
        }
    }

    override suspend fun deleteCompletedItems(itemIds: List<String>): Int = withContext(Dispatchers.IO) {
        val ids = itemIds.distinct().filter { it.isNotBlank() }
        if (ids.isEmpty()) return@withContext 0
        val completed = downloadDao.getByIds(ids)
            .filter { it.status == MediaDownloadWorker.STATUS_COMPLETED }
        var deletedCount = 0
        for (entity in completed) {
            val path = entity.localFilePath?.trim().orEmpty()
            if (path.isNotBlank()) deleteOwnedLibraryFile(path)
            downloadDao.deleteById(entity.id)
            deletedCount++
        }
        deletedCount
    }

    private fun deleteOwnedLibraryFile(path: String) {
        val uri = Uri.parse(path)
        if (uri.scheme.equals("content", ignoreCase = true)) {
            if (uri.authority == MediaStore.AUTHORITY) {
                val deleted = context.contentResolver.delete(uri, null, null)
                check(deleted > 0) { "MediaStore no pudo eliminar el archivo seleccionado" }
                return
            }
            val persistedTree = preferences.state.value.downloadsTreeUri
            val treeAuthority = persistedTree.takeIf { it.isNotBlank() }?.let { Uri.parse(it).authority }
            require(
                treeAuthority != null &&
                    uri.authority == treeAuthority &&
                    DocumentsContract.isDocumentUri(context, uri)
            ) {
                "No se eliminará una URI externa no administrada por Plexoh"
            }
            val deleted = DocumentsContract.deleteDocument(context.contentResolver, uri)
            check(deleted) { "No se pudo eliminar el archivo de la carpeta Plexoh" }
            return
        }

        val rawPath = if (uri.scheme.equals("file", ignoreCase = true)) uri.path.orEmpty() else path
        val file = File(rawPath).canonicalFile
        val cleanSubfolder = PlexohDownloadsFolderScanner.sanitizeSubfolderName(
            preferences.state.value.downloadSubfolder
        )
        val publicPlexohDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            ?.let { File(it, cleanSubfolder) }
        val ownedRoots = listOfNotNull(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            context.filesDir,
            publicPlexohDir
        ).map { it.canonicalFile.path.trimEnd(File.separatorChar) + File.separator }
        require(ownedRoots.any { file.path.startsWith(it) }) {
            "El archivo no está en una carpeta administrada por Plexoh"
        }
        check(!file.exists() || file.delete()) { "No se pudo eliminar ${file.name}" }
    }

    override suspend fun scanAndImportDownloadsFolder(treeUriString: String?): StorageSyncResult =
        withContext(Dispatchers.IO) {
            val scanStats = scanAndImportDownloadsFolderInternal(treeUriString)
            evaluateStorageSyncState(
                pruneMissing = false,
                importedCount = scanStats.importedCount,
                scannedFolderCount = scanStats.scannedFolderCount,
                needsFolderAccessGrant = scanStats.needsFolderAccessGrant
            )
        }

    override suspend fun verifyAndSyncLocalStorage(pruneMissing: Boolean): StorageSyncResult = withContext(Dispatchers.IO) {
        val scanStats = scanAndImportDownloadsFolderInternal(treeUriString = null)
        evaluateStorageSyncState(
            pruneMissing = pruneMissing,
            importedCount = scanStats.importedCount,
            scannedFolderCount = scanStats.scannedFolderCount,
            needsFolderAccessGrant = scanStats.needsFolderAccessGrant
        )
    }

    private data class FolderImportStats(
        val importedCount: Int,
        val scannedFolderCount: Int,
        val needsFolderAccessGrant: Boolean
    )

    private suspend fun scanAndImportDownloadsFolderInternal(treeUriString: String?): FolderImportStats =
        folderScanMutex.withLock {
            val cleanIncomingTree = treeUriString?.trim()?.takeIf { it.isNotBlank() }
            if (cleanIncomingTree != null) {
                preferences.setDownloadsTreeUri(cleanIncomingTree)
            }
            val effectiveTreeUri = cleanIncomingTree ?: preferences.state.value.downloadsTreeUri
            val cleanSubfolder = PlexohDownloadsFolderScanner.sanitizeSubfolderName(
                preferences.state.value.downloadSubfolder
            )

            val outcome = PlexohDownloadsFolderScanner.scanAllSources(
                context = context,
                subfolder = cleanSubfolder,
                persistedTreeUri = effectiveTreeUri
            )

            val existingCompleted = downloadDao.getCompletedDownloadsSnapshot()
            val existingPaths = HashSet<String>(existingCompleted.size)
            val existingBySignature = HashMap<String, DownloadItemEntity>(existingCompleted.size * 2)

            existingCompleted.forEach { entity ->
                val rawPath = entity.localFilePath?.trim().orEmpty()
                if (rawPath.isNotBlank()) {
                    existingPaths.add(rawPath.removePrefix("file://"))
                    val fileName = if (rawPath.startsWith("content://", ignoreCase = true)) {
                        resolveDisplayNameFromContentUri(rawPath) ?: "${entity.title}.${entity.format}"
                    } else {
                        File(rawPath.removePrefix("file://")).name
                    }
                    existingBySignature[PlexohDownloadsFolderScanner.buildFileSignature(fileName, entity.sizeBytes)] = entity
                }
                val titleBasedName = "${entity.title}.${entity.format}"
                existingBySignature.putIfAbsent(
                    PlexohDownloadsFolderScanner.buildFileSignature(titleBasedName, entity.sizeBytes),
                    entity
                )
            }

            val thumbsDir = File(context.filesDir, "thumbnails").apply { mkdirs() }
            val toUpsert = mutableListOf<DownloadItemEntity>()
            var newlyImportedCount = 0

            for (discovered in outcome.files) {
                val normalizedPath = discovered.pathOrUri.removePrefix("file://")
                if (normalizedPath in existingPaths) continue

                val signature = PlexohDownloadsFolderScanner.buildFileSignature(
                    discovered.displayName,
                    discovered.sizeBytes
                )
                val matchedExisting = existingBySignature[signature]
                if (matchedExisting != null) {
                    if (!checkLocalFileExists(matchedExisting.localFilePath) && checkLocalFileExists(discovered.pathOrUri)) {
                        toUpsert += matchedExisting.copy(localFilePath = discovered.pathOrUri)
                        existingPaths.add(normalizedPath)
                        newlyImportedCount++
                    }
                    continue
                }

                val importedEntity = PlexohDownloadsFolderScanner.buildImportedEntity(
                    context = context,
                    discovered = discovered,
                    thumbsDir = thumbsDir
                )
                toUpsert += importedEntity
                existingPaths.add(normalizedPath)
                existingBySignature[signature] = importedEntity
                newlyImportedCount++
            }

            if (toUpsert.isNotEmpty()) {
                database.withTransaction {
                    toUpsert.chunked(50).forEach { chunk ->
                        downloadDao.upsertAll(chunk)
                    }
                }
            }

            val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                !outcome.hasValidSafGrant &&
                outcome.files.isEmpty() &&
                existingCompleted.isEmpty()
            _needsDownloadsFolderAccess.value = needsGrant

            FolderImportStats(
                importedCount = newlyImportedCount,
                scannedFolderCount = outcome.files.size,
                needsFolderAccessGrant = needsGrant
            )
        }

    private fun resolveDisplayNameFromContentUri(rawUri: String): String? = runCatching {
        val uri = Uri.parse(rawUri)
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    private suspend fun evaluateStorageSyncState(
        pruneMissing: Boolean,
        importedCount: Int,
        scannedFolderCount: Int,
        needsFolderAccessGrant: Boolean
    ): StorageSyncResult {
        val completed = downloadDao.getCompletedDownloadsSnapshot()
        val missingIds = mutableListOf<String>()
        var missingCount = 0

        completed.forEach { entity ->
            if (!checkLocalFileExists(entity.localFilePath)) {
                missingCount++
                missingIds.add(entity.id)
            }
        }

        if (pruneMissing && missingIds.isNotEmpty()) {
            database.withTransaction {
                missingIds.chunked(100).forEach { chunk ->
                    downloadDao.deleteByIds(chunk)
                }
            }
            missingLocalIds.value = emptySet()
        } else {
            missingLocalIds.value = missingIds.toSet()
        }

        val freeSpaceBytes = runCatching {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            stat.availableBlocksLong * stat.blockSizeLong
        }.getOrDefault(-1L)

        val isLowSpace = freeSpaceBytes in 0..(500 * 1024 * 1024L) // < 500MB

        return StorageSyncResult(
            verifiedCount = completed.size - missingCount,
            missingItemsCount = missingCount,
            prunedCount = if (pruneMissing) missingCount else 0,
            isLowSpaceWarning = isLowSpace,
            freeSpaceBytes = freeSpaceBytes,
            importedCount = importedCount,
            scannedFolderCount = scannedFolderCount,
            needsFolderAccessGrant = needsFolderAccessGrant
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    override suspend fun regenerateThumbnails(onlyMissingOrBlack: Boolean): ThumbnailRegenerationResult =
        withContext(Dispatchers.IO) {
            val completed = downloadDao.getCompletedDownloadsSnapshot()
            val thumbsDir = File(context.filesDir, "thumbnails").apply { mkdirs() }
            val imageLoader = context.imageLoader

            var scannedCount = 0
            var regeneratedCount = 0
            var skippedValidCount = 0
            var failedCount = 0

            val activeOrCompletedThumbs = downloadDao.getActiveOrCompletedSnapshot()
                .mapNotNull { it.thumbnailPath?.removePrefix("file://")?.takeIf { path -> path.isNotBlank() } }
                .toHashSet()

            for (entity in completed) {
                val category = resolveCategory(entity)
                val ext = entity.format.trim().lowercase(Locale.US)
                val isImage = entity.resolution.equals("IMG", ignoreCase = true) ||
                    ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
                if (category == MediaCategory.AUDIO || isImage) continue

                val localPath = entity.localFilePath?.trim().orEmpty()
                if (!checkLocalFileExists(localPath)) continue

                scannedCount++
                val currentThumbClean = entity.thumbnailPath?.trim()?.removePrefix("file://")
                val needsRegen = if (!onlyMissingOrBlack) {
                    true
                } else {
                    currentThumbClean.isNullOrBlank() || VideoThumbnailExtractor.isImageFileMostlyBlack(currentThumbClean)
                }

                if (!needsRegen) {
                    skippedValidCount++
                    continue
                }

                val versionSuffix = "_r${System.currentTimeMillis()}"
                val (_, newThumbPath) = VideoThumbnailExtractor.extractBestThumbnailFromVideo(
                    context = context,
                    videoPathOrUri = localPath,
                    thumbsDir = thumbsDir,
                    outputBaseName = entity.id,
                    versionSuffix = versionSuffix
                )

                if (!newThumbPath.isNullOrBlank()) {
                    if (!currentThumbClean.isNullOrBlank() && currentThumbClean != newThumbPath) {
                        evictThumbnailCache(imageLoader, currentThumbClean)
                        runCatching {
                            val oldFile = File(currentThumbClean)
                            if (oldFile.isFile && oldFile.parentFile == thumbsDir) {
                                oldFile.delete()
                            }
                        }
                        activeOrCompletedThumbs.remove(currentThumbClean)
                    }
                    activeOrCompletedThumbs.add(newThumbPath)
                    downloadDao.updateThumbnailPath(entity.id, newThumbPath)
                    evictThumbnailCache(imageLoader, newThumbPath)
                    regeneratedCount++
                } else {
                    failedCount++
                }
            }

            // Clean orphaned thumbnails left in filesDir/thumbnails
            thumbsDir.listFiles()?.forEach { file ->
                if (file.isFile && file.absolutePath !in activeOrCompletedThumbs) {
                    runCatching { file.delete() }
                }
            }

            ThumbnailRegenerationResult(
                scannedCount = scannedCount,
                regeneratedCount = regeneratedCount,
                skippedValidCount = skippedValidCount,
                failedCount = failedCount
            )
        }

    @OptIn(ExperimentalCoilApi::class)
    private fun evictThumbnailCache(imageLoader: coil.ImageLoader, rawPath: String) {
        val candidates = listOf(rawPath, "file://$rawPath")
        candidates.forEach { key ->
            runCatching { imageLoader.memoryCache?.remove(MemoryCache.Key(key)) }
            runCatching { imageLoader.diskCache?.remove(key) }
        }
    }

    private fun checkLocalFileExists(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return if (path.startsWith("content://")) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(path), "r")?.use { true } ?: false
            }.getOrDefault(false)
        } else {
            val f = File(path.removePrefix("file://"))
            f.exists() && f.length() > 0L
        }
    }

    private fun enqueueWork(downloadId: String, isBulk: Boolean = false) {
        val networkType = if (preferences.state.value.wifiOnlyDownloads) {
            NetworkType.UNMETERED
        } else {
            NetworkType.CONNECTED
        }
        val request = OneTimeWorkRequestBuilder<MediaDownloadWorker>()
            .setInputData(workDataOf(MediaDownloadWorker.KEY_DOWNLOAD_ID to downloadId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(networkType).build())
            .addTag("plexoh_dl_$downloadId")
            .addTag(if (isBulk) "plexoh_bulk_lane" else "plexoh_priority_lane")
            .build()

        workManager.enqueueUniqueWork(
            "plexoh_dl_$downloadId",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    private fun resolvePlexohBaseDir(): File {
        val appDownloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        return File(appDownloads ?: context.filesDir, preferences.state.value.downloadSubfolder.ifBlank { "Plexoh" }).apply { mkdirs() }
    }

    private fun entityToProgress(entity: DownloadItemEntity): DownloadProgress {
        val status = when (entity.status) {
            MediaDownloadWorker.STATUS_QUEUED -> DownloadStatus.QUEUED
            MediaDownloadWorker.STATUS_DOWNLOADING -> DownloadStatus.DOWNLOADING
            MediaDownloadWorker.STATUS_PROCESSING -> DownloadStatus.PROCESSING
            MediaDownloadWorker.STATUS_PAUSED -> DownloadStatus.PAUSED
            MediaDownloadWorker.STATUS_COMPLETED -> DownloadStatus.COMPLETED
            MediaDownloadWorker.STATUS_FAILED -> DownloadStatus.FAILED
            else -> DownloadStatus.QUEUED
        }
        return DownloadProgress(
            downloadId = entity.id,
            title = entity.title,
            sourceUrl = entity.sourceUrl,
            category = resolveCategory(entity),
            resolutionOrCodec = entity.resolution,
            totalBytes = entity.sizeBytes,
            downloadedBytes = entity.downloadedBytes,
            progress = entity.progress / 100f,
            status = status,
            speedLabel = entity.speedLabel,
            errorMessage = entity.errorMessage,
            outputFilePath = entity.localFilePath,
            platform = entity.platform
        )
    }

    private fun entityToLibraryItem(entity: DownloadItemEntity, isAvailable: Boolean): LibraryItem {
        return LibraryItem(
            id = entity.id,
            title = entity.title,
            category = resolveCategory(entity),
            resolutionOrCodec = entity.resolution,
            sizeLabel = "${String.format(Locale.US, "%.1f", entity.sizeBytes / 1048576.0)} MB",
            sizeBytes = entity.sizeBytes,
            filePath = entity.localFilePath ?: "",
            createdAtMillis = entity.createdAtMillis,
            sourceUrl = entity.sourceUrl,
            isBatchItem = entity.batchId != null,
            platform = entity.platform,
            durationSeconds = entity.durationSeconds,
            subtitlePath = entity.subtitlePath,
            thumbnailPath = entity.thumbnailPath,
            isFileAvailable = isAvailable
        )
    }

    private fun resolveCategory(entity: DownloadItemEntity): MediaCategory {
        val rawCat = entity.category.trim().uppercase(Locale.US)
        val ext = entity.format.trim().lowercase(Locale.US)
        val fileExt = entity.localFilePath
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.US)
            .orEmpty()
        return when {
            rawCat == "MUSIC" || rawCat == "AUDIO" ||
                ext in AUDIO_EXTENSIONS || fileExt in AUDIO_EXTENSIONS -> MediaCategory.AUDIO
            rawCat == "IMAGE" || ext in IMAGE_EXTENSIONS || fileExt in IMAGE_EXTENSIONS -> MediaCategory.IMAGE
            rawCat == "OTHERS" || rawCat == "OTHER" -> MediaCategory.OTHERS
            rawCat == "BATCH" -> MediaCategory.BATCH
            else -> MediaCategory.VIDEO
        }
    }

    private companion object {
        val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "weba")
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg")
    }

    private fun entityToBatchSummary(entity: BulkBatchEntity): BulkBatchSummary {
        val resolvedQuality = BulkQualityOption.entries.firstOrNull {
            it.tag.equals(entity.quality, ignoreCase = true) ||
                it.label.equals(entity.quality, ignoreCase = true)
        } ?: BulkQualityOption.BEST
        return BulkBatchSummary(
            id = entity.id,
            folderName = entity.folderName,
            quality = resolvedQuality,
            totalLinks = entity.totalLinks,
            downloadedCount = entity.downloadedCount,
            skippedDuplicateCount = entity.skippedDuplicateCount,
            failedCount = entity.failedCount,
            createdAtMillis = entity.createdAtMillis
        )
    }
}
