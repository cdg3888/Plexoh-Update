package com.cdgapp.plexoh.data.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
@OptIn(UnstableApi::class)
class PlexohMediaCache @Inject constructor(
    @ApplicationContext private val context: Context,
    preferences: PlexohPreferences
) {
    private val cacheDir = File(context.cacheDir, "plexoh_media3_cache").apply { mkdirs() }
    private val databaseProvider = StandaloneDatabaseProvider(context)
    private val maxBytes = preferences.state.value.simpleCacheMaxMb.coerceIn(64, 1024) * 1024L * 1024L

    val simpleCache: SimpleCache by lazy {
        SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(maxBytes),
            databaseProvider
        )
    }

    fun buildCacheDataSourceFactory(headers: Map<String, String> = emptyMap()): CacheDataSource.Factory {
        val resolvedUa = resolveUserAgent(headers)
        val filteredHeaders = sanitizePlaybackHeaders(headers)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(resolvedUa)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)
            .apply {
                if (filteredHeaders.isNotEmpty()) {
                    setDefaultRequestProperties(filteredHeaders)
                }
            }
        val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun buildDynamicCacheDataSourceFactory(
        headersProvider: (Uri) -> Map<String, String>
    ): CacheDataSource.Factory {
        val dynamicHttpFactory = DataSource.Factory {
            DynamicHeaderHttpDataSource(headersProvider)
        }
        val upstreamFactory = DefaultDataSource.Factory(context, dynamicHttpFactory)
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private class DynamicHeaderHttpDataSource(
        private val headersProvider: (Uri) -> Map<String, String>
    ) : DataSource {
        private val transferListeners = mutableListOf<TransferListener>()
        private var delegate: DefaultHttpDataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            transferListeners.add(transferListener)
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val resolvedHeaders = headersProvider(dataSpec.uri)
            val resolvedUa = resolveUserAgent(resolvedHeaders)
            val filteredHeaders = sanitizePlaybackHeaders(resolvedHeaders)
            val created = DefaultHttpDataSource.Factory()
                .setUserAgent(resolvedUa)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(15_000)
                .setAllowCrossProtocolRedirects(true)
                .apply {
                    if (filteredHeaders.isNotEmpty()) {
                        setDefaultRequestProperties(filteredHeaders)
                    }
                }
                .createDataSource()
            transferListeners.forEach { created.addTransferListener(it) }
            delegate = created
            return created.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate?.read(buffer, offset, length) ?: -1

        override fun getUri(): Uri? = delegate?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            delegate?.responseHeaders ?: Collections.emptyMap()

        override fun close() {
            try {
                delegate?.close()
            } finally {
                delegate = null
            }
        }
    }

    suspend fun warmUp() = withContext(Dispatchers.IO) {
        runCatching { simpleCache }
    }

    suspend fun getCacheUsageBytes(): Long = withContext(Dispatchers.IO) {
        val media3Bytes = runCatching { simpleCache.cacheSpace }.getOrDefault(0L)
        val coilBytes = directorySizeBytes(File(context.cacheDir, "coil_image_cache"))
        val newPipeBytes = directorySizeBytes(File(context.cacheDir, "newpipe_http"))
        media3Bytes + coilBytes + newPipeBytes
    }

    suspend fun clearAllCache(): Long = withContext(Dispatchers.IO) {
        val beforeBytes = getCacheUsageBytes()
        runCatching {
            simpleCache.keys.toList().forEach { key ->
                runCatching { simpleCache.removeResource(key) }
            }
        }
        runCatching { File(context.cacheDir, "coil_image_cache").deleteRecursively() }
        runCatching { File(context.cacheDir, "newpipe_http").deleteRecursively() }
        beforeBytes
    }

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    suspend fun prefetchUrl(
        url: String,
        maxPrefetchBytes: Long = DEFAULT_PREFETCH_BYTES,
        headers: Map<String, String> = emptyMap()
    ) = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@withContext
        runCatching {
            val dataSource = buildCacheDataSourceFactory(headers).createDataSource()
            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(url))
                .setPosition(0L)
                .setLength(maxPrefetchBytes)
                .build()
            CacheWriter(dataSource, dataSpec, null, null).cache()
        }
    }

    fun isHttp403Error(error: Throwable?): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 12) {
            if (current is HttpDataSource.InvalidResponseCodeException && current.responseCode == 403) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    fun removeCachedUrl(url: String?) {
        val clean = url?.trim()?.takeIf { it.isNotBlank() } ?: return
        runCatching { simpleCache.removeResource(clean) }
    }

    companion object {
        private const val DEFAULT_PREFETCH_BYTES = 450_000L
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        val YOUTUBE_PLAYBACK_HEADERS = mapOf(
            "Referer" to "https://www.youtube.com/"
        )

        private fun resolveUserAgent(headers: Map<String, String>): String =
            headers.entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?: DEFAULT_USER_AGENT

        private fun sanitizePlaybackHeaders(headers: Map<String, String>): Map<String, String> =
            headers.filter { (key, value) ->
                val lower = key.lowercase()
                value.isNotBlank() &&
                    lower != "user-agent" &&
                    lower != "range" &&
                    lower != "host" &&
                    lower != "content-length" &&
                    lower != "connection" &&
                    lower != "accept-encoding" &&
                    lower != "transfer-encoding" &&
                    lower != "priority" &&
                    !lower.startsWith("if-") &&
                    !lower.startsWith("sec-")
            }
    }
}
