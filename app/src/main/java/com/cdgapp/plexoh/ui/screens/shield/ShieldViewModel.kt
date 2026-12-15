package com.cdgapp.plexoh.ui.screens.shield

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.DohStats
import com.cdgapp.plexoh.domain.model.EngineStatus
import com.cdgapp.plexoh.domain.model.FilterStats
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.ShieldDohMode
import com.cdgapp.plexoh.domain.model.ShieldProtectionMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShieldScreenUiState(
    val customFilterUrl: String = "",
    val manualAllowlistHost: String = "",
    val feedbackBanner: String? = null
)

@HiltViewModel
class ShieldViewModel @Inject constructor(
    private val shieldFilterProvider: ShieldFilterProvider,
    private val mediaExtractorEngine: MediaExtractorEngine
) : ViewModel() {

    val shieldConfig: StateFlow<ShieldConfig> = shieldFilterProvider.shieldConfig
    val filterStats: StateFlow<FilterStats> = shieldFilterProvider.filterStats
    val dohStats: StateFlow<DohStats> = shieldFilterProvider.dohStats
    val extractorStatus: StateFlow<EngineStatus> = mediaExtractorEngine.engineStatus
    val allowlistedHosts: StateFlow<List<String>> = shieldFilterProvider.allowlistedHosts

    private val _uiState = MutableStateFlow(ShieldScreenUiState())
    val uiState: StateFlow<ShieldScreenUiState> = _uiState.asStateFlow()

    fun onCustomFilterUrlChange(value: String) {
        _uiState.update { it.copy(customFilterUrl = value) }
    }

    fun onManualAllowlistHostChange(value: String) {
        _uiState.update { it.copy(manualAllowlistHost = value) }
    }

    fun addAllowlistHost() {
        val raw = _uiState.value.manualAllowlistHost.trim()
        if (raw.isBlank()) return
        viewModelScope.launch {
            shieldFilterProvider.addToAllowlist(raw)
            _uiState.update {
                it.copy(
                    manualAllowlistHost = "",
                    feedbackBanner = "Sitio agregado a lista blanca"
                )
            }
        }
    }

    fun removeAllowlistHost(host: String) {
        viewModelScope.launch {
            shieldFilterProvider.removeFromAllowlist(host)
            _uiState.update { it.copy(feedbackBanner = "Eliminado $host de la lista blanca") }
        }
    }

    fun applyProtectionMode(mode: ShieldProtectionMode) {
        viewModelScope.launch {
            shieldFilterProvider.applyProtectionMode(mode)
        }
    }

    fun setDohMode(mode: ShieldDohMode) {
        viewModelScope.launch {
            shieldFilterProvider.setDohMode(mode)
        }
    }

    fun setAntiAdblockDefuserEnabled(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setAntiAdblockDefuserEnabled(enabled) }
    }

    fun setBlockAds(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockAds(enabled) }
    }

    fun setBlockPopups(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockPopups(enabled) }
    }

    fun setBlockBackgroundTabs(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockBackgroundTabs(enabled) }
    }

    fun setBlockClickRedirects(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockClickRedirects(enabled) }
    }

    fun setBlockVideoPlayAds(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockVideoPlayAds(enabled) }
    }

    fun setBlockStrictNetwork(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockStrictNetwork(enabled) }
    }

    fun setBlockTrackers(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockTrackers(enabled) }
    }

    fun setBlockThirdPartyCookies(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockThirdPartyCookies(enabled) }
    }

    fun setBlockFingerprinting(enabled: Boolean) {
        viewModelScope.launch { shieldFilterProvider.setBlockFingerprinting(enabled) }
    }

    fun updateExtractorEngine() {
        viewModelScope.launch {
            val result = mediaExtractorEngine.updateEngine()
            _uiState.update {
                it.copy(
                    feedbackBanner = result.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { err -> err.message ?: "Error al actualizar motor" }
                    )
                )
            }
        }
    }

    fun updateFilterLists() {
        viewModelScope.launch {
            val customUrl = _uiState.value.customFilterUrl.trim()
            val result = if (customUrl.isNotBlank()) {
                shieldFilterProvider.loadRulesFromUrl(customUrl)
            } else {
                shieldFilterProvider.updateAllFilterLists()
            }
            _uiState.update {
                it.copy(
                    feedbackBanner = result.fold(
                        onSuccess = { summary -> summary.summaryMessage },
                        onFailure = { err -> err.message ?: "Error al actualizar filtros" }
                    )
                )
            }
        }
    }

    fun loadFilterFile(fileUriOrPath: String) {
        viewModelScope.launch {
            val result = shieldFilterProvider.loadRulesFromFile(fileUriOrPath)
            _uiState.update {
                it.copy(
                    feedbackBanner = result.fold(
                        onSuccess = { summary -> summary.summaryMessage },
                        onFailure = { err -> err.message ?: "Error al cargar archivo de filtros" }
                    )
                )
            }
        }
    }

    fun resetDefaultFilters() {
        viewModelScope.launch {
            val result = shieldFilterProvider.resetToDefaultRules()
            _uiState.update {
                it.copy(
                    feedbackBanner = result.fold(
                        onSuccess = { summary -> summary.summaryMessage },
                        onFailure = { err -> err.message ?: "Error al restaurar lista base" }
                    )
                )
            }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(feedbackBanner = null) }
    }
}
