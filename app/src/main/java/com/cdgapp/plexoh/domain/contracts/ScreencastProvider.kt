package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.ScreencastState
import com.cdgapp.plexoh.domain.model.ScreencastDevice
import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for casting media through Google Cast or local-network DLNA.
 */
interface ScreencastProvider {
    val isScreencastEnabled: Boolean
        get() = false

    val castState: StateFlow<ScreencastState>
    val discoveredCastDevices: StateFlow<List<ScreencastDevice>>
    val discoveredDlnaDevices: StateFlow<List<ScreencastDevice>>

    suspend fun startDiscovery(): Result<Unit>
    suspend fun stopDiscovery()
    suspend fun castMedia(
        streamUrl: String,
        title: String,
        mimeType: String = "video/mp4",
        headers: Map<String, String> = emptyMap()
    ): Result<Unit>
    suspend fun castToChromecastDevice(
        deviceId: String,
        streamUrl: String,
        title: String,
        mimeType: String,
        headers: Map<String, String> = emptyMap()
    ): Result<Unit>
    suspend fun castToDlnaDevice(
        deviceId: String,
        streamUrl: String,
        title: String,
        mimeType: String,
        headers: Map<String, String> = emptyMap()
    ): Result<Unit>
    suspend fun cancelPendingCast()
    suspend fun disconnect()
}
