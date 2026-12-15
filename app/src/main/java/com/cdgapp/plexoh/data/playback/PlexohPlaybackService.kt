package com.cdgapp.plexoh.data.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.cdgapp.plexoh.MainActivity
import com.cdgapp.plexoh.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
@OptIn(UnstableApi::class)
class PlexohPlaybackService : MediaSessionService() {

    @Inject
    lateinit var mediaCache: PlexohMediaCache

    @Inject
    lateinit var audioEffectsManager: PlexohAudioEffectsManager

    @Inject
    lateinit var coordinationBus: PlaybackCoordinationBus

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var attachedAudioSessionId: Int = 0

    override fun onCreate() {
        super.onCreate()
        ensurePlaybackChannel()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(CHANNEL_ID)
                .build()
        )

        val renderersFactory = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.buildCacheDataSourceFactory()))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exoPlayer = player

        val initialSessionId = player.audioSessionId
        if (initialSessionId > 0) {
            attachedAudioSessionId = initialSessionId
            audioEffectsManager.attachSession(initialSessionId)
        }
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (attachedAudioSessionId > 0 && attachedAudioSessionId != audioSessionId) {
                    audioEffectsManager.detachSession(attachedAudioSessionId)
                    attachedAudioSessionId = 0
                }
                if (audioSessionId > 0) {
                    attachedAudioSessionId = audioSessionId
                    audioEffectsManager.attachSession(audioSessionId)
                }
            }
        })

        val sessionPlayer = object : ForwardingPlayer(player) {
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

            override fun hasNextMediaItem(): Boolean = mediaItemCount > 0

            override fun hasPreviousMediaItem(): Boolean = mediaItemCount > 0

            override fun seekToNext() {
                coordinationBus.dispatchMusicNext()
            }

            override fun seekToNextMediaItem() {
                coordinationBus.dispatchMusicNext()
            }

            override fun seekToPrevious() {
                coordinationBus.dispatchMusicPrevious()
            }

            override fun seekToPreviousMediaItem() {
                coordinationBus.dispatchMusicPrevious()
            }

            override fun play() {
                coordinationBus.onMusicPlaybackStarted()
                super.play()
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady) {
                    coordinationBus.onMusicPlaybackStarted()
                }
                super.setPlayWhenReady(playWhenReady)
            }
        }

        val closeCommand = SessionCommand(ACTION_CLOSE_MUSIC_SESSION, Bundle.EMPTY)
        val closeButton = CommandButton.Builder()
            .setDisplayName("Cerrar")
            .setIconResId(android.R.drawable.ic_menu_close_clear_cancel)
            .setSessionCommand(closeCommand)
            .build()

        val sessionIntent = PendingIntent.getActivity(
            this,
            201,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, sessionPlayer)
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
                    if (customCommand.customAction == ACTION_CLOSE_MUSIC_SESSION) {
                        coordinationBus.dispatchMusicClose()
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
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = exoPlayer
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        if (attachedAudioSessionId > 0) {
            audioEffectsManager.detachSession(attachedAudioSessionId)
            attachedAudioSessionId = 0
        }
        mediaSession?.release()
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    private fun ensurePlaybackChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.playback_channel_desc)
            }
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "plexoh_media_playback"
        private const val ACTION_CLOSE_MUSIC_SESSION = "com.cdgapp.plexoh.action.CLOSE_MUSIC_SESSION"
    }
}

