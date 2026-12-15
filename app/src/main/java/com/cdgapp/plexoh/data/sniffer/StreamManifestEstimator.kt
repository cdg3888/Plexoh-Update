package com.cdgapp.plexoh.data.sniffer

import kotlin.math.roundToLong

internal object StreamManifestEstimator {

    private val extInfRegex = Regex("""(?im)^#EXTINF:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val bandwidthRegex = Regex("""(?i)BANDWIDTH=(\d+)""")
    private val mpdDurationRegex = Regex(
        """(?i)mediaPresentationDuration\s*=\s*["']PT(?:(\d+)H)?(?:(\d+)M)?(?:([0-9]+(?:\.[0-9]+)?)S)?["']"""
    )
    private val mpdBandwidthRegex = Regex("""(?i)<Representation\b[^>]*\bbandwidth=["'](\d+)["']""")

    fun estimateHlsMetadata(
        manifestBody: String,
        fallbackBandwidthBps: Long? = null
    ): Pair<Long?, Long?> {
        if (manifestBody.isBlank()) return null to null
        var durationSecondsDouble = 0.0
        extInfRegex.findAll(manifestBody).forEach { match ->
            durationSecondsDouble += match.groupValues[1].toDoubleOrNull() ?: 0.0
        }
        val durationSec = durationSecondsDouble.takeIf { it > 0.0 }?.roundToLong()
        val maxBandwidth = bandwidthRegex.findAll(manifestBody)
            .mapNotNull { it.groupValues[1].toLongOrNull() }
            .maxOrNull()
            ?: fallbackBandwidthBps

        val estimatedBytes = if (durationSec != null && maxBandwidth != null && maxBandwidth > 0L) {
            (durationSec * maxBandwidth) / 8L
        } else {
            null
        }
        return durationSec to estimatedBytes
    }

    fun estimateDashMetadata(mpdXml: String): Pair<Long?, Long?> {
        if (mpdXml.isBlank()) return null to null
        val durationMatch = mpdDurationRegex.find(mpdXml)
        val durationSec = if (durationMatch != null) {
            val hours = durationMatch.groupValues[1].toLongOrNull() ?: 0L
            val minutes = durationMatch.groupValues[2].toLongOrNull() ?: 0L
            val seconds = durationMatch.groupValues[3].toDoubleOrNull()?.roundToLong() ?: 0L
            (hours * 3600L + minutes * 60L + seconds).takeIf { it > 0L }
        } else {
            null
        }
        val maxBandwidth = mpdBandwidthRegex.findAll(mpdXml)
            .mapNotNull { it.groupValues[1].toLongOrNull() }
            .maxOrNull()
        val estimatedBytes = if (durationSec != null && maxBandwidth != null && maxBandwidth > 0L) {
            (durationSec * maxBandwidth) / 8L
        } else {
            null
        }
        return durationSec to estimatedBytes
    }
}
