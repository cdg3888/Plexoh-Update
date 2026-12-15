package com.cdgapp.plexoh.data.playback

import com.cdgapp.plexoh.domain.model.MediaMetadata
import java.util.Locale

enum class PlexohRepeatMode(val label: String) {
    OFF("Desactivado"),
    ALL("Repetir todo"),
    ONE("Repetir una")
}

enum class MusicPlaybackSourceKind(val label: String) {
    ONLINE_STREAM("Music Hub"),
    LOCAL_LIBRARY("Biblioteca"),
    YOUTUBE_HUB_AUDIO("Solo audio")
}

data class MusicPlaybackState(
    val isPlaying: Boolean = false,
    val queue: List<MediaMetadata> = emptyList(),
    val currentIndex: Int = -1,
    val positionMillis: Long = 0L,
    val bufferedPositionMillis: Long = 0L,
    val durationMillis: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: PlexohRepeatMode = PlexohRepeatMode.OFF,
    val sleepTimerRemainingSeconds: Long? = null,
    val playbackSpeed: Float = 1.0f,
    val errorMessage: String? = null,
    val sourceKind: MusicPlaybackSourceKind = MusicPlaybackSourceKind.ONLINE_STREAM,
    val audioCodec: String? = null,
    val sampleRateHz: Int = 0,
    val channels: Int = 0,
    val bitrateBps: Long = 0L,
    val isLossless: Boolean = false
) {
    val currentTrack: MediaMetadata?
        get() = queue.getOrNull(currentIndex)

    val technicalSummaryLabel: String?
        get() {
            val parts = buildList {
                audioCodec?.takeIf { it.isNotBlank() }?.let(::add)
                if (sampleRateHz > 0) {
                    val khz = sampleRateHz / 1000.0
                    val formatted = if (sampleRateHz % 1000 == 0) {
                        "${sampleRateHz / 1000} kHz"
                    } else {
                        String.format(Locale.US, "%.1f kHz", khz)
                    }
                    add(formatted)
                }
                if (bitrateBps > 0L && !isLossless) {
                    add(MediaTechnicalInfoExtractor.formatBitrate(bitrateBps))
                }
                if (isLossless) {
                    add("Lossless")
                }
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }
}
