package com.cdgapp.plexoh.ui.state

import androidx.compose.runtime.staticCompositionLocalOf
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.preferences.PlexohSettingsState
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.WatchLaterItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PendingYouTubeHubLaunch(
    val items: List<WatchLaterItem>,
    val startIndex: Int = 0,
    val requestId: Long = System.nanoTime()
)

data class PendingScreencastRequest(
    val streamUrl: String,
    val title: String,
    val mimeType: String,
    val headers: Map<String, String> = emptyMap()
)

data class ActiveVideoRequest(
    val item: LibraryItem,
    val headers: Map<String, String> = emptyMap(),
    val playlist: List<LibraryItem> = emptyList(),
    val allowExternalShare: Boolean = true,
    val onDismiss: () -> Unit,
    val onError: (String) -> Unit,
    val onCastClick: ((LibraryItem) -> Unit)? = null
)

@Singleton
class PlexohActivityCoordinator @Inject constructor(
    private val preferences: PlexohPreferences
) {

    val appSettings: StateFlow<PlexohSettingsState> = preferences.state

    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    private val _canEnterPipOnLeave = MutableStateFlow(false)
    val canEnterPipOnLeave: StateFlow<Boolean> = _canEnterPipOnLeave.asStateFlow()

    private val _pendingRoute = MutableStateFlow<String?>(null)
    val pendingRoute: StateFlow<String?> = _pendingRoute.asStateFlow()

    private val _pipEnterRequestCounter = MutableStateFlow(0)
    val pipEnterRequestCounter: StateFlow<Int> = _pipEnterRequestCounter.asStateFlow()

    private val _activeVideoRequest = MutableStateFlow<ActiveVideoRequest?>(null)
    val activeVideoRequest: StateFlow<ActiveVideoRequest?> = _activeVideoRequest.asStateFlow()

    private val _pendingScreencastRequest = MutableStateFlow<PendingScreencastRequest?>(null)
    val pendingScreencastRequest: StateFlow<PendingScreencastRequest?> =
        _pendingScreencastRequest.asStateFlow()

    private val _biometricUnlocked = MutableStateFlow(false)
    val biometricUnlocked: StateFlow<Boolean> = _biometricUnlocked.asStateFlow()

    private val _pipAspectRatio = MutableStateFlow(16 to 9)
    val pipAspectRatio: StateFlow<Pair<Int, Int>> = _pipAspectRatio.asStateFlow()

    private val _libVlcFallbackItemIds = MutableStateFlow<Set<String>>(emptySet())
    val libVlcFallbackItemIds: StateFlow<Set<String>> = _libVlcFallbackItemIds.asStateFlow()

    private val _pendingYouTubeHubLaunch = MutableStateFlow<PendingYouTubeHubLaunch?>(null)
    val pendingYouTubeHubLaunch: StateFlow<PendingYouTubeHubLaunch?> = _pendingYouTubeHubLaunch.asStateFlow()

    private val _openFullMusicPlayerCounter = MutableStateFlow(0)
    val openFullMusicPlayerCounter: StateFlow<Int> = _openFullMusicPlayerCounter.asStateFlow()

    @Volatile
    private var lastBackgroundedAtMillis: Long = 0L

    fun setInPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
    }

    fun setCanEnterPipOnLeave(canEnter: Boolean) {
        _canEnterPipOnLeave.value = canEnter
    }

    fun setPipAspectRatio(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            _pipAspectRatio.value = width to height
        }
    }

    fun requestEnterPip() {
        _pipEnterRequestCounter.value += 1
    }

    fun requestNavigateToRoute(route: String) {
        _pendingRoute.value = route
    }

    fun consumePendingRoute() {
        _pendingRoute.value = null
    }

    fun requestOpenYouTubeHub(items: List<WatchLaterItem>, startIndex: Int = 0) {
        if (items.isNotEmpty()) {
            _pendingYouTubeHubLaunch.value = PendingYouTubeHubLaunch(
                items = items,
                startIndex = startIndex.coerceIn(0, items.lastIndex)
            )
        }
    }

    fun consumePendingYouTubeHubLaunch() {
        _pendingYouTubeHubLaunch.value = null
    }

    fun requestOpenFullMusicPlayer() {
        _openFullMusicPlayerCounter.value += 1
    }

    fun setBiometricUnlocked(unlocked: Boolean) {
        _biometricUnlocked.value = unlocked
        if (unlocked) {
            lastBackgroundedAtMillis = 0L
        }
    }

    fun onAppBackgrounded() {
        lastBackgroundedAtMillis = System.currentTimeMillis()
    }

    fun onAppForegrounded(graceMillis: Long = 15_000L) {
        val bgAt = lastBackgroundedAtMillis
        if (bgAt > 0L && System.currentTimeMillis() - bgAt >= graceMillis) {
            _biometricUnlocked.value = false
        }
        lastBackgroundedAtMillis = 0L
    }

    fun showVideoPlayer(request: ActiveVideoRequest) {
        _activeVideoRequest.value = request
        _pipAspectRatio.value = 16 to 9
        _canEnterPipOnLeave.value = request.item.category != MediaCategory.AUDIO &&
            preferences.state.value.enableGlobalPictureInPicture
    }

    fun hideVideoPlayer() {
        _activeVideoRequest.value = null
        _canEnterPipOnLeave.value = false
    }

    fun requestScreencast(
        streamUrl: String,
        title: String,
        mimeType: String,
        headers: Map<String, String> = emptyMap()
    ) {
        _pendingScreencastRequest.value = PendingScreencastRequest(
            streamUrl = streamUrl,
            title = title,
            mimeType = mimeType,
            headers = headers
        )
    }

    fun dismissScreencastPicker() {
        _pendingScreencastRequest.value = null
    }

    fun markMedia3CodecFallback(itemId: String) {
        if (itemId.isNotBlank()) {
            val next = _libVlcFallbackItemIds.value + itemId
            _libVlcFallbackItemIds.value = if (next.size > 100) {
                next.drop(next.size - 100).toSet()
            } else {
                next
            }
        }
    }
}

val LocalActivityCoordinator = staticCompositionLocalOf<PlexohActivityCoordinator?> { null }
