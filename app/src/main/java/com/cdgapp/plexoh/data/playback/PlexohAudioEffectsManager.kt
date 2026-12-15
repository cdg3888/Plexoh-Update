package com.cdgapp.plexoh.data.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EqualizerBandState(
    val index: Int,
    val centerFreqHz: Int,
    val label: String,
    val levelMb: Int,
    val minMb: Int,
    val maxMb: Int
)

data class AudioEqualizerState(
    val enabled: Boolean = false,
    val isHardwareSupported: Boolean = false,
    val activeSessionId: Int = 0,
    val selectedPresetIndex: Int = 0,
    val isCustomPreset: Boolean = false,
    val presetNames: List<String> = DEFAULT_PRESET_NAMES,
    val bands: List<EqualizerBandState> = defaultBands(),
    val bassBoostStrength: Int = 0,
    val isBassBoostSupported: Boolean = false
)

private val DEFAULT_BAND_FREQS_HZ = listOf(60, 230, 910, 3600, 14000)

private val DEFAULT_PRESET_NAMES = listOf(
    "Normal",
    "Clásica",
    "Dance",
    "Plana",
    "Pop",
    "Rock",
    "Hip Hop",
    "Jazz",
    "Graves +"
)

private val FALLBACK_PRESET_CURVES_MB: Map<Int, List<Int>> = mapOf(
    0 to listOf(200, 0, 0, 100, 200),
    1 to listOf(350, 200, -100, 250, 350),
    2 to listOf(500, 300, 100, 250, 400),
    3 to listOf(0, 0, 0, 0, 0),
    4 to listOf(-100, 200, 400, 250, -100),
    5 to listOf(450, 250, -100, 300, 450),
    6 to listOf(550, 400, 0, 150, 300),
    7 to listOf(300, 150, -150, 250, 350),
    8 to listOf(700, 500, 100, 0, 100)
)

private fun defaultBands(): List<EqualizerBandState> = DEFAULT_BAND_FREQS_HZ.mapIndexed { idx, hz ->
    EqualizerBandState(
        index = idx,
        centerFreqHz = hz,
        label = formatFrequencyLabel(hz),
        levelMb = 0,
        minMb = -1500,
        maxMb = 1500
    )
}

private fun formatFrequencyLabel(hz: Int): String = when {
    hz >= 1000 && hz % 1000 == 0 -> "${hz / 1000} kHz"
    hz >= 1000 -> String.format(Locale.US, "%.1f kHz", hz / 1000f)
    else -> "$hz Hz"
}

@Singleton
class PlexohAudioEffectsManager @Inject constructor() {

    private val lock = Any()
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null

    private val _state = MutableStateFlow(AudioEqualizerState())
    val state: StateFlow<AudioEqualizerState> = _state.asStateFlow()

    fun attachSession(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        synchronized(lock) {
            val current = _state.value
            if (current.activeSessionId == audioSessionId && equalizer != null) {
                return
            }
            releaseInternal()

            val eq = runCatching { Equalizer(0, audioSessionId) }
                .onFailure { DiagnosticLogger.record("AudioFX", "Equalizer no disponible para sesión $audioSessionId", it) }
                .getOrNull()
            val bass = runCatching { BassBoost(0, audioSessionId) }
                .onFailure { DiagnosticLogger.record("AudioFX", "BassBoost no disponible para sesión $audioSessionId", it) }
                .getOrNull()

            equalizer = eq
            bassBoost = bass

            if (eq != null) {
                runCatching {
                    val numBands = eq.numberOfBands.toInt().coerceAtLeast(1)
                    val range = eq.bandLevelRange
                    val minMb = range.getOrNull(0)?.toInt() ?: -1500
                    val maxMb = range.getOrNull(1)?.toInt() ?: 1500

                    val hwPresets = (0 until eq.numberOfPresets.toInt()).map { idx ->
                        eq.getPresetName(idx.toShort()).ifBlank { "Preset ${idx + 1}" }
                    }
                    val previousState = _state.value

                    // Apply saved state if already configured, or read current hardware bands
                    eq.enabled = previousState.enabled
                    if (previousState.isCustomPreset && previousState.bands.size == numBands) {
                        previousState.bands.forEachIndexed { idx, band ->
                            eq.setBandLevel(idx.toShort(), band.levelMb.coerceIn(minMb, maxMb).toShort())
                        }
                    } else if (!previousState.isCustomPreset &&
                        hwPresets.isNotEmpty() &&
                        previousState.selectedPresetIndex in hwPresets.indices
                    ) {
                        eq.usePreset(previousState.selectedPresetIndex.toShort())
                    }

                    val updatedBands = (0 until numBands).map { idx ->
                        val centerHz = (eq.getCenterFreq(idx.toShort()) / 1000).coerceAtLeast(20)
                        val level = eq.getBandLevel(idx.toShort()).toInt()
                        EqualizerBandState(
                            index = idx,
                            centerFreqHz = centerHz,
                            label = formatFrequencyLabel(centerHz),
                            levelMb = level,
                            minMb = minMb,
                            maxMb = maxMb
                        )
                    }

                    val bassSupported = bass?.strengthSupported == true
                    if (bass != null && bassSupported) {
                        bass.enabled = previousState.enabled && previousState.bassBoostStrength > 0
                        bass.setStrength(previousState.bassBoostStrength.coerceIn(0, 1000).toShort())
                    }

                    _state.value = previousState.copy(
                        isHardwareSupported = true,
                        activeSessionId = audioSessionId,
                        presetNames = hwPresets.ifEmpty { DEFAULT_PRESET_NAMES },
                        selectedPresetIndex = previousState.selectedPresetIndex.coerceIn(
                            0,
                            (hwPresets.size - 1).coerceAtLeast(0)
                        ),
                        bands = updatedBands,
                        isBassBoostSupported = bassSupported
                    )
                }.onFailure { err ->
                    DiagnosticLogger.record("AudioFX", "Error configurando bandas de ecualizador", err)
                    releaseInternal()
                    _state.update { it.copy(isHardwareSupported = false, activeSessionId = audioSessionId) }
                }
            } else {
                _state.update { it.copy(isHardwareSupported = false, activeSessionId = audioSessionId) }
            }
        }
    }

    fun detachSession(audioSessionId: Int) {
        synchronized(lock) {
            if (_state.value.activeSessionId == audioSessionId || audioSessionId <= 0) {
                releaseInternal()
                _state.update { it.copy(activeSessionId = 0, isHardwareSupported = false, isBassBoostSupported = false) }
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        synchronized(lock) {
            runCatching { equalizer?.enabled = enabled }
            runCatching {
                val bass = bassBoost
                if (bass != null && bass.strengthSupported) {
                    bass.enabled = enabled && _state.value.bassBoostStrength > 0
                }
            }
            _state.update { it.copy(enabled = enabled) }
        }
    }

    fun selectPreset(index: Int) {
        synchronized(lock) {
            val current = _state.value
            val validIdx = index.coerceIn(0, (current.presetNames.size - 1).coerceAtLeast(0))
            val eq = equalizer
            if (eq != null) {
                val appliedHw = runCatching {
                    if (validIdx < eq.numberOfPresets.toInt()) {
                        eq.enabled = true
                        eq.usePreset(validIdx.toShort())
                        val numBands = eq.numberOfBands.toInt()
                        val updatedBands = current.bands.mapIndexed { bandIdx, band ->
                            if (bandIdx < numBands) {
                                band.copy(levelMb = eq.getBandLevel(bandIdx.toShort()).toInt())
                            } else {
                                band
                            }
                        }
                        _state.value = current.copy(
                            enabled = true,
                            selectedPresetIndex = validIdx,
                            isCustomPreset = false,
                            bands = updatedBands
                        )
                        true
                    } else {
                        false
                    }
                }.getOrDefault(false)
                if (appliedHw) return
            }

            val curve = FALLBACK_PRESET_CURVES_MB[validIdx] ?: List(current.bands.size) { 0 }
            val updatedBands = current.bands.mapIndexed { idx, band ->
                val targetMb = curve.getOrElse(idx) { 0 }.coerceIn(band.minMb, band.maxMb)
                runCatching { equalizer?.setBandLevel(idx.toShort(), targetMb.toShort()) }
                band.copy(levelMb = targetMb)
            }
            runCatching { equalizer?.enabled = true }
            _state.value = current.copy(
                enabled = true,
                selectedPresetIndex = validIdx,
                isCustomPreset = false,
                bands = updatedBands
            )
        }
    }

    fun setBandLevel(bandIndex: Int, levelMb: Int) {
        synchronized(lock) {
            val current = _state.value
            val band = current.bands.getOrNull(bandIndex) ?: return
            val clamped = levelMb.coerceIn(band.minMb, band.maxMb)
            runCatching {
                equalizer?.let { eq ->
                    if (!current.enabled) eq.enabled = true
                    eq.setBandLevel(bandIndex.toShort(), clamped.toShort())
                }
            }
            val updated = current.bands.mapIndexed { idx, entry ->
                if (idx == bandIndex) entry.copy(levelMb = clamped) else entry
            }
            _state.value = current.copy(
                enabled = true,
                isCustomPreset = true,
                bands = updated
            )
        }
    }

    fun setBassBoostStrength(strength: Int) {
        val clamped = strength.coerceIn(0, 1000)
        synchronized(lock) {
            runCatching {
                bassBoost?.let { bass ->
                    if (bass.strengthSupported) {
                        bass.enabled = _state.value.enabled && clamped > 0
                        bass.setStrength(clamped.toShort())
                    }
                }
            }
            _state.update { it.copy(bassBoostStrength = clamped) }
        }
    }

    fun resetFlat() {
        synchronized(lock) {
            val current = _state.value
            val flatBands = current.bands.mapIndexed { idx, band ->
                runCatching { equalizer?.setBandLevel(idx.toShort(), 0) }
                band.copy(levelMb = 0)
            }
            runCatching {
                bassBoost?.let { bass ->
                    if (bass.strengthSupported) {
                        bass.setStrength(0)
                        bass.enabled = false
                    }
                }
            }
            _state.value = current.copy(
                isCustomPreset = true,
                bands = flatBands,
                bassBoostStrength = 0
            )
        }
    }

    private fun releaseInternal() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
    }
}
