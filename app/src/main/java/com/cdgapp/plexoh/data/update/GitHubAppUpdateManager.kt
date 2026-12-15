package com.cdgapp.plexoh.data.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StatFs
import androidx.core.content.FileProvider
import com.cdgapp.plexoh.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class AppReleaseUpdate(
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val sha256: String?,
    val releasePageUrl: String = "",
    val assetSizeBytes: Long = 0L
)

@Singleton
class GitHubAppUpdateManager internal constructor(
    private val context: Context,
    baseHttpClient: OkHttpClient,
    private val latestReleaseUrl: String,
    private val allowedDownloadHosts: Set<String>,
    private val allowInsecureHttpForTest: Boolean,
    private val availableBytesProvider: (File) -> Long,
    private val installerLauncher: ((File) -> Unit)?
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        baseHttpClient: OkHttpClient
    ) : this(
        context = context,
        baseHttpClient = baseHttpClient,
        latestReleaseUrl = LATEST_RELEASE_URL,
        allowedDownloadHosts = ALLOWED_DOWNLOAD_HOSTS,
        allowInsecureHttpForTest = false,
        availableBytesProvider = { dir ->
            try {
                StatFs(dir.absolutePath).availableBytes
            } catch (_: Throwable) {
                -1L
            }
        },
        installerLauncher = null
    )

    private val httpClient = baseHttpClient.newBuilder().build()

    suspend fun checkForUpdate(): Result<AppReleaseUpdate?> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(latestReleaseUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "PlexohAppUpdater/1.0")
                .build()

            val release = httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) return@use null
                if (!response.isSuccessful) {
                    error("GitHub respondió HTTP ${response.code} al buscar actualizaciones.")
                }
                val body = response.body?.string()
                    ?: error("GitHub devolvió una respuesta vacía.")
                JSONObject(body)
            } ?: return@withContext Result.success(null)

            val versionName = release.optString("tag_name").removePrefix("v").removePrefix("V")
            val comparison = AppReleaseVersion.compare(versionName, BuildConfig.VERSION_NAME)
                ?: error("La versión publicada '$versionName' no tiene formato semántico X.Y.Z.")
            if (comparison <= 0) return@withContext Result.success(null)

            val abi = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { supportedAbi ->
                supportedAbi.takeIf { it in SUPPORTED_ABIS }
            } ?: error("No hay una APK de Plexoh disponible para la arquitectura de este dispositivo.")

            val assets = release.optJSONArray("assets")
                ?: error("La release no contiene archivos APK.")
            val asset = (0 until assets.length())
                .map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith("-$abi.apk", ignoreCase = true) }
                ?: error("La release $versionName no incluye una APK para $abi.")

            val downloadUrl = asset.optString("browser_download_url")
            val uri = Uri.parse(downloadUrl)
            val validScheme = uri.scheme == "https" || (allowInsecureHttpForTest && uri.scheme == "http")
            val host = uri.host?.lowercase(Locale.US).orEmpty()
            if (!validScheme || host !in allowedDownloadHosts) {
                error("La URL de descarga de la APK no es un enlace HTTPS válido de GitHub.")
            }

            val htmlUrl = release.optString("html_url").trim().takeIf { raw ->
                val parsed = runCatching { Uri.parse(raw) }.getOrNull()
                parsed?.scheme == "https" && parsed.host?.equals("github.com", ignoreCase = true) == true
            } ?: PUBLIC_RELEASES_PAGE_URL

            Result.success(
                AppReleaseUpdate(
                    versionName = versionName,
                    releaseNotes = release.optString("body").orEmpty().trim(),
                    apkUrl = downloadUrl,
                    sha256 = asset.optString("digest")
                        .takeIf { it.startsWith("sha256:", ignoreCase = true) }
                        ?.substringAfter(':'),
                    releasePageUrl = htmlUrl,
                    assetSizeBytes = asset.optLong("size", 0L).coerceAtLeast(0L)
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun downloadAndInstall(update: AppReleaseUpdate): Result<Unit> =
        withContext(Dispatchers.IO) {
            val directory = File(context.filesDir, "app_updates")
            val temporaryFile = File(directory, "Plexoh-update.apk.tmp")
            try {
                if (!directory.exists() && !directory.mkdirs()) {
                    error("No se pudo preparar el directorio de actualización.")
                }
                val requiredBytes = if (update.assetSizeBytes > 0L) {
                    update.assetSizeBytes + MIN_FREE_SPACE_BUFFER_BYTES
                } else {
                    MIN_FALLBACK_FREE_SPACE_BYTES
                }
                val availableBytes = availableBytesProvider(directory)
                if (availableBytes >= 0L && availableBytes < requiredBytes) {
                    val neededMb = (requiredBytes / (1024.0 * 1024.0)).toInt().coerceAtLeast(1)
                    error("Espacio insuficiente en almacenamiento para descargar la actualización (se requieren al menos $neededMb MB libres).")
                }

                val apkFile = File(directory, "Plexoh-update.apk")
                val request = Request.Builder()
                    .url(update.apkUrl)
                    .header("User-Agent", "PlexohAppUpdater/1.0")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("No se pudo descargar la APK (HTTP ${response.code}).")
                    }
                    val body = response.body ?: error("GitHub no devolvió el archivo APK.")
                    body.byteStream().use { input ->
                        temporaryFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }

                if (!temporaryFile.isFile || temporaryFile.length() == 0L) {
                    error("La descarga de la APK quedó vacía.")
                }
                ZipFile(temporaryFile).use { zip ->
                    if (zip.getEntry("AndroidManifest.xml") == null) {
                        error("El archivo descargado no parece ser una APK válida.")
                    }
                }
                update.sha256?.let { expected ->
                    val actual = temporaryFile.inputStream().use { input ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                        }
                        digest.digest().joinToString("") {
                            "%02x".format(Locale.ROOT, it.toInt() and 0xff)
                        }
                    }
                    if (!actual.equals(expected, ignoreCase = true)) {
                        error("La verificación SHA-256 de la APK no coincide.")
                    }
                }

                if (apkFile.exists() && !apkFile.delete()) {
                    error("No se pudo reemplazar la APK descargada anteriormente.")
                }
                if (!temporaryFile.renameTo(apkFile)) {
                    temporaryFile.copyTo(apkFile, overwrite = true)
                    if (!temporaryFile.delete()) {
                        error("No se pudo limpiar el archivo temporal de actualización.")
                    }
                }
                withContext(Dispatchers.Main) {
                    installerLauncher?.invoke(apkFile) ?: openInstaller(apkFile)
                }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                if (temporaryFile.exists()) temporaryFile.delete()
            }
        }

    private fun openInstaller(apkFile: File) {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(apkUri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(installIntent)
        } catch (notFound: ActivityNotFoundException) {
            throw IllegalStateException(
                "No se encontró un instalador de paquetes compatible en el dispositivo.",
                notFound
            )
        } catch (sec: SecurityException) {
            throw IllegalStateException(
                "Android bloqueó la instalación; habilita 'Instalar aplicaciones desconocidas' para Plexoh.",
                sec
            )
        }
    }

    companion object {
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/cdgcristiandavidgonzalez-ops/Plexoh--V12/releases/latest"
        const val PUBLIC_RELEASES_PAGE_URL =
            "https://github.com/cdgcristiandavidgonzalez-ops/Plexoh--V12/releases/latest"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val MIN_FREE_SPACE_BUFFER_BYTES = 12L * 1024L * 1024L
        private const val MIN_FALLBACK_FREE_SPACE_BYTES = 20L * 1024L * 1024L
        private val ALLOWED_DOWNLOAD_HOSTS = setOf("github.com")
        private val SUPPORTED_ABIS = setOf("arm64-v8a", "armeabi-v7a")
    }
}
