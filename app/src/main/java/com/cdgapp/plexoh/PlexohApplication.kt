package com.cdgapp.plexoh

import android.app.Application
import androidx.annotation.OptIn
import androidx.hilt.work.HiltWorkerFactory
import androidx.media3.common.util.UnstableApi
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.engines.LibraryUpdateManager
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettingsStore
import com.cdgapp.plexoh.data.preferences.YouTubeHubTab
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@HiltAndroidApp
@OptIn(UnstableApi::class)
class PlexohApplication : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var diagnosticLogger: DiagnosticLogger

    @Inject
    lateinit var shieldFilterProvider: ShieldFilterProvider

    @Inject
    lateinit var sharedHttpClient: OkHttpClient

    @Inject
    lateinit var newPipeMediaEngine: NewPipeMediaEngine

    @Inject
    lateinit var mediaCache: PlexohMediaCache

    @Inject
    lateinit var youTubeHubSettingsStore: YouTubeHubSettingsStore

    @Inject
    lateinit var youTubeHubPlaybackManager: YouTubeHubPlaybackManager

    @Inject
    lateinit var libraryUpdateManager: LibraryUpdateManager

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Touch Shield provider early so persisted AdGuard DoH mode applies before network warm-ups.
        shieldFilterProvider.shieldConfig.value
        libraryUpdateManager.ensureScheduledInterval()
        diagnosticLogger.installCrashHandler()
        warmUpYouTubeHubAsync()
    }

    private fun warmUpYouTubeHubAsync() {
        applicationScope.launch {
            delay(300L)
            runCatching { mediaCache.warmUp() }
            runCatching { youTubeHubPlaybackManager.warmUpPreloader() }
            val settings = runCatching { youTubeHubSettingsStore.settings.first() }.getOrNull()
            val startupCategory = settings?.startupCategory?.takeIf { it.isNotBlank() } ?: "#trending"
            val isShortsTab = settings?.initialTab == YouTubeHubTab.SHORTS
            val items = runCatching {
                newPipeMediaEngine.warmUpHub(
                    startupCategory = startupCategory,
                    isShortsTab = isShortsTab
                )
            }.getOrDefault(emptyList())
            val firstItem = items.firstOrNull() ?: return@launch
            runCatching {
                val sources = newPipeMediaEngine.resolveShortPlaybackSources(firstItem.sourceUrl).getOrNull()
                    ?: return@runCatching
                val preferAvc = youTubeHubPlaybackManager.shouldPreferAvc()
                val preferredVariant = sources.availableVariants
                    .filter { !preferAvc || it.isAvc }
                    .ifEmpty { sources.availableVariants }
                    .firstOrNull { !it.videoOnly && it.height >= 360 }
                val targetVideoUrl = preferredVariant?.videoUrl ?: sources.videoUrl
                val targetHeaders = preferredVariant?.httpHeaders?.takeIf { it.isNotEmpty() }
                    ?: sources.httpHeaders.takeIf { it.isNotEmpty() }
                    ?: PlexohMediaCache.YOUTUBE_PLAYBACK_HEADERS
                mediaCache.prefetchUrl(
                    url = targetVideoUrl,
                    headers = targetHeaders
                )
            }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .crossfade(true)
        .okHttpClient {
            sharedHttpClient.newBuilder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.20)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "coil_image_cache"))
                .maxSizeBytes(100L * 1024L * 1024L)
                .build()
        }
        .respectCacheHeaders(false)
        .build()
}
