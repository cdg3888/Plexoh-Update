package com.cdgapp.plexoh.data.playback

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media

data class PreparedLibVlcMedia(
    val media: Media,
    val assetFd: AssetFileDescriptor? = null
) {
    fun releaseResources() {
        runCatching { media.release() }
        runCatching { assetFd?.close() }
    }
}

object LibVlcVideoSupport {

    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    fun createLibVlc(context: Context): LibVLC {
        val options = arrayListOf(
            "--no-drop-late-frames",
            "--no-skip-frames",
            "--network-caching=1500",
            "--file-caching=500",
            "--http-reconnect"
        )
        return LibVLC(context.applicationContext, options)
    }

    fun prepareMedia(
        context: Context,
        libVLC: LibVLC,
        uri: Uri,
        headers: Map<String, String> = emptyMap(),
        proxy: LocalStreamHeaderProxy? = null,
        loopForever: Boolean = false,
        hwDecoderEnabled: Boolean = true
    ): PreparedLibVlcMedia {
        val scheme = uri.scheme?.lowercase().orEmpty()
        var openedAfd: AssetFileDescriptor? = null

        val media = when (scheme) {
            "content" -> {
                openedAfd = context.contentResolver.openAssetFileDescriptor(uri, "r")
                if (openedAfd != null) {
                    Media(libVLC, openedAfd)
                } else {
                    Media(libVLC, uri)
                }
            }
            "file" -> {
                val path = uri.path
                if (!path.isNullOrBlank()) Media(libVLC, path) else Media(libVLC, uri)
            }
            else -> {
                val needsProxyHeaders = (scheme == "http" || scheme == "https") &&
                    headers.keys.any { key ->
                        key.equals("Cookie", ignoreCase = true) ||
                            key.equals("Authorization", ignoreCase = true) ||
                            key.equals("Origin", ignoreCase = true)
                    }
                val finalUri = if (proxy != null && needsProxyHeaders) {
                    Uri.parse(proxy.registerUrl(uri.toString(), headers))
                } else {
                    uri
                }
                Media(libVLC, finalUri).apply {
                    val userAgent = headers.entries
                        .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                        ?.value
                        ?.takeIf { it.isNotBlank() }
                        ?: DEFAULT_USER_AGENT
                    addOption(":http-user-agent=$userAgent")

                    headers.entries
                        .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
                        ?.value
                        ?.takeIf { it.isNotBlank() }
                        ?.let { referer ->
                            addOption(":http-referrer=$referer")
                        }
                }
            }
        }

        // Hardware decoding when enabled, or clean software fallback when HW codec crashes
        media.setHWDecoderEnabled(hwDecoderEnabled, false)
        if (loopForever) {
            media.addOption(":input-repeat=65535")
        }

        return PreparedLibVlcMedia(media = media, assetFd = openedAfd)
    }
}
