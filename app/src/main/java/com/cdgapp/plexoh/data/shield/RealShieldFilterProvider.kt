package com.cdgapp.plexoh.data.shield

import android.content.Context
import android.net.Uri
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.local.ShieldAllowlistDao
import com.cdgapp.plexoh.data.local.ShieldAllowlistEntity
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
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
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class RealShieldFilterProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shieldAllowlistDao: ShieldAllowlistDao,
    private val dohResolver: AdGuardDohResolver
) : ShieldFilterProvider {

    constructor(
        context: Context,
        shieldAllowlistDao: ShieldAllowlistDao
    ) : this(context, shieldAllowlistDao, AdGuardDohResolver())

    private val ioScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                DiagnosticLogger.record("Shield", "Error en tarea en segundo plano", throwable)
            }
        }
    )
    private val rulesDir = File(context.filesDir, "shield_rules").apply { mkdirs() }
    private val activeRulesFile = File(rulesDir, "active_rules.txt")
    private val prefs = context.getSharedPreferences("plexoh_shield_prefs", Context.MODE_PRIVATE)

    private val allowlistMutex = Mutex()
    private val overridesMutex = Mutex()
    private val rulesMutex = Mutex()
    private val redirectExceptionsLock = Any()

    @Volatile
    private var allowlistInitialized = false

    @Volatile
    private var compiledRules: CompiledRuleSet = CompiledRuleSet.EMPTY

    @Volatile
    private var allowlistHostCache: Set<String> = emptySet()

    @Volatile
    private var siteModuleOverridesCache: Map<String, Map<ShieldModule, Boolean>> = loadPersistedSiteModuleOverrides()

    @Volatile
    private var videoAdOverridesCache: Map<String, Boolean> = extractVideoAdOverrides(siteModuleOverridesCache)

    @Volatile
    private var siteRedirectAllowlistCache: Map<String, Set<String>> = loadPersistedRedirectAllowlist()

    private val temporaryAllowedRedirects = ConcurrentHashMap.newKeySet<String>()
    private val evaluationCache = ConcurrentHashMap<String, ShieldEvaluation>(512)
    private val manualRulesUpdatedInSession = AtomicBoolean(false)

    private val _shieldConfig = MutableStateFlow(loadPersistedConfig())
    override val shieldConfig: StateFlow<ShieldConfig> = _shieldConfig.asStateFlow()

    private val _filterStats = MutableStateFlow(FilterStats())
    override val filterStats: StateFlow<FilterStats> = _filterStats.asStateFlow()

    override val dohStats: StateFlow<DohStats> = dohResolver.stats

    private val _blockedCount = MutableStateFlow(0)
    override val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    private val _videoAdSiteOverrides = MutableStateFlow(videoAdOverridesCache)
    override val videoAdSiteOverrides: StateFlow<Map<String, Boolean>> = _videoAdSiteOverrides.asStateFlow()

    private val _siteModuleOverrides = MutableStateFlow(siteModuleOverridesCache)
    override val siteModuleOverrides: StateFlow<Map<String, Map<ShieldModule, Boolean>>> = _siteModuleOverrides.asStateFlow()

    private val _allowedRedirectsBySite = MutableStateFlow(siteRedirectAllowlistCache)
    override val allowedRedirectsBySite: StateFlow<Map<String, Set<String>>> = _allowedRedirectsBySite.asStateFlow()

    override val allowlistedHosts: StateFlow<List<String>> = shieldAllowlistDao.observeHosts()
        .catch { emit(emptyList()) }
        .stateIn(ioScope, SharingStarted.Eagerly, emptyList())

    init {
        dohResolver.setDohMode(_shieldConfig.value.dohMode)
        ioScope.launch {
            runCatching {
                allowlistMutex.withLock {
                    ensureAllowlistLoadedLocked()
                }
                rulesMutex.withLock {
                    if (compiledRules === CompiledRuleSet.EMPTY) {
                        initializeRulesFromCacheOrAssets()
                    }
                }
                scheduleAutoSyncIfStale()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                DiagnosticLogger.record("Shield", "Error inicializando reglas de Shield", err)
            }
        }
    }

    private fun scheduleAutoSyncIfStale() {
        if (isRobolectricRuntime() || manualRulesUpdatedInSession.get()) return
        val sourceLabel = prefs.getString(KEY_SOURCE_LABEL, DEFAULT_SOURCE_LABEL) ?: DEFAULT_SOURCE_LABEL
        val isManagedSource = sourceLabel == DEFAULT_SOURCE_LABEL || sourceLabel == COMMUNITY_SOURCE_LABEL
        if (!isManagedSource) return
        val lastSyncAt = prefs.getLong(KEY_LAST_AUTO_SYNC_MILLIS, 0L)
        val now = System.currentTimeMillis()
        if (lastSyncAt > 0L && (now - lastSyncAt) < AUTO_SYNC_INTERVAL_MS) return

        ioScope.launch {
            kotlinx.coroutines.delay(2_500L)
            if (manualRulesUpdatedInSession.get()) return@launch
            syncCommunityFilterLists().onFailure { err ->
                if (err is CancellationException) throw err
                DiagnosticLogger.record("Shield", "Sincronización automática en segundo plano omitida", err)
            }
        }
    }

    private fun isRobolectricRuntime(): Boolean =
        android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
            android.os.Build.PRODUCT.equals("robolectric", ignoreCase = true)

    fun release() {
        ioScope.cancel()
    }

    private suspend fun ensureAllowlistLoadedLocked() {
        if (!allowlistInitialized) {
            allowlistHostCache = shieldAllowlistDao.getAllHostsSnapshot()
                .map { it.lowercase() }
                .toSet()
            allowlistInitialized = true
        }
    }

    private fun initializeRulesFromCacheOrAssets() {
        val content = if (activeRulesFile.exists() && activeRulesFile.length() > 0L) {
            activeRulesFile.readText()
        } else {
            val assetText = context.assets.open(DEFAULT_ASSET_NAME).bufferedReader().use { it.readText() }
            activeRulesFile.writeText(assetText)
            prefs.edit().putString(KEY_SOURCE_LABEL, DEFAULT_SOURCE_LABEL).apply()
            assetText
        }

        val parsed = RuleListParser.parse(content)
        compiledRules = parsed
        val sourceLabel = prefs.getString(KEY_SOURCE_LABEL, DEFAULT_SOURCE_LABEL) ?: DEFAULT_SOURCE_LABEL
        val lastUpdated = prefs.getString(KEY_LAST_UPDATED, "Base offline lista") ?: "Base offline lista"
        _filterStats.value = FilterStats(
            loadedHostRules = parsed.totalHostRules,
            loadedRedirectPatterns = parsed.totalRedirectRules,
            activeSourceLabel = sourceLabel,
            lastUpdatedLabel = lastUpdated,
            isUpdating = false
        )
    }

    override suspend fun setMasterShieldEnabled(enabled: Boolean) {
        updateConfig { current ->
            if (enabled) ShieldConfig.strict(current.dohMode) else ShieldConfig.disabled(current.dohMode)
        }
    }

    override suspend fun applyProtectionMode(mode: ShieldProtectionMode) {
        when (mode) {
            ShieldProtectionMode.BALANCED -> updateConfig { current -> ShieldConfig.balanced(current.dohMode) }
            ShieldProtectionMode.STRICT -> updateConfig { current -> ShieldConfig.strict(current.dohMode) }
            ShieldProtectionMode.OFF -> updateConfig { current -> ShieldConfig.disabled(current.dohMode) }
            ShieldProtectionMode.CUSTOM -> Unit
        }
    }

    override suspend fun setBlockAds(enabled: Boolean) {
        updateConfig { it.copy(blockAds = enabled) }
    }

    override suspend fun setAntiAdblockDefuserEnabled(enabled: Boolean) {
        updateConfig { it.copy(enableAntiAdblockDefuser = enabled) }
    }

    override suspend fun setDohMode(mode: ShieldDohMode) {
        updateConfig { it.copy(dohMode = mode) }
    }

    override suspend fun setBlockPopups(enabled: Boolean) {
        updateConfig { it.copy(blockPopups = enabled) }
    }

    override suspend fun setBlockBackgroundTabs(enabled: Boolean) {
        updateConfig { it.copy(blockBackgroundTabs = enabled) }
    }

    override suspend fun setBlockClickRedirects(enabled: Boolean) {
        updateConfig { it.copy(blockClickRedirects = enabled) }
    }

    override suspend fun setBlockVideoPlayAds(enabled: Boolean) {
        updateConfig { it.copy(blockVideoPlayAds = enabled) }
    }

    override suspend fun setBlockStrictNetwork(enabled: Boolean) {
        updateConfig { it.copy(blockStrictNetwork = enabled) }
    }

    override suspend fun setBlockTrackers(enabled: Boolean) {
        updateConfig { it.copy(blockTrackers = enabled) }
    }

    override suspend fun setBlockThirdPartyCookies(enabled: Boolean) {
        updateConfig { it.copy(blockThirdPartyCookies = enabled) }
    }

    override suspend fun setBlockFingerprinting(enabled: Boolean) {
        updateConfig { it.copy(blockFingerprinting = enabled) }
    }

    override suspend fun loadRulesFromUrl(sourceUrl: String): Result<FilterUpdateResult> =
        withContext(Dispatchers.IO) {
            val trimmed = sourceUrl.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return@withContext Result.failure(
                    IllegalArgumentException("La URL debe comenzar con http:// o https://")
                )
            }
            _filterStats.update { it.copy(isUpdating = true) }

            runCatching {
                val content = downloadTextBounded(trimmed, MAX_SINGLE_FILTER_BYTES)
                manualRulesUpdatedInSession.set(true)
                rulesMutex.withLock {
                    applyAndPersistRules(content, trimmed)
                }
            }.onFailure {
                _filterStats.update { it.copy(isUpdating = false) }
            }
        }

    override suspend fun loadRulesFromFile(filePath: String): Result<FilterUpdateResult> =
        withContext(Dispatchers.IO) {
            val trimmed = filePath.trim()
            if (trimmed.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Ruta o URI de archivo vacía"))
            }
            _filterStats.update { it.copy(isUpdating = true) }

            runCatching {
                val (content, displayName) = if (trimmed.startsWith("content://")) {
                    val uri = Uri.parse(trimmed)
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText()
                    } ?: error("No se pudo abrir el archivo seleccionado")
                    text to (uri.lastPathSegment ?: "Archivo local")
                } else {
                    val file = File(trimmed)
                    if (!file.exists() || !file.isFile) {
                        error("Archivo no encontrado: $trimmed")
                    }
                    file.readText() to file.name
                }
                manualRulesUpdatedInSession.set(true)
                rulesMutex.withLock {
                    applyAndPersistRules(content, displayName)
                }
            }.onFailure {
                _filterStats.update { it.copy(isUpdating = false) }
            }
        }

    override suspend fun updateAllFilterLists(): Result<FilterUpdateResult> {
        val currentSource = _filterStats.value.activeSourceLabel
        return if (currentSource.startsWith("http://", ignoreCase = true) ||
            currentSource.startsWith("https://", ignoreCase = true)
        ) {
            loadRulesFromUrl(currentSource)
        } else {
            syncCommunityFilterLists()
        }
    }

    suspend fun syncCommunityFilterLists(): Result<FilterUpdateResult> =
        withContext(Dispatchers.IO) {
            _filterStats.update { it.copy(isUpdating = true) }
            runCatching {
                val baseAssetText = runCatching {
                    context.assets.open(DEFAULT_ASSET_NAME).bufferedReader().use { it.readText() }
                }.getOrDefault("")

                val downloadedSections = mutableListOf<String>()
                var syncedSourcesCount = 0
                COMMUNITY_FILTER_LIST_URLS.forEach { (label, url) ->
                    runCatching {
                        downloadTextBounded(url, MAX_COMMUNITY_LIST_BYTES)
                    }.onSuccess { text ->
                        if (text.isNotBlank()) {
                            downloadedSections += "! --- $label ---\n$text"
                            syncedSourcesCount += 1
                        }
                    }
                }

                if (syncedSourcesCount == 0) {
                    error("No se pudieron descargar las listas AdGuard DNS / EasyList / EasyPrivacy")
                }

                val mergedContent = buildString {
                    if (baseAssetText.isNotBlank()) {
                        appendLine(baseAssetText)
                    }
                    downloadedSections.forEach { section ->
                        appendLine(section)
                    }
                }

                rulesMutex.withLock {
                    prefs.edit().putLong(KEY_LAST_AUTO_SYNC_MILLIS, System.currentTimeMillis()).apply()
                    applyAndPersistRules(mergedContent, COMMUNITY_SOURCE_LABEL)
                }
            }.onFailure {
                _filterStats.update { it.copy(isUpdating = false) }
            }
        }

    private fun downloadTextBounded(sourceUrl: String, maxBytes: Int): String {
        val connection = (URL(sourceUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PlexohShield/1.0")
            setRequestProperty("Accept", "text/plain, */*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                error("HTTP $code al descargar lista de filtros")
            }
            return readStreamBounded(connection.inputStream, maxBytes)
        } finally {
            connection.disconnect()
        }
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Int): String {
        val buffer = ByteArray(16_384)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        input.use { stream ->
            while (total < maxBytes) {
                val remaining = maxBytes - total
                val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    override suspend fun resetToDefaultRules(): Result<FilterUpdateResult> =
        withContext(Dispatchers.IO) {
            _filterStats.update { it.copy(isUpdating = true) }
            runCatching {
                val assetText = context.assets.open(DEFAULT_ASSET_NAME).bufferedReader().use { it.readText() }
                manualRulesUpdatedInSession.set(true)
                rulesMutex.withLock {
                    applyAndPersistRules(assetText, DEFAULT_SOURCE_LABEL)
                }
            }.onFailure {
                _filterStats.update { it.copy(isUpdating = false) }
            }
        }

    override suspend fun addToAllowlist(hostOrUrl: String) {
        val normalized = normalizeAllowlistHost(hostOrUrl) ?: return
        allowlistMutex.withLock {
            ensureAllowlistLoadedLocked()
            allowlistHostCache = allowlistHostCache + normalized
            evaluationCache.clear()
            shieldAllowlistDao.insertHost(ShieldAllowlistEntity(host = normalized))
        }
    }

    override suspend fun removeFromAllowlist(hostOrUrl: String) {
        val normalized = normalizeAllowlistHost(hostOrUrl) ?: return
        allowlistMutex.withLock {
            ensureAllowlistLoadedLocked()
            allowlistHostCache = allowlistHostCache - normalized
            evaluationCache.clear()
            shieldAllowlistDao.deleteHost(normalized)
        }
    }

    override fun isHostAllowlisted(hostOrUrl: String?): Boolean {
        val clean = normalizeAllowlistHost(hostOrUrl) ?: return false
        val cache = allowlistHostCache
        if (cache.isEmpty()) return false
        var candidate = clean
        while (true) {
            if (candidate in cache) return true
            val dotIndex = candidate.indexOf('.')
            if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
            candidate = candidate.substring(dotIndex + 1)
        }
        return false
    }

    private fun normalizeAllowlistHost(hostOrUrl: String?): String? {
        val raw = hostOrUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val extracted = if (raw.contains("://")) {
            DomainUtils.extractHost(raw)
        } else {
            DomainUtils.extractHost("https://$raw")
        }
        return (extracted ?: raw)
            .trim()
            .lowercase()
            .removePrefix("www.")
            .substringBefore('/')
            .substringBefore(':')
            .takeIf { it.contains('.') }
    }

    override suspend fun setSiteModuleBlocking(hostOrUrl: String, module: ShieldModule, enabled: Boolean) {
        val normalized = normalizeAllowlistHost(hostOrUrl) ?: return
        overridesMutex.withLock {
            val currentMap = siteModuleOverridesCache
            val updatedSiteMap = if (enabled) {
                var wasAllowlisted = false
                allowlistMutex.withLock {
                    ensureAllowlistLoadedLocked()
                    if (isHostAllowlisted(normalized)) {
                        wasAllowlisted = true
                        removeMatchingAllowlistEntriesLocked(normalized)
                    }
                }
                if (wasAllowlisted) {
                    val existing = currentMap[normalized].orEmpty()
                    ShieldModule.entries.associateWith { m ->
                        if (m == module) true else existing[m] ?: false
                    }
                } else {
                    currentMap[normalized].orEmpty() + (module to true)
                }
            } else {
                currentMap[normalized].orEmpty() + (module to false)
            }
            val updatedAll = currentMap + (normalized to updatedSiteMap)
            applySiteModuleOverridesUpdate(updatedAll)
        }
    }

    override suspend fun clearSiteModuleOverrides(hostOrUrl: String) {
        val normalized = normalizeAllowlistHost(hostOrUrl) ?: return
        overridesMutex.withLock {
            if (normalized !in siteModuleOverridesCache) return
            applySiteModuleOverridesUpdate(siteModuleOverridesCache - normalized)
        }
    }

    override fun isModuleBlockingActiveForSite(hostOrUrl: String?, module: ShieldModule): Boolean {
        val clean = normalizeAllowlistHost(hostOrUrl)
        if (clean != null) {
            if (isHostAllowlisted(clean)) return false
            resolveModuleOverrideForCleanHost(clean, module)?.let { return it }
        }
        return _shieldConfig.value.isEnabled(module)
    }

    override fun getEffectiveConfigForSite(hostOrUrl: String?): ShieldConfig {
        val base = _shieldConfig.value
        val clean = normalizeAllowlistHost(hostOrUrl) ?: return base
        if (isHostAllowlisted(clean)) {
            return ShieldConfig.disabled(ShieldDohMode.OFF)
        }
        return ShieldConfig(
            blockAds = resolveModuleOverrideForCleanHost(clean, ShieldModule.ADS) ?: base.blockAds,
            blockPopups = resolveModuleOverrideForCleanHost(clean, ShieldModule.POPUPS) ?: base.blockPopups,
            blockBackgroundTabs = resolveModuleOverrideForCleanHost(clean, ShieldModule.BACKGROUND_TABS) ?: base.blockBackgroundTabs,
            blockClickRedirects = resolveModuleOverrideForCleanHost(clean, ShieldModule.CLICK_REDIRECTS) ?: base.blockClickRedirects,
            blockVideoPlayAds = resolveModuleOverrideForCleanHost(clean, ShieldModule.VIDEO_PLAY_ADS) ?: base.blockVideoPlayAds,
            blockStrictNetwork = resolveModuleOverrideForCleanHost(clean, ShieldModule.STRICT_NETWORK) ?: base.blockStrictNetwork,
            blockTrackers = resolveModuleOverrideForCleanHost(clean, ShieldModule.TRACKERS) ?: base.blockTrackers,
            blockThirdPartyCookies = resolveModuleOverrideForCleanHost(clean, ShieldModule.THIRD_PARTY_COOKIES) ?: base.blockThirdPartyCookies,
            blockFingerprinting = resolveModuleOverrideForCleanHost(clean, ShieldModule.FINGERPRINTING) ?: base.blockFingerprinting,
            enableAntiAdblockDefuser = resolveModuleOverrideForCleanHost(clean, ShieldModule.ANTI_ADBLOCK) ?: base.enableAntiAdblockDefuser,
            dohMode = base.dohMode
        )
    }

    override fun hasSiteOverrides(hostOrUrl: String?): Boolean {
        val clean = normalizeAllowlistHost(hostOrUrl) ?: return false
        val overrides = siteModuleOverridesCache
        if (overrides.isNotEmpty()) {
            var candidate = clean
            while (true) {
                if (overrides[candidate]?.isNotEmpty() == true) return true
                val dotIndex = candidate.indexOf('.')
                if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                candidate = candidate.substring(dotIndex + 1)
            }
        }
        val redirects = siteRedirectAllowlistCache
        if (redirects.isNotEmpty()) {
            var candidate = clean
            while (true) {
                if (redirects[candidate]?.isNotEmpty() == true) return true
                val dotIndex = candidate.indexOf('.')
                if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                candidate = candidate.substring(dotIndex + 1)
            }
        }
        return false
    }

    private suspend fun removeMatchingAllowlistEntriesLocked(cleanHost: String) {
        val matchedHosts = buildList {
            var candidate = cleanHost
            val cache = allowlistHostCache
            while (true) {
                if (candidate in cache) add(candidate)
                val dotIndex = candidate.indexOf('.')
                if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                candidate = candidate.substring(dotIndex + 1)
            }
        }
        if (matchedHosts.isNotEmpty()) {
            allowlistHostCache = allowlistHostCache - matchedHosts.toSet()
            matchedHosts.forEach { shieldAllowlistDao.deleteHost(it) }
        }
    }

    private fun resolveModuleOverrideForCleanHost(clean: String, module: ShieldModule): Boolean? {
        val overrides = siteModuleOverridesCache
        if (overrides.isEmpty()) return null
        var candidate = clean
        while (true) {
            overrides[candidate]?.get(module)?.let { return it }
            val dotIndex = candidate.indexOf('.')
            if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
            candidate = candidate.substring(dotIndex + 1)
        }
        return null
    }

    private fun applySiteModuleOverridesUpdate(updated: Map<String, Map<ShieldModule, Boolean>>) {
        siteModuleOverridesCache = updated
        _siteModuleOverrides.value = updated
        val videoMap = extractVideoAdOverrides(updated)
        videoAdOverridesCache = videoMap
        _videoAdSiteOverrides.value = videoMap
        evaluationCache.clear()
        persistSiteModuleOverrides(updated, videoMap)
    }

    override suspend fun setVideoPlayAdBlockingForSite(hostOrUrl: String, enabled: Boolean) {
        setSiteModuleBlocking(hostOrUrl, ShieldModule.VIDEO_PLAY_ADS, enabled)
    }

    override suspend fun clearVideoPlayAdBlockingOverrideForSite(hostOrUrl: String) {
        val normalized = normalizeAllowlistHost(hostOrUrl) ?: return
        overridesMutex.withLock {
            val existing = siteModuleOverridesCache[normalized] ?: return
            val updatedSite = existing - ShieldModule.VIDEO_PLAY_ADS
            val updatedAll = if (updatedSite.isEmpty()) {
                siteModuleOverridesCache - normalized
            } else {
                siteModuleOverridesCache + (normalized to updatedSite)
            }
            applySiteModuleOverridesUpdate(updatedAll)
        }
    }

    override fun isVideoPlayAdBlockingActiveForSite(hostOrUrl: String?): Boolean =
        isModuleBlockingActiveForSite(hostOrUrl, ShieldModule.VIDEO_PLAY_ADS)

    override fun evaluateRequest(
        url: String,
        pageHost: String?,
        isThirdParty: Boolean,
        resourceType: ShieldResourceType
    ): ShieldEvaluation {
        if (!isModuleBlockingActiveForSite(pageHost, ShieldModule.ADS)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val reqHost = DomainUtils.extractHost(url)
        if (isHostAllowlisted(pageHost) || isHostAllowlisted(reqHost)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val cacheKey = buildEvaluationCacheKey("AD", url, pageHost, isThirdParty, resourceType)
        evaluationCache[cacheKey]?.let { return it }

        val matchedRule = compiledRules.matchesAdOrTracker(
            url = url,
            host = reqHost,
            isThirdParty = isThirdParty,
            resourceType = resourceType,
            pageHost = pageHost
        )
        val result = if (matchedRule != null) {
            ShieldEvaluation(
                shouldBlock = true,
                reason = if (isThirdParty) BlockReason.TRACKER else BlockReason.AD_HOST,
                matchedRule = matchedRule
            )
        } else {
            ShieldEvaluation(shouldBlock = false)
        }
        cacheEvaluationResult(cacheKey, result)
        return result
    }

    override fun getCosmeticSelectorsForSite(hostOrUrl: String?): List<String> {
        if (!isModuleBlockingActiveForSite(hostOrUrl, ShieldModule.ADS)) {
            return emptyList()
        }
        if (isHostAllowlisted(hostOrUrl)) {
            return emptyList()
        }
        return compiledRules.cosmeticSelectorsForSite(normalizeAllowlistHost(hostOrUrl))
    }

    override fun isHostBlockedByDoh(host: String?, pageHost: String?, isThirdParty: Boolean): Boolean {
        if (!isThirdParty) return false
        if (_shieldConfig.value.dohMode != ShieldDohMode.ADGUARD_DOH) return false
        if (isHostAllowlisted(pageHost) || isHostAllowlisted(host)) return false
        return dohResolver.isDomainBlockedByDoh(host)
    }

    private fun buildEvaluationCacheKey(
        prefix: String,
        url: String,
        pageHost: String?,
        isThirdParty: Boolean,
        resourceType: ShieldResourceType
    ): String = "$prefix|${pageHost.orEmpty()}|$isThirdParty|${resourceType.ordinal}|$url"

    private fun cacheEvaluationResult(key: String, evaluation: ShieldEvaluation) {
        if (evaluationCache.size >= MAX_EVALUATION_CACHE_ENTRIES) {
            evaluationCache.clear()
        }
        evaluationCache[key] = evaluation
    }

    override fun evaluateTrackerRequest(
        url: String,
        pageHost: String?,
        isThirdParty: Boolean
    ): ShieldEvaluation {
        if (!isModuleBlockingActiveForSite(pageHost, ShieldModule.TRACKERS)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val reqHost = DomainUtils.extractHost(url)
        if (isHostAllowlisted(pageHost) || isHostAllowlisted(reqHost)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val matchedTrackerHost = reqHost?.let { host ->
            TRACKER_HOSTS.firstOrNull { tracker ->
                host == tracker || host.endsWith(".$tracker")
            }
        }
        if (matchedTrackerHost != null) {
            return ShieldEvaluation(
                shouldBlock = true,
                reason = BlockReason.TRACKER,
                matchedRule = matchedTrackerHost
            )
        }
        val lowerUrl = url.lowercase(Locale.US)
        if (TRACKER_EXPLICIT_SCRIPT_REGEX.containsMatchIn(lowerUrl) ||
            (isThirdParty && TRACKER_URL_REGEX.containsMatchIn(lowerUrl))
        ) {
            return ShieldEvaluation(
                shouldBlock = true,
                reason = BlockReason.TRACKER,
                matchedRule = "tracker_pattern"
            )
        }
        return ShieldEvaluation(shouldBlock = false)
    }

    override fun evaluateVideoAdRequest(
        url: String,
        pageHost: String?,
        isThirdParty: Boolean
    ): ShieldEvaluation {
        val reqHost = DomainUtils.extractHost(url)
        if (isHostAllowlisted(pageHost) || isHostAllowlisted(reqHost)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        if (!isVideoPlayAdBlockingActiveForSite(pageHost)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val lowerUrl = url.lowercase(Locale.US)
        val matchedHost = reqHost?.let { host ->
            VIDEO_AD_HOSTS.firstOrNull { adHost ->
                host == adHost || host.endsWith(".$adHost")
            }
        }
        if (matchedHost != null) {
            return ShieldEvaluation(
                shouldBlock = true,
                reason = BlockReason.VIDEO_AD,
                matchedRule = matchedHost
            )
        }
        if (YOUTUBE_VIDEO_AD_URL_REGEX.containsMatchIn(lowerUrl)) {
            return ShieldEvaluation(
                shouldBlock = true,
                reason = BlockReason.VIDEO_AD,
                matchedRule = "youtube_video_ad"
            )
        }
        if ((isThirdParty || VAST_VMAP_EXPLICIT_REGEX.containsMatchIn(lowerUrl)) &&
            VIDEO_AD_TAG_REGEX.containsMatchIn(lowerUrl)
        ) {
            return ShieldEvaluation(
                shouldBlock = true,
                reason = BlockReason.VIDEO_AD,
                matchedRule = "video_ad_tag"
            )
        }
        return ShieldEvaluation(shouldBlock = false)
    }

    override fun evaluateRedirect(
        sourceUrl: String,
        targetUrl: String,
        hasUserGesture: Boolean
    ): Boolean {
        val targetHost = DomainUtils.extractHost(targetUrl)
        val sourceHost = DomainUtils.extractHost(sourceUrl)
        if (isHostAllowlisted(sourceHost) || isHostAllowlisted(targetHost)) {
            return false
        }
        if (isPersistentRedirectAllowed(sourceUrl, targetUrl)) {
            return false
        }
        val siteConfig = getEffectiveConfigForSite(sourceUrl)

        if (!hasUserGesture && siteConfig.blockPopups) {
            return true
        }
        if (!siteConfig.blockClickRedirects) {
            return false
        }
        if (compiledRules.matchesRedirectBlacklist(targetUrl, targetHost)) {
            return true
        }
        val matchedAd = compiledRules.matchesAdOrTracker(targetUrl, targetHost)
        return matchedAd != null
    }

    override fun allowTemporaryRedirect(targetUrl: String) {
        temporaryAllowedRedirects.add(targetUrl)
    }

    override fun consumeTemporaryRedirectIfAllowed(targetUrl: String): Boolean =
        temporaryAllowedRedirects.remove(targetUrl)

    override fun allowPersistentRedirect(sourceUrl: String?, targetUrl: String) {
        val targetHost = normalizeAllowlistHost(targetUrl) ?: run {
            temporaryAllowedRedirects.add(targetUrl)
            return
        }
        val sourceKey = normalizeRedirectSourceKey(sourceUrl) ?: GLOBAL_REDIRECT_SOURCE_KEY
        synchronized(redirectExceptionsLock) {
            val current = siteRedirectAllowlistCache
            val updatedTargets = current[sourceKey].orEmpty() + targetHost
            val updatedMap = current + (sourceKey to updatedTargets)
            applyRedirectAllowlistUpdateLocked(updatedMap)
        }
    }

    override fun isPersistentRedirectAllowed(sourceUrl: String?, targetUrl: String): Boolean {
        val targetHost = normalizeAllowlistHost(targetUrl) ?: return false
        val cache = siteRedirectAllowlistCache
        if (cache.isEmpty()) return false

        if (matchesAllowedTargetSet(cache[GLOBAL_REDIRECT_SOURCE_KEY], targetHost)) {
            return true
        }

        val sourceHost = normalizeAllowlistHost(sourceUrl) ?: return false
        var candidate = sourceHost
        while (true) {
            if (matchesAllowedTargetSet(cache[candidate], targetHost)) {
                return true
            }
            val dotIndex = candidate.indexOf('.')
            if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
            candidate = candidate.substring(dotIndex + 1)
        }
        return false
    }

    override suspend fun clearPersistentRedirectsForSite(hostOrUrl: String) {
        val cleanHost = normalizeAllowlistHost(hostOrUrl) ?: return
        val sourceKey = normalizeRedirectSourceKey(cleanHost)
        withContext(Dispatchers.IO) {
            synchronized(redirectExceptionsLock) {
                val keysToRemove = buildSet {
                    add(cleanHost)
                    if (sourceKey != null) add(sourceKey)
                    var candidate = cleanHost
                    while (true) {
                        add(candidate)
                        val dotIndex = candidate.indexOf('.')
                        if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                        candidate = candidate.substring(dotIndex + 1)
                    }
                }
                val updatedMap = siteRedirectAllowlistCache - keysToRemove
                if (updatedMap.size != siteRedirectAllowlistCache.size) {
                    applyRedirectAllowlistUpdateLocked(updatedMap)
                }
            }
        }
    }

    private fun normalizeRedirectSourceKey(sourceUrl: String?): String? {
        val clean = normalizeAllowlistHost(sourceUrl) ?: return null
        val isIpv4 = clean.all { it.isDigit() || it == '.' }
        return if (isIpv4) clean else (DomainUtils.registrableDomain(clean) ?: clean)
    }

    private fun matchesAllowedTargetSet(allowedTargets: Set<String>?, targetHost: String): Boolean {
        if (allowedTargets.isNullOrEmpty()) return false
        return allowedTargets.any { allowed ->
            targetHost == allowed || targetHost.endsWith(".$allowed")
        }
    }

    private fun applyRedirectAllowlistUpdateLocked(updated: Map<String, Set<String>>) {
        siteRedirectAllowlistCache = updated
        _allowedRedirectsBySite.value = updated
        persistRedirectAllowlist(updated)
    }

    override fun recordBlockedEvent(reason: BlockReason, url: String) {
        if (reason != BlockReason.ALLOWED) {
            _blockedCount.update { it + 1 }
        }
    }

    override fun resetBlockedCount() {
        _blockedCount.value = 0
    }

    private fun applyAndPersistRules(content: String, sourceLabel: String): FilterUpdateResult {
        val parsed = RuleListParser.parse(content)
        if (parsed.totalHostRules == 0 && parsed.totalRedirectRules == 0) {
            error("El archivo o lista no contiene reglas válidas")
        }
        activeRulesFile.writeText(content)
        compiledRules = parsed
        evaluationCache.clear()

        val timestamp = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
        prefs.edit()
            .putString(KEY_SOURCE_LABEL, sourceLabel)
            .putString(KEY_LAST_UPDATED, "Actualizado $timestamp")
            .apply()

        _filterStats.value = FilterStats(
            loadedHostRules = parsed.totalHostRules,
            loadedRedirectPatterns = parsed.totalRedirectRules,
            activeSourceLabel = sourceLabel,
            lastUpdatedLabel = "Actualizado $timestamp",
            isUpdating = false
        )
        return FilterUpdateResult(
            rulesLoaded = parsed.totalHostRules,
            redirectPatternsLoaded = parsed.totalRedirectRules,
            source = sourceLabel,
            summaryMessage = "Filtros actualizados: ${parsed.totalHostRules} reglas y ${parsed.totalRedirectRules} anti-redirección"
        )
    }

    override suspend fun exportShieldBackupJson(): JSONObject = withContext(Dispatchers.IO) {
        val currentConfig = _shieldConfig.value
        val allowlist = shieldAllowlistDao.getAllHostsSnapshot()
        val overridesObj = JSONObject().apply {
            siteModuleOverridesCache.forEach { (host, modules) ->
                if (modules.isNotEmpty()) {
                    put(
                        host,
                        JSONObject().apply {
                            modules.forEach { (module, enabled) ->
                                put(module.name, enabled)
                            }
                        }
                    )
                }
            }
        }
        val redirectAllowlistObj = JSONObject().apply {
            siteRedirectAllowlistCache.forEach { (sourceHost, targets) ->
                if (targets.isNotEmpty()) {
                    put(sourceHost, JSONArray(targets.toList()))
                }
            }
        }
        val stats = _filterStats.value
        JSONObject().apply {
            put(
                "globalConfig",
                JSONObject().apply {
                    put("blockAds", currentConfig.blockAds)
                    put("blockPopups", currentConfig.blockPopups)
                    put("blockBackgroundTabs", currentConfig.blockBackgroundTabs)
                    put("blockClickRedirects", currentConfig.blockClickRedirects)
                    put("blockVideoPlayAds", currentConfig.blockVideoPlayAds)
                    put("blockStrictNetwork", currentConfig.blockStrictNetwork)
                    put("blockTrackers", currentConfig.blockTrackers)
                    put("blockThirdPartyCookies", currentConfig.blockThirdPartyCookies)
                    put("blockFingerprinting", currentConfig.blockFingerprinting)
                    put("enableAntiAdblockDefuser", currentConfig.enableAntiAdblockDefuser)
                    put("dohMode", currentConfig.dohMode.name)
                }
            )
            put("allowlist", JSONArray(allowlist))
            put("siteOverrides", overridesObj)
            put("siteRedirectAllowlist", redirectAllowlistObj)
            put("activeSourceLabel", stats.activeSourceLabel)
            put("lastUpdatedLabel", stats.lastUpdatedLabel)
            if (stats.activeSourceLabel != DEFAULT_SOURCE_LABEL &&
                activeRulesFile.exists() &&
                activeRulesFile.length() in 1L..2_000_000L
            ) {
                runCatching { activeRulesFile.readText() }.getOrNull()?.let { customRules ->
                    put("customRulesContent", customRules)
                }
            }
        }
    }

    override suspend fun importShieldBackupJson(obj: JSONObject): Int = withContext(Dispatchers.IO) {
        var imported = 0
        obj.optJSONObject("globalConfig")?.let { cfg ->
            updateConfig { current ->
                val rawDoh = cfg.optString("dohMode", current.dohMode.name)
                val parsedDoh = runCatching { ShieldDohMode.valueOf(rawDoh) }.getOrDefault(current.dohMode)
                ShieldConfig(
                    blockAds = cfg.optBoolean("blockAds", current.blockAds),
                    blockPopups = cfg.optBoolean("blockPopups", current.blockPopups),
                    blockBackgroundTabs = cfg.optBoolean("blockBackgroundTabs", current.blockBackgroundTabs),
                    blockClickRedirects = cfg.optBoolean("blockClickRedirects", current.blockClickRedirects),
                    blockVideoPlayAds = cfg.optBoolean("blockVideoPlayAds", current.blockVideoPlayAds),
                    blockStrictNetwork = cfg.optBoolean("blockStrictNetwork", current.blockStrictNetwork),
                    blockTrackers = cfg.optBoolean("blockTrackers", current.blockTrackers),
                    blockThirdPartyCookies = cfg.optBoolean("blockThirdPartyCookies", current.blockThirdPartyCookies),
                    blockFingerprinting = cfg.optBoolean("blockFingerprinting", current.blockFingerprinting),
                    enableAntiAdblockDefuser = cfg.optBoolean("enableAntiAdblockDefuser", current.enableAntiAdblockDefuser),
                    dohMode = parsedDoh
                )
            }
            imported += 1
        }

        obj.optJSONArray("allowlist")?.let { arr ->
            val hosts = (0 until arr.length())
                .mapNotNull { idx -> normalizeAllowlistHost(arr.optString(idx)) }
                .distinct()
            if (hosts.isNotEmpty()) {
                allowlistMutex.withLock {
                    ensureAllowlistLoadedLocked()
                    allowlistHostCache = allowlistHostCache + hosts
                    shieldAllowlistDao.insertAll(hosts.map { ShieldAllowlistEntity(host = it) })
                }
                imported += hosts.size
            }
        }

        obj.optJSONObject("siteOverrides")?.let { overridesObj ->
            overridesMutex.withLock {
                val merged = siteModuleOverridesCache.mapValues { (_, m) -> m.toMutableMap() }.toMutableMap()
                val keys = overridesObj.keys()
                var siteCount = 0
                while (keys.hasNext()) {
                    val rawHost = keys.next()
                    val normalized = normalizeAllowlistHost(rawHost) ?: continue
                    val moduleObj = overridesObj.optJSONObject(rawHost) ?: continue
                    val siteMap = merged.getOrPut(normalized) { linkedMapOf() }
                    var changed = false
                    ShieldModule.entries.forEach { module ->
                        if (moduleObj.has(module.name)) {
                            siteMap[module] = moduleObj.optBoolean(module.name, true)
                            changed = true
                        }
                    }
                    if (changed) siteCount += 1
                }
                if (siteCount > 0) {
                    applySiteModuleOverridesUpdate(merged.mapValues { (_, v) -> v.toMap() })
                    imported += siteCount
                }
            }
        }

        obj.optJSONObject("siteRedirectAllowlist")?.let { redirectsObj ->
            synchronized(redirectExceptionsLock) {
                val merged = siteRedirectAllowlistCache.mapValues { (_, s) -> s.toMutableSet() }.toMutableMap()
                val keys = redirectsObj.keys()
                var count = 0
                while (keys.hasNext()) {
                    val rawSource = keys.next()
                    val sourceKey = if (rawSource == GLOBAL_REDIRECT_SOURCE_KEY) {
                        GLOBAL_REDIRECT_SOURCE_KEY
                    } else {
                        normalizeRedirectSourceKey(rawSource) ?: continue
                    }
                    val arr = redirectsObj.optJSONArray(rawSource) ?: continue
                    val targets = (0 until arr.length())
                        .mapNotNull { idx -> normalizeAllowlistHost(arr.optString(idx)) }
                    if (targets.isNotEmpty()) {
                        merged.getOrPut(sourceKey) { linkedSetOf() }.addAll(targets)
                        count += targets.size
                    }
                }
                if (count > 0) {
                    applyRedirectAllowlistUpdateLocked(merged.mapValues { (_, v) -> v.toSet() })
                    imported += count
                }
            }
        }

        val customRules = obj.optString("customRulesContent").takeIf { it.isNotBlank() && it != "null" }
        if (customRules != null) {
            val sourceLabel = obj.optString("activeSourceLabel").ifBlank { "Respaldo restaurado" }
            runCatching {
                rulesMutex.withLock {
                    applyAndPersistRules(customRules, sourceLabel)
                }
            }.onSuccess {
                imported += 1
            }
        }
        imported
    }

    private fun updateConfig(transform: (ShieldConfig) -> ShieldConfig) {
        evaluationCache.clear()
        _shieldConfig.update { current ->
            val updated = transform(current)
            dohResolver.setDohMode(updated.dohMode)
            prefs.edit()
                .putBoolean(KEY_BLOCK_ADS, updated.blockAds)
                .putBoolean(KEY_BLOCK_POPUPS, updated.blockPopups)
                .putBoolean(KEY_BLOCK_BG_TABS, updated.blockBackgroundTabs)
                .putBoolean(KEY_BLOCK_REDIRECTS, updated.blockClickRedirects)
                .putBoolean(KEY_BLOCK_VIDEO_PLAY_ADS, updated.blockVideoPlayAds)
                .putBoolean(KEY_BLOCK_STRICT_NETWORK, updated.blockStrictNetwork)
                .putBoolean(KEY_BLOCK_TRACKERS, updated.blockTrackers)
                .putBoolean(KEY_BLOCK_THIRD_PARTY_COOKIES, updated.blockThirdPartyCookies)
                .putBoolean(KEY_BLOCK_FINGERPRINTING, updated.blockFingerprinting)
                .putBoolean(KEY_ENABLE_ANTI_ADBLOCK, updated.enableAntiAdblockDefuser)
                .putString(KEY_DOH_MODE, updated.dohMode.name)
                .apply()
            updated
        }
    }

    private fun loadPersistedConfig(): ShieldConfig {
        val rawDoh = prefs.getString(KEY_DOH_MODE, ShieldDohMode.OFF.name) ?: ShieldDohMode.OFF.name
        val parsedDoh = runCatching { ShieldDohMode.valueOf(rawDoh) }.getOrDefault(ShieldDohMode.OFF)
        return ShieldConfig(
            blockAds = prefs.getBoolean(KEY_BLOCK_ADS, true),
            blockPopups = prefs.getBoolean(KEY_BLOCK_POPUPS, true),
            blockBackgroundTabs = prefs.getBoolean(KEY_BLOCK_BG_TABS, true),
            blockClickRedirects = prefs.getBoolean(KEY_BLOCK_REDIRECTS, true),
            blockVideoPlayAds = prefs.getBoolean(KEY_BLOCK_VIDEO_PLAY_ADS, true),
            blockStrictNetwork = prefs.getBoolean(KEY_BLOCK_STRICT_NETWORK, false),
            blockTrackers = prefs.getBoolean(KEY_BLOCK_TRACKERS, true),
            blockThirdPartyCookies = prefs.getBoolean(KEY_BLOCK_THIRD_PARTY_COOKIES, true),
            blockFingerprinting = prefs.getBoolean(KEY_BLOCK_FINGERPRINTING, false),
            enableAntiAdblockDefuser = prefs.getBoolean(KEY_ENABLE_ANTI_ADBLOCK, true),
            dohMode = parsedDoh
        )
    }

    private fun loadPersistedSiteModuleOverrides(): Map<String, Map<ShieldModule, Boolean>> {
        val merged = linkedMapOf<String, LinkedHashMap<ShieldModule, Boolean>>()

        prefs.getString(KEY_VIDEO_AD_SITE_OVERRIDES, null)?.let { rawLegacy ->
            runCatching {
                val obj = JSONObject(rawLegacy)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val normalized = normalizeAllowlistHost(key) ?: continue
                    val siteMap = merged.getOrPut(normalized) { linkedMapOf() }
                    siteMap[ShieldModule.VIDEO_PLAY_ADS] = obj.optBoolean(key, true)
                }
            }
        }

        prefs.getString(KEY_SITE_MODULE_OVERRIDES, null)?.let { rawModules ->
            runCatching {
                val obj = JSONObject(rawModules)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val normalized = normalizeAllowlistHost(key) ?: continue
                    val moduleObj = obj.optJSONObject(key) ?: continue
                    val siteMap = merged.getOrPut(normalized) { linkedMapOf() }
                    ShieldModule.entries.forEach { module ->
                        if (moduleObj.has(module.name)) {
                            siteMap[module] = moduleObj.optBoolean(module.name, true)
                        }
                    }
                }
            }
        }

        return merged.mapValues { (_, v) -> v.toMap() }
    }

    private fun extractVideoAdOverrides(all: Map<String, Map<ShieldModule, Boolean>>): Map<String, Boolean> =
        buildMap {
            all.forEach { (host, modules) ->
                modules[ShieldModule.VIDEO_PLAY_ADS]?.let { put(host, it) }
            }
        }

    private fun persistSiteModuleOverrides(
        all: Map<String, Map<ShieldModule, Boolean>>,
        videoOverrides: Map<String, Boolean>
    ) {
        val allObj = JSONObject()
        all.forEach { (host, modules) ->
            if (modules.isNotEmpty()) {
                val moduleObj = JSONObject()
                modules.forEach { (module, enabled) ->
                    moduleObj.put(module.name, enabled)
                }
                allObj.put(host, moduleObj)
            }
        }
        val videoObj = JSONObject()
        videoOverrides.forEach { (host, enabled) ->
            videoObj.put(host, enabled)
        }
        prefs.edit()
            .putString(KEY_SITE_MODULE_OVERRIDES, allObj.toString())
            .putString(KEY_VIDEO_AD_SITE_OVERRIDES, videoObj.toString())
            .apply()
    }

    private fun loadPersistedRedirectAllowlist(): Map<String, Set<String>> {
        val raw = prefs.getString(KEY_SITE_REDIRECT_ALLOWLIST, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap<String, Set<String>> {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val sourceKey = if (rawKey == GLOBAL_REDIRECT_SOURCE_KEY) {
                        GLOBAL_REDIRECT_SOURCE_KEY
                    } else {
                        normalizeAllowlistHost(rawKey) ?: continue
                    }
                    val arr = obj.optJSONArray(rawKey) ?: continue
                    val targets = (0 until arr.length())
                        .mapNotNull { idx -> normalizeAllowlistHost(arr.optString(idx)) }
                        .toSet()
                    if (targets.isNotEmpty()) {
                        put(sourceKey, targets)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun persistRedirectAllowlist(map: Map<String, Set<String>>) {
        val obj = JSONObject()
        map.forEach { (sourceKey, targets) ->
            if (targets.isNotEmpty()) {
                obj.put(sourceKey, JSONArray(targets.toList()))
            }
        }
        prefs.edit()
            .putString(KEY_SITE_REDIRECT_ALLOWLIST, obj.toString())
            .apply()
    }

    companion object {
        private const val DEFAULT_ASSET_NAME = "default_shield_rules.txt"
        private const val DEFAULT_SOURCE_LABEL = "default_shield_rules.txt (integrado)"
        private const val COMMUNITY_SOURCE_LABEL = "AdGuard DNS + EasyList + EasyPrivacy"
        private const val AUTO_SYNC_INTERVAL_MS = 24L * 60L * 60L * 1000L
        private const val MAX_SINGLE_FILTER_BYTES = 8 * 1024 * 1024
        private const val MAX_COMMUNITY_LIST_BYTES = 3 * 1024 * 1024
        private const val MAX_EVALUATION_CACHE_ENTRIES = 4096
        private const val GLOBAL_REDIRECT_SOURCE_KEY = "*"
        private const val KEY_SOURCE_LABEL = "source_label"
        private const val KEY_LAST_UPDATED = "last_updated"
        private const val KEY_LAST_AUTO_SYNC_MILLIS = "last_auto_sync_millis"
        private const val KEY_BLOCK_ADS = "block_ads"
        private const val KEY_BLOCK_POPUPS = "block_popups"
        private const val KEY_BLOCK_BG_TABS = "block_bg_tabs"
        private const val KEY_BLOCK_REDIRECTS = "block_redirects"
        private const val KEY_BLOCK_VIDEO_PLAY_ADS = "block_video_play_ads"
        private const val KEY_BLOCK_STRICT_NETWORK = "block_strict_network"
        private const val KEY_BLOCK_TRACKERS = "block_trackers"
        private const val KEY_BLOCK_THIRD_PARTY_COOKIES = "block_third_party_cookies"
        private const val KEY_BLOCK_FINGERPRINTING = "block_fingerprinting"
        private const val KEY_ENABLE_ANTI_ADBLOCK = "enable_anti_adblock"
        private const val KEY_DOH_MODE = "doh_mode"
        private const val KEY_VIDEO_AD_SITE_OVERRIDES = "video_ad_site_overrides"
        private const val KEY_SITE_MODULE_OVERRIDES = "site_module_overrides"
        private const val KEY_SITE_REDIRECT_ALLOWLIST = "site_redirect_allowlist"

        private val COMMUNITY_FILTER_LIST_URLS = listOf(
            "AdGuard DNS" to "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
            "EasyList" to "https://easylist.to/easylist/easylist.txt",
            "EasyPrivacy" to "https://easylist.to/easylist/easyprivacy.txt"
        )

        private val TRACKER_HOSTS = setOf(
            "google-analytics.com",
            "analytics.google.com",
            "googletagmanager.com",
            "hotjar.com",
            "hotjar.io",
            "mixpanel.com",
            "segment.io",
            "segment.com",
            "amplitude.com",
            "appsflyer.com",
            "branch.io",
            "adjust.com",
            "kochava.com",
            "singular.net",
            "scorecardresearch.com",
            "quantserve.com",
            "clarity.ms",
            "matomo.org",
            "newrelic.com",
            "bam.nr-data.net",
            "sentry.io",
            "connect.facebook.net",
            "pixel.facebook.com",
            "mc.yandex.ru",
            "onesignal.com",
            "pushwoosh.com",
            "zeotap.com",
            "fullstory.com",
            "heap.io",
            "heapanalytics.com",
            "mouseflow.com",
            "luckyorange.com",
            "crazyegg.com",
            "chartbeat.com",
            "omtrdc.net",
            "demdex.net",
            "krxd.net",
            "bluekai.com",
            "rlcdn.com",
            "liveramp.com",
            "tapad.com",
            "lotame.com",
            "crwdcntrl.net",
            "taboola.com",
            "outbrain.com",
            "criteo.com",
            "rubiconproject.com",
            "pubmatic.com",
            "openx.net",
            "adnxs.com",
            "casalemedia.com",
            "bugsnag.com",
            "logrocket.com",
            "analytics.tiktok.com",
            "sc-static.net",
            "tr.snapchat.com",
            "ct.pinterest.com",
            "px.ads.linkedin.com",
            "alb.reddit.com",
            "pendo.io",
            "kissmetrics.com",
            "braze.com",
            "clevertap.com",
            "fingerprintjs.com",
            "fpjs.io",
            "fpnpmcdn.net",
            "openfpcdn.io"
        )

        private val TRACKER_EXPLICIT_SCRIPT_REGEX = Regex(
            """/(?:gtag/js|analytics\.js|fbevents\.js|gtm\.js|hotjar-\d+\.js|clarity\.ms/tag)(?:[?#]|$)"""
        )

        private val TRACKER_URL_REGEX = Regex(
            """/(?:telemetry|beacon|pixel(?:\.gif|\.png)?|track(?:er|ing)?|analytics|fingerprint(?:ing)?|collect)(?:[/?#._-]|$)|[?&](?:telemetry|beacon|analytics|fingerprint)=|(?:^|[./_-])pixel\.(?:gif|png)(?:[?#]|$)"""
        )

        private val VIDEO_AD_HOSTS = setOf(
            "imasdk.googleapis.com",
            "s0.2mdn.net",
            "2mdn.net",
            "pubads.g.doubleclick.net",
            "securepubads.g.doubleclick.net",
            "springserve.com",
            "spotxchange.com",
            "spotx.tv",
            "teads.tv",
            "vidazoo.com",
            "connatix.com",
            "aniview.com",
            "lkqd.net",
            "innovid.com",
            "tidaltv.com",
            "vidoomy.com",
            "truoptik.com",
            "tremorhub.com",
            "stickyadstv.com",
            "smartclip.net",
            "freewheel.tv",
            "fwmrm.net"
        )

        private val YOUTUBE_VIDEO_AD_URL_REGEX = Regex(
            """youtube\.com/(?:pagead/|api/stats/ads|ptracking)|googlevideo\.com/videoplayback[^#]*[&?](?:oad|adformat|ad_type)="""
        )

        private val VAST_VMAP_EXPLICIT_REGEX = Regex(
            """(?:^|[/?&._-])(?:vast(?:\.xml|tag|_url)?|vmap(?:\.xml)?|preroll|midroll|postroll|ima3)(?:[/?&#=._-]|$)"""
        )

        private val VIDEO_AD_TAG_REGEX = Regex(
            """(?:^|[/?&._-])(?:vast(?:tag|_url)?|vmap|preroll|midroll|postroll|ima3|adtag|video_?ads?|ad_?break|ad_type=video|output=vast)(?:[/?&#=._-]|$)"""
        )
    }
}
