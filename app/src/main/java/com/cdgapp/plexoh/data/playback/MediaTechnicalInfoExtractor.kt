package com.cdgapp.plexoh.data.playback

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.cdgapp.plexoh.domain.model.LibraryItem
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaTechnicalInfo(
    val title: String,
    val fileName: String,
    val filePathOrUri: String,
    val containerFormat: String,
    val fileSizeBytes: Long,
    val fileSizeLabel: String,
    val durationSeconds: Long,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val frameRateFps: Float = 0f,
    val videoCodec: String? = null,
    val videoBitrateBps: Long = 0L,
    val audioCodec: String? = null,
    val audioBitrateBps: Long = 0L,
    val audioSampleRateHz: Int = 0,
    val audioChannelCount: Int = 0,
    val overallBitrateBps: Long = 0L,
    val platform: String = "WEB",
    val sourceUrl: String = "",
    val isRemoteStream: Boolean = false
) {
    val resolutionLabel: String
        get() = if (videoWidth > 0 && videoHeight > 0) {
            val orientation = when {
                videoHeight > videoWidth -> "Vertical"
                videoWidth > videoHeight -> "Horizontal"
                else -> "Cuadrado"
            }
            "${videoWidth} × ${videoHeight} ($orientation)"
        } else {
            "N/D"
        }
}

object MediaTechnicalInfoExtractor {

    suspend fun extract(
        context: Context,
        item: LibraryItem,
        liveVideoWidth: Int = 0,
        liveVideoHeight: Int = 0,
        liveVideoCodec: String? = null,
        liveAudioCodec: String? = null,
        liveFps: Float = 0f,
        liveVideoBitrateBps: Long = 0L,
        liveAudioBitrateBps: Long = 0L,
        liveSampleRateHz: Int = 0,
        liveChannels: Int = 0
    ): MediaTechnicalInfo = withContext(Dispatchers.IO) {
        val rawPath = item.filePath.trim()
        val isRemote = rawPath.startsWith("http://", ignoreCase = true) ||
            rawPath.startsWith("https://", ignoreCase = true) ||
            rawPath.isBlank()
        val isContentUri = rawPath.startsWith("content://", ignoreCase = true)
        val localFile = if (!isRemote && !isContentUri) File(rawPath.removePrefix("file://")) else null

        var resolvedSizeBytes = item.sizeBytes
        var resolvedFileName = localFile?.name ?: item.title
        var resolvedDurationSec = item.durationSeconds
        var width = liveVideoWidth
        var height = liveVideoHeight
        var fps = liveFps
        var videoCodec = liveVideoCodec?.let(::friendlyCodecName)
        var audioCodec = liveAudioCodec?.let(::friendlyCodecName)
        var videoBitrate = liveVideoBitrateBps
        var audioBitrate = liveAudioBitrateBps
        var sampleRate = liveSampleRateHz
        var channels = liveChannels
        var overallBitrate = 0L
        var mimeContainer: String? = null

        if (isContentUri) {
            runCatching {
                val uri = Uri.parse(rawPath)
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { resolvedFileName = it }
                        }
                        if (sizeIdx >= 0) {
                            val sizeVal = cursor.getLong(sizeIdx)
                            if (sizeVal > 0L) resolvedSizeBytes = sizeVal
                        }
                    }
                }
                mimeContainer = context.contentResolver.getType(uri)
            }
        } else if (localFile != null && localFile.exists()) {
            resolvedSizeBytes = localFile.length().takeIf { it > 0L } ?: resolvedSizeBytes
        }

        if (!isRemote) {
            val extractor = MediaExtractor()
            try {
                if (isContentUri) {
                    extractor.setDataSource(context, Uri.parse(rawPath), null)
                } else if (localFile != null && localFile.exists()) {
                    extractor.setDataSource(localFile.absolutePath)
                }

                val trackCount = extractor.trackCount
                for (i in 0 until trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/", ignoreCase = true)) {
                        if (videoCodec.isNullOrBlank()) {
                            videoCodec = friendlyCodecName(mime)
                        }
                        if (width <= 0 && format.containsKey(MediaFormat.KEY_WIDTH)) {
                            width = format.getInteger(MediaFormat.KEY_WIDTH)
                        }
                        if (height <= 0 && format.containsKey(MediaFormat.KEY_HEIGHT)) {
                            height = format.getInteger(MediaFormat.KEY_HEIGHT)
                        }
                        if (fps <= 0f && format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            fps = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                                .getOrElse {
                                    runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0f)
                                }
                        }
                        if (videoBitrate <= 0L && format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            videoBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                        }
                        if (resolvedDurationSec <= 0L && format.containsKey(MediaFormat.KEY_DURATION)) {
                            resolvedDurationSec = format.getLong(MediaFormat.KEY_DURATION) / 1_000_000L
                        }
                    } else if (mime.startsWith("audio/", ignoreCase = true)) {
                        if (audioCodec.isNullOrBlank()) {
                            audioCodec = friendlyCodecName(mime)
                        }
                        if (sampleRate <= 0 && format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (channels <= 0 && format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (audioBitrate <= 0L && format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            audioBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                        }
                        if (resolvedDurationSec <= 0L && format.containsKey(MediaFormat.KEY_DURATION)) {
                            resolvedDurationSec = format.getLong(MediaFormat.KEY_DURATION) / 1_000_000L
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { extractor.release() }
            }

            val retriever = MediaMetadataRetriever()
            try {
                if (isContentUri) {
                    retriever.setDataSource(context, Uri.parse(rawPath))
                } else if (localFile != null && localFile.exists()) {
                    retriever.setDataSource(localFile.absolutePath)
                }
                if (width <= 0) {
                    width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                }
                if (height <= 0) {
                    height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                }
                if (resolvedDurationSec <= 0L) {
                    resolvedDurationSec = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L) / 1000L
                }
                overallBitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
                if (mimeContainer.isNullOrBlank()) {
                    mimeContainer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                }
            } catch (_: Exception) {
            } finally {
                runCatching { retriever.release() }
            }
        }

        if (overallBitrate <= 0L && resolvedDurationSec > 0L && resolvedSizeBytes > 0L) {
            overallBitrate = (resolvedSizeBytes * 8L) / resolvedDurationSec
        }

        val extFromName = resolvedFileName.substringAfterLast('.', "").lowercase(Locale.US)
        val container = when {
            extFromName.isNotBlank() && extFromName.length <= 5 -> extFromName.uppercase(Locale.US)
            !mimeContainer.isNullOrBlank() -> mimeContainer!!.substringAfter('/').uppercase(Locale.US)
            else -> item.resolutionOrCodec.ifBlank { "MEDIA" }
        }

        MediaTechnicalInfo(
            title = item.title,
            fileName = resolvedFileName,
            filePathOrUri = rawPath.ifBlank { item.sourceUrl },
            containerFormat = container,
            fileSizeBytes = resolvedSizeBytes,
            fileSizeLabel = if (resolvedSizeBytes > 0L) formatExactSize(resolvedSizeBytes) else item.sizeLabel,
            durationSeconds = resolvedDurationSec,
            videoWidth = width,
            videoHeight = height,
            frameRateFps = fps,
            videoCodec = videoCodec,
            videoBitrateBps = videoBitrate,
            audioCodec = audioCodec,
            audioBitrateBps = audioBitrate,
            audioSampleRateHz = sampleRate,
            audioChannelCount = channels,
            overallBitrateBps = overallBitrate,
            platform = item.platform,
            sourceUrl = item.sourceUrl,
            isRemoteStream = isRemote
        )
    }

    fun friendlyCodecName(rawCodecOrMime: String): String {
        val lower = rawCodecOrMime.lowercase(Locale.US)
        return when {
            lower.contains("avc") || lower.contains("h264") -> "H.264 / AVC"
            lower.contains("hevc") || lower.contains("h265") -> "H.265 / HEVC"
            lower.contains("vp9") -> "VP9"
            lower.contains("vp8") -> "VP8"
            lower.contains("av01") || lower.contains("av1") -> "AV1"
            lower.contains("mp4a") || lower.contains("aac") -> "AAC"
            lower.contains("opus") -> "Opus"
            lower.contains("vorbis") -> "Vorbis"
            lower.contains("flac") -> "FLAC"
            lower.contains("mpeg") || lower.contains("mp3") -> "MP3 (MPEG Audio)"
            lower.contains("raw") || lower.contains("pcm") -> "PCM / WAV"
            else -> rawCodecOrMime.substringAfter('/').uppercase(Locale.US)
        }
    }

    fun formatBitrate(bps: Long): String {
        if (bps <= 0L) return "N/D"
        val kbps = bps / 1000.0
        return if (kbps >= 1000.0) {
            String.format(Locale.US, "%.2f Mbps", kbps / 1000.0)
        } else {
            String.format(Locale.US, "%.0f kbps", kbps)
        }
    }

    private fun formatExactSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kib = bytes / 1024.0
        if (kib < 1024.0) return String.format(Locale.US, "%.1f KB", kib)
        val mib = kib / 1024.0
        if (mib < 1024.0) return String.format(Locale.US, "%.2f MB", mib)
        return String.format(Locale.US, "%.2f GB", mib / 1024.0)
    }
}
