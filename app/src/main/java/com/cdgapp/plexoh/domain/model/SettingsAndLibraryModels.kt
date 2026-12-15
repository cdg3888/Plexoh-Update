package com.cdgapp.plexoh.domain.model

data class FavoriteSite(
    val id: String,
    val title: String,
    val url: String,
    val showOnHome: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class WatchLaterItem(
    val id: String,
    val title: String,
    val streamUrl: String,
    val pageUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val protocol: String = "MP4",
    val resolution: String? = null,
    val playlistName: String = "Ver Después",
    val addedAtMillis: Long = System.currentTimeMillis(),
    val platform: String = "WEB",
    val durationSeconds: Long = 0L
)

enum class SnifferMediaTypeFilter(val label: String) {
    ALL("Todos"),
    VIDEO_ONLY("Solo Video"),
    AUDIO_ONLY("Solo Audio"),
    IMAGES_ONLY("Imágenes HD")
}

enum class SnifferAudioFormatFilter(val label: String) {
    ALL("Todos"),
    MP3("MP3"),
    FLAC("FLAC"),
    WAV("WAV")
}

enum class SnifferQualityFilter(val label: String, val minHeight: Int?) {
    ALL("Todas", null),
    P480("480p+", 480),
    P720("720p+", 720),
    P1080("1080p+", 1080),
    P1440("2K / 1440p+", 1440),
    P2160("4K / 2160p+", 2160)
}

enum class SnifferDurationFilter(val label: String, val minSeconds: Long) {
    ALL("Cualquiera", 0L),
    MIN_15S("15+ seg", 15L),
    MIN_60S("1+ min", 60L),
    MIN_5M("5+ min", 300L),
    MIN_15M("15+ min", 900L)
}

data class SnifferFilterConfig(
    val mediaType: SnifferMediaTypeFilter = SnifferMediaTypeFilter.ALL,
    val audioFormat: SnifferAudioFormatFilter = SnifferAudioFormatFilter.ALL,
    val minQuality: SnifferQualityFilter = SnifferQualityFilter.ALL,
    val minDuration: SnifferDurationFilter = SnifferDurationFilter.ALL,
    val hideAudioOnlyHls: Boolean = true
)

enum class UserAgentMode(val label: String) {
    MOBILE("Móvil"),
    DESKTOP("Escritorio")
}

enum class ThemeCategory(val label: String) {
    CLASSIC_DARK("Oscuro Clásico"),
    VIBRANT_DARK("Oscuro Vibrante"),
    FUTURISTIC_NEON("Futurista & Cyberpunk"),
    HIGH_CONTRAST("Alto Contraste")
}

enum class ThemeAccentOption(
    val label: String,
    val colorHex: Long,
    val category: ThemeCategory = ThemeCategory.CLASSIC_DARK
) {
    // Oscuro Clásico (nombres originales preservados por compatibilidad)
    CYAN("Cian Eléctrico", 0xFF00E5FF, ThemeCategory.CLASSIC_DARK),
    EMERALD("Esmeralda", 0xFF00E676, ThemeCategory.CLASSIC_DARK),
    AMBER("Ámbar", 0xFFFFB300, ThemeCategory.CLASSIC_DARK),
    VIOLET("Violeta", 0xFFBB86FC, ThemeCategory.CLASSIC_DARK),
    ROSE("Rosa Midnight", 0xFFFF4081, ThemeCategory.CLASSIC_DARK),
    LIME("Lima Matrix", 0xFFAEEA00, ThemeCategory.CLASSIC_DARK),
    SUNSET("Atardecer Ámbar", 0xFFFFAB40, ThemeCategory.CLASSIC_DARK),
    SLATE("Pizarra Profunda", 0xFF90A4AE, ThemeCategory.CLASSIC_DARK),
    ELECTRIC_VIOLET("Violeta Eléctrico", 0xFFD500F9, ThemeCategory.CLASSIC_DARK),

    // Variantes de Modo Oscuro con acentos y resaltados llamativos
    DARK_ICE_CYAN("Oscuro Obsidiana Cian", 0xFF18FFFF, ThemeCategory.VIBRANT_DARK),
    DARK_VENOM_GREEN("Oscuro Verde Tóxico", 0xFF39FF14, ThemeCategory.VIBRANT_DARK),
    DARK_EMBER_ORANGE("Oscuro Brasa Naranja", 0xFFFF6D00, ThemeCategory.VIBRANT_DARK),
    DARK_SOLAR_GOLD("Oscuro Oro Solar", 0xFFFFD600, ThemeCategory.VIBRANT_DARK),
    DARK_CRIMSON_RUBY("Oscuro Rubí Carmesí", 0xFFFF1744, ThemeCategory.VIBRANT_DARK),
    DARK_COBALT_BLUE("Oscuro Cobalto Eléctrico", 0xFF448AFF, ThemeCategory.VIBRANT_DARK),
    DARK_ROYAL_INDIGO("Oscuro Índigo Real", 0xFF7C4DFF, ThemeCategory.VIBRANT_DARK),

    // Futuristas / Cyberpunk / Neón
    CYBERPUNK_NEON("Cyberpunk Neón 2077", 0xFFFF2A85, ThemeCategory.FUTURISTIC_NEON),
    TRON_LASER("Tron Láser Cian", 0xFF00F0FF, ThemeCategory.FUTURISTIC_NEON),
    MATRIX_PHOSPHOR("Matrix Terminal Verde", 0xFF00FF66, ThemeCategory.FUTURISTIC_NEON),
    SYNTHWAVE_VAPOR("Synthwave Retro", 0xFFFF4DFF, ThemeCategory.FUTURISTIC_NEON),
    PLASMA_ACID("Plasma Ácido Neón", 0xFFC6FF00, ThemeCategory.FUTURISTIC_NEON),
    NEON_INFRARED("Neón Infrarrojo", 0xFFFF3D00, ThemeCategory.FUTURISTIC_NEON),

    // Modos de Alto Contraste (OLED puro y Claro Día)
    HIGH_CONTRAST_OLED_CYAN("Alto Contraste OLED Cian", 0xFF00F5FF, ThemeCategory.HIGH_CONTRAST),
    HIGH_CONTRAST_OLED_GREEN("Alto Contraste OLED Verde", 0xFF00FF85, ThemeCategory.HIGH_CONTRAST),
    HIGH_CONTRAST_OLED_AMBER("Alto Contraste OLED Ámbar", 0xFFFFD000, ThemeCategory.HIGH_CONTRAST),
    HIGH_CONTRAST_LIGHT("Alto Contraste Claro (Día)", 0xFF0057D9, ThemeCategory.HIGH_CONTRAST)
}

enum class BulkBatchMediaType(val label: String) {
    VIDEO("Video"),
    AUDIO("Audio")
}

enum class UpdateCheckInterval(val label: String, val hours: Long) {
    MANUAL("Solo manual", 0L),
    HOURS_24("Cada 24 horas", 24L),
    DAYS_7("Cada 7 días", 24L * 7L),
    DAYS_15("Cada 15 días", 24L * 15L)
}

enum class BiometricLockMode(val label: String) {
    OFF("Desactivado"),
    LIBRARY_ONLY("Solo Biblioteca"),
    FULL_APP("Toda la app")
}

enum class LibrarySortOrder(val label: String) {
    RECENT("Más recientes"),
    SIZE_DESC("Mayor tamaño"),
    DURATION_DESC("Mayor duración")
}

enum class PlatformFilter(val label: String, val key: String?) {
    ALL("Todas", null),
    INSTAGRAM("Instagram", "INSTAGRAM"),
    FACEBOOK("Facebook", "FACEBOOK"),
    YOUTUBE("YouTube", "YOUTUBE"),
    TIKTOK("TikTok", "TIKTOK"),
    WEB("Web", "WEB")
}

data class CapturedLinkItem(
    val id: String,
    val rawUrl: String,
    val normalizedUrl: String,
    val platform: String,
    val titleHint: String? = null,
    val source: String = "CLIPBOARD",
    val status: String = "PENDING",
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val isDuplicateInLibrary: Boolean = false,
    val thumbnailUrl: String? = null,
    val author: String? = null,
    val durationSeconds: Long = 0L,
    val maxQualityLabel: String? = null,
    val availableQualities: List<MediaFormatOption> = emptyList(),
    val analysisStatus: String = "PENDING",
    val analysisError: String? = null
)

enum class LibraryComponentId {
    YTDLP,
    FFMPEG,
    NEWPIPE,
    SHIELD_FILTERS,
    LIBVLC,
    MEDIA3
}

data class LibraryComponentInfo(
    val id: LibraryComponentId,
    val name: String,
    val currentVersion: String,
    val latestVersion: String? = null,
    val hasUpdateAvailable: Boolean = false,
    val canSelfUpdate: Boolean = false,
    val statusNote: String = "",
    val isCheckingOrUpdating: Boolean = false
)

enum class VideoPlayerEngine(val label: String) {
    AUTO("Automático (Inteligente)"),
    MEDIA3("Media3 (Eficiencia)"),
    LIBVLC("LibVLC (Compatibilidad)")
}

enum class CastProtocolPreference(val label: String) {
    ASK_ALWAYS("Preguntar siempre"),
    CHROMECAST("Chromecast / Google Cast"),
    DLNA("Smart TV (DLNA / UPnP)")
}
