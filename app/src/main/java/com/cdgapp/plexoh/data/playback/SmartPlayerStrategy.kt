package com.cdgapp.plexoh.data.playback

import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.VideoPlayerEngine
import java.util.Locale

object SmartPlayerStrategy {
    fun decideEngine(
        item: LibraryItem,
        preference: VideoPlayerEngine,
        media3FallbackItemIds: Set<String> = emptySet()
    ): VideoPlayerEngine {
        if (item.id in media3FallbackItemIds) {
            return VideoPlayerEngine.LIBVLC
        }
        if (preference != VideoPlayerEngine.AUTO) return preference

        val path = item.filePath.trim().lowercase(Locale.US)
        val url = item.sourceUrl.trim().lowercase(Locale.US)
        val target = path.ifBlank { url }

        val isDashManifest = target.contains(".mpd") ||
            item.resolutionOrCodec.equals("DASH", ignoreCase = true)
        if (isDashManifest) {
            return VideoPlayerEngine.LIBVLC
        }

        val isRemoteNetworkStream = target.startsWith("http://") ||
            target.startsWith("https://") ||
            target.startsWith("rtmp://") ||
            target.startsWith("rtsp://") ||
            target.contains(".m3u8")

        // Regla 2: Flujos de red/online (YouTube, streams HTTP/.m3u8) -> Media3 (con caché y headers)
        if (isRemoteNetworkStream) {
            return VideoPlayerEngine.MEDIA3
        }

        // Regla 1: Archivos locales almacenados en el dispositivo -> LibVLC exclusivamente
        return VideoPlayerEngine.LIBVLC
    }
}
