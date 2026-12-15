package com.cdgapp.plexoh.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cdgapp.plexoh.MainActivity
import com.cdgapp.plexoh.R
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.model.MediaMetadata
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class CaptureModeService : Service() {

    @Inject
    lateinit var captureQueueRepository: CaptureQueueRepository

    @Inject
    lateinit var preferences: PlexohPreferences

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannels()
        
        val initialCount = captureQueueRepository.pendingCount.value
        val notification = buildMainNotification(initialCount)
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // Observer for link count in main notification
        serviceScope.launch {
            captureQueueRepository.pendingCount.collect { count ->
                notificationManager.notify(NOTIFICATION_ID, buildMainNotification(count))
            }
        }

        // PRO FEATURE: Silent extraction detection observer
        serviceScope.launch {
            captureQueueRepository.socialDetectionEvents.collectLatest { metadata ->
                showDetectionNotification(metadata)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                preferences.setCaptureModeEnabled(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DOWNLOAD_NOW -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_STICKY
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Video Capturado"
                notificationManager.cancel(DETECTION_NOTIFICATION_ID)
                serviceScope.launch {
                    val ids = captureQueueRepository.items.value
                        .filter { it.normalizedUrl == url }
                        .map { it.id }
                    captureQueueRepository.enqueueSelectedForDownload(ids, audioOnly = false)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(applicationContext, "Descarga iniciada: $title", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            ACTION_SAVE_LATER -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_STICKY
                notificationManager.cancel(DETECTION_NOTIFICATION_ID)
                serviceScope.launch {
                    val ids = captureQueueRepository.items.value
                        .filter { it.normalizedUrl == url }
                        .map { it.id }
                    captureQueueRepository.saveSelectedToWatchLater(ids)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(applicationContext, "Guardado en Ver Después", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun showDetectionNotification(metadata: MediaMetadata) {
        val platform = metadata.sourceUrl.let { url ->
            when {
                url.contains("youtube.com") || url.contains("youtu.be") -> "YouTube"
                url.contains("instagram.com") -> "Instagram"
                url.contains("tiktok.com") -> "TikTok"
                url.contains("facebook.com") -> "Facebook"
                else -> "Video"
            }
        }

        val downloadIntent = Intent(this, CaptureModeService::class.java).apply {
            action = ACTION_DOWNLOAD_NOW
            putExtra(EXTRA_URL, metadata.sourceUrl)
            putExtra(EXTRA_TITLE, metadata.title)
        }
        val downloadPending = PendingIntent.getService(this, 201, downloadIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val saveIntent = Intent(this, CaptureModeService::class.java).apply {
            action = ACTION_SAVE_LATER
            putExtra(EXTRA_URL, metadata.sourceUrl)
        }
        val savePending = PendingIntent.getService(this, 202, saveIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val notification = NotificationCompat.Builder(this, DETECTION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("$platform detectado")
            .setContentText(metadata.title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .addAction(0, "Descargar ahora", downloadPending)
            .addAction(0, "Guardar para luego", savePending)
            .build()

        notificationManager.notify(DETECTION_NOTIFICATION_ID, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildMainNotification(pendingCount: Int): Notification {
        val grabIntent = Intent(this, ClipboardCaptureTrampolineActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
        }
        val grabPending = PendingIntent.getActivity(this, 101, grabIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val openQueueIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(MainActivity.EXTRA_TARGET_ROUTE, ROUTE_CAPTURE_QUEUE)
        }
        val openQueuePending = PendingIntent.getActivity(this, 102, openQueueIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val stopIntent = Intent(this, CaptureModeService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(this, 103, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val countLabel = if (pendingCount == 1) "1 enlace en cola" else "$pendingCount enlaces en cola"

        return NotificationCompat.Builder(this, MAIN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.capture_mode_title))
            .setContentText("$countLabel • Toca para capturar el último copiado")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openQueuePending)
            .addAction(0, getString(R.string.capture_mode_action_grab), grabPending)
            .addAction(0, getString(R.string.capture_mode_action_queue), openQueuePending)
            .addAction(0, getString(R.string.capture_mode_action_stop), stopPending)
            .build()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mainChannel = NotificationChannel(
                MAIN_CHANNEL_ID,
                getString(R.string.capture_mode_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val detectionChannel = NotificationChannel(
                DETECTION_CHANNEL_ID,
                "Detección de Medios Plexoh",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Avisos de videos detectados en el portapapeles"
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(mainChannel)
            notificationManager.createNotificationChannel(detectionChannel)
        }
    }

    companion object {
        const val MAIN_CHANNEL_ID = "plexoh_capture_mode"
        const val DETECTION_CHANNEL_ID = "plexoh_detection_alerts"
        const val NOTIFICATION_ID = 4040
        const val DETECTION_NOTIFICATION_ID = 4041
        
        const val ACTION_STOP = "com.cdgapp.plexoh.action.STOP_CAPTURE_MODE"
        const val ACTION_DOWNLOAD_NOW = "com.cdgapp.plexoh.action.DOWNLOAD_NOW"
        const val ACTION_SAVE_LATER = "com.cdgapp.plexoh.action.SAVE_LATER"
        
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val ROUTE_CAPTURE_QUEUE = "capture_queue"

        fun start(context: Context) {
            val intent = Intent(context, CaptureModeService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CaptureModeService::class.java))
        }
    }
}
