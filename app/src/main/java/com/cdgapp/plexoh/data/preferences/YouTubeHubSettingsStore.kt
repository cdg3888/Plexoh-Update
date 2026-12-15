package com.cdgapp.plexoh.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

enum class YouTubeHubTab {
    VIDEOS,
    SHORTS
}

enum class YouTubeHubQuality(val label: String, val height: Int?) {
    AUTO("Auto", null),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480)
}

data class FollowedYouTubeChannel(
    val url: String,
    val name: String,
    val avatarUrl: String? = null
)

data class YouTubeHubSettings(
    val initialTab: YouTubeHubTab = YouTubeHubTab.VIDEOS,
    val showLikesInVideos: Boolean = false,
    val showCommentsInVideos: Boolean = false,
    val showShareInVideos: Boolean = false,
    val showLikesInShorts: Boolean = false,
    val showCommentsInShorts: Boolean = false,
    val showShareInShorts: Boolean = false,
    val useSponsorBlock: Boolean = true,
    val blockAdsAndTrackers: Boolean = true,
    val backgroundPlayback: Boolean = false,
    val pictureInPicture: Boolean = false,
    val playerGestures: Boolean = true,
    val showCategoryChips: Boolean = false,
    val directDownload1080p: Boolean = false,
    val playbackQuality: YouTubeHubQuality = YouTubeHubQuality.AUTO,
    val downloadQuality: YouTubeHubQuality = YouTubeHubQuality.AUTO,
    val autoPlayNextVideo: Boolean = true,
    val autoAdvanceShorts: Boolean = false,
    val subtitlesEnabled: Boolean = false,
    val preferredAudioLanguage: String = "",
    val preferredSubtitleLanguage: String = "",
    val followedChannels: List<FollowedYouTubeChannel> = emptyList(),
    val startupCategory: String = "#trending",
    val customSuggestions: List<String> = emptyList()
)

private val Context.youTubeHubDataStore by preferencesDataStore(name = "youtube_hub_settings")

@Singleton
class YouTubeHubSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val dataStore = context.youTubeHubDataStore

    val settings: Flow<YouTubeHubSettings> = dataStore.data.map { prefs ->
        YouTubeHubSettings(
            initialTab = enumValue(prefs[INITIAL_TAB], YouTubeHubTab.VIDEOS),
            showLikesInVideos = prefs[SHOW_LIKES_VIDEOS] ?: false,
            showCommentsInVideos = prefs[SHOW_COMMENTS_VIDEOS] ?: false,
            showShareInVideos = prefs[SHOW_SHARE_VIDEOS] ?: false,
            showLikesInShorts = prefs[SHOW_LIKES_SHORTS] ?: false,
            showCommentsInShorts = prefs[SHOW_COMMENTS_SHORTS] ?: false,
            showShareInShorts = prefs[SHOW_SHARE_SHORTS] ?: false,
            useSponsorBlock = prefs[SPONSOR_BLOCK] ?: true,
            blockAdsAndTrackers = prefs[BLOCK_ADS_TRACKERS] ?: true,
            backgroundPlayback = prefs[BACKGROUND_PLAYBACK] ?: false,
            pictureInPicture = prefs[PICTURE_IN_PICTURE] ?: false,
            playerGestures = prefs[PLAYER_GESTURES] ?: true,
            showCategoryChips = prefs[SHOW_CATEGORY_CHIPS] ?: false,
            directDownload1080p = prefs[DIRECT_DOWNLOAD_1080P] ?: false,
            playbackQuality = enumValue(prefs[PLAYBACK_QUALITY], YouTubeHubQuality.AUTO),
            downloadQuality = enumValue(prefs[DOWNLOAD_QUALITY], YouTubeHubQuality.AUTO),
            autoPlayNextVideo = prefs[AUTO_PLAY_NEXT_VIDEO] ?: true,
            autoAdvanceShorts = prefs[AUTO_ADVANCE_SHORTS] ?: false,
            subtitlesEnabled = prefs[SUBTITLES_ENABLED] ?: false,
            preferredAudioLanguage = prefs[PREFERRED_AUDIO_LANGUAGE] ?: "",
            preferredSubtitleLanguage = prefs[PREFERRED_SUBTITLE_LANGUAGE] ?: "",
            followedChannels = decodeChannels(prefs[FOLLOWED_CHANNELS_JSON]),
            startupCategory = prefs[STARTUP_CATEGORY]?.takeIf { it.isNotBlank() } ?: "#trending",
            customSuggestions = decodeStringList(prefs[CUSTOM_SUGGESTIONS_JSON])
        )
    }

    suspend fun setInitialTab(tab: YouTubeHubTab) = setString(INITIAL_TAB, tab.name)
    suspend fun setShowLikesInVideos(enabled: Boolean) = setBoolean(SHOW_LIKES_VIDEOS, enabled)
    suspend fun setShowCommentsInVideos(enabled: Boolean) = setBoolean(SHOW_COMMENTS_VIDEOS, enabled)
    suspend fun setShowShareInVideos(enabled: Boolean) = setBoolean(SHOW_SHARE_VIDEOS, enabled)
    suspend fun setShowLikesInShorts(enabled: Boolean) = setBoolean(SHOW_LIKES_SHORTS, enabled)
    suspend fun setShowCommentsInShorts(enabled: Boolean) = setBoolean(SHOW_COMMENTS_SHORTS, enabled)
    suspend fun setShowShareInShorts(enabled: Boolean) = setBoolean(SHOW_SHARE_SHORTS, enabled)
    suspend fun setUseSponsorBlock(enabled: Boolean) = setBoolean(SPONSOR_BLOCK, enabled)
    suspend fun setBlockAdsAndTrackers(enabled: Boolean) = setBoolean(BLOCK_ADS_TRACKERS, enabled)
    suspend fun setBackgroundPlayback(enabled: Boolean) = setBoolean(BACKGROUND_PLAYBACK, enabled)
    suspend fun setPictureInPicture(enabled: Boolean) = setBoolean(PICTURE_IN_PICTURE, enabled)
    suspend fun setPlayerGestures(enabled: Boolean) = setBoolean(PLAYER_GESTURES, enabled)
    suspend fun setShowCategoryChips(enabled: Boolean) = setBoolean(SHOW_CATEGORY_CHIPS, enabled)
    suspend fun setDirectDownload1080p(enabled: Boolean) = setBoolean(DIRECT_DOWNLOAD_1080P, enabled)
    suspend fun setPlaybackQuality(quality: YouTubeHubQuality) =
        setString(PLAYBACK_QUALITY, quality.name)
    suspend fun setDownloadQuality(quality: YouTubeHubQuality) =
        setString(DOWNLOAD_QUALITY, quality.name)
    suspend fun setAutoPlayNextVideo(enabled: Boolean) = setBoolean(AUTO_PLAY_NEXT_VIDEO, enabled)
    suspend fun setAutoAdvanceShorts(enabled: Boolean) = setBoolean(AUTO_ADVANCE_SHORTS, enabled)
    suspend fun setSubtitlesEnabled(enabled: Boolean) = setBoolean(SUBTITLES_ENABLED, enabled)
    suspend fun setPreferredAudioLanguage(languageTag: String) =
        setString(PREFERRED_AUDIO_LANGUAGE, languageTag.trim())
    suspend fun setPreferredSubtitleLanguage(languageTag: String) =
        setString(PREFERRED_SUBTITLE_LANGUAGE, languageTag.trim())

    suspend fun setStartupCategory(categoryQuery: String) =
        setString(STARTUP_CATEGORY, categoryQuery.trim().ifBlank { "#trending" })

    suspend fun addCustomSuggestion(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        dataStore.edit { prefs ->
            val current = decodeStringList(prefs[CUSTOM_SUGGESTIONS_JSON])
                .filterNot { it.equals(clean, ignoreCase = true) }
            val updated = (listOf(clean) + current).take(20)
            prefs[CUSTOM_SUGGESTIONS_JSON] = encodeStringList(updated)
        }
    }

    suspend fun removeCustomSuggestion(query: String) {
        val clean = query.trim()
        dataStore.edit { prefs ->
            val updated = decodeStringList(prefs[CUSTOM_SUGGESTIONS_JSON])
                .filterNot { it.equals(clean, ignoreCase = true) }
            prefs[CUSTOM_SUGGESTIONS_JSON] = encodeStringList(updated)
            if (prefs[STARTUP_CATEGORY]?.equals(clean, ignoreCase = true) == true) {
                prefs[STARTUP_CATEGORY] = "#trending"
            }
        }
    }

    suspend fun toggleFollowedChannel(channel: FollowedYouTubeChannel): Boolean {
        var isFollowingNow = false
        dataStore.edit { prefs ->
            val current = decodeChannels(prefs[FOLLOWED_CHANNELS_JSON]).toMutableList()
            val index = current.indexOfFirst { it.url.equals(channel.url, ignoreCase = true) }
            if (index >= 0) {
                current.removeAt(index)
                isFollowingNow = false
            } else {
                current.add(0, channel)
                isFollowingNow = true
            }
            prefs[FOLLOWED_CHANNELS_JSON] = encodeChannels(current.take(40))
        }
        return isFollowingNow
    }

    private suspend fun setBoolean(key: Preferences.Key<Boolean>, value: Boolean) {
        dataStore.edit { it[key] = value }
    }

    private suspend fun setString(key: Preferences.Key<String>, value: String) {
        dataStore.edit { it[key] = value }
    }

    private fun decodeChannels(raw: String?): List<FollowedYouTubeChannel> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val url = obj.optString("url").trim()
                    val name = obj.optString("name").trim()
                    if (url.isNotBlank() && name.isNotBlank()) {
                        add(
                            FollowedYouTubeChannel(
                                url = url,
                                name = name,
                                avatarUrl = obj.optString("avatarUrl").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeChannels(channels: List<FollowedYouTubeChannel>): String {
        val array = JSONArray()
        channels.forEach { ch ->
            array.put(
                JSONObject().apply {
                    put("url", ch.url)
                    put("name", ch.name)
                    ch.avatarUrl?.let { put("avatarUrl", it) }
                }
            )
        }
        return array.toString()
    }

    private fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val value = array.optString(i).trim()
                    if (value.isNotBlank()) add(value)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeStringList(values: List<String>): String {
        val array = JSONArray()
        values.forEach(array::put)
        return array.toString()
    }

    private inline fun <reified T : Enum<T>> enumValue(raw: String?, fallback: T): T =
        raw?.let { value -> enumValues<T>().firstOrNull { it.name == value } } ?: fallback

    private companion object {
        val INITIAL_TAB = stringPreferencesKey("initial_tab")
        val SHOW_LIKES_VIDEOS = booleanPreferencesKey("show_likes_videos")
        val SHOW_COMMENTS_VIDEOS = booleanPreferencesKey("show_comments_videos")
        val SHOW_SHARE_VIDEOS = booleanPreferencesKey("show_share_videos")
        val SHOW_LIKES_SHORTS = booleanPreferencesKey("show_likes_shorts")
        val SHOW_COMMENTS_SHORTS = booleanPreferencesKey("show_comments_shorts")
        val SHOW_SHARE_SHORTS = booleanPreferencesKey("show_share_shorts")
        val SPONSOR_BLOCK = booleanPreferencesKey("sponsor_block")
        val BLOCK_ADS_TRACKERS = booleanPreferencesKey("block_ads_trackers")
        val BACKGROUND_PLAYBACK = booleanPreferencesKey("background_playback")
        val PICTURE_IN_PICTURE = booleanPreferencesKey("picture_in_picture")
        val PLAYER_GESTURES = booleanPreferencesKey("player_gestures")
        val SHOW_CATEGORY_CHIPS = booleanPreferencesKey("show_category_chips")
        val DIRECT_DOWNLOAD_1080P = booleanPreferencesKey("direct_download_1080p")
        val PLAYBACK_QUALITY = stringPreferencesKey("playback_quality")
        val DOWNLOAD_QUALITY = stringPreferencesKey("download_quality")
        val AUTO_PLAY_NEXT_VIDEO = booleanPreferencesKey("auto_play_next_video")
        val AUTO_ADVANCE_SHORTS = booleanPreferencesKey("auto_advance_shorts")
        val SUBTITLES_ENABLED = booleanPreferencesKey("subtitles_enabled")
        val PREFERRED_AUDIO_LANGUAGE = stringPreferencesKey("preferred_audio_language")
        val PREFERRED_SUBTITLE_LANGUAGE = stringPreferencesKey("preferred_subtitle_language")
        val FOLLOWED_CHANNELS_JSON = stringPreferencesKey("followed_channels_json")
        val STARTUP_CATEGORY = stringPreferencesKey("startup_category")
        val CUSTOM_SUGGESTIONS_JSON = stringPreferencesKey("custom_suggestions_json")
    }
}
