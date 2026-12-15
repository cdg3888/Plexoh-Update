package com.cdgapp.plexoh.data.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.util.Log
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.cdgapp.plexoh.R
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.local.DownloadDao
import com.cdgapp.plexoh.data.local.BulkBatchDao
import com.cdgapp.plexoh.data.local.HeaderJsonCodec
import com.cdgapp.plexoh.data.network.NetworkConnectivityChecker
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.model.DownloadStatus
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaDownloadRequest
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.YouTubeEnginePreference
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.timeout
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

@HiltWorker
class MediaDownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val downloadDao: DownloadDao,
    private val bulkBatchDao: BulkBatchDao,
    private val mediaExtractorEngine: MediaExtractorEngine,
    private val preferences: PlexohPreferences,
    private val concurrencyLimiter: DownloadConcurrencyLimiter,
    private val networkChecker: NetworkConnectivityChecker
) : CoroutineWorker(appContext, workerParams) {

    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @OptIn(FlowPreview::class)
    override suspend fun doWork(): Result {
        val downloadId = inputData.getString(KEY_DOWNLOAD_ID) ?: return Result.failure()
        val item = downloadDao.getById(downloadId) ?: run {
            notificationManager.cancel(notificationIdFor(downloadId))
            return Result.failure()
        }
        val settings = preferences.state.value

        if (!networkChecker.isNetworkAvailable()) {
            val msg = networkChecker.getNetworkErrorMessage()
            downloadDao.updateStatus(item.id, STATUS_FAILED, msg)
            return Result.failure()
        }
        if (settings.wifiOnlyDownloads && !networkChecker.isWifiOrUnmetered()) {
            downloadDao.updateStatus(item.id, STATUS_PAUSED, "Esperando conexión Wi-Fi")
            return Result.retry()
        }

        var resolvedTitle = item.title
        var resolvedThumb = item.thumbnailPath
        var resolvedAuthor: String? = null
        var lastPersistedPct = -1
        var lastNotifiedPct = -1
        var lastStatusName: String? = null
        var lastDbUpdateTimeMs = 0L
        var lastNotifyTimeMs = 0L
        var maxObservedPct = item.progress.coerceIn(0, 100)
        var succeeded = false
        var lastFailureMessage: String? = null

        try {
            ensureChannel()
            setForeground(createForegroundInfo(resolvedTitle, item.progress))
            concurrencyLimiter.withSlot {
                if (isStopped) throw CancellationException("WorkManager detuvo la descarga")
                val wifiLockAcquired = SharedDownloadWifiLock.acquire(appContext)
                try {
                var resolvedFormat = item.format
                var resolvedResolution = item.resolution
                var resolvedFormatId = "${item.category}_${item.format}"

                if (isGenericPlaceholderTitle(resolvedTitle) || resolvedThumb.isNullOrBlank()) {
                    val fetchedMeta = withTimeoutOrNull(25_000L) {
                        mediaExtractorEngine.extractMetadata(item.sourceUrl).getOrNull()
                    }
                    if (fetchedMeta != null) {
                        if (isGenericPlaceholderTitle(resolvedTitle) && fetchedMeta.title.isNotBlank()) {
                            resolvedTitle = fetchedMeta.title.trim()
                        }
                        if (resolvedThumb.isNullOrBlank()) {
                            resolvedThumb = fetchedMeta.thumbnailUrl
                        }
                        resolvedAuthor = fetchedMeta.authorOrSite.takeIf { it.isNotBlank() }
                        val singleOption = fetchedMeta.videoOptions.singleOrNull()
                        if (singleOption != null && (singleOption.id.startsWith("image_") || singleOption.resolution.equals("IMG", true))) {
                            resolvedFormat = singleOption.extension.ifBlank { "jpg" }
                            resolvedResolution = "IMG"
                            resolvedFormatId = singleOption.id
                        }
                        downloadDao.upsert(
                            item.copy(
                                title = resolvedTitle,
                                format = resolvedFormat,
                                resolution = resolvedResolution,
                                thumbnailPath = resolvedThumb,
                                durationSeconds = fetchedMeta.durationSeconds.coerceAtLeast(item.durationSeconds)
                            )
                        )
                    }
                }

                val request = MediaDownloadRequest(
                    id = item.id,
                    sourceUrl = item.sourceUrl,
                    title = resolvedTitle,
                    selectedFormat = MediaFormatOption(
                        id = resolvedFormatId,
                        label = resolvedResolution,
                        extension = resolvedFormat,
                        category = if (item.category == "MUSIC") MediaCategory.AUDIO else MediaCategory.VIDEO,
                        resolution = resolvedResolution,
                        estimatedSizeBytes = item.sizeBytes,
                        estimatedSizeLabel = "",
                        requiresMuxing = resolvedResolution != "IMG"
                    ),
                    outputDirectory = item.outputDirectory,
                    headers = HeaderJsonCodec.decode(item.headersJson),
                    secondarySourceUrl = item.secondarySourceUrl,
                    engineOverride = if (item.category == "MUSIC") {
                        YouTubeEnginePreference.YTDLP
                    } else {
                        item.enginePreference?.let { raw ->
                            runCatching { YouTubeEnginePreference.valueOf(raw) }.getOrNull()
                        }
                    },
                    downloadSubtitles = settings.downloadSubtitles,
                    subtitleLanguage = settings.subtitleLanguage,
                    turboThreads = settings.turboThreadsPerDownload,
                    embedMetadata = settings.embedMediaTags,
                    thumbnailUrl = resolvedThumb,
                    authorOrSite = resolvedAuthor
                )

                mediaExtractorEngine.downloadMedia(request)
                    .timeout(PROGRESS_TIMEOUT)
                    .collect { progress ->
                        if (isStopped) throw CancellationException("WorkManager detuvo la descarga")
                        val activeTitle = progress.title.takeIf {
                            it.isNotBlank() && !isGenericPlaceholderTitle(it)
                        } ?: resolvedTitle

                        when (progress.status) {
                            DownloadStatus.COMPLETED -> {
                                val finalFile = progress.outputFilePath?.let { File(it) }
                                if (finalFile != null && finalFile.isFile && finalFile.length() > 0L) {
                                    val realSize = progress.totalBytes.takeIf { it > finalFile.length() } ?: finalFile.length()
                                    val (duration, localThumbPath) = extractMediaMetadata(finalFile)
                                    val carouselDir = File(finalFile.parentFile, ".carousel_${item.id}")
                                    val publicUri = exportToPublic(finalFile, item.outputDirectory)
                                    if (carouselDir.isDirectory) {
                                        carouselDir.listFiles()
                                            ?.filter { it.isFile && it.length() > 0L }
                                            ?.sortedBy { it.name }
                                            ?.forEach { extraImage ->
                                                exportToPublic(extraImage, item.outputDirectory)
                                            }
                                        runCatching { carouselDir.deleteRecursively() }
                                    }
                                    downloadDao.markCompleted(
                                        id = item.id,
                                        filePath = publicUri?.toString() ?: finalFile.absolutePath,
                                        title = activeTitle,
                                        sizeBytes = realSize,
                                        duration = duration,
                                        thumbnailPath = localThumbPath ?: resolvedThumb
                                    )
                                    succeeded = true
                                } else {
                                    lastFailureMessage = "El motor informó que terminó, pero no existe un archivo de salida válido."
                                    Log.e(TAG, "Descarga ${item.id}: $lastFailureMessage")
                                    DiagnosticLogger.record("MediaDownloadWorker", "Descarga ${item.id}: $lastFailureMessage")
                                    downloadDao.updateStatus(item.id, STATUS_FAILED, lastFailureMessage)
                                }
                            }
                            else -> {
                                val rawPct = (progress.progress * 100).toInt().coerceIn(0, 100)
                                val failed = progress.status == DownloadStatus.FAILED
                                val isProcessing = progress.status == DownloadStatus.PROCESSING
                                val displayPct = if (failed) {
                                    maxObservedPct
                                } else {
                                    maxOf(rawPct, maxObservedPct).coerceIn(0, 100)
                                }
                                maxObservedPct = displayPct

                                val nowMs = System.currentTimeMillis()
                                val statusName = progress.status.name
                                val statusChanged = statusName != lastStatusName
                                val shouldPersistDb = failed ||
                                    statusChanged ||
                                    displayPct > lastPersistedPct ||
                                    (nowMs - lastDbUpdateTimeMs >= 1_000L)

                                if (shouldPersistDb) {
                                    lastPersistedPct = displayPct
                                    lastStatusName = statusName
                                    lastDbUpdateTimeMs = nowMs
                                    lastFailureMessage = if (failed) {
                                        progress.errorMessage ?: "El motor de descarga informó un fallo sin detalle."
                                    } else {
                                        null
                                    }
                                    downloadDao.updateProgress(
                                        id = item.id,
                                        progress = displayPct,
                                        sizeBytes = progress.totalBytes,
                                        downloadedBytes = progress.downloadedBytes,
                                        status = statusName,
                                        speedLabel = progress.speedLabel,
                                        errorMessage = lastFailureMessage
                                    )
                                    if (failed) {
                                        Log.e(TAG, "Descarga ${item.id} falló: $lastFailureMessage")
                                        DiagnosticLogger.record("MediaDownloadWorker", "Descarga ${item.id} falló: $lastFailureMessage")
                                    }
                                }

                                val shouldNotify = !failed && (
                                    statusChanged ||
                                        (displayPct == 100 && lastNotifiedPct != 100) ||
                                        (displayPct > lastNotifiedPct && nowMs - lastNotifyTimeMs >= 300L) ||
                                        (nowMs - lastNotifyTimeMs >= 900L)
                                    )
                                if (shouldNotify) {
                                    lastNotifiedPct = displayPct
                                    lastNotifyTimeMs = nowMs
                                    notificationManager.notify(
                                        notificationIdFor(item.id),
                                        buildNotification(
                                            title = activeTitle,
                                            progress = displayPct,
                                            isProcessing = isProcessing,
                                            speedLabel = progress.speedLabel,
                                            downloadedBytes = progress.downloadedBytes,
                                            totalBytes = progress.totalBytes
                                        )
                                    )
                                }
                            }
                        }
                    }
                } finally {
                    if (wifiLockAcquired) {
                        SharedDownloadWifiLock.release()
                    }
                }
            }
            if (!succeeded && lastFailureMessage == null) {
                lastFailureMessage = "El flujo de descarga terminó sin completar ni informar un error."
                Log.e(TAG, "Descarga ${item.id}: $lastFailureMessage")
                downloadDao.updateStatus(item.id, STATUS_FAILED, lastFailureMessage)
            }
        } catch (timeout: TimeoutCancellationException) {
            lastFailureMessage = "La descarga no reportó progreso durante el tiempo límite."
            Log.e(TAG, "Descarga ${item.id}: $lastFailureMessage", timeout)
            DiagnosticLogger.record("MediaDownloadWorker", "Descarga ${item.id}: $lastFailureMessage", timeout)
            withContext(NonCancellable) {
                downloadDao.updateStatus(item.id, STATUS_FAILED, lastFailureMessage)
            }
        } catch (ce: CancellationException) {
            Log.i(TAG, "Descarga ${item.id} cancelada; se conserva como pausada", ce)
            withContext(NonCancellable) {
                downloadDao.updateStatus(item.id, STATUS_PAUSED, "Descarga pausada o interrumpida")
            }
            throw ce
        } catch (t: Throwable) {
            if (t is CancellationException || isStopped) {
                Log.i(TAG, "Descarga ${item.id} detenida por WorkManager", t)
                withContext(NonCancellable) {
                    downloadDao.updateStatus(item.id, STATUS_PAUSED, "Descarga pausada o interrumpida")
                }
                if (t is CancellationException) throw t
                throw CancellationException("WorkManager detuvo la descarga").apply { initCause(t) }
            }
            val errorMessage = t.message ?: t.javaClass.simpleName
            Log.e(TAG, "Fallo en la descarga ${item.id}: $errorMessage", t)
            DiagnosticLogger.record("MediaDownloadWorker", "Fallo en la descarga ${item.id}", t)
            lastFailureMessage = errorMessage
            withContext(NonCancellable) {
                downloadDao.updateStatus(item.id, STATUS_FAILED, errorMessage)
            }
        } finally {
            try {
                notificationManager.cancel(notificationIdFor(item.id))
            } finally {
                withContext(NonCancellable) {
                    refreshBatchCounts(item.batchId)
                }
            }
        }

        return if (succeeded) Result.success() else Result.failure()
    }

    private fun extractMediaMetadata(file: File): Pair<Long, String?> {
        val ext = file.extension.lowercase(java.util.Locale.ROOT)
        val thumbsDir = File(appContext.filesDir, "thumbnails").apply { mkdirs() }
        if (ext in IMAGE_EXTENSIONS) {
            val thumbPath = runCatching {
                val thumbFile = File(thumbsDir, "thumb_${file.nameWithoutExtension}.$ext")
                file.copyTo(thumbFile, overwrite = true)
                thumbFile.absolutePath
            }.getOrNull()
            return 0L to thumbPath
        }
        return VideoThumbnailExtractor.extractBestThumbnailFromVideo(
            context = appContext,
            videoPathOrUri = file.absolutePath,
            thumbsDir = thumbsDir,
            outputBaseName = file.nameWithoutExtension
        )
    }

    private suspend fun refreshBatchCounts(batchId: String?) {
        if (batchId.isNullOrBlank()) return
        val completed = downloadDao.countCompletedForBatch(batchId)
        val failed = downloadDao.countFailedForBatch(batchId)
        bulkBatchDao.updateCounts(batchId, completed, failed)
    }

    private fun exportToPublic(file: File, targetDir: String?): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Uri.fromFile(file)
        var uri: Uri? = null
        return try {
            val baseFolder = preferences.state.value.downloadSubfolder
                .trim()
                .replace(INVALID_FOLDER_CHARS_REGEX, "_")
                .ifBlank { "Plexoh" }
            val bulkSubfolder = targetDir
                ?.substringAfter("Bulk/", missingDelimiterValue = "")
                ?.trim('/')
                ?.takeIf { it.isNotBlank() }
            val relative = when {
                bulkSubfolder != null -> "$baseFolder/Bulk/$bulkSubfolder"
                targetDir?.contains("Bulk") == true -> "$baseFolder/Bulk"
                else -> baseFolder
            }
            val mimeType = resolveMimeType(file)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$relative")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val insertedUri = appContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore no creó un destino para ${file.name}")
            uri = insertedUri
            val output = appContext.contentResolver.openOutputStream(insertedUri)
                ?: error("No se pudo abrir el destino público para ${file.name}")
            output.use { out -> file.inputStream().use { input -> input.copyTo(out, bufferSize = 64 * 1024) } }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            check(appContext.contentResolver.update(insertedUri, values, null, null) > 0) {
                "No se pudo publicar ${file.name} en MediaStore"
            }
            file.delete()
            uri
        } catch (e: Exception) {
            uri?.let {
                try {
                    appContext.contentResolver.delete(it, null, null)
                } catch (cleanupError: Exception) {
                    e.addSuppressed(cleanupError)
                }
            }
            Log.e(TAG, "No se pudo exportar ${file.name}; se conserva el archivo privado", e)
            null
        }
    }

    private fun resolveMimeType(file: File): String {
        val ext = file.extension.lowercase(java.util.Locale.ROOT)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Descargas", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun buildNotification(
        title: String,
        progress: Int,
        isProcessing: Boolean,
        speedLabel: String? = null,
        downloadedBytes: Long = 0L,
        totalBytes: Long = 0L
    ): android.app.Notification {
        val isPreparing = progress == 0 && downloadedBytes == 0L && !isProcessing
        val contentTitle = when {
            isProcessing -> "Procesando archivo..."
            isPreparing -> "Preparando descarga..."
            else -> "Descargando • ${progress.coerceIn(0, 100)}%"
        }
        return NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(contentTitle)
            .setContentText(
                buildString {
                    append(title)
                    if (totalBytes > 0L) {
                        append(" • ")
                        append(formatBytes(downloadedBytes))
                        append(" / ")
                        append(formatBytes(totalBytes))
                    } else if (downloadedBytes > 0L) {
                        append(" • ")
                        append(formatBytes(downloadedBytes))
                        append(" descargados")
                    }
                    speedLabel?.takeIf { it.isNotBlank() }?.let {
                        append(" • ")
                        append(it)
                    }
                }
            )
            .setProgress(100, progress.coerceIn(0, 100), isPreparing || isProcessing)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kib = bytes / 1024.0
        if (kib < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kib)
        val mib = kib / 1024.0
        if (mib < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mib)
        return String.format(java.util.Locale.US, "%.1f GB", mib / 1024.0)
    }

    private fun notificationIdFor(id: String) = (id.hashCode() and 0x7fffffff).coerceAtLeast(1001)

    private fun createForegroundInfo(title: String, progress: Int): ForegroundInfo {
        val notifId = notificationIdFor(inputData.getString(KEY_DOWNLOAD_ID).orEmpty())
        val notification = buildNotification(title, progress, false)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, notification)
        }
    }

    private fun isGenericPlaceholderTitle(title: String): Boolean {
        val clean = title.trim()
        return clean.isBlank() ||
            clean.startsWith("Cola_Captura", ignoreCase = true) ||
            clean.startsWith("Lote_", ignoreCase = true) ||
            clean.startsWith("MiLote", ignoreCase = true) ||
            clean.startsWith("Captura", ignoreCase = true) ||
            clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true) ||
            clean.equals("Sin título", ignoreCase = true) ||
            clean.equals("Video", ignoreCase = true) ||
            BULK_INDEX_TITLE_REGEX.matches(clean)
    }

    companion object {
        private const val TAG = "MediaDownloadWorker"
        const val KEY_DOWNLOAD_ID = "download_id"
        private const val CHANNEL_ID = "plexoh_downloads"
        private val PROGRESS_TIMEOUT = 5.minutes
        private val INVALID_FOLDER_CHARS_REGEX = Regex("""[\\/:*?"<>|]""")
        private val BULK_INDEX_TITLE_REGEX = Regex("""^.+\s+#\d+$""")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif")
        const val STATUS_QUEUED = "QUEUED"
        const val STATUS_DOWNLOADING = "DOWNLOADING"
        const val STATUS_PAUSED = "PAUSED"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_PROCESSING = "PROCESSING"
    }
}

internal object SharedDownloadWifiLock {
    private val lockGuard = Any()
    private var wifiLock: WifiManager.WifiLock? = null
    private var refCount: Int = 0

    fun acquire(context: Context): Boolean {
        return synchronized(lockGuard) {
            val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return@synchronized false
            val lock = wifiLock ?: run {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                manager.createWifiLock(mode, "plexoh:turbo")?.apply {
                    setReferenceCounted(false)
                }.also { wifiLock = it }
            } ?: return@synchronized false

            if (refCount == 0 && !lock.isHeld) {
                val acquired = runCatching {
                    lock.acquire()
                    true
                }.onFailure { error ->
                    DiagnosticLogger.record("MediaDownloadWorker", "No se pudo adquirir WifiLock compartido", error)
                }.getOrDefault(false)
                if (!acquired) return@synchronized false
            }
            refCount += 1
            true
        }
    }

    fun release() {
        synchronized(lockGuard) {
            if (refCount > 0) {
                refCount -= 1
            }
            if (refCount == 0) {
                runCatching {
                    wifiLock?.takeIf { it.isHeld }?.release()
                }.onFailure { error ->
                    DiagnosticLogger.record("MediaDownloadWorker", "No se pudo liberar WifiLock compartido", error)
                }
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun currentRefCountForTest(): Int = synchronized(lockGuard) { refCount }

    @androidx.annotation.VisibleForTesting
    internal fun isHeldForTest(): Boolean = synchronized(lockGuard) { wifiLock?.isHeld == true }

    @androidx.annotation.VisibleForTesting
    internal fun resetForTest() {
        synchronized(lockGuard) {
            refCount = 0
            runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
            wifiLock = null
        }
    }
}
