package com.cdgapp.plexoh.data.engines.ytdlp

import android.content.Context
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.network.NetworkConnectivityChecker
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.model.UpdateCheckInterval
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

@Singleton
class YtDlpEngineInitializer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PlexohPreferences,
    private val networkChecker: NetworkConnectivityChecker,
    baseHttpClient: OkHttpClient
) {
    private val initMutex = Mutex()
    private val backgroundUpdateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updateCheckScheduled = AtomicBoolean(false)
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Volatile
    private var initialized = false

    private val _versionName = MutableStateFlow<String?>(null)
    val versionName: StateFlow<String?> = _versionName.asStateFlow()

    suspend fun ensureInitialized(triggerBackgroundUpdate: Boolean = true): String? {
        if (!initialized) {
            initMutex.withLock {
                if (!initialized) {
                    withContext(Dispatchers.IO) {
                        YoutubeDL.getInstance().init(context)
                        FFmpeg.getInstance().init(context)
                        initialized = true
                        _versionName.value = YoutubeDL.getInstance().versionName(context)
                    }
                }
            }
        }
        if (triggerBackgroundUpdate) {
            scheduleBackgroundUpdateCheckIfNeeded()
        }
        return _versionName.value
    }

    fun resolveUpdateChannel(): YoutubeDL.UpdateChannel = YoutubeDL.UpdateChannel.NIGHTLY

    suspend fun updateNow(): Pair<YoutubeDL.UpdateStatus?, String> = withContext(Dispatchers.IO) {
        ensureInitialized(triggerBackgroundUpdate = false)
        val channel = resolveUpdateChannel()
        val currentVersion = YoutubeDL.getInstance().versionName(context)?.trim()
        DiagnosticLogger.record(
            "yt-dlp",
            "Inicio de actualización canal=NIGHTLY; versión instalada=${currentVersion ?: "desconocida"}"
        )
        if (!networkChecker.isNetworkAvailable()) {
            val error = IllegalStateException(networkChecker.getNetworkErrorMessage())
            DiagnosticLogger.record("yt-dlp", "Actualización cancelada: sin conexión de red", error)
            throw error
        }
        try {
            val status = performResilientUpdate(channel)
            val installedVersion = YoutubeDL.getInstance().versionName(context)?.trim()
            val newVer = installedVersion ?: "NIGHTLY"
            _versionName.value = newVer
            DiagnosticLogger.record(
                "yt-dlp",
                "Fin de actualización canal=NIGHTLY; estado=$status; versión anterior=${currentVersion ?: "desconocida"}; versión instalada=${installedVersion ?: "desconocida"}"
            )
            status to newVer
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DiagnosticLogger.record(
                "yt-dlp",
                "Falló actualización canal=NIGHTLY; versión instalada=${currentVersion ?: "desconocida"}",
                error
            )
            throw error
        } finally {
            preferences.recordUpdateCheckTimestamp(System.currentTimeMillis())
        }
    }

    private fun scheduleBackgroundUpdateCheckIfNeeded() {
        val state = preferences.state.value
        val interval = state.updateCheckInterval
        if (interval == UpdateCheckInterval.MANUAL || interval.hours <= 0L) return
        if (!networkChecker.isNetworkAvailable()) return

        val intervalMillis = interval.hours * 3_600_000L
        val now = System.currentTimeMillis()
        if (now - state.lastUpdateCheckMillis < intervalMillis) return
        if (!updateCheckScheduled.compareAndSet(false, true)) return

        backgroundUpdateScope.launch {
            var checkedSuccessfully = false
            try {
                val channel = resolveUpdateChannel()
                val currentVersion = YoutubeDL.getInstance().versionName(context)?.trim()
                DiagnosticLogger.record(
                    "yt-dlp",
                    "Inicio de actualización en segundo plano canal=NIGHTLY; versión instalada=${currentVersion ?: "desconocida"}"
                )
                val status = performResilientUpdate(channel)
                checkedSuccessfully = true
                val newVer = YoutubeDL.getInstance().versionName(context)
                if (!newVer.isNullOrBlank()) {
                    _versionName.value = newVer
                }
                DiagnosticLogger.record(
                    "yt-dlp",
                    "Fin de actualización en segundo plano canal=NIGHTLY; estado=$status; versión anterior=${currentVersion ?: "desconocida"}; versión instalada=${newVer ?: "desconocida"}"
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                // Evitar reintentos continuos ante rate-limit o errores transitorios
                checkedSuccessfully = true
                DiagnosticLogger.record("yt-dlp", "Actualización en segundo plano omitida", err)
            } finally {
                if (checkedSuccessfully) {
                    preferences.recordUpdateCheckTimestamp(System.currentTimeMillis())
                }
                updateCheckScheduled.set(false)
            }
        }
    }

    private fun performResilientUpdate(channel: YoutubeDL.UpdateChannel): YoutubeDL.UpdateStatus {
        val currentVersion = YoutubeDL.getInstance().versionName(context)?.trim()
        val latestTag = fetchLatestReleaseTagWithoutRateLimit(channel)
        if (!latestTag.isNullOrBlank() &&
            !currentVersion.isNullOrBlank() &&
            versionsMatch(currentVersion, latestTag)
        ) {
            return YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
        }

        return try {
            YoutubeDL.getInstance().updateYoutubeDL(context, channel)
                ?: YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
        } catch (err: Exception) {
            if (isGitHubApiLookupFailure(err) && !latestTag.isNullOrBlank()) {
                if (tryDirectBinaryUpdate(channel, latestTag)) {
                    return YoutubeDL.UpdateStatus.DONE
                }
            }
            throw err
        }
    }

    private fun fetchLatestReleaseTagWithoutRateLimit(channel: YoutubeDL.UpdateChannel): String? {
        val repoSlug = if (channel == YoutubeDL.UpdateChannel.NIGHTLY) {
            "yt-dlp/yt-dlp-nightly-builds"
        } else {
            "yt-dlp/yt-dlp"
        }
        // 1) Redirect directo en github.com (no consume cuota de api.github.com)
        val redirectTag = runCatching {
            val req = Request.Builder()
                .url("https://github.com/$repoSlug/releases/latest")
                .header("User-Agent", UPDATER_USER_AGENT)
                .head()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val finalUrl = resp.request.url.toString()
                val marker = "/releases/tag/"
                val idx = finalUrl.indexOf(marker)
                if (idx >= 0) {
                    finalUrl.substring(idx + marker.length).substringBefore('/').substringBefore('?').trim()
                        .takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        }.getOrNull()
        if (!redirectTag.isNullOrBlank()) return redirectTag

        // 2) Fallback a GitHub REST API con User-Agent y Accept explícitos
        return runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repoSlug/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", UPDATER_USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                JSONObject(body).optString("tag_name").trim().takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun tryDirectBinaryUpdate(channel: YoutubeDL.UpdateChannel, tag: String): Boolean {
        val targetBinary = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp")
        if (!targetBinary.isFile) return false
        val repoSlug = if (channel == YoutubeDL.UpdateChannel.NIGHTLY) {
            "yt-dlp/yt-dlp-nightly-builds"
        } else {
            "yt-dlp/yt-dlp"
        }
        val downloadUrl = "https://github.com/$repoSlug/releases/download/$tag/yt-dlp"
        val tempFile = File(targetBinary.parentFile, "yt-dlp.download.tmp")
        try {
            val req = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", UPDATER_USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val body = resp.body ?: return false
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            if (!isValidZipAppBinary(tempFile)) {
                return false
            }
            if (!tempFile.setExecutable(true, false)) {
                error("No se pudieron establecer permisos de ejecución para yt-dlp.")
            }
            if (!tempFile.renameTo(targetBinary)) {
                tempFile.copyTo(targetBinary, overwrite = true)
                tempFile.delete()
                if (!targetBinary.setExecutable(true, false)) {
                    error("No se pudieron establecer permisos de ejecución para yt-dlp.")
                }
            }
            return true
        } catch (error: java.io.IOException) {
            throw java.io.IOException("No se pudo completar la descarga o escritura interna de yt-dlp.", error)
        } catch (error: SecurityException) {
            throw java.io.IOException("Android denegó la escritura de yt-dlp en almacenamiento interno.", error)
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun isValidZipAppBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 1_000_000L) return false
        return file.inputStream().use { input ->
            val header = ByteArray(2)
            input.read(header) == 2 &&
                ((header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) ||
                    (header[0] == '#'.code.toByte() && header[1] == '!'.code.toByte()))
        }
    }

    private fun isGitHubApiLookupFailure(err: Throwable): Boolean {
        var current: Throwable? = err
        var depth = 0
        while (current != null && depth < 10) {
            if (current is FileNotFoundException ||
                current.message?.contains("api.github.com", ignoreCase = true) == true
            ) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    private fun versionsMatch(installed: String, remoteTag: String): Boolean {
        val normInstalled = installed.trim().removePrefix("v").lowercase()
        val normRemote = remoteTag.trim().removePrefix("v").lowercase()
        return normInstalled == normRemote ||
            normInstalled.startsWith(normRemote) ||
            normRemote.startsWith(normInstalled)
    }

    companion object {
        private const val UPDATER_USER_AGENT = "PlexohUpdater/1.0 (Android)"
    }
}
