package com.cdgapp.plexoh.data.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.cdgapp.plexoh.MainActivity
import com.cdgapp.plexoh.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

@AndroidEntryPoint
@OptIn(UnstableApi::class)
class YouTubeHubPlaybackService : MediaSessionService() {

    @Inject
    lateinit var playbackManager: YouTubeHubPlaybackManager

    @Inject
    lateinit var coordinationBus: PlaybackCoordinationBus

    @Inject
    lateinit var okHttpClient: OkHttpClient

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null
    private var artworkJob: Job? = null

    @Volatile
    private var cachedArtworkUrl: String? = null

    @Volatile
    private var cachedArtworkBitmap: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        ensurePlaybackChannel()

        val sessionPlayer = object : ForwardingPlayer(playbackManager.player) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands()
                    .buildUpon()
                    .addAll(
                        COMMAND_SEEK_TO_NEXT,
                        COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        COMMAND_SEEK_TO_PREVIOUS,
                        COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
                    )
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    COMMAND_SEEK_TO_NEXT,
                    COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    COMMAND_SEEK_TO_PREVIOUS,
                    COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = playbackManager.hasNextInQueue()

            override fun hasPreviousMediaItem(): Boolean = playbackManager.hasPreviousInQueue()

            override fun seekToNext() {
                playbackManager.skipToNext()
            }

            override fun seekToNextMediaItem() {
                playbackManager.skipToNext()
            }

            override fun seekToPrevious() {
                playbackManager.skipToPrevious()
            }

            override fun seekToPreviousMediaItem() {
                playbackManager.skipToPrevious()
            }

            override fun play() {
                coordinationBus.onYouTubePlaybackStarted()
                super.play()
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady) {
                    coordinationBus.onYouTubePlaybackStarted()
                }
                super.setPlayWhenReady(playWhenReady)
            }
        }

        val closeCommand = SessionCommand(ACTION_CLOSE_YT_SESSION, Bundle.EMPTY)
        val closeButton = CommandButton.Builder()
            .setDisplayName("Cerrar")
            .setIconResId(android.R.drawable.ic_menu_close_clear_cancel)
            .setSessionCommand(closeCommand)
            .build()

        val sessionIntent = PendingIntent.getActivity(
            this,
            202,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setId("plexoh_youtube_hub_session")
            .setSessionActivity(sessionIntent)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                        .buildUpon()
                        .add(closeCommand)
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(sessionCommands)
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    if (customCommand.customAction == ACTION_CLOSE_YT_SESSION) {
                        playbackManager.closePlayback()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    return super.onCustomCommand(session, controller, customCommand, args)
                }
            })
            .build()
            .also { session ->
                session.setCustomLayout(listOf(closeButton))
            }

        serviceScope.launch {
            playbackManager.state
                .distinctUntilChangedBy { state ->
                    listOf(
                        state.nowPlaying?.sourceUrl,
                        state.nowPlaying?.title,
                        state.nowPlaying?.thumbnailUrl,
                        state.isPlaying
                    )
                }
                .collectLatest { state ->
                    val thumbUrl = state.nowPlaying?.thumbnailUrl
                    if (thumbUrl != cachedArtworkUrl) {
                        loadArtworkBitmap(thumbUrl)
                    }
                    postNotification(state)
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val state = playbackManager.state.value
        val notification = buildForegroundNotification(state)
        if (startInForegroundRequired || state.isPlaying) {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        } else {
            val notificationManager =
                getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREVIOUS -> playbackManager.skipToPrevious()
            ACTION_PLAY_PAUSE -> playbackManager.togglePlayback()
            ACTION_NEXT -> playbackManager.skipToNext()
            ACTION_CLOSE -> {
                playbackManager.closePlayback()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        startForeground(
            FOREGROUND_NOTIFICATION_ID,
            buildForegroundNotification(playbackManager.state.value)
        )
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!playbackManager.player.isPlaying) stopSelf()
    }

    override fun onDestroy() {
        artworkJob?.cancel()
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun loadArtworkBitmap(url: String?) {
        artworkJob?.cancel()
        cachedArtworkUrl = url
        if (url.isNullOrBlank()) {
            cachedArtworkBitmap = null
            return
        }
        cachedArtworkBitmap = null
        artworkJob = serviceScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    val request = Request.Builder().url(url).build()
                    okHttpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        val bytes = response.body?.bytes() ?: return@use null
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }.getOrNull()
            }
            if (cachedArtworkUrl == url && bitmap != null) {
                cachedArtworkBitmap = bitmap
                postNotification(playbackManager.state.value)
            }
        }
    }

    private fun postNotification(state: YouTubeHubPlaybackState) {
        val notificationManager =
            getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(
            FOREGROUND_NOTIFICATION_ID,
            buildForegroundNotification(state)
        )
    }

    private fun ensurePlaybackChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.playback_channel_desc)
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildServiceActionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, YouTubeHubPlaybackService::class.java).apply {
                this.action = action
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun buildForegroundNotification(
        state: YouTubeHubPlaybackState = playbackManager.state.value
    ) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setLargeIcon(cachedArtworkBitmap)
        .setContentTitle(
            state.nowPlaying?.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
        )
        .setContentText(
            state.nowPlaying?.author?.takeIf { it.isNotBlank() }
                ?: getString(R.string.playback_channel_name)
        )
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                202,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            android.R.drawable.ic_media_previous,
            "Anterior",
            buildServiceActionIntent(ACTION_PREVIOUS, 2101)
        )
        .addAction(
            if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (state.isPlaying) "Pausar" else "Reproducir",
            buildServiceActionIntent(ACTION_PLAY_PAUSE, 2102)
        )
        .addAction(
            android.R.drawable.ic_media_next,
            "Siguiente",
            buildServiceActionIntent(ACTION_NEXT, 2103)
        )
        .addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Cerrar",
            buildServiceActionIntent(ACTION_CLOSE, 2104)
        )
        .setOnlyAlertOnce(true)
        .setOngoing(state.isPlaying)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .apply {
            mediaSession?.let { session ->
                setStyle(
                    MediaStyleNotificationHelper.MediaStyle(session)
                        .setShowActionsInCompactView(0, 1, 2)
                )
            }
        }
        .build()

    companion object {
        private const val CHANNEL_ID = "youtube_hub_playback"
        private const val FOREGROUND_NOTIFICATION_ID = 202
        private const val ACTION_PREVIOUS = "com.cdgapp.plexoh.action.YT_PREVIOUS"
        private const val ACTION_PLAY_PAUSE = "com.cdgapp.plexoh.action.YT_PLAY_PAUSE"
        private const val ACTION_NEXT = "com.cdgapp.plexoh.action.YT_NEXT"
        private const val ACTION_CLOSE = "com.cdgapp.plexoh.action.YT_CLOSE"
        private const val ACTION_CLOSE_YT_SESSION = "com.cdgapp.plexoh.action.CLOSE_YT_SESSION"
    }
}

