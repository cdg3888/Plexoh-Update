package com.cdgapp.plexoh.data.backup

import android.content.Context
import android.net.Uri
import com.cdgapp.plexoh.data.local.CapturedLinkDao
import com.cdgapp.plexoh.data.local.CapturedLinkEntity
import com.cdgapp.plexoh.data.local.FavoriteSiteDao
import com.cdgapp.plexoh.data.local.FavoriteSiteEntity
import com.cdgapp.plexoh.data.local.ShieldAllowlistDao
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class PlexohBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PlexohPreferences,
    private val watchLaterDao: WatchLaterDao,
    private val favoriteSiteDao: FavoriteSiteDao,
    private val capturedLinkDao: CapturedLinkDao,
    private val shieldAllowlistDao: ShieldAllowlistDao,
    private val shieldFilterProvider: ShieldFilterProvider
) {
    suspend fun exportBackupJson(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val favorites = favoriteSiteDao.getAllFavoritesSnapshot()
            val watchLater = watchLaterDao.getAllSnapshot()
            val captured = capturedLinkDao.getAllSnapshot()
            val allowlist = shieldAllowlistDao.getAllHostsSnapshot()
            val searchHistory = preferences.getMusicSearchHistory()
            val shieldBackup = shieldFilterProvider.exportShieldBackupJson()
            val siteOverridesCount = shieldBackup.optJSONObject("siteOverrides")?.length() ?: 0

            val root = JSONObject().apply {
                put("version", 2)
                put("exportedAtMillis", System.currentTimeMillis())
                put("settings", preferences.exportSettingsJson())
                put("musicSearchHistory", JSONArray(searchHistory))
                put("shieldAllowlist", JSONArray(allowlist))
                put("shield", shieldBackup)
                put(
                    "favorites",
                    JSONArray().apply {
                        favorites.forEach { fav ->
                            put(
                                JSONObject().apply {
                                    put("id", fav.id)
                                    put("title", fav.title)
                                    put("url", fav.url)
                                    put("showOnHome", fav.showOnHome)
                                    put("createdAtMillis", fav.createdAtMillis)
                                }
                            )
                        }
                    }
                )
                put(
                    "watchLater",
                    JSONArray().apply {
                        watchLater.forEach { wl ->
                            put(
                                JSONObject().apply {
                                    put("id", wl.id)
                                    put("title", wl.title)
                                    put("streamUrl", wl.streamUrl)
                                    put("pageUrl", wl.pageUrl)
                                    put("headersJson", wl.headersJson)
                                    put("protocol", wl.protocol)
                                    put("resolution", wl.resolution)
                                    put("playlistName", wl.playlistName)
                                    put("addedAtMillis", wl.addedAtMillis)
                                    put("platform", wl.platform)
                                    put("durationSeconds", wl.durationSeconds)
                                }
                            )
                        }
                    }
                )
                put(
                    "capturedLinks",
                    JSONArray().apply {
                        captured.forEach { link ->
                            put(
                                JSONObject().apply {
                                    put("id", link.id)
                                    put("rawUrl", link.rawUrl)
                                    put("normalizedUrl", link.normalizedUrl)
                                    put("platform", link.platform)
                                    put("titleHint", link.titleHint)
                                    put("source", link.source)
                                    put("status", link.status)
                                    put("capturedAtMillis", link.capturedAtMillis)
                                    put("canonicalMediaKey", link.canonicalMediaKey)
                                }
                            )
                        }
                    }
                )
            }

            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(root.toString(2).toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: error("No se pudo abrir el archivo de respaldo para escritura")

            "Respaldo exportado (${favorites.size} favoritos, ${watchLater.size} Ver Después, ${captured.size} enlaces, $siteOverridesCount reglas por sitio)"
        }
    }

    suspend fun importBackupJson(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                it.readText()
            } ?: error("No se pudo leer el archivo de respaldo")
            val root = JSONObject(raw)

            root.optJSONObject("settings")?.let(preferences::importSettingsJson)

            root.optJSONArray("musicSearchHistory")?.let { arr ->
                val list = List(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }
                preferences.replaceMusicSearchHistory(list)
            }

            var importedCount = 0

            root.optJSONObject("shield")?.let { shieldObj ->
                importedCount += shieldFilterProvider.importShieldBackupJson(shieldObj)
            }

            root.optJSONArray("shieldAllowlist")?.let { arr ->
                val items = List(arr.length()) { idx -> arr.optString(idx).trim().lowercase() }
                    .filter { it.isNotBlank() }
                items.forEach { host -> shieldFilterProvider.addToAllowlist(host) }
                importedCount += items.size
            }

            root.optJSONArray("favorites")?.let { arr ->
                val favs = (0 until arr.length()).mapNotNull { idx ->
                    val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                    val url = obj.optString("url").trim()
                    if (url.isBlank()) return@mapNotNull null
                    FavoriteSiteEntity(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        title = obj.optString("title").ifBlank { url },
                        url = url,
                        showOnHome = obj.optBoolean("showOnHome", true),
                        createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
                    )
                }
                if (favs.isNotEmpty()) {
                    favoriteSiteDao.upsertAll(favs)
                    importedCount += favs.size
                }
            }

            root.optJSONArray("watchLater")?.let { arr ->
                val items = (0 until arr.length()).mapNotNull { idx ->
                    val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                    val streamUrl = obj.optString("streamUrl").trim()
                    if (streamUrl.isBlank()) return@mapNotNull null
                    WatchLaterEntity(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        title = obj.optString("title").ifBlank { "Multimedia" },
                        streamUrl = streamUrl,
                        pageUrl = obj.optString("pageUrl"),
                        headersJson = obj.optString("headersJson").takeIf { it.isNotBlank() && it != "null" },
                        protocol = obj.optString("protocol", "MP4"),
                        resolution = obj.optString("resolution").takeIf { it.isNotBlank() && it != "null" },
                        playlistName = obj.optString("playlistName", "Ver Después"),
                        addedAtMillis = obj.optLong("addedAtMillis", System.currentTimeMillis()),
                        platform = obj.optString("platform", "WEB"),
                        durationSeconds = obj.optLong("durationSeconds", 0L)
                    )
                }
                if (items.isNotEmpty()) {
                    watchLaterDao.upsertAll(items)
                    importedCount += items.size
                }
            }

            root.optJSONArray("capturedLinks")?.let { arr ->
                val links = (0 until arr.length()).mapNotNull { idx ->
                    val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                    val normalizedUrl = obj.optString("normalizedUrl").trim()
                    if (normalizedUrl.isBlank()) return@mapNotNull null
                    CapturedLinkEntity(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        rawUrl = obj.optString("rawUrl").ifBlank { normalizedUrl },
                        normalizedUrl = normalizedUrl,
                        platform = obj.optString("platform", "WEB"),
                        titleHint = obj.optString("titleHint").takeIf { it.isNotBlank() && it != "null" },
                        source = obj.optString("source", "CLIPBOARD"),
                        status = obj.optString("status", "PENDING"),
                        capturedAtMillis = obj.optLong("capturedAtMillis", System.currentTimeMillis()),
                        canonicalMediaKey = obj.optString("canonicalMediaKey")
                            .takeIf { it.isNotBlank() && it != "null" }
                            ?: SocialUrlNormalizer.extractCanonicalMediaKey(normalizedUrl)
                    )
                }
                if (links.isNotEmpty()) {
                    capturedLinkDao.upsertAll(links)
                    importedCount += links.size
                }
            }

            "Respaldo restaurado ($importedCount elementos importados)"
        }
    }
}
