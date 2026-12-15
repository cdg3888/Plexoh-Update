package com.cdgapp.plexoh.data.worker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream

object VideoThumbnailExtractor {

    private const val TAG = "VideoThumbnailExtractor"
    private const val GRID_STEPS = 16
    private const val BLACK_MEAN_LUMA_THRESHOLD = 18.0
    private const val BLACK_VARIANCE_THRESHOLD = 180.0
    private const val DARK_PIXEL_LUMA_THRESHOLD = 24.0
    private const val DARK_RATIO_THRESHOLD = 0.94

    fun isFrameMostlyBlack(bitmap: Bitmap): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return true

        val startX = (width * 0.05f).toInt().coerceIn(0, width - 1)
        val endX = (width * 0.95f).toInt().coerceIn(startX, width - 1)
        val startY = (height * 0.05f).toInt().coerceIn(0, height - 1)
        val endY = (height * 0.95f).toInt().coerceIn(startY, height - 1)

        val spanX = (endX - startX).coerceAtLeast(1)
        val spanY = (endY - startY).coerceAtLeast(1)

        var count = 0
        var sum = 0.0
        var sumSq = 0.0
        var darkCount = 0

        for (gx in 0 until GRID_STEPS) {
            val x = (startX + (spanX * gx) / (GRID_STEPS - 1).coerceAtLeast(1)).coerceIn(0, width - 1)
            for (gy in 0 until GRID_STEPS) {
                val y = (startY + (spanY * gy) / (GRID_STEPS - 1).coerceAtLeast(1)).coerceIn(0, height - 1)
                val pixel = bitmap.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                sum += luma
                sumSq += luma * luma
                if (luma < DARK_PIXEL_LUMA_THRESHOLD) {
                    darkCount++
                }
                count++
            }
        }

        if (count == 0) return true
        val mean = sum / count
        val variance = (sumSq / count) - (mean * mean)
        val darkRatio = darkCount.toDouble() / count
        return (mean < BLACK_MEAN_LUMA_THRESHOLD && variance < BLACK_VARIANCE_THRESHOLD) ||
            (darkRatio >= DARK_RATIO_THRESHOLD && mean < 22.0)
    }

    fun isImageFileMostlyBlack(rawPath: String?): Boolean {
        val clean = rawPath?.trim()?.removePrefix("file://").orEmpty()
        if (clean.isBlank()) return true
        val file = File(clean)
        if (!file.isFile || file.length() <= 0L) return true
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bitmap = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
            ?: return true
        return try {
            isFrameMostlyBlack(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun extractBestThumbnailFromVideo(
        context: Context,
        videoPathOrUri: String,
        thumbsDir: File,
        outputBaseName: String,
        versionSuffix: String = ""
    ): Pair<Long, String?> {
        val retriever = MediaMetadataRetriever()
        var durationSeconds = 0L
        var thumbPath: String? = null
        var bestFallbackBitmap: Bitmap? = null
        var bestFallbackLuma = -1.0

        try {
            if (videoPathOrUri.startsWith("content://", ignoreCase = true)) {
                retriever.setDataSource(context, Uri.parse(videoPathOrUri))
            } else {
                retriever.setDataSource(videoPathOrUri.removePrefix("file://"))
            }

            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            durationSeconds = durationMs / 1000L

            val candidateTimesUs = buildCandidateTimestampsUs(durationMs)
            var chosenBitmap: Bitmap? = null

            for (timeUs in candidateTimesUs) {
                val frame = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                }.getOrNull() ?: continue

                if (!isFrameMostlyBlack(frame)) {
                    chosenBitmap = frame
                    break
                } else {
                    val luma = estimateMeanLuma(frame)
                    if (bestFallbackBitmap == null || luma > bestFallbackLuma) {
                        bestFallbackBitmap?.recycle()
                        bestFallbackBitmap = frame
                        bestFallbackLuma = luma
                    } else {
                        frame.recycle()
                    }
                }
            }

            val finalBitmap = chosenBitmap ?: bestFallbackBitmap
            if (finalBitmap != null) {
                try {
                    if (!thumbsDir.isDirectory) {
                        thumbsDir.mkdirs()
                    }
                    val safeName = outputBaseName.replace(Regex("""[\\/:*?"<>|]"""), "_")
                    val thumbFile = File(thumbsDir, "thumb_${safeName}${versionSuffix}.jpg")
                    FileOutputStream(thumbFile).use { out ->
                        finalBitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    }
                    thumbPath = thumbFile.absolutePath
                } finally {
                    if (finalBitmap !== bestFallbackBitmap) {
                        finalBitmap.recycle()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudieron extraer metadatos de miniatura para $videoPathOrUri", e)
        } finally {
            bestFallbackBitmap?.let { if (!it.isRecycled) it.recycle() }
            runCatching { retriever.release() }
        }

        return durationSeconds to thumbPath
    }

    private fun buildCandidateTimestampsUs(durationMs: Long): List<Long> {
        val raw = if (durationMs > 3_000L) {
            val maxSeekMs = (durationMs - 250L).coerceAtLeast(500L)
            listOf(
                ((durationMs * 0.15).toLong()).coerceIn(500L, maxSeekMs) * 1_000L,
                ((durationMs * 0.25).toLong()).coerceIn(500L, maxSeekMs) * 1_000L,
                ((durationMs * 0.40).toLong()).coerceIn(500L, maxSeekMs) * 1_000L,
                1_000L.coerceAtMost(maxSeekMs) * 1_000L,
                3_000L.coerceAtMost(maxSeekMs) * 1_000L
            )
        } else if (durationMs > 0L) {
            listOf(
                (durationMs / 2L).coerceAtLeast(250L) * 1_000L,
                1_000_000L.coerceAtMost(durationMs * 1_000L),
                0L
            )
        } else {
            listOf(1_000_000L, 3_000_000L, 0L)
        }
        return raw.distinct()
    }

    private fun estimateMeanLuma(bitmap: Bitmap): Double {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return 0.0
        var sum = 0.0
        var count = 0
        for (gx in 0 until 8) {
            val x = ((width - 1) * gx) / 7
            for (gy in 0 until 8) {
                val y = ((height - 1) * gy) / 7
                val pixel = bitmap.getPixel(x, y)
                sum += 0.299 * Color.red(pixel) + 0.587 * Color.green(pixel) + 0.114 * Color.blue(pixel)
                count++
            }
        }
        return if (count > 0) sum / count else 0.0
    }
}
