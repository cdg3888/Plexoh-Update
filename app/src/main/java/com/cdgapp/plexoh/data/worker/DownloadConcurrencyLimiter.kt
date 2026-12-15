package com.cdgapp.plexoh.data.worker

import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class DownloadConcurrencyLimiter @Inject constructor(
    private val preferences: PlexohPreferences
) {
    private val activeDownloads = MutableStateFlow(0)
    private val lock = Mutex()

    suspend fun <T> withSlot(block: suspend () -> T): T {
        var acquired = false
        while (!acquired) {
            val limit = preferences.state.value.maxConcurrentDownloads.coerceIn(1, 8)
            lock.withLock {
                if (activeDownloads.value < limit) {
                    activeDownloads.value += 1
                    acquired = true
                }
            }
            if (!acquired) {
                delay(400L)
            }
        }
        return try {
            block()
        } finally {
            lock.withLock {
                activeDownloads.value = (activeDownloads.value - 1).coerceAtLeast(0)
            }
        }
    }
}
