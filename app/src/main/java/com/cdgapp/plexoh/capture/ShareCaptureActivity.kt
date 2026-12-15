package com.cdgapp.plexoh.capture

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * Handles Android Share Sheet (ACTION_SEND text/plain) to silently capture links from
 * Instagram, Facebook, YouTube, TikTok, or any browser straight into Plexoh's Capture Queue.
 */
@AndroidEntryPoint
class ShareCaptureActivity : ComponentActivity() {

    @Inject
    lateinit var captureQueueRepository: CaptureQueueRepository

    private var handledIntentKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        processIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processIntent(intent)
    }

    private fun processIntent(intent: Intent?) {
        val intentKey = intent?.let {
            "${it.action.orEmpty()}|${it.data}|${it.getStringExtra(Intent.EXTRA_TEXT).orEmpty()}|${it.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()}|${it.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT_READONLY)?.toString().orEmpty()}"
        } ?: "empty"
        if (intentKey == handledIntentKey) return
        handledIntentKey = intentKey

        val sharedText = buildString {
            append(intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
            append('\n')
            append(intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty())
            append('\n')
            append(intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT_READONLY)?.toString().orEmpty())
        }.trim()
        val subject = intent?.getStringExtra(Intent.EXTRA_SUBJECT)

        if (sharedText.isBlank()) {
            Toast.makeText(applicationContext, "No se recibió ningún enlace", Toast.LENGTH_SHORT).show()
            finishSilently()
            return
        }

        lifecycleScope.launch {
            val res = captureQueueRepository.captureFromText(
                rawText = sharedText,
                source = "SHARE",
                titleHint = subject
            )
            val msg = when {
                res.addedCount > 0 && res.alreadyInLibraryCount > 0 ->
                    "Guardado (+${res.addedCount}) • ${res.alreadyInLibraryCount} ya en Biblioteca/descargas"
                res.addedCount > 0 ->
                    "Guardado en cola Plexoh • ${res.totalPendingCount} pendientes"
                res.alreadyInLibraryCount > 0 ->
                    "Ya está en tu Biblioteca o cola de descargas"
                res.duplicateCount > 0 ->
                    "Ya estaba en cola Plexoh (${res.totalPendingCount} pendientes)"
                else ->
                    "No se encontró una URL válida en el texto compartido"
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
            finishSilently()
        }
    }

    @Suppress("DEPRECATION")
    private fun finishSilently() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }
}
