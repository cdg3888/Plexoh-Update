package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.DohStats
import com.cdgapp.plexoh.domain.model.FilterStats
import com.cdgapp.plexoh.domain.model.FilterUpdateResult
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.ShieldDohMode
import com.cdgapp.plexoh.domain.model.ShieldEvaluation
import com.cdgapp.plexoh.domain.model.ShieldModule
import com.cdgapp.plexoh.domain.model.ShieldProtectionMode
import com.cdgapp.plexoh.domain.model.ShieldResourceType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

import org.json.JSONObject

/**
 * Pure contract for dynamic AdBlock, host list, popup, privacy, and anti-redirect filtering
 * loaded from external URLs or local files with no hardcoded rules.
 */
interface ShieldFilterProvider {
    val shieldConfig: StateFlow<ShieldConfig>
    val filterStats: StateFlow<FilterStats>
    val dohStats: StateFlow<DohStats>
        get() = MutableStateFlow(DohStats())
    val blockedCount: StateFlow<Int>
    val allowlistedHosts: StateFlow<List<String>>
    val videoAdSiteOverrides: StateFlow<Map<String, Boolean>>
    val siteModuleOverrides: StateFlow<Map<String, Map<ShieldModule, Boolean>>>
    val allowedRedirectsBySite: StateFlow<Map<String, Set<String>>>

    suspend fun setMasterShieldEnabled(enabled: Boolean)
    suspend fun applyProtectionMode(mode: ShieldProtectionMode) {
        when (mode) {
            ShieldProtectionMode.OFF -> setMasterShieldEnabled(false)
            ShieldProtectionMode.STRICT -> setMasterShieldEnabled(true)
            ShieldProtectionMode.BALANCED -> {
                setMasterShieldEnabled(true)
                setBlockStrictNetwork(false)
                setBlockFingerprinting(false)
            }
            ShieldProtectionMode.CUSTOM -> Unit
        }
    }
    suspend fun setBlockAds(enabled: Boolean)
    suspend fun setAntiAdblockDefuserEnabled(enabled: Boolean) = Unit
    suspend fun setDohMode(mode: ShieldDohMode) = Unit
    suspend fun setBlockPopups(enabled: Boolean)
    suspend fun setBlockBackgroundTabs(enabled: Boolean)
    suspend fun setBlockClickRedirects(enabled: Boolean)
    suspend fun setBlockVideoPlayAds(enabled: Boolean)
    suspend fun setBlockStrictNetwork(enabled: Boolean)
    suspend fun setBlockTrackers(enabled: Boolean)
    suspend fun setBlockThirdPartyCookies(enabled: Boolean)
    suspend fun setBlockFingerprinting(enabled: Boolean)

    suspend fun loadRulesFromUrl(sourceUrl: String): Result<FilterUpdateResult>
    suspend fun loadRulesFromFile(filePath: String): Result<FilterUpdateResult>
    suspend fun updateAllFilterLists(): Result<FilterUpdateResult>
    suspend fun resetToDefaultRules(): Result<FilterUpdateResult>

    suspend fun addToAllowlist(hostOrUrl: String)
    suspend fun removeFromAllowlist(hostOrUrl: String)
    fun isHostAllowlisted(hostOrUrl: String?): Boolean

    suspend fun setSiteModuleBlocking(hostOrUrl: String, module: ShieldModule, enabled: Boolean)
    suspend fun clearSiteModuleOverrides(hostOrUrl: String)
    fun isModuleBlockingActiveForSite(hostOrUrl: String?, module: ShieldModule): Boolean
    fun getEffectiveConfigForSite(hostOrUrl: String?): ShieldConfig
    fun hasSiteOverrides(hostOrUrl: String?): Boolean

    suspend fun setVideoPlayAdBlockingForSite(hostOrUrl: String, enabled: Boolean)
    suspend fun clearVideoPlayAdBlockingOverrideForSite(hostOrUrl: String)
    fun isVideoPlayAdBlockingActiveForSite(hostOrUrl: String?): Boolean

    fun evaluateRequest(
        url: String,
        pageHost: String? = null,
        isThirdParty: Boolean = false,
        resourceType: ShieldResourceType = ShieldResourceType.OTHER
    ): ShieldEvaluation

    fun evaluateTrackerRequest(
        url: String,
        pageHost: String? = null,
        isThirdParty: Boolean = false
    ): ShieldEvaluation

    fun evaluateVideoAdRequest(
        url: String,
        pageHost: String? = null,
        isThirdParty: Boolean = false
    ): ShieldEvaluation

    fun getCosmeticSelectorsForSite(hostOrUrl: String?): List<String> = emptyList()

    fun isHostBlockedByDoh(host: String?, pageHost: String? = null, isThirdParty: Boolean = true): Boolean = false

    suspend fun applySiteProtectionMode(hostOrUrl: String, mode: ShieldProtectionMode) {
        when (mode) {
            ShieldProtectionMode.BALANCED -> {
                setSiteModuleBlocking(hostOrUrl, ShieldModule.ADS, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.ANTI_ADBLOCK, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.POPUPS, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.BACKGROUND_TABS, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.CLICK_REDIRECTS, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.VIDEO_PLAY_ADS, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.TRACKERS, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.THIRD_PARTY_COOKIES, true)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.STRICT_NETWORK, false)
                setSiteModuleBlocking(hostOrUrl, ShieldModule.FINGERPRINTING, false)
            }
            ShieldProtectionMode.STRICT -> {
                ShieldModule.entries.forEach { module ->
                    setSiteModuleBlocking(hostOrUrl, module, true)
                }
            }
            ShieldProtectionMode.OFF -> {
                addToAllowlist(hostOrUrl)
            }
            ShieldProtectionMode.CUSTOM -> Unit
        }
    }

    fun evaluateRedirect(sourceUrl: String, targetUrl: String, hasUserGesture: Boolean): Boolean

    fun allowTemporaryRedirect(targetUrl: String)
    fun consumeTemporaryRedirectIfAllowed(targetUrl: String): Boolean

    fun allowPersistentRedirect(sourceUrl: String?, targetUrl: String)
    fun isPersistentRedirectAllowed(sourceUrl: String?, targetUrl: String): Boolean
    suspend fun clearPersistentRedirectsForSite(hostOrUrl: String)

    fun recordBlockedEvent(reason: BlockReason, url: String)
    fun resetBlockedCount()

    suspend fun exportShieldBackupJson(): JSONObject
    suspend fun importShieldBackupJson(obj: JSONObject): Int
}
