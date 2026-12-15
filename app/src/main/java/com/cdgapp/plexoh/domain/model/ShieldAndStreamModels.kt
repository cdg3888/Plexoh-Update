package com.cdgapp.plexoh.domain.model

enum class ShieldProtectionMode(val label: String, val subtitle: String) {
    BALANCED(
        label = "Equilibrado",
        subtitle = "Bloquea anuncios, popups, redirecciones y pre-rolls sin romper miniaturas ni reproductores"
    ),
    STRICT(
        label = "Estricto",
        subtitle = "Añade blindaje fetch/XHR externo y anti-huella digital máxima"
    ),
    OFF(
        label = "Desactivado",
        subtitle = "Sin filtrado activo"
    ),
    CUSTOM(
        label = "Personalizado",
        subtitle = "Ajuste manual de módulos"
    )
}

enum class ShieldDohMode(val label: String, val endpointUrl: String?) {
    OFF("Sistema (por defecto)", null),
    ADGUARD_DOH("AdGuard DNS (DoH)", "https://dns.adguard-dns.com/dns-query")
}

data class DohStats(
    val queriesResolved: Int = 0,
    val domainsBlocked: Int = 0
)

enum class ShieldModule {
    ADS,
    ANTI_ADBLOCK,
    POPUPS,
    BACKGROUND_TABS,
    CLICK_REDIRECTS,
    VIDEO_PLAY_ADS,
    STRICT_NETWORK,
    TRACKERS,
    THIRD_PARTY_COOKIES,
    FINGERPRINTING
}

data class ShieldConfig(
    val blockAds: Boolean = true,
    val blockPopups: Boolean = true,
    val blockBackgroundTabs: Boolean = true,
    val blockClickRedirects: Boolean = true,
    val blockVideoPlayAds: Boolean = true,
    val blockStrictNetwork: Boolean = false,
    val blockTrackers: Boolean = true,
    val blockThirdPartyCookies: Boolean = true,
    val blockFingerprinting: Boolean = false,
    val enableAntiAdblockDefuser: Boolean = true,
    val dohMode: ShieldDohMode = ShieldDohMode.OFF
) {
    val isAnyShieldActive: Boolean
        get() = blockAds ||
            enableAntiAdblockDefuser ||
            blockPopups ||
            blockBackgroundTabs ||
            blockClickRedirects ||
            blockVideoPlayAds ||
            blockStrictNetwork ||
            blockTrackers ||
            blockThirdPartyCookies ||
            blockFingerprinting ||
            dohMode != ShieldDohMode.OFF

    val protectionMode: ShieldProtectionMode
        get() = when {
            !blockAds &&
                !enableAntiAdblockDefuser &&
                !blockPopups &&
                !blockBackgroundTabs &&
                !blockClickRedirects &&
                !blockVideoPlayAds &&
                !blockStrictNetwork &&
                !blockTrackers &&
                !blockThirdPartyCookies &&
                !blockFingerprinting -> ShieldProtectionMode.OFF
            blockAds &&
                enableAntiAdblockDefuser &&
                blockPopups &&
                blockBackgroundTabs &&
                blockClickRedirects &&
                blockVideoPlayAds &&
                !blockStrictNetwork &&
                blockTrackers &&
                blockThirdPartyCookies &&
                !blockFingerprinting -> ShieldProtectionMode.BALANCED
            blockAds &&
                enableAntiAdblockDefuser &&
                blockPopups &&
                blockBackgroundTabs &&
                blockClickRedirects &&
                blockVideoPlayAds &&
                blockStrictNetwork &&
                blockTrackers &&
                blockThirdPartyCookies &&
                blockFingerprinting -> ShieldProtectionMode.STRICT
            else -> ShieldProtectionMode.CUSTOM
        }

    fun isEnabled(module: ShieldModule): Boolean = when (module) {
        ShieldModule.ADS -> blockAds
        ShieldModule.ANTI_ADBLOCK -> enableAntiAdblockDefuser
        ShieldModule.POPUPS -> blockPopups
        ShieldModule.BACKGROUND_TABS -> blockBackgroundTabs
        ShieldModule.CLICK_REDIRECTS -> blockClickRedirects
        ShieldModule.VIDEO_PLAY_ADS -> blockVideoPlayAds
        ShieldModule.STRICT_NETWORK -> blockStrictNetwork
        ShieldModule.TRACKERS -> blockTrackers
        ShieldModule.THIRD_PARTY_COOKIES -> blockThirdPartyCookies
        ShieldModule.FINGERPRINTING -> blockFingerprinting
    }

    fun withModule(module: ShieldModule, enabled: Boolean): ShieldConfig = when (module) {
        ShieldModule.ADS -> copy(blockAds = enabled)
        ShieldModule.ANTI_ADBLOCK -> copy(enableAntiAdblockDefuser = enabled)
        ShieldModule.POPUPS -> copy(blockPopups = enabled)
        ShieldModule.BACKGROUND_TABS -> copy(blockBackgroundTabs = enabled)
        ShieldModule.CLICK_REDIRECTS -> copy(blockClickRedirects = enabled)
        ShieldModule.VIDEO_PLAY_ADS -> copy(blockVideoPlayAds = enabled)
        ShieldModule.STRICT_NETWORK -> copy(blockStrictNetwork = enabled)
        ShieldModule.TRACKERS -> copy(blockTrackers = enabled)
        ShieldModule.THIRD_PARTY_COOKIES -> copy(blockThirdPartyCookies = enabled)
        ShieldModule.FINGERPRINTING -> copy(blockFingerprinting = enabled)
    }

    companion object {
        fun balanced(dohMode: ShieldDohMode = ShieldDohMode.OFF): ShieldConfig = ShieldConfig(
            blockAds = true,
            blockPopups = true,
            blockBackgroundTabs = true,
            blockClickRedirects = true,
            blockVideoPlayAds = true,
            blockStrictNetwork = false,
            blockTrackers = true,
            blockThirdPartyCookies = true,
            blockFingerprinting = false,
            enableAntiAdblockDefuser = true,
            dohMode = dohMode
        )

        fun strict(dohMode: ShieldDohMode = ShieldDohMode.OFF): ShieldConfig = ShieldConfig(
            blockAds = true,
            blockPopups = true,
            blockBackgroundTabs = true,
            blockClickRedirects = true,
            blockVideoPlayAds = true,
            blockStrictNetwork = true,
            blockTrackers = true,
            blockThirdPartyCookies = true,
            blockFingerprinting = true,
            enableAntiAdblockDefuser = true,
            dohMode = dohMode
        )

        fun disabled(dohMode: ShieldDohMode = ShieldDohMode.OFF): ShieldConfig = ShieldConfig(
            blockAds = false,
            blockPopups = false,
            blockBackgroundTabs = false,
            blockClickRedirects = false,
            blockVideoPlayAds = false,
            blockStrictNetwork = false,
            blockTrackers = false,
            blockThirdPartyCookies = false,
            blockFingerprinting = false,
            enableAntiAdblockDefuser = false,
            dohMode = dohMode
        )
    }
}

data class FilterStats(
    val loadedHostRules: Int = 0,
    val loadedRedirectPatterns: Int = 0,
    val activeSourceLabel: String = "Sin listas externas cargadas",
    val lastUpdatedLabel: String = "Pendiente",
    val isUpdating: Boolean = false
)

data class FilterUpdateResult(
    val rulesLoaded: Int,
    val redirectPatternsLoaded: Int,
    val source: String,
    val summaryMessage: String
)

enum class BlockReason {
    ALLOWED,
    AD_HOST,
    TRACKER,
    POPUP,
    BACKGROUND_TAB,
    CLICK_REDIRECT,
    VIDEO_AD,
    STRICT_NETWORK
}

data class ShieldEvaluation(
    val shouldBlock: Boolean,
    val reason: BlockReason = BlockReason.ALLOWED,
    val matchedRule: String? = null
)

enum class ShieldResourceType {
    OTHER,
    SCRIPT,
    IMAGE,
    SUBDOCUMENT,
    XMLHTTPREQUEST,
    STYLESHEET,
    FONT,
    MEDIA,
    PING,
    WEBSOCKET,
    DOCUMENT
}

enum class StreamProtocol(val extension: String, val displayBadge: String) {
    HLS("m3u8", "HLS .m3u8"),
    DASH("mpd", "DASH .mpd"),
    MP4("mp4", "MP4"),
    WEBM("webm", "WebM"),
    MKV("mkv", "MKV"),
    MP3("mp3", "MP3"),
    M4A("m4a", "M4A"),
    AAC("aac", "AAC"),
    FLAC("flac", "FLAC"),
    WAV("wav", "WAV"),
    IMAGE("jpg", "Imagen HD")
}

data class DetectedStream(
    val id: String,
    val url: String,
    val title: String,
    val protocol: StreamProtocol,
    val mimeType: String?,
    val resolutionHint: String? = null,
    val availableHeights: List<Int> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val isAudioOnly: Boolean = false,
    val audioOptions: List<MediaFormatOption>,
    val videoOptions: List<MediaFormatOption>,
    val preferredDownloadUrl: String? = null,
    val pairedAudioUrl: String? = null,
    val isMetaSocial: Boolean = false,
    val isYouTubeShort: Boolean = false,
    val isPageSource: Boolean = false,
    val authorOrSite: String? = null,
    val durationSeconds: Long? = null,
    val estimatedBytes: Long? = null,
    val thumbnailUrl: String? = null,
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
    val detectedAtMillis: Long = System.currentTimeMillis()
) {
    val isImage: Boolean get() = protocol == StreamProtocol.IMAGE
}

/**
 * Representa un grupo de flujos detectados que pertenecen al mismo video/audio/imagen base.
 * Permite que la UI colapse múltiples resoluciones en una sola tarjeta.
 */
data class SnifferResourceGroup(
    val id: String,
    val mainTitle: String,
    val bestResolution: String,
    val protocol: StreamProtocol,
    val variants: List<DetectedStream>,
    val primaryUrl: String,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long? = null,
    val isAudioOnly: Boolean = false,
    val detectedAtMillis: Long = System.currentTimeMillis()
) {
    val isMultiQuality: Boolean get() = variants.size > 1
    val isYouTubeShort: Boolean get() = variants.any { it.isYouTubeShort }
    val isImage: Boolean get() = protocol == StreamProtocol.IMAGE
}

sealed interface ScreencastState {
    data object Disabled : ScreencastState
    data object Idle : ScreencastState
    data object Discovering : ScreencastState
    data class Connected(val deviceName: String) : ScreencastState
    data class Error(val message: String) : ScreencastState
}

enum class ScreencastProtocol {
    CHROMECAST,
    DLNA
}

data class ScreencastDevice(
    val id: String,
    val name: String,
    val protocol: ScreencastProtocol
)
