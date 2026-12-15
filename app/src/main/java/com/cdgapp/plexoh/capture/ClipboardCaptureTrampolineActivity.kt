package com.cdgapp.plexoh.capture

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Translucent zero-flicker trampoline activity launched from the Capture Mode notification
 * so Plexoh gains brief window focus (required by Android 10-15 clipboard privacy rules),
 * captures copied URLs into [CaptureQueueRepository], and returns immediately to the previous app.
 */
@AndroidEntryPoint
class ClipboardCaptureTrampolineActivity : ComponentActivity() {

    @Inject
    lateinit var captureQueueRepository: CaptureQueueRepository

    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Safety exit if focus callback does not arrive on customized OEM ROMs
        lifecycleScope.launch {
            delay(1_200L)
            if (!handled && !isFinishing) {
                readClipboardAndFinish()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !handled) {
            readClipboardAndFinish()
        }
    }

    private fun readClipboardAndFinish() {
        if (handled) return
        handled = true

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = clipboard?.primaryClip?.let { clip ->
            if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString().orEmpty() else ""
        }.orEmpty()

        lifecycleScope.launch {
            if (clipText.isBlank()) {
                Toast.makeText(applicationContext, "Portapapeles vacío", Toast.LENGTH_SHORT).show()
            } else {
                val res = captureQueueRepository.captureFromText(clipText, source = "CLIPBOARD")
                val msg = when {
                    res.addedCount > 0 && res.alreadyInLibraryCount > 0 ->
                        "Capturado (+${res.addedCount}) • ${res.alreadyInLibraryCount} ya en Biblioteca/descargas"
                    res.addedCount > 0 ->
                        "Capturado (+${res.addedCount}) • ${res.totalPendingCount} en cola"
                    res.alreadyInLibraryCount > 0 ->
                        "Ya está en tu Biblioteca o cola de descargas"
                    res.duplicateCount > 0 ->
                        "El enlace ya estaba en cola (${res.totalPendingCount})"
                    else ->
                        "No se detectaron enlaces válidos en el portapapeles"
                }
                Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
            }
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
