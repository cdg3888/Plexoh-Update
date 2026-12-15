package com.cdgapp.plexoh.data.engines.ytdlp

import android.content.Context
import android.os.Build
import android.os.Environment
import com.cdgapp.plexoh.data.cookies.PlexohCookieManager
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.SocialImageExtractor
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.contracts.MediaProcessorEngine
import com.cdgapp.plexoh.domain.model.*
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Motor Plexoh-V2 de Alto Rendimiento.
 * Integración de Turbo (aria2c 32), Fix Exynos, Sincronización de Rutas y FFmpeg Pro.
 */
@Singleton
class YoutubeDLMediaEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookieManager: PlexohCookieManager,
    private val preferences: PlexohPreferences,
    private val socialImageExtractor: SocialImageExtractor,
    private val ytDlpInitializer: YtDlpEngineInitializer
) : MediaExtractorEngine, MediaProcessorEngine {

    private val downloadProcesses = ConcurrentHashMap<String, Process>()
    private val activeExecutionIds = ConcurrentHashMap<String, String>()
    private val cancelledExecutions = ConcurrentHashMap.newKeySet<String>()

    private val _engineStatus = MutableStateFlow(EngineStatus("yt-dlp + FFmpeg", "Embebido", "Listo"))
    override val engineStatus: StateFlow<EngineStatus> = _engineStatus.asStateFlow()

    private val _processorStatus = MutableStateFlow(EngineStatus("FFmpeg Embebido", "v0.18.1", "Listo"))
    override val processorStatus: StateFlow<EngineStatus> = _processorStatus.asStateFlow()

    private suspend fun ensureInitialized() {
        val ver = ytDlpInitializer.ensureInitialized()
        if (!ver.isNullOrBlank()) {
            _engineStatus.update {
                if (it.version != ver || it.lastUpdatedLabel == "Listo") {
                    it.copy(version = ver, lastUpdatedLabel = "Inicializado")
                } else {
                    it
                }
            }
        }
    }

    override suspend fun updateEngine(): Result<String> = withContext(Dispatchers.IO) {
        _engineStatus.update { it.copy(isUpdating = true) }
        try {
            val (status, newVer) = ytDlpInitializer.updateNow()
            _engineStatus.update {
                it.copy(
                    version = newVer,
                    isUpdating = false,
                    lastUpdatedLabel = if (status == YoutubeDL.UpdateStatus.DONE) "Actualizado" else it.lastUpdatedLabel
                )
            }
            Result.success("Actualizado a $newVer")
        } catch (cancelled: CancellationException) {
            _engineStatus.update { it.copy(isUpdating = false) }
            throw cancelled
        } catch (err: Exception) {
            _engineStatus.update { it.copy(isUpdating = false, lastResultMessage = err.message) }
            Result.failure(err)
        }
    }

    override suspend fun extractMetadata(url: String): Result<MediaMetadata> =
        extractMetadata(url, emptyMap())

    override suspend fun extractMetadata(
        url: String,
        requestHeaders: Map<String, String>
    ): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        val trimmed = SocialUrlNormalizer.normalize(url)
        if (!trimmed.startsWith("ytsearch", ignoreCase = true) &&
            !trimmed.startsWith("ytmsearch", ignoreCase = true)
        ) {
            SocialUrlNormalizer.getNonDownloadableReason(trimmed)?.let { reason ->
                return@withContext Result.failure(IllegalArgumentException(reason))
            }
        }
        try {
            if (socialImageExtractor.isLikelyFacebookPhotoUrl(trimmed)) {
                return@withContext Result.success(extractImageMetadata(trimmed))
            }
            ensureInitialized()
            val cookieFile = cookieManager.createTemporaryYtDlpCookiesFile(trimmed)
            val isYouTube = YtDlpDownloadPolicy.isYouTubeUrl(trimmed)
            val isInstagram = YtDlpDownloadPolicy.isInstagramUrl(trimmed)
            try {
                try {
                    Result.success(executeMetadataRequest(trimmed, cookieFile, requestHeaders))
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    var latestError: Exception = e
                    var recovered: MediaMetadata? = null

                    if (YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message)) {
                        DiagnosticLogger.record("yt-dlp", "Timeout en extracción; reintentando...", latestError)
                        delay(1_200L)
                        currentCoroutineContext().ensureActive()
                        try {
                            recovered = executeMetadataRequest(trimmed, cookieFile, requestHeaders)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (retryError: Exception) {
                            retryError.addSuppressed(latestError)
                            latestError = retryError
                        }
                    }

                    if (recovered == null && !isYouTube && YtDlpDownloadPolicy.isHttp403Error(latestError.message)) {
                        DiagnosticLogger.record("yt-dlp", "HTTP 403 en extracción; reintentando con cabeceras reforzadas", latestError)
                        try {
                            recovered = executeMetadataRequest(
                                trimmed,
                                cookieFile,
                                requestHeaders,
                                reinforcedHeaders = true
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (forbiddenError: Exception) {
                            forbiddenError.addSuppressed(latestError)
                            latestError = forbiddenError
                        }
                    }

                    if (recovered == null && cookieFile != null &&
                        !YtDlpDownloadPolicy.isAuthRequiredError(latestError.message) && (
                            (isYouTube && YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestError.message)) ||
                                (!isYouTube && YtDlpDownloadPolicy.isHttp403Error(latestError.message)) ||
                                (isInstagram && YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message))
                            )
                    ) {
                        DiagnosticLogger.record("yt-dlp", "Reintentando metadatos sin cookies", latestError)
                        try {
                            recovered = executeMetadataRequest(
                                trimmed,
                                cookieFile = null,
                                requestHeaders = requestHeaders,
                                reinforcedHeaders = !isYouTube && YtDlpDownloadPolicy.isHttp403Error(latestError.message)
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (noCookieError: Exception) {
                            noCookieError.addSuppressed(latestError)
                            latestError = noCookieError
                        }
                    }

                    if (recovered == null && isYouTube && YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestError.message)) {
                        for (clientProfile in YOUTUBE_FALLBACK_CLIENTS) {
                            DiagnosticLogger.record("yt-dlp", "Reintentando metadatos YouTube con cliente $clientProfile", latestError)
                            try {
                                recovered = executeMetadataRequest(
                                    trimmed,
                                    cookieFile = null,
                                    requestHeaders = requestHeaders,
                                    youtubePlayerClients = clientProfile
                                )
                                break
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (clientError: Exception) {
                                clientError.addSuppressed(latestError)
                                latestError = clientError
                            }
                        }
                    }

                    val errMsg = latestError.message.orEmpty()
                    val canTryImageFallback = YtDlpDownloadPolicy.isImageOnlyPostError(errMsg) ||
                        (isInstagram && YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError(errMsg)) ||
                        (socialImageExtractor.isFacebookUrl(trimmed) && (
                            errMsg.contains("unsupported url", ignoreCase = true) ||
                                errMsg.contains("no video formats", ignoreCase = true) ||
                                errMsg.contains("unable to extract", ignoreCase = true)
                            ))
                    if (recovered == null && canTryImageFallback) {
                        DiagnosticLogger.record("yt-dlp", "Sin pista de video; extrayendo imágenes/carrusel", latestError)
                        try {
                            recovered = extractImageMetadata(trimmed)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (imageError: Exception) {
                            imageError.addSuppressed(latestError)
                            latestError = imageError
                        }
                    }

                    Result.success(
                        recovered ?: throw wrapActionableErrorIfNeeded(
                            trimmed,
                            hadCookies = cookieFile != null,
                            error = latestError
                        )
                    )
                }
            } finally {
                cookieFile?.delete()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            DiagnosticLogger.record("yt-dlp", "Error extracción", e)
            Result.failure(e)
        }
    }

    private suspend fun executeMetadataRequest(
        url: String,
        cookieFile: File?,
        requestHeaders: Map<String, String> = emptyMap(),
        reinforcedHeaders: Boolean = false,
        youtubePlayerClients: String? = null
    ): MediaMetadata {
        val req = YoutubeDLRequest(url).apply {
            addOption("--quiet")
            addOption("--no-warnings")
            addOption("--no-playlist")
            addOption("--skip-download")
            addOption("--dump-single-json")
            cookieFile?.let { addOption("--cookies", it.absolutePath) }
            applyPlatformOptions(
                this,
                url,
                requestHeaders,
                hasAuthenticatedCookies = cookieFile != null,
                reinforcedHeaders = reinforcedHeaders,
                youtubePlayerClients = youtubePlayerClients
            )
        }
        val stdout = executeCancellableMetadataCommand(req)
        return mapPrintedInfoToMetadata(url, stdout).copy(playbackHeaders = requestHeaders)
    }

    suspend fun extractFlatPlaylist(
        url: String,
        maxEntries: Int = 200
    ): Result<FlatPlaylistResult> = withContext(Dispatchers.IO) {
        val trimmed = SocialUrlNormalizer.normalize(url)
        val clampedMax = maxEntries.coerceIn(1, 500)
        try {
            ensureInitialized()
            val cookieFile = cookieManager.createTemporaryYtDlpCookiesFile(trimmed)
            try {
                fun buildPlaylistRequest(activeCookieFile: File?, playerClients: String?): YoutubeDLRequest =
                    YoutubeDLRequest(trimmed).apply {
                        addOption("--quiet")
                        addOption("--no-warnings")
                        addOption("--ignore-errors")
                        addOption("--flat-playlist")
                        addOption("--dump-json")
                        addOption("--skip-download")
                        addOption("--yes-playlist")
                        addOption("--playlist-end", clampedMax.toString())
                        activeCookieFile?.let { addOption("--cookies", it.absolutePath) }
                        applyPlatformOptions(
                            this,
                            trimmed,
                            emptyMap(),
                            hasAuthenticatedCookies = activeCookieFile != null,
                            youtubePlayerClients = playerClients
                        )
                    }

                val stdout = try {
                    executeCancellableMetadataCommand(buildPlaylistRequest(cookieFile, null))
                } catch (ce: CancellationException) {
                    throw ce
                } catch (primaryErr: Exception) {
                    if (cookieFile != null && YtDlpDownloadPolicy.isYouTubeUrl(trimmed)) {
                        DiagnosticLogger.record("yt-dlp", "Reintentando playlist sin cookies", primaryErr)
                        executeCancellableMetadataCommand(buildPlaylistRequest(null, null))
                    } else {
                        throw primaryErr
                    }
                }
                val parsed = YoutubeDLPlaylistParser.parse(trimmed, stdout)
                if (parsed.entries.isEmpty()) {
                    Result.failure(
                        IllegalStateException("No se encontraron videos en la playlist o canal indicado.")
                    )
                } else {
                    Result.success(parsed)
                }
            } finally {
                cookieFile?.delete()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            DiagnosticLogger.record("yt-dlp", "Error expandiendo playlist o canal", e)
            Result.failure(e)
        }
    }

    private suspend fun extractImageMetadata(url: String): MediaMetadata {
        val post = socialImageExtractor.extractImages(url)
            ?: error(
                "AUTH_REQUIRED: No se pudo acceder a la imagen o carrusel. Si la publicación es privada, inicia sesión en el navegador."
            )
        val count = post.imageUrls.size
        val label = if (count > 1) {
            "Carrusel de imágenes ($count fotos)"
        } else {
            "Imagen alta resolución"
        }
        val imageOption = MediaFormatOption(
            id = "image_best",
            label = label,
            extension = "jpg",
            category = MediaCategory.VIDEO,
            resolution = "IMG",
            estimatedSizeBytes = 0L,
            estimatedSizeLabel = "$count imagen(es)",
            requiresMuxing = false
        )
        return MediaMetadata(
            sourceUrl = url,
            title = post.title,
            authorOrSite = post.author,
            durationSeconds = 0L,
            thumbnailUrl = post.imageUrls.firstOrNull(),
            audioOptions = emptyList(),
            videoOptions = listOf(imageOption)
        )
    }

    private suspend fun executeCancellableMetadataCommand(request: YoutubeDLRequest): String {
        val nativeLibraryDir = context.applicationInfo.nativeLibraryDir
        val baseDir = File(context.noBackupFilesDir, YoutubeDL.baseName)
        val packagesDir = File(baseDir, "packages")
        val pythonDir = File(packagesDir, "python")
        val pythonHome = File(pythonDir, "usr")
        val ytdlpBinary = File(File(baseDir, YoutubeDL.ytdlpDirName), YoutubeDL.ytdlpBin)
        val pythonBinary = File(nativeLibraryDir, "libpython.so")
        val ffmpegBinary = File(nativeLibraryDir, "libffmpeg.so")
        val quickJsBinary = File(nativeLibraryDir, "libqjs.so")
        check(pythonBinary.isFile && ytdlpBinary.isFile) {
            "No se encontraron los binarios requeridos para ejecutar yt-dlp."
        }

        if (!request.hasOption("--cache-dir") || request.getOption("--cache-dir") == null) {
            request.addOption("--no-cache-dir")
        }
        if (quickJsBinary.isFile) {
            request.addOption("--js-runtimes", "quickjs:${quickJsBinary.absolutePath}")
        }
        if (ffmpegBinary.isFile) {
            request.addOption("--ffmpeg-location", ffmpegBinary.absolutePath)
        }

        val command = buildList {
            add(pythonBinary.absolutePath)
            add(ytdlpBinary.absolutePath)
            addAll(request.buildCommand())
        }
        val processBuilder = ProcessBuilder(command)
        processBuilder.environment().apply {
            put(
                "LD_LIBRARY_PATH",
                YtDlpDownloadPolicy.buildProcessLibraryPath(nativeLibraryDir, context.noBackupFilesDir)
                    .joinToString(":")
            )
            put("SSL_CERT_FILE", File(pythonDir, "usr/etc/tls/cert.pem").absolutePath)
            put("PATH", (System.getenv("PATH") ?: "") + ":" + nativeLibraryDir)
            put("PYTHONHOME", pythonHome.absolutePath)
            put("HOME", pythonHome.absolutePath)
            put("TMPDIR", context.cacheDir.absolutePath)
        }

        return suspendCancellableCoroutine { cont ->
            val process = try {
                processBuilder.start()
            } catch (e: IOException) {
                cont.resumeWithException(IOException("No se pudo iniciar yt-dlp para extraer metadatos.", e))
                return@suspendCancellableCoroutine
            }

            val execId = "meta_${UUID.randomUUID().toString().take(8)}"
            val stdout = BoundedOutput(MAX_METADATA_PROCESS_OUTPUT)
            val stderr = BoundedOutput(MAX_CAPTURED_PROCESS_OUTPUT)
            val readFailure = AtomicReference<Exception?>()

            val stdoutReader = Thread({
                drainProcessStream(execId, process.inputStream, stdout, readFailure)
            }, "yt-dlp-meta-out-${execId.take(8)}")
            val stderrReader = Thread({
                drainProcessStream(execId, process.errorStream, stderr, readFailure)
            }, "yt-dlp-meta-err-${execId.take(8)}")

            cont.invokeOnCancellation {
                cancelledExecutions.add(execId)
                destroyProcess(process)
            }

            val waiterThread = Thread({
                try {
                    stdoutReader.start()
                    stderrReader.start()
                    val exitCode = process.waitFor()
                    stdoutReader.join(2_000L)
                    stderrReader.join(2_000L)
                    if (!cont.isActive) return@Thread
                    if (execId !in cancelledExecutions) {
                        readFailure.get()?.let { err ->
                            cont.resumeWithException(IOException("No se pudo leer la salida de metadatos de yt-dlp.", err))
                            return@Thread
                        }
                    }
                    if (exitCode != 0) {
                        if (execId in cancelledExecutions) {
                            cont.resumeWithException(CancellationException("Extracción de metadatos cancelada"))
                        } else {
                            val errText = stderr.toString().trim().ifBlank { "yt-dlp terminó con código $exitCode." }
                            cont.resumeWithException(IllegalStateException(errText))
                        }
                    } else {
                        cont.resume(stdout.toString())
                    }
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    destroyProcess(process)
                    if (cont.isActive) {
                        cont.resumeWithException(CancellationException("Extracción de metadatos interrumpida").apply { initCause(e) })
                    }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                } finally {
                    if (isProcessRunning(process)) {
                        destroyProcess(process)
                    }
                    runCatching { stdoutReader.join(500L) }
                    runCatching { stderrReader.join(500L) }
                    cancelledExecutions.remove(execId)
                }
            }, "yt-dlp-meta-wait-${execId.take(8)}").apply {
                isDaemon = true
            }
            waiterThread.start()
        }
    }

    override suspend fun search(query: String, filterAudioOnly: Boolean): Result<List<MediaMetadata>> = withContext(Dispatchers.IO) {
        // Reemplazar ytmsearch10 (no soportado en algunas versiones) por ytsearch10
        val prefix = "ytsearch10:"
        extractMetadata("$prefix$query").map { listOf(it) }.recover { emptyList() }
    }

    override fun downloadMedia(request: MediaDownloadRequest): Flow<DownloadProgress> = callbackFlow {
        val job = launch(Dispatchers.IO) {
            var temporaryCookieFile: File? = null
            var tempDir: File? = null
            try {
                val cleanUrl = SocialUrlNormalizer.normalize(request.sourceUrl)
                SocialUrlNormalizer.getNonDownloadableReason(cleanUrl)?.let { reason ->
                    throw IllegalArgumentException(reason)
                }
                ensureInitialized()
                val downloadStartedAtMillis = System.currentTimeMillis()
                val outputDir = resolveOutputDirectory(request.outputDirectory)
                val isImageRequest = request.selectedFormat.id.startsWith("image_") ||
                    request.selectedFormat.resolution.equals("IMG", ignoreCase = true) ||
                    socialImageExtractor.isLikelyFacebookPhotoUrl(cleanUrl)

                if (isImageRequest) {
                    val imgResult = downloadSocialImages(cleanUrl, request, outputDir) { done, total ->
                        val fraction = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 0.99f) else 0f
                        trySend(
                            DownloadProgress(
                                request.id,
                                request.title,
                                request.sourceUrl,
                                MediaCategory.VIDEO,
                                "IMG",
                                total,
                                done,
                                fraction,
                                DownloadStatus.DOWNLOADING,
                                if (total > 1L) "Foto $done de $total" else "Descargando imagen"
                            )
                        )
                    }
                    val resolutionTag = if (imgResult.totalImages > 1) "IMG (${imgResult.totalImages})" else "IMG"
                    trySend(
                        DownloadProgress(
                            request.id,
                            imgResult.primaryFile.nameWithoutExtension,
                            request.sourceUrl,
                            MediaCategory.VIDEO,
                            resolutionTag,
                            imgResult.totalBytes,
                            imgResult.totalBytes,
                            1f,
                            DownloadStatus.COMPLETED,
                            outputFilePath = imgResult.primaryFile.absolutePath
                        )
                    )
                    return@launch
                }

                val downloadTempDir = File(context.cacheDir, "turbo_temp_${request.id}_${UUID.randomUUID().toString().take(8)}").apply {
                    if (!isDirectory && !mkdirs()) {
                        error("No se pudo crear el directorio temporal de descarga: $absolutePath")
                    }
                }
                tempDir = downloadTempDir
                temporaryCookieFile = cookieManager.createTemporaryYtDlpCookiesFile(cleanUrl)

                val hasAria2c = File(context.applicationInfo.nativeLibraryDir, "libaria2c.so").isFile
                val secondaryAudioUrl = request.secondarySourceUrl?.takeIf { it.isNotBlank() }

                fun buildReq(
                    useAria: Boolean,
                    useCookies: Boolean,
                    targetUrl: String,
                    isAudioOverride: Boolean?,
                    outputTemplate: String?,
                    hlsSafeMode: Boolean,
                    reinforcedHeaders: Boolean,
                    youtubePlayerClients: String?,
                    relaxCodecConstraint: Boolean,
                    allowThumbnailEmbed: Boolean = true
                ): YoutubeDLRequest =
                    YoutubeDLRequest(targetUrl).apply {
                        addOption("--newline")
                        addOption("--no-warnings")
                        addOption("--no-mtime")
                        addOption("--no-playlist")
                        addOption("--print", "after_move:filepath")

                        val safeTitle = YtDlpDownloadPolicy.sanitizeTitle(request.title)
                        if (outputTemplate != null) {
                            addOption("-o", outputTemplate)
                            addOption("--paths", "temp:${downloadTempDir.absolutePath}")
                        } else {
                            addOption("--paths", "home:${outputDir.absolutePath}")
                            addOption("--paths", "temp:${downloadTempDir.absolutePath}")
                            addOption("-o", "$safeTitle [%(id).16s].%(ext)s")
                        }

                        if (hlsSafeMode) {
                            addOption("--concurrent-fragments", "1")
                            addOption("--hls-use-mpegts")
                            addOption("--no-part")
                        } else {
                            val threads = request.turboThreads.coerceIn(4, 8)
                            addOption("--concurrent-fragments", threads.toString())
                            addOption("--http-chunk-size", "10M")
                            if (useAria && hasAria2c) {
                                addOption("--external-downloader", "aria2c")
                                addOption("--external-downloader-args", YtDlpDownloadPolicy.aria2Arguments(threads))
                            }
                        }

                        val activeCookies = if (useCookies) temporaryCookieFile else null
                        activeCookies?.let { addOption("--cookies", it.absolutePath) }
                        applyPlatformOptions(
                            this,
                            targetUrl,
                            request.headers,
                            hasAuthenticatedCookies = activeCookies != null,
                            reinforcedHeaders = reinforcedHeaders,
                            youtubePlayerClients = youtubePlayerClients
                        )

                        val isAudio = isAudioOverride ?: (request.selectedFormat.category == MediaCategory.AUDIO)
                        if (isAudio) {
                            addOption("-f", YtDlpDownloadPolicy.audioFormatSelector())
                            if (isAudioOverride == null) {
                                addOption("-x")
                                val audioFormat = YtDlpDownloadPolicy.normalizeAudioExtension(request.selectedFormat.extension)
                                addOption("--audio-format", audioFormat)
                                addOption("--audio-quality", "0")
                                if (request.embedMetadata) {
                                    addOption("--embed-metadata")
                                    if (allowThumbnailEmbed &&
                                        !request.thumbnailUrl.isNullOrBlank() &&
                                        YtDlpDownloadPolicy.supportsThumbnailEmbedding(audioFormat)
                                    ) {
                                        addOption("--embed-thumbnail")
                                    }
                                }
                            }
                        } else {
                            val requestedResolution = request.selectedFormat.resolution
                            val preferAvc = if (relaxCodecConstraint) {
                                false
                            } else {
                                preferences.state.value.preferAvcCompatibility
                            }
                            addOption("-f", YtDlpDownloadPolicy.videoFormatSelector(requestedResolution, preferAvc))
                            addOption("-S", YtDlpDownloadPolicy.videoFormatSort(requestedResolution, preferAvc))
                            addOption("--merge-output-format", "mp4")
                        }
                    }

                suspend fun runDownload(
                    useCookies: Boolean,
                    hlsSafeMode: Boolean = false,
                    reinforcedHeaders: Boolean = false,
                    youtubePlayerClients: String? = null,
                    relaxCodecConstraint: Boolean = false,
                    allowAria: Boolean = true,
                    allowThumbnailEmbed: Boolean = true
                ): String =
                    if (allowAria && hasAria2c && !hlsSafeMode && !reinforcedHeaders && youtubePlayerClients == null) {
                        try {
                            executeDownloadRequest(
                                buildReq(true, useCookies, cleanUrl, null, null, false, false, null, relaxCodecConstraint, allowThumbnailEmbed),
                                request.id,
                                downloadTempDir,
                                request.selectedFormat.estimatedSizeBytes
                            ) { parsed, line ->
                                emitProgress(request, parsed, line, isAria = true)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (ariaError: Exception) {
                            currentCoroutineContext().ensureActive()
                            DiagnosticLogger.record("yt-dlp", "aria2 falló; se reintenta sin aria2", ariaError)
                            try {
                                executeDownloadRequest(
                                    buildReq(false, useCookies, cleanUrl, null, null, false, false, null, relaxCodecConstraint, allowThumbnailEmbed),
                                    request.id,
                                    downloadTempDir,
                                    request.selectedFormat.estimatedSizeBytes
                                ) { parsed, line ->
                                    emitProgress(request, parsed, line, isAria = false)
                                }
                            } catch (fallbackError: Exception) {
                                fallbackError.addSuppressed(ariaError)
                                throw fallbackError
                            }
                        }
                    } else {
                        executeDownloadRequest(
                            buildReq(
                                false,
                                useCookies,
                                cleanUrl,
                                null,
                                null,
                                hlsSafeMode,
                                reinforcedHeaders,
                                youtubePlayerClients,
                                relaxCodecConstraint,
                                allowThumbnailEmbed
                            ),
                            request.id,
                            downloadTempDir,
                            request.selectedFormat.estimatedSizeBytes
                        ) { parsed, line ->
                            emitProgress(request, parsed, line, isAria = false)
                        }
                    }

                var imageFallbackResult: com.cdgapp.plexoh.data.engines.SocialImageDownloadResult? = null
                val pairedMergedFile: File? = if (secondaryAudioUrl != null && request.selectedFormat.category == MediaCategory.VIDEO) {
                    try {
                        val safeTitle = YtDlpDownloadPolicy.sanitizeTitle(request.title)
                        val videoTempTemplate = File(downloadTempDir, "paired_video.%(ext)s").absolutePath
                        val audioTempTemplate = File(downloadTempDir, "paired_audio.%(ext)s").absolutePath
                        val hasCookies = temporaryCookieFile != null
                        val isYouTube = YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl)

                        suspend fun runPairedTrack(
                            targetUrl: String,
                            isAudioOverride: Boolean,
                            outputTemplate: String,
                            estimatedSizeBytes: Long,
                            reportProgress: Boolean
                        ): String {
                            val progressCallback: (ParsedDownloadProgress, String) -> Unit = { parsed, line ->
                                if (reportProgress) {
                                    emitProgress(request, parsed, line, isAria = false)
                                }
                            }
                            var latestErr: Exception
                            try {
                                return executeDownloadRequest(
                                    buildReq(false, hasCookies, targetUrl, isAudioOverride, outputTemplate, false, false, null, false),
                                    request.id,
                                    downloadTempDir,
                                    estimatedSizeBytes,
                                    progressCallback
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (primaryErr: Exception) {
                                latestErr = primaryErr
                            }

                            if (YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestErr.message)) {
                                delay(1_200L)
                                currentCoroutineContext().ensureActive()
                                try {
                                    return executeDownloadRequest(
                                        buildReq(false, hasCookies, targetUrl, isAudioOverride, outputTemplate, false, false, null, false),
                                        request.id,
                                        downloadTempDir,
                                        estimatedSizeBytes,
                                        progressCallback
                                    )
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (retryErr: Exception) {
                                    retryErr.addSuppressed(latestErr)
                                    latestErr = retryErr
                                }
                            }

                            if (hasCookies && (
                                    (isYouTube && YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestErr.message)) ||
                                        (!isYouTube && YtDlpDownloadPolicy.isHttp403Error(latestErr.message))
                                    )
                            ) {
                                try {
                                    return executeDownloadRequest(
                                        buildReq(false, false, targetUrl, isAudioOverride, outputTemplate, false, false, null, false),
                                        request.id,
                                        downloadTempDir,
                                        estimatedSizeBytes,
                                        progressCallback
                                    )
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (noCookieErr: Exception) {
                                    noCookieErr.addSuppressed(latestErr)
                                    latestErr = noCookieErr
                                }
                            }

                            if (!isAudioOverride && preferences.state.value.preferAvcCompatibility &&
                                isYouTube && YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestErr.message)
                            ) {
                                try {
                                    return executeDownloadRequest(
                                        buildReq(false, false, targetUrl, false, outputTemplate, false, false, null, true),
                                        request.id,
                                        downloadTempDir,
                                        estimatedSizeBytes,
                                        progressCallback
                                    )
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (relaxedErr: Exception) {
                                    relaxedErr.addSuppressed(latestErr)
                                    latestErr = relaxedErr
                                }
                            }

                            if (isYouTube && YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestErr.message)) {
                                for (clientProfile in YOUTUBE_FALLBACK_CLIENTS) {
                                    try {
                                        return executeDownloadRequest(
                                            buildReq(false, false, targetUrl, isAudioOverride, outputTemplate, false, false, clientProfile, true),
                                            request.id,
                                            downloadTempDir,
                                            estimatedSizeBytes,
                                            progressCallback
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (clientErr: Exception) {
                                        clientErr.addSuppressed(latestErr)
                                        latestErr = clientErr
                                    }
                                }
                            }

                            throw latestErr
                        }

                        val videoOutput = runPairedTrack(
                            targetUrl = cleanUrl,
                            isAudioOverride = false,
                            outputTemplate = videoTempTemplate,
                            estimatedSizeBytes = request.selectedFormat.estimatedSizeBytes,
                            reportProgress = true
                        )
                        val audioOutput = runPairedTrack(
                            targetUrl = secondaryAudioUrl,
                            isAudioOverride = true,
                            outputTemplate = audioTempTemplate,
                            estimatedSizeBytes = 0L,
                            reportProgress = false
                        )
                        val videoFile = findOutputFile(videoOutput, downloadTempDir, downloadStartedAtMillis)
                            ?: error("No se descargó la pista de video para ${request.title}")
                        val audioFile = findOutputFile(audioOutput, downloadTempDir, downloadStartedAtMillis)
                            ?: error("No se descargó la pista de audio para ${request.title}")
                        val mergedTarget = File(outputDir, "$safeTitle [${request.id.take(8)}].mp4")
                        mergeReplacingAudio(
                            videoPath = videoFile.absolutePath,
                            audioPath = audioFile.absolutePath,
                            audioExt = audioFile.extension,
                            outputPath = mergedTarget.absolutePath
                        ).getOrThrow()
                        mergedTarget.takeIf { it.isFile && it.length() > 0L }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (pairedError: Exception) {
                        currentCoroutineContext().ensureActive()
                        DiagnosticLogger.record(
                            "yt-dlp",
                            "Fallo al combinar pista doblada/secundaria; continuando descarga estándar",
                            pairedError
                        )
                        null
                    }
                } else {
                    null
                }
                val finalFile = pairedMergedFile ?: run {
                    val hasCookies = temporaryCookieFile != null
                    val output = try {
                        runDownload(hasCookies)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (primaryError: Exception) {
                        currentCoroutineContext().ensureActive()
                        var latestError: Exception = primaryError
                        var recoveredOutput: String? = null

                        if (YtDlpDownloadPolicy.isThumbnailPostprocessingError(latestError.message)) {
                            DiagnosticLogger.record(
                                "yt-dlp",
                                "Error al incrustar miniatura en formato de salida; reintentando sin --embed-thumbnail",
                                latestError
                            )
                            try {
                                recoveredOutput = runDownload(
                                    useCookies = hasCookies,
                                    allowAria = false,
                                    allowThumbnailEmbed = false
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (thumbError: Exception) {
                                thumbError.addSuppressed(latestError)
                                latestError = thumbError
                            }
                        }

                        if (recoveredOutput == null && YtDlpDownloadPolicy.isHlsRenameOrFragmentError(latestError.message)) {
                            DiagnosticLogger.record("yt-dlp", "Fallo en fragmento HLS; reintentando en modo seguro", latestError)
                            try {
                                recoveredOutput = runDownload(hasCookies, hlsSafeMode = true)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (hlsError: Exception) {
                                hlsError.addSuppressed(latestError)
                                latestError = hlsError
                            }
                        }

                        if (recoveredOutput == null && YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message)) {
                            DiagnosticLogger.record("yt-dlp", "Timeout en descarga; reintentando...", latestError)
                            delay(1_500L)
                            currentCoroutineContext().ensureActive()
                            try {
                                recoveredOutput = runDownload(hasCookies)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (retryError: Exception) {
                                retryError.addSuppressed(latestError)
                                latestError = retryError
                            }
                        }

                        if (recoveredOutput == null &&
                            !YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl) &&
                            YtDlpDownloadPolicy.isHttp403Error(latestError.message)
                        ) {
                            DiagnosticLogger.record("yt-dlp", "HTTP 403 en descarga; reintentando con cabeceras reforzadas", latestError)
                            try {
                                recoveredOutput = runDownload(hasCookies, reinforcedHeaders = true)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (forbiddenError: Exception) {
                                forbiddenError.addSuppressed(latestError)
                                latestError = forbiddenError
                            }
                        }

                        if (recoveredOutput == null && hasCookies &&
                            !YtDlpDownloadPolicy.isAuthRequiredError(latestError.message) && (
                                (YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl) &&
                                    YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestError.message)) ||
                                    (!YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl) &&
                                        YtDlpDownloadPolicy.isHttp403Error(latestError.message)) ||
                                    (YtDlpDownloadPolicy.isInstagramUrl(cleanUrl) &&
                                        YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message))
                                )
                        ) {
                            DiagnosticLogger.record("yt-dlp", "Reintentando descarga sin cookies", latestError)
                            try {
                                recoveredOutput = runDownload(
                                    useCookies = false,
                                    reinforcedHeaders = !YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl) &&
                                        YtDlpDownloadPolicy.isHttp403Error(latestError.message)
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (noCookieError: Exception) {
                                noCookieError.addSuppressed(latestError)
                                latestError = noCookieError
                            }
                        }

                        if (recoveredOutput == null &&
                            preferences.state.value.preferAvcCompatibility &&
                            YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl) &&
                            YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestError.message)
                        ) {
                            DiagnosticLogger.record(
                                "yt-dlp",
                                "Reintentando descarga YouTube relajando restricción AVC",
                                latestError
                            )
                            try {
                                recoveredOutput = runDownload(
                                    useCookies = false,
                                    relaxCodecConstraint = true,
                                    allowAria = false
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (relaxedError: Exception) {
                                relaxedError.addSuppressed(latestError)
                                latestError = relaxedError
                            }
                        }

                        if (recoveredOutput == null &&
                            YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl) &&
                            YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestError.message)
                        ) {
                            for (clientProfile in YOUTUBE_FALLBACK_CLIENTS) {
                                DiagnosticLogger.record(
                                    "yt-dlp",
                                    "Reintentando descarga YouTube ($clientProfile, selector flexible)",
                                    latestError
                                )
                                try {
                                    recoveredOutput = runDownload(
                                        useCookies = false,
                                        youtubePlayerClients = clientProfile,
                                        relaxCodecConstraint = true,
                                        allowAria = false
                                    )
                                    break
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (clientError: Exception) {
                                    clientError.addSuppressed(latestError)
                                    latestError = clientError
                                }
                            }
                        }

                        val errMsg = latestError.message.orEmpty()
                        val canTryImageFallback = YtDlpDownloadPolicy.isImageOnlyPostError(errMsg) ||
                            (YtDlpDownloadPolicy.isInstagramUrl(cleanUrl) &&
                                YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError(errMsg)) ||
                            (socialImageExtractor.isFacebookUrl(cleanUrl) && (
                                errMsg.contains("unsupported url", ignoreCase = true) ||
                                    errMsg.contains("no video formats", ignoreCase = true) ||
                                    errMsg.contains("unable to extract", ignoreCase = true)
                                ))
                        if (recoveredOutput == null && canTryImageFallback) {
                            DiagnosticLogger.record("yt-dlp", "Publicación sin video; descargando imágenes/carrusel", latestError)
                            try {
                                imageFallbackResult = downloadSocialImages(cleanUrl, request, outputDir) { done, total ->
                                    val fraction = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 0.99f) else 0f
                                    trySend(
                                        DownloadProgress(
                                            request.id,
                                            request.title,
                                            request.sourceUrl,
                                            MediaCategory.VIDEO,
                                            "IMG",
                                            total,
                                            done,
                                            fraction,
                                            DownloadStatus.DOWNLOADING,
                                            if (total > 1L) "Foto $done de $total" else "Descargando imagen"
                                        )
                                    )
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (imageError: Exception) {
                                imageError.addSuppressed(latestError)
                                latestError = imageError
                            }
                        }

                        if (imageFallbackResult != null) {
                            ""
                        } else {
                            recoveredOutput ?: throw wrapActionableErrorIfNeeded(cleanUrl, hasCookies, latestError)
                        }
                    }
                    imageFallbackResult?.primaryFile ?: findOutputFile(output, outputDir, downloadStartedAtMillis)
                }
                    ?: error("No se encontró video descargable en este enlace (puede ser solo imagen, carrusel de fotos o un enlace privado).")

                val resolvedResolutionLabel = imageFallbackResult?.let {
                    if (it.totalImages > 1) "IMG (${it.totalImages})" else "IMG"
                } ?: request.selectedFormat.resolution ?: "MP4"
                val reportedBytes = imageFallbackResult?.totalBytes ?: finalFile.length()

                trySend(DownloadProgress(
                    request.id, finalFile.nameWithoutExtension, request.sourceUrl,
                    request.selectedFormat.category, resolvedResolutionLabel,
                    reportedBytes, reportedBytes, 1f, DownloadStatus.COMPLETED,
                    outputFilePath = finalFile.absolutePath
                ))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                currentCoroutineContext().ensureActive()
                val cleanMessage = sanitizeYtDlpErrorMessage(e.message).ifBlank { e.javaClass.simpleName }
                DiagnosticLogger.record("yt-dlp", "Error de descarga ${request.id}: $cleanMessage", e)
                trySend(DownloadProgress(
                    request.id, request.title, request.sourceUrl, request.selectedFormat.category,
                    "Error", 0, 0, 0f, DownloadStatus.FAILED,
                    errorMessage = cleanMessage
                ))
            } finally {
                temporaryCookieFile?.delete()
                tempDir?.deleteRecursively()
                close()
            }
        }
        awaitClose { destroyDownloadProcess(request.id) }
    }.flowOn(Dispatchers.IO)

    private fun executeDownloadRequest(
        request: YoutubeDLRequest,
        processId: String,
        downloadDirectory: File,
        estimatedSizeBytes: Long,
        onLine: (ParsedDownloadProgress, String) -> Unit
    ): String {
        val nativeLibraryDir = context.applicationInfo.nativeLibraryDir
        val baseDir = File(context.noBackupFilesDir, YoutubeDL.baseName)
        val packagesDir = File(baseDir, "packages")
        val pythonDir = File(packagesDir, "python")
        val ffmpegDir = File(packagesDir, "ffmpeg")
        val aria2cDir = File(packagesDir, "aria2c")
        val pythonHome = File(pythonDir, "usr")
        val ytdlpBinary = File(File(baseDir, YoutubeDL.ytdlpDirName), YoutubeDL.ytdlpBin)
        val pythonBinary = File(nativeLibraryDir, "libpython.so")
        val ffmpegBinary = File(nativeLibraryDir, "libffmpeg.so")
        val quickJsBinary = File(nativeLibraryDir, "libqjs.so")
        check(pythonBinary.isFile && ytdlpBinary.isFile && ffmpegBinary.isFile) {
            "No se encontraron los binarios requeridos para ejecutar yt-dlp."
        }

        if (!request.hasOption("--cache-dir") || request.getOption("--cache-dir") == null) {
            request.addOption("--no-cache-dir")
        }
        if (quickJsBinary.isFile) {
            request.addOption("--js-runtimes", "quickjs:${quickJsBinary.absolutePath}")
        }
        request.addOption("--ffmpeg-location", ffmpegBinary.absolutePath)

        val command = buildList {
            add(pythonBinary.absolutePath)
            add(ytdlpBinary.absolutePath)
            addAll(request.buildCommand())
        }
        val processBuilder = ProcessBuilder(command)
        processBuilder.environment().apply {
            put(
                "LD_LIBRARY_PATH",
                YtDlpDownloadPolicy.buildProcessLibraryPath(nativeLibraryDir, context.noBackupFilesDir)
                    .joinToString(":")
            )
            put("SSL_CERT_FILE", File(pythonDir, "usr/etc/tls/cert.pem").absolutePath)
            put("PATH", (System.getenv("PATH") ?: "") + ":" + nativeLibraryDir)
            put("PYTHONHOME", pythonHome.absolutePath)
            put("HOME", pythonHome.absolutePath)
            put("TMPDIR", context.cacheDir.absolutePath)
        }

        val execId = "${processId}_${UUID.randomUUID().toString().take(8)}"
        activeExecutionIds.put(processId, execId)?.let { previousExecId ->
            destroyExecutionById(previousExecId)
        }

        val process = try {
            processBuilder.start()
        } catch (e: IOException) {
            activeExecutionIds.remove(processId, execId)
            throw IOException("No se pudo iniciar yt-dlp.", e)
        }
        downloadProcesses[execId] = process

        val stdout = BoundedOutput(MAX_CAPTURED_PROCESS_OUTPUT)
        val stderr = BoundedOutput(MAX_CAPTURED_PROCESS_OUTPUT)
        val readFailure = AtomicReference<Exception?>()
        val lastReportedBytes = AtomicLong(0L)
        val knownTotalBytes = AtomicLong(estimatedSizeBytes.coerceAtLeast(0L))
        val lastEventTimestamp = AtomicLong(System.currentTimeMillis())
        val parser = YtDlpProgressParser()
        val stdoutReader = Thread({
            drainProcessStream(execId, process.inputStream, stdout, readFailure) { line ->
                lastEventTimestamp.set(System.currentTimeMillis())
                val progress = parser.parse(line)
                if (progress.totalBytes > 0L) {
                    knownTotalBytes.accumulateAndGet(progress.totalBytes, ::maxOf)
                }
                if (progress.downloadedBytes > 0L) {
                    lastReportedBytes.accumulateAndGet(progress.downloadedBytes, ::maxOf)
                }
                if (progress.percent >= 0f || isMuxProgressLine(line)) {
                    onLine(progress, line)
                }
            }
        }, "yt-dlp-stdout-${execId.take(8)}")
        val stderrReader = Thread({
            drainProcessStream(execId, process.errorStream, stderr, readFailure)
        }, "yt-dlp-stderr-${execId.take(8)}")
        val diskProgressReader = Thread({
            var lastSampleTime = System.nanoTime()
            while (isProcessRunning(process) && execId !in cancelledExecutions) {
                try {
                    Thread.sleep(DISK_PROGRESS_INTERVAL_MILLIS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                val diskBytes = downloadDirectory.walkTopDown()
                    .filter(File::isFile)
                    .sumOf(File::length)
                val previousBytes = lastReportedBytes.get()
                val activeTotalBytes = knownTotalBytes.get()
                val nowMillis = System.currentTimeMillis()
                if (diskBytes <= previousBytes) {
                    if (nowMillis - lastEventTimestamp.get() >= 30_000L) {
                        lastEventTimestamp.set(nowMillis)
                        val percent = if (activeTotalBytes > 0L && previousBytes > 0L) {
                            (previousBytes.toDouble() * 100.0 / activeTotalBytes).coerceIn(0.0, 99.0).toFloat()
                        } else -1f
                        onLine(
                            ParsedDownloadProgress(
                                percent = percent,
                                etaSeconds = -1L,
                                downloadedBytes = previousBytes,
                                totalBytes = activeTotalBytes,
                                speed = "Procesando..."
                            ),
                            "Heartbeat"
                        )
                    }
                    continue
                }

                lastEventTimestamp.set(nowMillis)
                val previousTime = lastSampleTime
                lastSampleTime = System.nanoTime()
                val elapsedSeconds = ((lastSampleTime - previousTime) / 1_000_000_000.0)
                    .coerceAtLeast(0.001)
                val bytesPerSecond = ((diskBytes - previousBytes) / elapsedSeconds).toLong()
                lastReportedBytes.accumulateAndGet(diskBytes, ::maxOf)
                val percent = if (activeTotalBytes > 0L) {
                    (diskBytes.toDouble() * 100.0 / activeTotalBytes)
                        .coerceIn(0.0, 99.0)
                        .toFloat()
                } else {
                    -1f
                }
                val etaSeconds = if (activeTotalBytes > diskBytes && bytesPerSecond > 0L) {
                    (activeTotalBytes - diskBytes) / bytesPerSecond
                } else {
                    -1L
                }
                onLine(
                    ParsedDownloadProgress(
                        percent = percent,
                        etaSeconds = etaSeconds,
                        downloadedBytes = diskBytes,
                        totalBytes = activeTotalBytes,
                        speed = formatTransferSpeed(bytesPerSecond)
                    ),
                    "Disk progress"
                )
            }
        }, "yt-dlp-disk-progress-${execId.take(8)}").apply {
            isDaemon = true
        }

        try {
            stdoutReader.start()
            stderrReader.start()
            diskProgressReader.start()
            val exitCode = process.waitFor()
            stdoutReader.join(2_000L)
            stderrReader.join(2_000L)
            if (execId !in cancelledExecutions) {
                readFailure.get()?.let { throw IOException("No se pudo leer la salida de yt-dlp.", it) }
            }
            if (exitCode != 0) {
                if (execId in cancelledExecutions || Thread.currentThread().isInterrupted) {
                    throw CancellationException("Descarga cancelada")
                }
                error(stderr.toString().ifBlank { "yt-dlp terminó con código $exitCode." })
            }
            return stdout.toString()
        } catch (e: InterruptedException) {
            cancelledExecutions.add(execId)
            destroyProcess(process)
            Thread.currentThread().interrupt()
            throw CancellationException("Ejecución de yt-dlp interrumpida").apply { initCause(e) }
        } finally {
            diskProgressReader.interrupt()
            if (isProcessRunning(process)) {
                cancelledExecutions.add(execId)
                destroyProcess(process)
            }
            stdoutReader.join(1_000L)
            stderrReader.join(1_000L)
            downloadProcesses.remove(execId, process)
            activeExecutionIds.remove(processId, execId)
            cancelledExecutions.remove(execId)
        }
    }

    private fun isProcessRunning(process: Process): Boolean = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun drainProcessStream(
        execId: String,
        stream: java.io.InputStream,
        output: BoundedOutput,
        failure: AtomicReference<Exception?>,
        onLine: (String) -> Unit = {}
    ) {
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    output.appendLine(line)
                    try {
                        onLine(line)
                    } catch (e: Exception) {
                        if (execId !in cancelledExecutions) {
                            failure.compareAndSet(null, e)
                        }
                    }
                }
            }
        } catch (e: IOException) {
            if (execId !in cancelledExecutions && !Thread.currentThread().isInterrupted) {
                failure.compareAndSet(null, e)
            }
        }
    }

    private fun destroyDownloadProcess(processId: String) {
        activeExecutionIds.remove(processId)?.let(::destroyExecutionById)
        YoutubeDL.getInstance().destroyProcessById(processId)
    }

    private fun destroyExecutionById(execId: String) {
        cancelledExecutions.add(execId)
        downloadProcesses.remove(execId)?.let(::destroyProcess)
    }

    private fun destroyProcess(process: Process) {
        process.destroy()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(500, TimeUnit.MILLISECONDS)
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                process.destroyForcibly()
            }
        }
    }

    private class BoundedOutput(private val maxCharacters: Int) {
        private val buffer = StringBuilder()

        fun appendLine(line: String) {
            if (line.length >= maxCharacters) {
                buffer.setLength(0)
                buffer.append(line, line.length - maxCharacters, line.length)
            } else {
                buffer.append(line)
            }
            buffer.append('\n')
            if (buffer.length > maxCharacters) {
                buffer.delete(0, buffer.length - maxCharacters)
            }
        }

        override fun toString(): String = buffer.toString()
    }

    private data class ParsedDownloadProgress(
        val percent: Float = -1f,
        val etaSeconds: Long = -1L,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val speed: String? = null
    )

    private inner class YtDlpProgressParser {
        private var progress = ParsedDownloadProgress()

        fun parse(line: String): ParsedDownloadProgress {
            val downloadMatch = DOWNLOAD_PROGRESS_REGEX.find(line)
            val ariaMatch = ARIA_PROGRESS_REGEX.find(line)
            when {
                downloadMatch != null -> {
                    val percent = downloadMatch.groupValues[1].toFloatOrNull() ?: progress.percent
                    val totalBytes = parseByteCount(downloadMatch.groupValues[2])
                    val rawSpeed = downloadMatch.groupValues[3]
                    val rawEta = downloadMatch.groupValues[4]
                    progress = ParsedDownloadProgress(
                        percent = percent,
                        etaSeconds = if (rawEta.contains(':')) parseEtaSeconds(rawEta) else -1L,
                        downloadedBytes = (totalBytes * percent / 100f).toLong(),
                        totalBytes = totalBytes,
                        speed = rawSpeed.takeUnless {
                            it.isBlank() || it.equals("Unknown", ignoreCase = true) || it.equals("N/A", ignoreCase = true)
                        }
                    )
                }
                ariaMatch != null -> {
                    val percent = ariaMatch.groupValues[1].toFloatOrNull() ?: progress.percent
                    val minutes = ariaMatch.groupValues[3].toLongOrNull() ?: 0L
                    val seconds = ariaMatch.groupValues[5].toLongOrNull()
                    val sizes = ARIA_SIZE_REGEX.find(line)?.destructured
                    val downloaded = sizes?.component1()?.let(::parseByteCount) ?: progress.downloadedBytes
                    val total = sizes?.component2()?.let(::parseByteCount) ?: progress.totalBytes
                    progress = ParsedDownloadProgress(
                        percent = percent,
                        etaSeconds = if (seconds == null) -1L else minutes * 60 + seconds,
                        downloadedBytes = downloaded.takeIf { it > 0L }
                            ?: (total * percent / 100f).toLong(),
                        totalBytes = total,
                        speed = ARIA_SPEED_REGEX.find(line)?.groupValues?.getOrNull(1)
                    )
                }
                line.contains("size=") -> progress = progress.copy(percent = 99f)
            }
            return progress
        }
    }

    private fun ProducerScope<DownloadProgress>.emitProgress(
        req: MediaDownloadRequest,
        parsed: ParsedDownloadProgress,
        line: String,
        isAria: Boolean
    ) {
        val totalBytes = parsed.totalBytes.takeIf { it > 0L } ?: req.selectedFormat.estimatedSizeBytes
        val downloadedBytes = parsed.downloadedBytes.takeIf { it > 0L }
            ?: if (parsed.percent >= 0f && totalBytes > 0L) {
                (totalBytes * (parsed.percent.coerceIn(0f, 100f) / 100f)).toLong()
            } else {
                0L
            }
        val effectivePercent = when {
            parsed.percent >= 0f -> parsed.percent.coerceIn(0f, 100f)
            totalBytes > 0L && downloadedBytes > 0L ->
                ((downloadedBytes.toDouble() * 100.0) / totalBytes.toDouble()).toFloat().coerceIn(0f, 99f)
            else -> 0f
        }
        val speed = parsed.speed
            ?: ARIA_SPEED_REGEX.find(line)?.groupValues?.getOrNull(1)
            ?: AT_SPEED_REGEX.find(line)?.groupValues?.getOrNull(1)
                ?.takeUnless { it.equals("Unknown", ignoreCase = true) || it.equals("N/A", ignoreCase = true) }
        val activeThreads = req.turboThreads.coerceIn(4, 8)
        val details = buildList {
            speed?.let(::add)
            parsed.etaSeconds.takeIf { it >= 0L }?.let { add("ETA ${formatEta(it)}") }
            add("$activeThreads ${if (activeThreads == 1) "hilo" else "hilos"}")
            if (isAria) add("Turbo")
        }.joinToString(" • ").ifBlank { null }
        val isMux = isMuxProgressLine(line)

        trySend(DownloadProgress(
            req.id, req.title, req.sourceUrl, req.selectedFormat.category, req.selectedFormat.resolution ?: "HD",
            totalBytes, downloadedBytes,
            effectivePercent / 100f,
            if (isMux) DownloadStatus.PROCESSING else DownloadStatus.DOWNLOADING,
            details
        ))
    }

    private fun isMuxProgressLine(line: String): Boolean =
        line.contains("[Merger]") || line.contains("ffmpeg") || line.contains("[ExtractAudio]")

    private fun parseByteCount(value: String): Long {
        val match = SIZE_VALUE_REGEX.find(value) ?: return 0L
        val amount = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val unit = match.groupValues[2]
        val exponent = when (unit.firstOrNull()?.uppercaseChar()) {
            'K' -> 1
            'M' -> 2
            'G' -> 3
            'T' -> 4
            'P' -> 5
            else -> 0
        }
        val base = if (unit.contains("i", ignoreCase = true)) 1024.0 else 1000.0
        return (amount * Math.pow(base, exponent.toDouble())).toLong().coerceAtLeast(0L)
    }

    private fun parseEtaSeconds(value: String): Long =
        value.split(':').mapNotNull(String::toLongOrNull).fold(0L) { total, part ->
            total * 60L + part
        }

    private fun formatTransferSpeed(bytesPerSecond: Long): String {
        val speed = bytesPerSecond / 1024.0
        return if (speed >= 1024.0) {
            String.format(Locale.US, "%.1f MB/s", speed / 1024.0)
        } else {
            String.format(Locale.US, "%.0f KB/s", speed)
        }
    }

    private fun formatEta(seconds: Long): String {
        val hours = seconds / 3600L
        val minutes = seconds % 3600L / 60L
        val remainingSeconds = seconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remainingSeconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, remainingSeconds)
        }
    }

    override suspend fun executeCommand(command: List<String>, onProgress: (Float) -> Unit): Result<MediaProcessOutput> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInitialized()
            val nativeLibraryDir = context.applicationInfo.nativeLibraryDir
            val ffmpegBin = File(nativeLibraryDir, "libffmpeg.so")
            check(ffmpegBin.isFile) { "No se encontró el binario libffmpeg.so en $nativeLibraryDir" }
            val pb = ProcessBuilder(listOf(ffmpegBin.absolutePath) + command).redirectErrorStream(true)
            pb.environment().apply {
                put(
                    "LD_LIBRARY_PATH",
                    YtDlpDownloadPolicy.buildProcessLibraryPath(nativeLibraryDir, context.noBackupFilesDir)
                        .joinToString(":")
                )
                put("TMPDIR", context.cacheDir.absolutePath)
                put("HOME", File(context.noBackupFilesDir, "${YoutubeDL.baseName}/packages/python/usr").absolutePath)
            }
            val process = pb.start()
            
            val logsBuilder = StringBuilder()
            var durationSeconds = 0.0

            process.inputStream.bufferedReader().use { reader ->
                reader.forEachLine { line ->
                    logsBuilder.appendLine(line)
                    FFMPEG_DURATION_REGEX.find(line)?.let { m ->
                        durationSeconds = m.groupValues[1].toDouble() * 3600 +
                            m.groupValues[2].toDouble() * 60 +
                            m.groupValues[3].toDouble()
                    }
                    if (durationSeconds > 0) {
                        FFMPEG_TIME_REGEX.find(line)?.let { m ->
                            val current = m.groupValues[1].toDouble() * 3600 +
                                m.groupValues[2].toDouble() * 60 +
                                m.groupValues[3].toDouble()
                            onProgress((current / durationSeconds).toFloat().coerceIn(0f, 0.99f))
                        }
                    }
                }
            }
            val exitCode = process.waitFor()
            val logs = logsBuilder.toString()
            check(exitCode == 0) {
                "FFmpeg finalizó con código $exitCode: ${logs.takeLast(2_000)}"
            }
            MediaProcessOutput(exitCode, command.last(), logs)
        }
    }

    override suspend fun mergeAudioVideo(v: String, a: String, o: String, p: (Float) -> Unit): Result<String> =
        executeCommand(listOf("-y", "-i", v, "-i", a, "-c", "copy", "-movflags", "+faststart", o), p).map { it.outputPath }

    private suspend fun mergeReplacingAudio(
        videoPath: String,
        audioPath: String,
        audioExt: String,
        outputPath: String
    ): Result<String> {
        val canStreamCopyAudio = audioExt.equals("m4a", ignoreCase = true) ||
            audioExt.equals("aac", ignoreCase = true) ||
            audioExt.equals("mp4", ignoreCase = true)
        val cmd = buildList {
            addAll(listOf("-y", "-i", videoPath, "-i", audioPath, "-map", "0:v:0", "-map", "1:a:0"))
            if (canStreamCopyAudio) {
                addAll(listOf("-c", "copy"))
            } else {
                addAll(listOf("-c:v", "copy", "-c:a", "aac", "-b:a", "192k"))
            }
            addAll(listOf("-shortest", "-movflags", "+faststart", outputPath))
        }
        return executeCommand(cmd) {}.map { it.outputPath }
    }

    override suspend fun convertMedia(i: String, o: String, f: MediaFormatOption, p: (Float) -> Unit): Result<String> =
        executeCommand(listOf("-y", "-i", i, o), p).map { it.outputPath }

    override suspend fun convertAudioWithTags(i: String, o: String, f: MediaFormatOption, t: String, a: String?, thumb: String?, p: (Float) -> Unit): Result<String> =
        executeCommand(listOf("-y", "-i", i, "-metadata", "title=$t", "-metadata", "artist=${a ?: ""}", o), p).map { it.outputPath }

    private fun mapVideoInfoToMetadata(sourceUrl: String, info: VideoInfo): MediaMetadata {
        return buildMediaMetadata(
            sourceUrl = sourceUrl,
            title = info.title ?: "Video",
            author = info.uploader ?: "Web",
            durationSeconds = info.duration.toLong().coerceAtLeast(0L),
            thumbnailUrl = info.thumbnail
        )
    }

    private fun mapPrintedInfoToMetadata(sourceUrl: String, output: String): MediaMetadata {
        val jsonLine = output.lineSequence().lastOrNull { it.isNotBlank() }
            ?: error("yt-dlp no devolvió metadatos para $sourceUrl")
        val info = JSONObject(jsonLine)
        val title = info.optString("title").takeIf { it.isNotBlank() && it != "null" && it != "NA" } ?: "Video"
        val author = info.optString("uploader").takeIf { it.isNotBlank() && it != "null" && it != "NA" } ?: "Web"
        val thumbnailUrl = info.optString("thumbnail")
            .takeIf { it.isNotBlank() && it != "null" && it != "NA" }
        return YtDlpFormatMapper.buildMetadata(
            sourceUrl = sourceUrl,
            title = title,
            author = author,
            durationSeconds = info.optLong("duration").coerceAtLeast(0L),
            thumbnailUrl = thumbnailUrl,
            info = info
        )
    }

    private fun buildMediaMetadata(
        sourceUrl: String,
        title: String,
        author: String,
        durationSeconds: Long,
        thumbnailUrl: String?
    ): MediaMetadata {
        val audioOptions = AudioQualityFormat.entries.map {
            MediaFormatOption("audio_${it.extension}", it.label, it.extension, MediaCategory.AUDIO, it.bitrateHint, 0, "Tamaño variable", true)
        }
        val videoOptions = VideoQualityOption.entries.map {
            MediaFormatOption("video_${it.label}", it.label, it.container, MediaCategory.VIDEO, it.label, 0, "Tamaño variable", true)
        }
        return MediaMetadata(sourceUrl, title, author, durationSeconds, thumbnailUrl, audioOptions, videoOptions)
    }

    private fun resolveOutputDirectory(custom: String?): File {
        val defaultDirectory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.filesDir
        val outputDirectory = custom?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File(defaultDirectory, preferences.state.value.downloadSubfolder.ifBlank { "Plexoh" })
        if (!outputDirectory.isDirectory && !outputDirectory.mkdirs()) {
            error("No se pudo crear el directorio de descarga: ${outputDirectory.absolutePath}")
        }
        return outputDirectory
    }

    private fun findOutputFile(
        output: String,
        expectedDir: File,
        startedAtMillis: Long = 0L
    ): File? {
        val canonicalDir = runCatching { expectedDir.canonicalFile }.getOrNull() ?: expectedDir
        val fromStdout = output.lineSequence()
            .map { it.trim() }
            .lastOrNull { line ->
                if (line.isBlank()) {
                    false
                } else {
                    val direct = File(line)
                    val candidate = if (direct.isAbsolute) direct else File(canonicalDir, line)
                    candidate.isFile &&
                        candidate.length() > 0L &&
                        runCatching { candidate.canonicalFile.parentFile == canonicalDir }.getOrDefault(false)
                }
            }
            ?.let { line ->
                val direct = File(line)
                if (direct.isAbsolute) direct else File(canonicalDir, line)
            }
        if (fromStdout != null) return fromStdout

        if (startedAtMillis <= 0L) return null
        return canonicalDir.listFiles()
            ?.asSequence()
            ?.filter { file ->
                if (!file.isFile || file.length() <= 0L) return@filter false
                val nameLower = file.name.lowercase(Locale.US)
                !nameLower.endsWith(".part") &&
                    !nameLower.endsWith(".ytdl") &&
                    !nameLower.endsWith(".temp") &&
                    !nameLower.endsWith(".tmp") &&
                    !nameLower.contains(".part-frag") &&
                    file.lastModified() >= startedAtMillis - 2_000L
            }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun sanitizeYtDlpErrorMessage(raw: String?): String {
        val original = raw.orEmpty().trim()
        if (original.isBlank()) return ""
        return original
            .substringBefore("; please report this issue on")
            .substringBefore("; please report this issue at")
            .replace(GITHUB_YTDLP_URL_REGEX, "")
            .trim()
            .trimEnd(';', '.', ',', ' ')
    }

    private fun wrapActionableErrorIfNeeded(
        url: String,
        hadCookies: Boolean,
        error: Exception
    ): Exception {
        val cleanRaw = sanitizeYtDlpErrorMessage(error.message)
        val lower = cleanRaw.lowercase(Locale.US)

        if (YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(cleanRaw)) {
            val detail = cleanRaw.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            return IllegalStateException(
                "Error de conexión (sin internet o DNS no disponible). Verifica tu red e inténtalo de nuevo.$detail",
                error
            )
        }

        if (YtDlpDownloadPolicy.isInstagramUrl(url)) {
            when {
                YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError(cleanRaw) -> {
                    val detail = cleanRaw.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    val guidance = if (hadCookies) {
                        "AUTH_REQUIRED: Contenido de Instagram restringido o sesión caducada. Inicia sesión de nuevo en Instagram desde el navegador o actualiza tus cookies.$detail"
                    } else {
                        "AUTH_REQUIRED: Este contenido de Instagram está restringido o requiere iniciar sesión. Abre Instagram en el navegador de Plexoh para iniciar sesión o importa tus cookies.$detail"
                    }
                    return IllegalStateException(guidance, error)
                }
                lower.contains("there is no video in this post") ||
                    lower.contains("no video formats found") -> {
                    return IllegalStateException(
                        "Esta publicación de Instagram no contiene video (solo imágenes o carrusel de fotos).",
                        error
                    )
                }
                lower.contains("unable to extract data") -> {
                    return IllegalStateException(
                        "No se pudo extraer video de este enlace de Instagram. Verifica que sea un Reel o publicación con video (no un perfil).",
                        error
                    )
                }
            }
        }

        if (socialImageExtractor.isFacebookUrl(url) && YtDlpDownloadPolicy.isAuthRequiredError(cleanRaw)) {
            val detail = cleanRaw.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            val guidance = if (hadCookies) {
                "AUTH_REQUIRED: Video de Facebook restringido o sesión caducada. Actualiza tus cookies de Facebook (c_user y xs) o inicia sesión en el navegador.$detail"
            } else {
                "AUTH_REQUIRED: Este video de Facebook requiere iniciar sesión o verificación de edad. Inicia sesión en el navegador de Plexoh o importa tus cookies de Facebook.$detail"
            }
            return IllegalStateException(guidance, error)
        }

        if (YtDlpDownloadPolicy.isAuthRequiredError(cleanRaw)) {
            val detail = cleanRaw.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            return IllegalStateException(
                "AUTH_REQUIRED: Este contenido requiere autenticación o cookies activas.$detail",
                error
            )
        }

        if (lower.contains("unsupported url")) {
            return IllegalStateException(
                "Enlace no compatible para descarga directa. Abre una publicación, reel o video específico.",
                error
            )
        }

        if (cleanRaw.isNotBlank() && cleanRaw != error.message) {
            return IllegalStateException(cleanRaw, error)
        }
        return error
    }

    private suspend fun downloadSocialImages(
        cleanUrl: String,
        request: MediaDownloadRequest,
        outputDir: File,
        onProgress: suspend (done: Long, total: Long) -> Unit
    ) = try {
        socialImageExtractor.extractAndDownload(
            url = cleanUrl,
            requestHeaders = request.headers,
            outputDir = outputDir,
            downloadId = request.id,
            requestedTitle = request.title,
            onProgress = onProgress
        )
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        val rawMsg = e.message.orEmpty()
        if (YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(rawMsg) ||
            e is java.net.UnknownHostException ||
            e is java.net.SocketTimeoutException
        ) {
            val detail = sanitizeYtDlpErrorMessage(rawMsg)
            throw IllegalStateException(
                "Error de conexión (sin internet o DNS no disponible). Verifica tu red e inténtalo de nuevo.${if (detail.isNotBlank()) " ($detail)" else ""}",
                e
            )
        }
        if (rawMsg.startsWith("AUTH_REQUIRED:", ignoreCase = true)) {
            throw e
        }
        if (YtDlpDownloadPolicy.isInstagramUrl(cleanUrl) || socialImageExtractor.isFacebookUrl(cleanUrl)) {
            val detail = sanitizeYtDlpErrorMessage(rawMsg)
            throw IllegalStateException(
                "AUTH_REQUIRED: No se pudo descargar la imagen o carrusel. Si es privado o tus cookies expiraron, inicia sesión en el navegador o actualiza tus cookies.${if (detail.isNotBlank()) " ($detail)" else ""}",
                e
            )
        }
        throw e
    }

    private fun extractOrigin(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = uri.scheme?.takeIf { it.equals("http", true) || it.equals("https", true) } ?: return null
        val authority = uri.authority?.takeIf { it.isNotBlank() } ?: return null
        return "$scheme://$authority"
    }

    private fun applyPlatformOptions(
        req: YoutubeDLRequest,
        url: String,
        headers: Map<String, String>,
        hasAuthenticatedCookies: Boolean = false,
        reinforcedHeaders: Boolean = false,
        youtubePlayerClients: String? = null
    ) {
        val isYouTube = YtDlpDownloadPolicy.isYouTubeUrl(url)
        val isMetaSocial = YtDlpDownloadPolicy.isMetaSocialUrl(url)
        if (isYouTube && !youtubePlayerClients.isNullOrBlank()) {
            req.addOption("--extractor-args", "youtube:player_client=$youtubePlayerClients")
        }
        val requestUserAgent = headers.entries
            .firstOrNull { (k, v) -> k.equals("User-Agent", ignoreCase = true) && v.isNotBlank() }
            ?.value
        if (!isYouTube) {
            val chosenUa = when {
                reinforcedHeaders -> ALTERNATE_DESKTOP_USER_AGENT
                isMetaSocial && hasAuthenticatedCookies && !requestUserAgent.isNullOrBlank() -> requestUserAgent
                isMetaSocial -> null
                !isMetaSocial && !requestUserAgent.isNullOrBlank() -> requestUserAgent
                else -> DESKTOP_USER_AGENT
            }
            if (!chosenUa.isNullOrBlank()) {
                req.addOption("--user-agent", chosenUa)
            }
        }
        if (isMetaSocial) {
            req.addOption("--socket-timeout", "10")
            req.addOption("--extractor-retries", "1")
            req.addOption("--retries", "2")
        }
        val origin = extractOrigin(url)
        if (!isYouTube &&
            (!YtDlpDownloadPolicy.isInstagramUrl(url) || reinforcedHeaders) &&
            headers.keys.none { it.equals("Referer", ignoreCase = true) }
        ) {
            val referer = if (YtDlpDownloadPolicy.isInstagramUrl(url)) {
                "https://www.instagram.com/"
            } else {
                origin?.let { "$it/" } ?: url
            }
            req.addOption("--referer", referer)
        }
        if (!isYouTube && !isMetaSocial) {
            if (origin != null && headers.keys.none { it.equals("Origin", ignoreCase = true) }) {
                req.addOption("--add-header", "Origin:$origin")
            }
            if (headers.keys.none { it.equals("Accept", ignoreCase = true) }) {
                req.addOption(
                    "--add-header",
                    "Accept:text/html,application/xhtml+xml,application/xml;q=0.9,video/mp4,*/*;q=0.8"
                )
            }
            if (headers.keys.none { it.equals("Accept-Language", ignoreCase = true) }) {
                req.addOption("--add-header", "Accept-Language:es-ES,es;q=0.9,en-US;q=0.8,en;q=0.7")
            }
            if (reinforcedHeaders) {
                req.addOption("--add-header", "Sec-Fetch-Site:same-origin")
                req.addOption("--add-header", "Sec-Fetch-Mode:no-cors")
                req.addOption("--add-header", "Sec-Fetch-Dest:video")
            }
        }
        val stripWebViewSessionHeaders = isYouTube || SocialUrlNormalizer.isSupportedSocialPostUrl(url)
        headers.forEach { (k, v) ->
            if (k.isBlank() || v.isBlank()) return@forEach
            val lowerKey = k.lowercase(Locale.US)
            if (stripWebViewSessionHeaders && (lowerKey == "user-agent" || lowerKey == "cookie")) {
                return@forEach
            }
            if (reinforcedHeaders && lowerKey == "user-agent") {
                return@forEach
            }
            req.addOption("--add-header", "$k:$v")
        }
    }

    companion object {
        private val YOUTUBE_FALLBACK_CLIENTS = listOf("android_vr,tv", "ios,web_safari")
        private const val MAX_CAPTURED_PROCESS_OUTPUT = 32 * 1024
        private const val MAX_METADATA_PROCESS_OUTPUT = 4 * 1024 * 1024
        private const val DISK_PROGRESS_INTERVAL_MILLIS = 1_000L
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val ALTERNATE_DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
        private val DOWNLOAD_PROGRESS_REGEX = Regex(
            """\[download\]\s+(\d+(?:\.\d+)?)%\s+of\s+~?\s*([\d.]+\s*[KMGTP]?i?B)\s+at\s+([^\s]+)(?:\s+ETA\s+([^\s]+))?"""
        )
        private val ARIA_PROGRESS_REGEX = Regex("""\[#\w{6}.*\((\d*\.?\d+)%\).*?((\d+)m)*((\d+)s)*]""")
        private val ARIA_SIZE_REGEX = Regex("""([\d.]+\s*[KMGTP]?i?B)/([\d.]+\s*[KMGTP]?i?B)""")
        private val ARIA_SPEED_REGEX = Regex("""DL:([^\s\]]+)""")
        private val AT_SPEED_REGEX = Regex("""at\s+([^\s]+)""")
        private val FFMPEG_DURATION_REGEX = Regex("""Duration:\s*(\d{2}):(\d{2}):(\d{2})""")
        private val FFMPEG_TIME_REGEX = Regex("""time=(\d{2}):(\d{2}):(\d{2})""")
        private val GITHUB_YTDLP_URL_REGEX = Regex("""https?://github\.com/yt-dlp/yt-dlp[^\s,;]*""", RegexOption.IGNORE_CASE)
        private val SIZE_VALUE_REGEX = Regex("""([\d.]+)\s*([KMGTP]?i?B)""", RegexOption.IGNORE_CASE)
        private const val METADATA_PRINT_TEMPLATE =
            """{"title":%(title).256j,"uploader":%(uploader).128j,"duration":%(duration)j,"thumbnail":%(thumbnail).2048j}"""
    }
}

internal object YtDlpDownloadPolicy {
    private val supportedAudioExtensions = setOf("mp3", "m4a", "aac", "flac", "wav")
    private val thumbnailEmbedSupportedAudioExtensions = setOf("mp3", "m4a", "flac", "ogg", "opus")
    private val INVALID_FILENAME_CHARS_REGEX = Regex("[\\\\/:*?\"<>|]")
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun sanitizeTitle(title: String): String =
        title.replace(INVALID_FILENAME_CHARS_REGEX, "_")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .take(68)
            .trimEnd('.', ' ')
            .ifBlank { "Plexoh descarga" }

    fun normalizeAudioExtension(extension: String): String =
        extension.lowercase(Locale.US).trim().takeIf { it in supportedAudioExtensions } ?: "m4a"

    fun supportsThumbnailEmbedding(audioExtension: String): Boolean =
        audioExtension.lowercase(Locale.US).trim() in thumbnailEmbedSupportedAudioExtensions

    fun resolutionHeight(resolution: String?): Int =
        resolution?.filter(Char::isDigit)?.toIntOrNull()?.coerceIn(144, 4320) ?: 720

    fun requestedTargetHeight(resolution: String?): Int? {
        val trimmed = resolution?.trim().orEmpty()
        if (trimmed.equals("BEST", ignoreCase = true) || trimmed.equals("AUTO", ignoreCase = true)) {
            return null
        }
        val digits = trimmed.filter(Char::isDigit).toIntOrNull()
        return when {
            digits == null -> 1080
            digits >= 4320 -> null
            else -> digits.coerceIn(144, 4320)
        }
    }

    fun videoFormatSelector(resolution: String? = "1080p", preferAvc: Boolean = false): String {
        val target = requestedTargetHeight(resolution)
        if (target == null) {
            return if (preferAvc) {
                "bv*[vcodec^=avc1]+ba[ext=m4a]/bv*[vcodec^=avc1]+ba/bv*+ba/b"
            } else {
                "bv*+ba/b"
            }
        }
        val maxLongSide = ((target * 16) / 9).coerceAtLeast(target)
        return if (preferAvc) {
            "bv*[height<=?$maxLongSide][width<=?$maxLongSide][vcodec^=avc1]+ba[ext=m4a]/" +
                "bv*[height<=?$maxLongSide][width<=?$maxLongSide][vcodec^=avc1]+ba/" +
                "bv*[height<=?$maxLongSide][width<=?$maxLongSide]+ba/" +
                "b[height<=?$maxLongSide][width<=?$maxLongSide]/bv*+ba/b"
        } else {
            "bv*[height<=?$maxLongSide][width<=?$maxLongSide]+ba/" +
                "b[height<=?$maxLongSide][width<=?$maxLongSide]/bv*+ba/b"
        }
    }

    fun videoFormatSort(resolution: String? = "1080p", preferAvc: Boolean = true): String {
        val target = requestedTargetHeight(resolution)
        val resKey = if (target != null) "res:$target" else "res"
        return if (preferAvc) {
            "$resKey,vcodec:h264,ext:mp4:m4a"
        } else {
            "$resKey,ext:mp4:m4a"
        }
    }

    fun buildProcessLibraryPath(nativeLibraryDir: String, noBackupFilesDir: File): List<String> {
        val packagesDir = File(File(noBackupFilesDir, YoutubeDL.baseName), "packages")
        return listOf(
            File(packagesDir, "ffmpeg/usr/lib").absolutePath,
            File(packagesDir, "python/usr/lib").absolutePath,
            File(packagesDir, "aria2c/usr/lib").absolutePath,
            nativeLibraryDir
        )
    }

    fun isYouTubeUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("youtube.com") || lower.contains("youtu.be")
    }

    fun isInstagramUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("instagram.com") || lower.contains("instagr.am")
    }

    fun isMetaSocialUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return isInstagramUrl(lower) ||
            lower.contains("facebook.com") ||
            lower.contains("fb.watch") ||
            lower.contains("fb.com")
    }

    fun isTimeoutOrTransientNetworkError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("timed out") ||
            lower.contains("transporterror") ||
            lower.contains("connection reset") ||
            lower.contains("temporary failure in name resolution") ||
            lower.contains("no address associated with hostname") ||
            lower.contains("failed to resolve") ||
            lower.contains("name or service not known") ||
            lower.contains("network is unreachable") ||
            lower.contains("nodename nor servname") ||
            lower.contains("socket.gaierror") ||
            lower.contains("http error 429") ||
            lower.contains("http error 502") ||
            lower.contains("http error 503") ||
            lower.contains("http error 504")
    }

    fun isAuthRequiredError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return isInstagramRestrictedOrAuthError(lower) ||
            lower.contains("age-restricted") ||
            lower.contains("requires authentication") ||
            lower.contains("sign in to confirm") ||
            lower.contains("must log in") ||
            lower.contains("cookies-from-browser")
    }

    fun isInstagramRestrictedOrAuthError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("can't be seen by certain audiences") ||
            lower.contains("isn't available to everyone") ||
            lower.contains("login required") ||
            lower.contains("login_required") ||
            lower.contains("requested content is not available") ||
            lower.contains("empty media response") ||
            lower.contains("without being logged-in") ||
            lower.contains("use --cookies") ||
            lower.contains("challenge_required") ||
            lower.contains("checkpoint")
    }

    fun isImageOnlyPostError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("there is no video in this post") ||
            lower.contains("no video formats found")
    }

    fun isHttp403Error(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("http error 403") || lower.contains("403: forbidden")
    }

    fun isFormatOrClientRetryableError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("requested format is not available") ||
            lower.contains("sign in to confirm") ||
            lower.contains("http error 403") ||
            lower.contains("player response")
    }

    fun isHlsRenameOrFragmentError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("unable to rename file") ||
            lower.contains(".part-frag") ||
            lower.contains("fragment")
    }

    fun isThumbnailPostprocessingError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("supported filetypes for thumbnail embedding") ||
            lower.contains("embedthumbnail") ||
            (lower.contains("postprocessing") && lower.contains("thumbnail"))
    }

    fun audioFormatSelector(): String = "bestaudio/best"

    fun aria2Arguments(threads: Int = 16): String {
        val safeThreads = threads.coerceIn(1, 16)
        return "aria2c:-x $safeThreads -s $safeThreads -k 1M --file-allocation=none"
    }
}

internal object YtDlpFormatMapper {
    fun buildMetadata(
        sourceUrl: String,
        title: String,
        author: String,
        durationSeconds: Long,
        thumbnailUrl: String?,
        info: JSONObject
    ): MediaMetadata {
        val audioOptions = AudioQualityFormat.entries.map {
            MediaFormatOption(
                "audio_${it.extension}",
                it.label,
                it.extension,
                MediaCategory.AUDIO,
                it.bitrateHint,
                0,
                "Tamaño variable",
                true
            )
        }
        val videoOptions = parseVideoOptions(info)
            .ifEmpty {
                VideoQualityOption.entries.map {
                    MediaFormatOption(
                        "video_${it.label}",
                        it.label,
                        it.container,
                        MediaCategory.VIDEO,
                        it.label,
                        0,
                        "Tamaño variable",
                        true
                    )
                }
            }
        return MediaMetadata(
            sourceUrl,
            title,
            author,
            durationSeconds,
            thumbnailUrl,
            audioOptions,
            videoOptions
        )
    }

    fun parseVideoOptions(info: JSONObject): List<MediaFormatOption> {
        val formats = info.optJSONArray("formats") ?: return emptyList()
        val formatsByHeight = mutableMapOf<Int, JSONObject>()
        val durationSeconds = info.optLong("duration").takeIf { it > 0L }
        val allFormats = (0 until formats.length()).mapNotNull(formats::optJSONObject)
        val audioFormat = allFormats
            .filter { it.optString("vcodec").equals("none", ignoreCase = true) }
            .maxByOrNull { formatQualityScore(it) }

        for (format in allFormats) {
            val rawHeight = format.optInt("height", 0)
            val rawWidth = format.optInt("width", 0)
            val height = listOf(rawHeight, rawWidth).filter { it > 0 }.minOrNull() ?: 0
            if (height <= 0) continue
            val vcodec = format.optString("vcodec").lowercase(Locale.US)
            if (vcodec == "none" || vcodec.isBlank()) continue
            val previous = formatsByHeight[height]
            if (previous == null || formatQualityScore(format) > formatQualityScore(previous)) {
                formatsByHeight[height] = format
            }
        }

        return formatsByHeight.entries
            .sortedByDescending { it.key }
            .filter { it.key in 144..4320 }
            .map { (height, format) ->
                val isVideoOnly = format.optString("acodec").equals("none", ignoreCase = true)
                val audioSize = audioFormat?.let { companion ->
                    reportedSize(companion).takeIf { it > 0L }
                        ?: estimatedSizeBytes(companion, durationSeconds, false)
                } ?: 0L
                val videoSize = reportedSize(format)
                val sizeBytes = when {
                    isVideoOnly && videoSize > 0L -> videoSize + audioSize
                    videoSize > 0L -> videoSize
                    else -> estimatedSizeBytes(format, durationSeconds, isVideoOnly)
                        .let { estimate ->
                            if (isVideoOnly) {
                                estimate + audioSize
                            } else {
                                estimate
                            }
                        }
                }
                val extension = format.optString("ext").lowercase(Locale.US)
                    .takeIf { it == "mp4" || it == "mkv" || it == "webm" }
                    ?: "mp4"
                val label = "${height}p"
                MediaFormatOption(
                    "video_${height}",
                    label,
                    extension,
                    MediaCategory.VIDEO,
                    label,
                    sizeBytes,
                    if (sizeBytes > 0) formatSize(sizeBytes) else "Tamaño variable",
                    true
                )
            }
    }

    private fun formatQualityScore(format: JSONObject): Double {
        val codec = format.optString("vcodec").lowercase(Locale.US)
        val codecPreference = if (codec.startsWith("avc1") || codec.contains("h264")) 1.0e15 else 0.0
        val containerPreference = if (format.optString("ext").equals("mp4", ignoreCase = true)) 1.0e12 else 0.0
        return codecPreference + containerPreference +
            format.optDouble("tbr", 0.0) * 1.0e6 +
            format.optDouble("fps", 0.0) * 1.0e3 +
            format.optLong("filesize", 0L).coerceAtMost(1_000_000_000L) / 1_000_000.0
    }

    private fun reportedSize(format: JSONObject): Long =
        format.optLong("filesize").takeIf { it > 0L }
            ?: format.optLong("filesize_approx").takeIf { it > 0L }
            ?: 0L

    private fun estimatedSizeBytes(format: JSONObject, durationSeconds: Long?, isVideoOnly: Boolean): Long {
        val duration = durationSeconds?.takeIf { it > 0L } ?: return 0L
        val videoBitrate = format.optDouble("vbr").takeIf { it > 0.0 }
        val audioBitrate = format.optDouble("abr").takeIf { it > 0.0 } ?: 0.0
        val totalBitrate = when {
            videoBitrate != null -> videoBitrate + if (isVideoOnly) 0.0 else audioBitrate
            format.optDouble("tbr") > 0.0 -> format.optDouble("tbr")
            audioBitrate > 0.0 -> audioBitrate
            else -> return 0L
        }
        return (totalBitrate * 1000.0 * duration / 8.0).toLong().coerceAtLeast(0L)
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}

data class FlatPlaylistEntry(
    val url: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long = 0L
)

data class FlatPlaylistResult(
    val sourceUrl: String,
    val title: String?,
    val entries: List<FlatPlaylistEntry>
)

internal object YoutubeDLPlaylistParser {
    private val YOUTUBE_RAW_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val YOUTUBE_CHANNEL_TAB_PATH_REGEX = Regex(
        """^/(?:@[^/]+(?:/(?:videos|shorts|streams|live|playlists|community|channels|about|featured))?|channel/[^/]+(?:/(?:videos|shorts|streams|live|playlists|community|channels|about|featured))?|c/[^/]+(?:/(?:videos|shorts|streams|live|playlists|community|channels|about|featured))?|user/[^/]+(?:/(?:videos|shorts|streams|live|playlists|community|channels|about|featured))?|playlist)$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(sourceUrl: String, rawOutput: String): FlatPlaylistResult {
        val deduped = linkedMapOf<String, FlatPlaylistEntry>()
        var collectionTitle: String? = null

        rawOutput.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("{") && it.endsWith("}") }
            .forEach { line ->
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach
                val foundTitle = collectEntriesRecursive(
                    obj = obj,
                    depth = 0,
                    deduped = deduped,
                    currentCollectionTitle = collectionTitle
                )
                if (!foundTitle.isNullOrBlank() && collectionTitle.isNullOrBlank()) {
                    collectionTitle = foundTitle
                }
            }

        return FlatPlaylistResult(
            sourceUrl = sourceUrl,
            title = collectionTitle?.trim()?.takeIf { it.isNotBlank() },
            entries = deduped.values.toList()
        )
    }

    private fun collectEntriesRecursive(
        obj: JSONObject,
        depth: Int,
        deduped: MutableMap<String, FlatPlaylistEntry>,
        currentCollectionTitle: String?
    ): String? {
        var resolvedTitle = currentCollectionTitle ?: extractCollectionTitle(obj)
        val nestedEntries = obj.optJSONArray("entries")
        if (nestedEntries != null) {
            if (depth >= 2) return resolvedTitle
            for (i in 0 until nestedEntries.length()) {
                val child = nestedEntries.optJSONObject(i) ?: continue
                val childTitle = collectEntriesRecursive(
                    obj = child,
                    depth = depth + 1,
                    deduped = deduped,
                    currentCollectionTitle = resolvedTitle
                )
                if (resolvedTitle.isNullOrBlank() && !childTitle.isNullOrBlank()) {
                    resolvedTitle = childTitle
                }
            }
            return resolvedTitle
        }

        val entry = parseSingleEntry(obj) ?: return resolvedTitle
        deduped.putIfAbsent(entry.url, entry)
        return resolvedTitle
    }

    private fun extractCollectionTitle(obj: JSONObject): String? {
        val candidates = listOf(
            obj.optString("playlist_title"),
            obj.optString("playlist"),
            if (obj.has("entries")) obj.optString("title") else "",
            if (obj.has("entries")) obj.optString("channel") else "",
            if (obj.has("entries")) obj.optString("uploader") else ""
        )
        return candidates
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    }

    private fun parseSingleEntry(obj: JSONObject): FlatPlaylistEntry? {
        val type = obj.optString("_type").trim().lowercase(Locale.US)
        if (type == "playlist" || type == "multi_video") return null
        val ieKey = obj.optString("ie_key").trim().ifBlank { obj.optString("extractor_key").trim() }
        if (ieKey.equals("YoutubeTab", ignoreCase = true) || ieKey.equals("YoutubePlaylist", ignoreCase = true)) {
            return null
        }

        val rawId = obj.optString("id").trim()
        val rawCandidate = obj.optString("webpage_url").trim()
            .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            ?: obj.optString("url").trim()
                .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

        val resolvedRawUrl = when {
            rawCandidate == null && YOUTUBE_RAW_ID_REGEX.matches(rawId) ->
                "https://www.youtube.com/watch?v=$rawId"
            rawCandidate != null && YOUTUBE_RAW_ID_REGEX.matches(rawCandidate) ->
                "https://www.youtube.com/watch?v=$rawCandidate"
            rawCandidate != null && (rawCandidate.startsWith("http://", true) || rawCandidate.startsWith("https://", true)) ->
                rawCandidate
            else -> return null
        }

        val normalized = SocialUrlNormalizer.normalize(resolvedRawUrl)
        if (normalized.isBlank() || isChannelOrTabUrl(normalized)) return null
        if (SocialUrlNormalizer.getNonDownloadableReason(normalized) != null) return null

        val rawTitle = obj.optString("title").trim()
        val title = if (rawTitle.isBlank() || rawTitle.equals("null", ignoreCase = true)) {
            "Video de playlist"
        } else {
            rawTitle
        }
        val durationSeconds = obj.optDouble("duration", 0.0)
            .takeIf { !it.isNaN() && it > 0.0 }
            ?.toLong()
            ?: 0L
        val thumbnailUrl = extractBestThumbnail(obj)
        return FlatPlaylistEntry(
            url = normalized,
            title = title,
            thumbnailUrl = thumbnailUrl,
            durationSeconds = durationSeconds
        )
    }

    private fun isChannelOrTabUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return false
        if (host != "youtube.com" && !host.endsWith(".youtube.com") && host != "music.youtube.com") {
            return false
        }
        val path = uri.path.orEmpty().trimEnd('/')
        if (path.isBlank()) return true
        return YOUTUBE_CHANNEL_TAB_PATH_REGEX.matches(path)
    }

    private fun extractBestThumbnail(obj: JSONObject): String? {
        val direct = obj.optString("thumbnail").trim()
        if (direct.isNotBlank() && !direct.equals("null", ignoreCase = true)) {
            return direct
        }
        val thumbs: JSONArray = obj.optJSONArray("thumbnails") ?: return null
        for (idx in thumbs.length() - 1 downTo 0) {
            val candidate = thumbs.optJSONObject(idx)?.optString("url")?.trim().orEmpty()
            if (candidate.isNotBlank() && !candidate.equals("null", ignoreCase = true)) {
                return candidate
            }
        }
        return null
    }
}
