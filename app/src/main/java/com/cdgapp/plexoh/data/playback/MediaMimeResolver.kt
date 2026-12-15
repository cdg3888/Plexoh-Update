package com.cdgapp.plexoh.data.playback

import android.net.Uri
import androidx.media3.common.MimeTypes
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

data class RemoteStreamProbe(
    val mimeType: String?,
    val isHtmlPage: Boolean = false,
    val isHttpError: Boolean = false,
    val statusCode: Int? = null,
    val isDashManifest: Boolean = false
)

object MediaMimeResolver {

    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun inferMimeType(uriString: String, hint: String? = null): String? {
        val cleanPath = uriString
            .substringBefore('#')
            .substringBefore('?')
            .trim()
            .lowercase(Locale.US)
        val cleanHint = hint?.trim()?.lowercase(Locale.US).orEmpty()

        return when {
            cleanPath.endsWith(".m3u8") ||
                cleanHint == "hls" ||
                cleanHint == "m3u8" ||
                cleanHint.contains("mpegurl") -> MimeTypes.APPLICATION_M3U8
            cleanPath.endsWith(".mpd") ||
                cleanHint == "dash" ||
                cleanHint == "mpd" ||
                cleanHint.contains("dash+xml") -> MimeTypes.APPLICATION_MPD
            cleanPath.endsWith(".mp4") || cleanPath.endsWith(".m4v") || cleanHint == "mp4" -> MimeTypes.VIDEO_MP4
            cleanPath.endsWith(".webm") || cleanHint == "webm" -> MimeTypes.VIDEO_WEBM
            cleanPath.endsWith(".mkv") || cleanHint == "mkv" -> MimeTypes.VIDEO_MATROSKA
            cleanPath.endsWith(".ts") -> MimeTypes.VIDEO_MP2T
            cleanPath.endsWith(".mp3") || cleanHint == "mp3" -> MimeTypes.AUDIO_MPEG
            cleanPath.endsWith(".m4a") || cleanPath.endsWith(".aac") || cleanHint == "m4a" || cleanHint == "aac" -> MimeTypes.AUDIO_MP4
            cleanPath.endsWith(".flac") || cleanHint == "flac" -> MimeTypes.AUDIO_FLAC
            cleanPath.endsWith(".wav") || cleanHint == "wav" -> MimeTypes.AUDIO_WAV
            cleanPath.endsWith(".ogg") || cleanHint == "ogg" -> MimeTypes.AUDIO_OGG
            cleanPath.endsWith(".opus") || cleanHint == "opus" -> MimeTypes.AUDIO_OPUS
            cleanPath.endsWith(".weba") || cleanHint == "weba" -> MimeTypes.AUDIO_WEBM
            else -> {
                val queryMime = runCatching {
                    Uri.parse(uriString).getQueryParameter("mime")?.lowercase(Locale.US)
                }.getOrNull()
                when {
                    queryMime.isNullOrBlank() -> null
                    queryMime.contains("mpegurl") -> MimeTypes.APPLICATION_M3U8
                    queryMime.contains("dash+xml") -> MimeTypes.APPLICATION_MPD
                    queryMime.startsWith("video/") || queryMime.startsWith("audio/") -> queryMime
                    else -> null
                }
            }
        }
    }

    fun isHttpUri(uriString: String): Boolean =
        uriString.startsWith("http://", ignoreCase = true) ||
            uriString.startsWith("https://", ignoreCase = true)

    fun probeRemoteStream(url: String, headers: Map<String, String> = emptyMap()): RemoteStreamProbe {
        val guessed = inferMimeType(url)
        if (!isHttpUri(url)) {
            return RemoteStreamProbe(
                mimeType = guessed,
                isDashManifest = guessed == MimeTypes.APPLICATION_MPD
            )
        }

        val headResult = runCatching { executeProbe(url, headers, useHead = true) }.getOrNull()
        if (headResult != null && (headResult.isHttpError || headResult.isHtmlPage || headResult.mimeType != null)) {
            return headResult
        }

        val rangeResult = runCatching { executeProbe(url, headers, useHead = false) }.getOrNull()
        if (rangeResult != null) {
            return rangeResult.copy(mimeType = rangeResult.mimeType ?: guessed)
        }

        return RemoteStreamProbe(
            mimeType = guessed,
            isDashManifest = guessed == MimeTypes.APPLICATION_MPD
        )
    }

    private fun executeProbe(
        url: String,
        headers: Map<String, String>,
        useHead: Boolean
    ): RemoteStreamProbe {
        val reqBuilder = Request.Builder().url(url)
        if (useHead) {
            reqBuilder.head()
        } else {
            reqBuilder.get().header("Range", "bytes=0-1023")
        }
        headers.forEach { (k, v) ->
            val lower = k.lowercase(Locale.US)
            if (v.isNotBlank() && lower != "range" && lower != "host" && lower != "content-length") {
                reqBuilder.header(k, v)
            }
        }
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            reqBuilder.header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
        }

        probeClient.newCall(reqBuilder.build()).execute().use { response ->
            val code = response.code
            if (code >= 400 && code != 405 && code != 501) {
                return RemoteStreamProbe(
                    mimeType = null,
                    isHttpError = true,
                    statusCode = code
                )
            }
            if (useHead && (code == 405 || code == 501)) {
                return RemoteStreamProbe(mimeType = null)
            }

            val contentType = response.header("Content-Type")
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase(Locale.US)
                .orEmpty()

            if (contentType == "text/html" || contentType == "application/xhtml+xml") {
                return RemoteStreamProbe(
                    mimeType = null,
                    isHtmlPage = true,
                    statusCode = code
                )
            }

            val headerMime = when {
                contentType.contains("mpegurl") -> MimeTypes.APPLICATION_M3U8
                contentType.contains("dash+xml") -> MimeTypes.APPLICATION_MPD
                contentType == "video/mp4" -> MimeTypes.VIDEO_MP4
                contentType == "video/webm" -> MimeTypes.VIDEO_WEBM
                contentType == "video/x-matroska" -> MimeTypes.VIDEO_MATROSKA
                contentType == "video/mp2t" -> MimeTypes.VIDEO_MP2T
                contentType == "audio/mpeg" -> MimeTypes.AUDIO_MPEG
                contentType == "audio/mp4" || contentType == "audio/aac" -> MimeTypes.AUDIO_MP4
                contentType == "audio/flac" -> MimeTypes.AUDIO_FLAC
                contentType == "audio/wav" || contentType == "audio/x-wav" -> MimeTypes.AUDIO_WAV
                contentType == "audio/ogg" -> MimeTypes.AUDIO_OGG
                contentType == "audio/opus" -> MimeTypes.AUDIO_OPUS
                else -> null
            }
            if (headerMime != null) {
                return RemoteStreamProbe(
                    mimeType = headerMime,
                    statusCode = code,
                    isDashManifest = headerMime == MimeTypes.APPLICATION_MPD
                )
            }

            if (!useHead) {
                val snippet = runCatching {
                    val buf = ByteArray(512)
                    val read = response.body?.byteStream()?.read(buf) ?: 0
                    if (read > 0) String(buf, 0, read, Charsets.UTF_8).trimStart() else ""
                }.getOrDefault("")
                val lowerSnippet = snippet.lowercase(Locale.US)
                return when {
                    lowerSnippet.startsWith("#extm3u") -> RemoteStreamProbe(
                        mimeType = MimeTypes.APPLICATION_M3U8,
                        statusCode = code
                    )
                    lowerSnippet.startsWith("<mpd") || lowerSnippet.contains("<mpd ") -> RemoteStreamProbe(
                        mimeType = MimeTypes.APPLICATION_MPD,
                        statusCode = code,
                        isDashManifest = true
                    )
                    lowerSnippet.startsWith("<!doctype html") ||
                        lowerSnippet.startsWith("<html") -> RemoteStreamProbe(
                        mimeType = null,
                        isHtmlPage = true,
                        statusCode = code
                    )
                    else -> RemoteStreamProbe(mimeType = inferMimeType(response.request.url.toString()), statusCode = code)
                }
            }

            return RemoteStreamProbe(
                mimeType = inferMimeType(response.request.url.toString()),
                statusCode = code
            )
        }
    }
}
