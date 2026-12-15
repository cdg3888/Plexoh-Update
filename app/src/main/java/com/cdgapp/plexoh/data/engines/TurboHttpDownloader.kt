package com.cdgapp.plexoh.data.engines

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class ByteChunkWindow(
    val index: Int,
    val start: Long,
    val end: Long,
    var downloaded: Long = 0L
) {
    val length: Long get() = (end - start + 1L).coerceAtLeast(0L)
    val nextOffset: Long get() = start + downloaded
    val isComplete: Boolean get() = nextOffset > end
}

@Singleton
class TurboHttpDownloader @Inject constructor(
    baseHttpClient: OkHttpClient
) {

    constructor() : this(OkHttpClient())

    private val client: OkHttpClient = baseHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun downloadFile(
        url: String,
        destFile: File,
        headers: Map<String, String> = emptyMap(),
        threads: Int = 6,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long, speedLabel: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        val partFile = File("${destFile.absolutePath}.part")
        val metaFile = File("${destFile.absolutePath}.part.json")
        val effectiveThreads = threads.coerceIn(4, 8)

        val probe = probeServerCapabilities(url, headers)
        if (probe.totalBytes >= MIN_MULTITHREAD_BYTES && probe.supportsRange) {
            try {
                downloadMultiThreadWithResume(
                    url = url,
                    headers = headers,
                    partFile = partFile,
                    metaFile = metaFile,
                    destFile = destFile,
                    totalBytes = probe.totalBytes,
                    threads = effectiveThreads,
                    onProgress = onProgress
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                metaFile.delete()
                partFile.delete()
                downloadSequentialWithResume(
                    url = url,
                    headers = headers,
                    partFile = partFile,
                    metaFile = metaFile,
                    destFile = destFile,
                    knownTotalBytes = probe.totalBytes,
                    supportsRange = probe.supportsRange,
                    onProgress = onProgress
                )
            }
        } else {
            downloadSequentialWithResume(
                url = url,
                headers = headers,
                partFile = partFile,
                metaFile = metaFile,
                destFile = destFile,
                knownTotalBytes = probe.totalBytes,
                supportsRange = probe.supportsRange,
                onProgress = onProgress
            )
        }
    }

    private suspend fun downloadMultiThreadWithResume(
        url: String,
        headers: Map<String, String>,
        partFile: File,
        metaFile: File,
        destFile: File,
        totalBytes: Long,
        threads: Int,
        onProgress: suspend (Long, Long, String) -> Unit
    ) {
        val windows = loadOrInitWindows(partFile, metaFile, totalBytes, threads)
        val initialBytes = windows.sumOf { it.downloaded }
        val totalDownloaded = AtomicLong(initialBytes)
        val lastReportTime = AtomicLong(System.currentTimeMillis())
        val lastMetaSaveTime = AtomicLong(System.currentTimeMillis())
        val lastReportBytes = AtomicLong(initialBytes)
        val metaLock = Any()

        RandomAccessFile(partFile, "rw").use { raf ->
            if (raf.length() != totalBytes) {
                raf.setLength(totalBytes)
            }
            val channel = raf.channel
            try {
                coroutineScope {
                    windows.filterNot { it.isComplete }.map { window ->
                        async(Dispatchers.IO) {
                            downloadWindowWithRetry(
                                url = url,
                                headers = headers,
                                window = window,
                                channel = channel,
                                totalBytes = totalBytes,
                                threads = threads,
                                windows = windows,
                                metaFile = metaFile,
                                metaLock = metaLock,
                                totalDownloaded = totalDownloaded,
                                lastReportTime = lastReportTime,
                                lastMetaSaveTime = lastMetaSaveTime,
                                lastReportBytes = lastReportBytes,
                                onProgress = onProgress
                            )
                        }
                    }.awaitAll()
                }
                channel.force(true)
            } catch (t: Throwable) {
                if (metaFile.parentFile?.isDirectory == true) {
                    runCatching {
                        synchronized(metaLock) {
                            saveWindowsMeta(metaFile, totalBytes, windows)
                        }
                    }
                }
                throw t
            }
        }

        if (destFile.exists()) destFile.delete()
        check(partFile.renameTo(destFile)) { "No se pudo finalizar el archivo ${destFile.name}" }
        metaFile.delete()
        onProgress(totalBytes, totalBytes, "Completado")
    }

    private suspend fun downloadWindowWithRetry(
        url: String,
        headers: Map<String, String>,
        window: ByteChunkWindow,
        channel: java.nio.channels.FileChannel,
        totalBytes: Long,
        threads: Int,
        windows: List<ByteChunkWindow>,
        metaFile: File,
        metaLock: Any,
        totalDownloaded: AtomicLong,
        lastReportTime: AtomicLong,
        lastMetaSaveTime: AtomicLong,
        lastReportBytes: AtomicLong,
        onProgress: suspend (Long, Long, String) -> Unit
    ) {
        var lastError: IOException? = null
        for (attempt in 1..MAX_TRANSFER_RETRIES) {
            currentCoroutineContext().ensureActive()
            if (window.isComplete) return
            try {
                val startOffset = window.nextOffset
                val reqBuilder = buildBaseRequest(url, headers)
                    .header("Range", "bytes=$startOffset-${window.end}")

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code != 206 && !(resp.isSuccessful && startOffset == 0L)) {
                        error("Error HTTP ${resp.code} en segmento ${window.index}")
                    }
                    val body = resp.body ?: error("Cuerpo vacío en segmento ${window.index}")
                    body.byteStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var writePos = startOffset
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            val maxWritable = (window.end - writePos + 1L).toInt().coerceAtLeast(0)
                            val toWrite = minOf(read, maxWritable)
                            if (toWrite <= 0) break

                            val bb = ByteBuffer.wrap(buffer, 0, toWrite)
                            while (bb.hasRemaining()) {
                                writePos += channel.write(bb, writePos)
                            }
                            window.downloaded += toWrite
                            val currentTotal = totalDownloaded.addAndGet(toWrite.toLong())

                            val now = System.currentTimeMillis()
                            val prevTime = lastReportTime.get()
                            if (now - prevTime >= 200L || currentTotal >= totalBytes) {
                                if (lastReportTime.compareAndSet(prevTime, now)) {
                                    val deltaBytes = currentTotal - lastReportBytes.getAndSet(currentTotal)
                                    val deltaSec = ((now - prevTime).coerceAtLeast(1L)) / 1000.0
                                    val speedBps = (deltaBytes / deltaSec).toLong()
                                    val threadLabel = if (threads == 1) "1 hilo" else "$threads hilos"
                                    val speedStr = "${formatSpeed(speedBps)} • $threadLabel"
                                    val prevMetaSave = lastMetaSaveTime.get()
                                    if ((now - prevMetaSave >= 2_500L || currentTotal >= totalBytes) &&
                                        lastMetaSaveTime.compareAndSet(prevMetaSave, now)
                                    ) {
                                        synchronized(metaLock) {
                                            saveWindowsMeta(metaFile, totalBytes, windows)
                                        }
                                    }
                                    onProgress(currentTotal.coerceAtMost(totalBytes), totalBytes, speedStr)
                                }
                            }
                        }
                    }
                }
                if (window.isComplete) return
                throw IOException("Segmento ${window.index} incompleto (${window.nextOffset - 1}/${window.end})")
            } catch (ce: CancellationException) {
                throw ce
            } catch (ioe: IOException) {
                lastError = ioe
                synchronized(metaLock) {
                    saveWindowsMeta(metaFile, totalBytes, windows)
                }
                if (attempt < MAX_TRANSFER_RETRIES) {
                    delay(1_000L * attempt)
                }
            }
        }
        throw lastError ?: IOException("Error de lectura en segmento ${window.index}")
    }

    private suspend fun downloadSequentialWithResume(
        url: String,
        headers: Map<String, String>,
        partFile: File,
        metaFile: File,
        destFile: File,
        knownTotalBytes: Long,
        supportsRange: Boolean,
        onProgress: suspend (Long, Long, String) -> Unit
    ) {
        metaFile.delete()
        var lastError: IOException? = null
        for (attempt in 1..MAX_TRANSFER_RETRIES) {
            currentCoroutineContext().ensureActive()
            try {
                val existingBytes = if (supportsRange && partFile.exists()) partFile.length() else 0L
                val reqBuilder = buildBaseRequest(url, headers)
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        error("Error HTTP ${resp.code} al descargar stream")
                    }
                    val append = resp.code == 206 && existingBytes > 0L
                    val body = resp.body ?: error("Respuesta vacía al descargar stream")
                    val contentLength = body.contentLength()
                    val total = when {
                        append && contentLength > 0L -> existingBytes + contentLength
                        knownTotalBytes > 0L -> knownTotalBytes
                        contentLength > 0L -> contentLength
                        else -> -1L
                    }

                    var downloaded = if (append) existingBytes else 0L
                    var lastReported = downloaded
                    var lastTime = System.currentTimeMillis()

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, append).use { output ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastTime >= 200L || (total > 0 && downloaded >= total)) {
                                    val deltaBytes = downloaded - lastReported
                                    val deltaSec = ((now - lastTime).coerceAtLeast(1L)) / 1000.0
                                    val speedBps = (deltaBytes / deltaSec).toLong()
                                    lastTime = now
                                    lastReported = downloaded
                                    onProgress(downloaded, total.coerceAtLeast(downloaded), "${formatSpeed(speedBps)} • 1 hilo")
                                }
                            }
                        }
                    }
                }

                if (destFile.exists()) destFile.delete()
                check(partFile.renameTo(destFile)) { "No se pudo guardar ${destFile.name}" }
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (ioe: IOException) {
                lastError = ioe
                if (attempt < MAX_TRANSFER_RETRIES) {
                    delay(1_000L * attempt)
                }
            }
        }
        throw lastError ?: IOException("Error de red al descargar ${destFile.name}")
    }

    private fun loadOrInitWindows(
        partFile: File,
        metaFile: File,
        totalBytes: Long,
        threads: Int
    ): MutableList<ByteChunkWindow> {
        if (partFile.exists() && metaFile.exists()) {
            val loaded = runCatching {
                val root = JSONObject(metaFile.readText())
                if (root.optLong("totalBytes") != totalBytes) return@runCatching null
                val arr = root.getJSONArray("windows")
                MutableList(arr.length()) { idx ->
                    val o = arr.getJSONObject(idx)
                    ByteChunkWindow(
                        index = o.getInt("index"),
                        start = o.getLong("start"),
                        end = o.getLong("end"),
                        downloaded = o.getLong("downloaded").coerceIn(0L, o.getLong("end") - o.getLong("start") + 1L)
                    )
                }.takeIf { list ->
                    list.isNotEmpty() && (list.size == threads || list.sumOf { it.downloaded } > 0L)
                }
            }.getOrNull()
            if (loaded != null) return loaded
        }
        return computeByteWindows(totalBytes, threads).toMutableList().also {
            saveWindowsMeta(metaFile, totalBytes, it)
        }
    }

    private fun saveWindowsMeta(metaFile: File, totalBytes: Long, windows: List<ByteChunkWindow>) {
        val parent = metaFile.parentFile ?: return
        if (!parent.exists() && !parent.mkdirs()) return
        val arr = JSONArray()
        windows.forEach { w ->
            arr.put(
                JSONObject().apply {
                    put("index", w.index)
                    put("start", w.start)
                    put("end", w.end)
                    put("downloaded", w.downloaded)
                }
            )
        }
        val root = JSONObject().apply {
            put("totalBytes", totalBytes)
            put("windows", arr)
        }
        runCatching { metaFile.writeText(root.toString()) }
    }

    private data class ProbeResult(
        val totalBytes: Long,
        val supportsRange: Boolean
    )

    private fun probeServerCapabilities(url: String, headers: Map<String, String>): ProbeResult {
        var headContentLength = -1L
        val headReq = buildBaseRequest(url, headers).head().build()
        val headResp = runCatching { client.newCall(headReq).execute() }.getOrNull()
        if (headResp != null) {
            headResp.use { resp ->
                if (resp.isSuccessful) {
                    val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    if (len > 0L) headContentLength = len
                    val acceptRanges = resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                    if (len > 0L && acceptRanges) {
                        return ProbeResult(len, true)
                    }
                }
            }
        }
        // Fallback probe with Range: bytes=0-0
        val rangeReq = buildBaseRequest(url, headers)
            .get()
            .header("Range", "bytes=0-0")
            .build()
        return runCatching {
            client.newCall(rangeReq).execute().use { resp ->
                val contentRange = resp.header("Content-Range")
                val totalFromRange = contentRange?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                if (resp.code == 206) {
                    val resolvedTotal = totalFromRange.takeIf { it > 0L } ?: headContentLength
                    ProbeResult(resolvedTotal, resolvedTotal > 0L)
                } else {
                    val len = resp.header("Content-Length")?.toLongOrNull() ?: headContentLength
                    ProbeResult(len, resp.header("Accept-Ranges")?.equals("bytes", true) == true)
                }
            }
        }.getOrDefault(ProbeResult(headContentLength, false))
    }

    private fun buildBaseRequest(url: String, headers: Map<String, String>): Request.Builder {
        val builder = Request.Builder().url(url)
        var hasUa = false
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                builder.header(k, v)
            }
        }
        if (!hasUa) {
            builder.header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
        }
        return builder
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "Turbo..."
        val mbps = bytesPerSec / (1024.0 * 1024.0)
        return if (mbps >= 1.0) {
            String.format(Locale.US, "%.1f MB/s", mbps)
        } else {
            val kbps = (bytesPerSec / 1024.0).coerceAtLeast(1.0)
            String.format(Locale.US, "%.0f KB/s", kbps)
        }
    }

    companion object {
        private const val MIN_MULTITHREAD_BYTES = 512L * 1024L
        private const val MAX_TRANSFER_RETRIES = 3

        fun computeByteWindows(totalBytes: Long, threadCount: Int): List<ByteChunkWindow> {
            if (totalBytes <= 0L) return emptyList()
            val safeThreads = threadCount.coerceIn(1, 8)
            val chunkSize = (totalBytes / safeThreads).coerceAtLeast(1L)
            val windows = mutableListOf<ByteChunkWindow>()
            var start = 0L
            for (i in 0 until safeThreads) {
                val end = if (i == safeThreads - 1) totalBytes - 1L else minOf(totalBytes - 1L, start + chunkSize - 1L)
                if (start <= end) {
                    windows.add(ByteChunkWindow(index = i, start = start, end = end, downloaded = 0L))
                }
                start = end + 1L
                if (start >= totalBytes) break
            }
            return windows
        }
    }
}
