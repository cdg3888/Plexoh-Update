package com.cdgapp.plexoh.data.playback

import com.cdgapp.plexoh.domain.model.SponsorSegment
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

@Singleton
class SponsorBlockRepository @Inject constructor(
    baseHttpClient: OkHttpClient
) {
    constructor() : this(OkHttpClient())

    private val httpClient = baseHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun fetchSegments(videoUrl: String): Result<List<SponsorSegment>> =
        withContext(Dispatchers.IO) {
            try {
                val videoId = extractVideoId(videoUrl)
                val categories = JSONArray(
                    listOf("sponsor", "intro", "outro", "selfpromo", "interaction")
                ).toString()
                val url = "https://sponsor.ajay.app/api/skipSegments".toHttpUrl()
                    .newBuilder()
                    .addQueryParameter("videoID", videoId)
                    .addQueryParameter("categories", categories)
                    .build()
                val request = Request.Builder().url(url).get().build()
                val segments = httpClient.newCall(request).execute().use { response ->
                    if (response.code == 404) return@use emptyList()
                    check(response.isSuccessful) {
                        "SponsorBlock respondió HTTP ${response.code}"
                    }
                    val payload = response.body?.string()
                        ?: error("SponsorBlock devolvió una respuesta vacía")
                    parseSegments(payload)
                }
                Result.success(segments)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: InterruptedIOException) {
                Result.success(emptyList())
            } catch (error: Exception) {
                Result.failure(error)
            }
        }

    internal fun parseSegments(payload: String): List<SponsorSegment> {
        val entries = JSONArray(payload)
        return buildList {
            for (index in 0 until entries.length()) {
                val segment = entries.optJSONObject(index)?.optJSONArray("segment") ?: continue
                if (segment.length() < 2) continue
                val startMillis = (segment.optDouble(0, Double.NaN) * 1000).toLong()
                val endMillis = (segment.optDouble(1, Double.NaN) * 1000).toLong()
                if (startMillis >= 0L && endMillis > startMillis) {
                    add(SponsorSegment(startMillis, endMillis))
                }
            }
        }.sortedBy(SponsorSegment::startMillis)
    }

    private fun extractVideoId(videoUrl: String): String {
        val url = videoUrl.toHttpUrl()
        val id = when {
            url.host == "youtu.be" || url.host.endsWith(".youtu.be") -> url.pathSegments.lastOrNull()
            url.queryParameter("v") != null -> url.queryParameter("v")
            else -> {
                val segments = url.pathSegments
                val marker = segments.indexOfFirst { it in setOf("shorts", "embed", "live") }
                segments.getOrNull(marker + 1)
            }
        }
        return id?.takeIf { VIDEO_ID_REGEX.matches(it) }
            ?: error("No se pudo obtener un ID válido de YouTube para SponsorBlock")
    }

    private companion object {
        val VIDEO_ID_REGEX = Regex("[A-Za-z0-9_-]{11}")
    }
}
