package com.cdgapp.plexoh.data.diagnostics

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class DiagnosticLogger @Inject constructor(
    @ApplicationContext context: Context
) {
    private val logFile = File(context.filesDir, FILE_NAME)
    private val lock = Any()
    private val fileMutex = Mutex()
    private val ioScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    private val inMemoryBuffer = StringBuilder()
    private val _logs = MutableStateFlow("")
    val logs: StateFlow<String> = _logs.asStateFlow()

    init {
        instance = this
        ioScope.launch {
            val initial = fileMutex.withLock {
                runCatching {
                    if (logFile.exists()) logFile.readText().takeLast(MAX_LOG_CHARS) else ""
                }.getOrDefault("")
            }
            if (initial.isNotEmpty()) {
                synchronized(lock) {
                    val runtimeTail = inMemoryBuffer.toString()
                    inMemoryBuffer.setLength(0)
                    inMemoryBuffer.append(initial)
                    inMemoryBuffer.append(runtimeTail)
                    if (inMemoryBuffer.length > MAX_LOG_CHARS) {
                        inMemoryBuffer.delete(0, inMemoryBuffer.length - MAX_LOG_CHARS)
                    }
                    _logs.value = inMemoryBuffer.toString()
                }
            }
        }
    }

    fun installCrashHandler() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            log("Crash", "Hilo ${thread.name}", error, flushSynchronously = true)
            previousHandler?.uncaughtException(thread, error)
        }
    }

    fun log(source: String, message: String, error: Throwable? = null, flushSynchronously: Boolean = false) {
        val stackTrace = error?.stackTraceToString().orEmpty()
        val entry = buildString {
            append(timestamp())
            append(" [")
            append(source)
            append("] ")
            append(message)
            if (error != null) {
                append(": ")
                append(error.message ?: error.javaClass.simpleName)
                appendLine()
                append(stackTrace)
            }
        }

        val snapshot: String
        synchronized(lock) {
            inMemoryBuffer.append(entry).append('\n')
            if (inMemoryBuffer.length > MAX_LOG_CHARS) {
                inMemoryBuffer.delete(0, inMemoryBuffer.length - MAX_LOG_CHARS)
            }
            snapshot = inMemoryBuffer.toString()
            _logs.value = snapshot
        }

        if (flushSynchronously) {
            runCatching {
                logFile.parentFile?.mkdirs()
                logFile.writeText(snapshot)
            }
        } else {
            ioScope.launch {
                fileMutex.withLock {
                    runCatching {
                        logFile.parentFile?.mkdirs()
                        logFile.appendText("$entry\n")
                        if (logFile.length() > MAX_DISK_BYTES) {
                            val currentText = synchronized(lock) { inMemoryBuffer.toString() }
                            logFile.writeText(currentText)
                        }
                    }
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            inMemoryBuffer.setLength(0)
            _logs.value = ""
        }
        ioScope.launch {
            fileMutex.withLock {
                runCatching {
                    if (logFile.exists()) {
                        logFile.delete()
                    }
                }
            }
        }
    }

    fun release() {
        ioScope.cancel()
    }

    fun exportTo(context: Context, uri: android.net.Uri) {
        val snapshot = synchronized(lock) { inMemoryBuffer.toString() }
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
            it.write(snapshot)
        } ?: error("No se pudo exportar el archivo de diagnóstico")
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date())

    companion object {
        const val FILE_NAME = "plexoh_diagnostico.txt"
        private const val MAX_LOG_CHARS = 256_000
        private const val MAX_DISK_BYTES = 512_000L

        @Volatile
        private var instance: DiagnosticLogger? = null

        fun record(source: String, message: String, error: Throwable? = null) {
            instance?.log(source, message, error)
        }
    }
}
