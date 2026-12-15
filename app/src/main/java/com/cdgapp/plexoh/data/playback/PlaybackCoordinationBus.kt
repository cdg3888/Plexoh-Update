package com.cdgapp.plexoh.data.playback

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackCoordinationBus @Inject constructor() {
    @Volatile
    private var musicPauser: (() -> Unit)? = null

    @Volatile
    private var youtubePauser: (() -> Unit)? = null

    @Volatile
    private var musicNextHandler: (() -> Unit)? = null

    @Volatile
    private var musicPreviousHandler: (() -> Unit)? = null

    @Volatile
    private var musicCloseHandler: (() -> Unit)? = null

    @Volatile
    private var youtubeTransportToken: Any? = null

    @Volatile
    private var youtubeNextHandler: (() -> Boolean)? = null

    @Volatile
    private var youtubePreviousHandler: (() -> Boolean)? = null

    @Volatile
    private var youtubeCloseHandler: (() -> Unit)? = null

    fun registerMusicPauser(action: () -> Unit) {
        musicPauser = action
    }

    fun registerYouTubePauser(action: () -> Unit) {
        youtubePauser = action
    }

    fun registerMusicTransport(
        onNext: () -> Unit,
        onPrevious: () -> Unit,
        onClose: () -> Unit
    ) {
        musicNextHandler = onNext
        musicPreviousHandler = onPrevious
        musicCloseHandler = onClose
    }

    fun dispatchMusicNext() {
        musicNextHandler?.invoke()
    }

    fun dispatchMusicPrevious() {
        musicPreviousHandler?.invoke()
    }

    fun dispatchMusicClose() {
        musicCloseHandler?.invoke()
    }

    fun registerYouTubeTransport(
        ownerToken: Any,
        onNext: () -> Boolean,
        onPrevious: () -> Boolean,
        onClose: () -> Unit
    ) {
        youtubeTransportToken = ownerToken
        youtubeNextHandler = onNext
        youtubePreviousHandler = onPrevious
        youtubeCloseHandler = onClose
    }

    fun unregisterYouTubeTransport(ownerToken: Any) {
        if (youtubeTransportToken === ownerToken) {
            youtubeTransportToken = null
            youtubeNextHandler = null
            youtubePreviousHandler = null
            youtubeCloseHandler = null
        }
    }

    fun dispatchYouTubeNext(): Boolean = youtubeNextHandler?.invoke() ?: false

    fun dispatchYouTubePrevious(): Boolean = youtubePreviousHandler?.invoke() ?: false

    fun dispatchYouTubeClose(): Boolean {
        val handler = youtubeCloseHandler ?: return false
        handler.invoke()
        return true
    }

    fun onYouTubePlaybackStarted() {
        musicPauser?.invoke()
    }

    fun onMusicPlaybackStarted() {
        youtubePauser?.invoke()
    }

    fun onScreencastStarted() {
        musicPauser?.invoke()
        youtubePauser?.invoke()
    }
}

