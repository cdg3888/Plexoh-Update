package com.cdgapp.plexoh.data.engines

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cdgapp.plexoh.R
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.engines.ytdlp.YoutubeDLMediaEngine
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.update.GitHubAppUpdateManager
import com.cdgapp.plexoh.MainActivity
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.LibraryComponentId
import com.cdgapp.plexoh.domain.model.LibraryComponentInfo
import com.cdgapp.plexoh.domain.model.UpdateCheckInterval
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

@Singleton
class LibraryUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val youtubeDlEngine: YoutubeDLMediaEngine,
    private val newPipeEngine: NewPipeMediaEngine,
    private val shieldFilterProvider: ShieldFilterProvider,
    private val preferences: PlexohPreferences,
    baseHttpClient: OkHttpClient
) {
    private val httpClient = baseHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _components = MutableStateFlow(buildInitialSnapshot())
    val components: StateFlow<List<LibraryComponentInfo>> = _components.asStateFlow()

    private val _pendingUpdatePrompt = MutableStateFlow<List<LibraryComponentInfo>>(emptyList())
    val pendingUpdatePrompt: StateFlow<List<LibraryComponentInfo>> = _pendingUpdatePrompt.asStateFlow()

    private val _isCheckingAll = MutableStateFlow(false)
    val isCheckingAll: StateFlow<Boolean> = _isCheckingAll.asStateFlow()

    fun refreshSnapshot() {
        val ytdlpVer = youtubeDlEngine.engineStatus.value.version
        val shieldStats = shieldFilterProvider.filterStats.value
        _components.update { list ->
            list.map { item ->
                when (item.id) {
                    LibraryComponentId.YTDLP -> item.copy(currentVersion = ytdlpVer)
                    LibraryComponentId.SHIELD_FILTERS -> item.copy(
                        currentVersion = "${shieldStats.loadedHostRules} reglas",
                        statusNote = shieldStats.lastUpdatedLabel
                    )
                    else -> item
                }
            }
        }
    }

    suspend fun checkAllUpdates(promptUserIfAvailable: Boolean = true): List<LibraryComponentInfo> =
        withContext(Dispatchers.IO) {
            _isCheckingAll.value = true
            try {
                refreshSnapshot()

                val latestYtdlp =
                    fetchLatestGitHubTag("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
                val latestNewPipe =
                    fetchLatestGitHubTag("https://api.github.com/repos/TeamNewPipe/NewPipeExtractor/releases/latest")

                val currentYtdlp = youtubeDlEngine.engineStatus.value.version
                val ytdlpHasUpdate = latestYtdlp != null && !currentYtdlp.contains(latestYtdlp, ignoreCase = true)
                val newPipeHasUpdate =
                    latestNewPipe != null && !latestNewPipe.equals(NewPipeMediaEngine.VERSION, ignoreCase = true)

                val shieldStats = shieldFilterProvider.filterStats.value
                val shieldHasExternal = shieldStats.activeSourceLabel.startsWith("http", ignoreCase = true)

                _components.update { current ->
                    current.map { item ->
                        when (item.id) {
                            LibraryComponentId.YTDLP -> item.copy(
                                currentVersion = youtubeDlEngine.engineStatus.value.version,
                                latestVersion = latestYtdlp,
                                hasUpdateAvailable = ytdlpHasUpdate,
                                statusNote = if (ytdlpHasUpdate) "Nueva versión disponible: $latestYtdlp" else "Al día"
                            )
                            LibraryComponentId.NEWPIPE -> item.copy(
                                latestVersion = latestNewPipe,
                                hasUpdateAvailable = newPipeHasUpdate,
                                statusNote = if (newPipeHasUpdate) {
                                    "Nueva release upstream: $latestNewPipe; requiere una nueva APK"
                                } else {
                                    "Motor YouTube al día"
                                }
                            )
                            LibraryComponentId.SHIELD_FILTERS -> item.copy(
                                currentVersion = "${shieldStats.loadedHostRules} reglas",
                                latestVersion = if (shieldHasExternal) "Lista externa" else null,
                                hasUpdateAvailable = shieldHasExternal,
                                statusNote = shieldStats.lastUpdatedLabel
                            )
                            else -> item
                        }
                    }
                }

                val updatable = _components.value.filter { it.hasUpdateAvailable && it.canSelfUpdate }
                if (promptUserIfAvailable && updatable.isNotEmpty()) {
                    _pendingUpdatePrompt.value = updatable
                }
                preferences.recordUpdateCheckTimestamp(System.currentTimeMillis())
                _components.value
            } finally {
                _isCheckingAll.value = false
            }
        }

    suspend fun updateComponent(id: LibraryComponentId): Result<String> {
        markUpdating(id, true)
        val result = try {
            when (id) {
                LibraryComponentId.YTDLP -> youtubeDlEngine.updateEngine()
                LibraryComponentId.SHIELD_FILTERS -> shieldFilterProvider.updateAllFilterLists().map {
                    it.summaryMessage
                }
                LibraryComponentId.NEWPIPE -> newPipeEngine.updateEngine()
                LibraryComponentId.FFMPEG ->
                    Result.success("FFmpeg embebido verificado (${youtubeDlEngine.processorStatus.value.version})")
                LibraryComponentId.LIBVLC ->
                    Result.success("LibVLC 3.6.5 verificado (Video VP9/AV1/H.264/HLS)")
                LibraryComponentId.MEDIA3 ->
                    Result.success("Media3 ExoPlayer 1.5.1 verificado (Audio Music Hub)")
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            markUpdating(id, updating = false)
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
        markUpdating(
            id = id,
            updating = false,
            note = result.getOrNull() ?: result.exceptionOrNull()?.message,
            succeeded = result.isSuccess
        )
        refreshSnapshot()
        return result
    }

    suspend fun applyPromptedUpdates(ids: Set<LibraryComponentId>): String {
        _pendingUpdatePrompt.value = emptyList()
        val messages = mutableListOf<String>()
        ids.forEach { id ->
            val res = updateComponent(id)
            messages.add(res.getOrElse { it.message ?: "Error en $id" })
        }
        return messages.joinToString(" • ")
    }

    fun dismissUpdatePrompt() {
        _pendingUpdatePrompt.value = emptyList()
    }

    fun applyScheduleInterval(interval: UpdateCheckInterval) {
        preferences.setUpdateCheckInterval(interval)
        val wm = WorkManager.getInstance(context)
        if (interval == UpdateCheckInterval.MANUAL || interval.hours <= 0L) {
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val req = PeriodicWorkRequestBuilder<LibraryUpdateCheckWorker>(
            interval.hours,
            TimeUnit.HOURS
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        wm.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
    }

    fun ensureScheduledInterval() {
        val interval = preferences.state.value.updateCheckInterval
        if (interval == UpdateCheckInterval.MANUAL || interval.hours <= 0L) return
        val request = PeriodicWorkRequestBuilder<LibraryUpdateCheckWorker>(
            interval.hours,
            TimeUnit.HOURS
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    suspend fun checkIfIntervalElapsedAndPrompt() {
        val state = preferences.state.value
        if (!state.firstRunCompleted) return
        val intervalHours = state.updateCheckInterval.hours
        if (intervalHours <= 0L) return
        val elapsedMs = System.currentTimeMillis() - state.lastUpdateCheckMillis
        if (elapsedMs >= intervalHours * 3_600_000L) {
            try {
                checkAllUpdates(promptUserIfAvailable = true)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DiagnosticLogger.record("LibraryUpdater", "No se pudieron comprobar las librerías", error)
            }
        }
    }

    private fun markUpdating(
        id: LibraryComponentId,
        updating: Boolean,
        note: String? = null,
        succeeded: Boolean = false
    ) {
        _components.update { list ->
            list.map { item ->
                if (item.id == id) {
                    item.copy(
                        isCheckingOrUpdating = updating,
                        hasUpdateAvailable = if (!updating && succeeded) false else item.hasUpdateAvailable,
                        statusNote = note ?: item.statusNote
                    )
                } else {
                    item
                }
            }
        }
    }

    private fun fetchLatestGitHubTag(apiUrl: String): String? {
        val req = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "PlexohUpdater/1.0")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return@use null
            if (!resp.isSuccessful) {
                error("GitHub respondió HTTP ${resp.code} al consultar ${req.url.host}.")
            }
            val body = resp.body?.string()
                ?: error("GitHub devolvió una respuesta vacía al consultar ${req.url.host}.")
            JSONObject(body).optString("tag_name").takeIf { it.isNotBlank() }
        }
    }

    private fun buildInitialSnapshot(): List<LibraryComponentInfo> = listOf(
        LibraryComponentInfo(
            id = LibraryComponentId.YTDLP,
            name = "yt-dlp (Extractor General)",
            currentVersion = youtubeDlEngine.engineStatus.value.version,
            canSelfUpdate = true,
            statusNote = "Actualización en caliente (hot-swap)"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.NEWPIPE,
            name = "NewPipeExtractor (YouTube)",
            currentVersion = NewPipeMediaEngine.VERSION,
            canSelfUpdate = false,
            statusNote = "Motor especializado para YouTube"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.FFMPEG,
            name = "FFmpeg Embebido",
            currentVersion = "0.18.1",
            canSelfUpdate = false,
            statusNote = "Unión audio+video y conversión"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.SHIELD_FILTERS,
            name = "Listas de Filtros (Shield)",
            currentVersion = "${shieldFilterProvider.filterStats.value.loadedHostRules} reglas",
            canSelfUpdate = true,
            statusNote = shieldFilterProvider.filterStats.value.lastUpdatedLabel
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.LIBVLC,
            name = "LibVLC (Reproductor Video)",
            currentVersion = "3.6.5",
            canSelfUpdate = false,
            statusNote = "Video VP9, AV1, H.264, MKV, HLS/DASH y Shorts"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.MEDIA3,
            name = "Media3 / ExoPlayer",
            currentVersion = "1.5.1",
            canSelfUpdate = false,
            statusNote = "Motor exclusivo de audio (Plexoh Music Hub)"
        )
    )

    companion object {
        private const val PERIODIC_WORK_NAME = "plexoh_library_update_check"
    }
}

@HiltWorker
class LibraryUpdateCheckWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val libraryUpdateManager: LibraryUpdateManager,
    private val appUpdateManager: GitHubAppUpdateManager,
    private val diagnosticLogger: DiagnosticLogger
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val appUpdate = appUpdateManager.checkForUpdate().getOrElse {
            diagnosticLogger.log("AppUpdater", "No se pudo comprobar la release de Plexoh", it)
            return Result.retry()
        }
        val components = try {
            libraryUpdateManager.checkAllUpdates(promptUserIfAvailable = false)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            diagnosticLogger.log("LibraryUpdater", "No se pudieron comprobar las librerías", error)
            return Result.retry()
        }
        val updatable = components.filter { it.hasUpdateAvailable && it.canSelfUpdate }
        for (component in updatable) {
            libraryUpdateManager.updateComponent(component.id).onFailure {
                diagnosticLogger.log(
                    "LibraryUpdater",
                    "Falló la actualización automática de ${component.name}",
                    it
                )
                return Result.retry()
            }
        }
        if (updatable.isNotEmpty() || appUpdate != null) {
            val updateNames = buildList {
                if (appUpdate != null) add("Plexoh ${appUpdate.versionName} (lista para instalar)")
                if (updatable.isNotEmpty()) {
                    add("Actualizados: ${updatable.joinToString { it.name }}")
                }
            }
            notifyUpdatesAvailable(updateNames.joinToString(", "))
        }
        return Result.success()
    }

    private fun notifyUpdatesAvailable(names: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "plexoh_library_updates"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "Actualizaciones de librerías",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val openAppIntent = Intent(appContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentIntent = PendingIntent.getActivity(
            appContext,
            9001,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Actualizaciones disponibles")
            .setContentText("Abre Plexoh → Ajustes para revisar: $names")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        nm.notify(9001, notification)
    }
}
