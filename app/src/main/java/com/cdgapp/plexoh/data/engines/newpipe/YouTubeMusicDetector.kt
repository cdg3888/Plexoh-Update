package com.cdgapp.plexoh.data.engines.newpipe

import java.util.Locale

internal object YouTubeMusicDetector {

    private val ARTIST_TITLE_REGEX = Regex("""^[^-–|:]{2,42}\s+[-–]\s+.{2,90}$""")

    private val EXCLUDED_KEYWORDS = listOf(
        "podcast",
        "episodio",
        "episode",
        "tutorial",
        "how to",
        "como hacer",
        "cómo hacer",
        "curso completo",
        "unboxing",
        "gameplay",
        "walkthrough",
        "review",
        "reseña",
        "reaccion",
        "reacción",
        "reaction",
        "entrevista",
        "interview",
        "audiobook",
        "audiolibro",
        "documental",
        "documentary",
        "charla",
        "conferencia",
        "noticia",
        "resumen",
        "trailer",
        "tráiler"
    )

    private val EXCLUDED_CATEGORIES = setOf(
        "gaming",
        "videojuegos",
        "news & politics",
        "noticias y política",
        "sports",
        "deportes",
        "howto & style",
        "guías y estilo",
        "science & technology",
        "ciencia y tecnología",
        "autos & vehicles",
        "motor",
        "education",
        "educación"
    )

    private val MUSIC_TITLE_KEYWORDS = listOf(
        "official video",
        "official music video",
        "official audio",
        "official lyric video",
        "lyric video",
        "lyrics",
        "audio oficial",
        "video oficial",
        "videoclip",
        "music video",
        "visualizer",
        "letra",
        "feat.",
        "ft.",
        "remix",
        "unplugged",
        "acoustic",
        "acústico",
        "prod.",
        "(mv)",
        "[mv]",
        "(audio)",
        "[audio]"
    )

    private val MUSIC_TAGS = setOf(
        "music",
        "música",
        "musica",
        "song",
        "canción",
        "cancion",
        "official audio",
        "official video",
        "music video",
        "lyric video",
        "lyrics",
        "soundtrack",
        "ost",
        "album",
        "álbum",
        "hip hop",
        "hip-hop",
        "rap",
        "trap",
        "pop",
        "rock",
        "reggaeton",
        "reggaetón",
        "salsa",
        "cumbia",
        "electronic",
        "edm",
        "indie",
        "jazz",
        "metal",
        "r&b",
        "corridos",
        "banda",
        "bachata",
        "kpop",
        "k-pop",
        "lofi",
        "lo-fi",
        "vevo"
    )

    fun detect(
        title: String,
        author: String,
        sourceUrl: String = "",
        durationSeconds: Long = 0L,
        isShort: Boolean = false,
        category: String? = null,
        tags: List<String> = emptyList(),
        isVerifiedArtistOrTopic: Boolean = false
    ): Boolean {
        if (isShort || sourceUrl.contains("/shorts/", ignoreCase = true)) {
            return false
        }
        if (durationSeconds > 900L) {
            return false
        }

        val lowerTitle = title.trim().lowercase(Locale.ROOT)
        val lowerAuthor = author.trim().lowercase(Locale.ROOT)
        val lowerCategory = category?.trim()?.lowercase(Locale.ROOT).orEmpty()

        if (EXCLUDED_KEYWORDS.any { lowerTitle.contains(it) }) {
            return false
        }

        val isMusicCategory = lowerCategory == "music" || lowerCategory == "música" || lowerCategory == "musica"
        val isTopicChannel = lowerAuthor.endsWith(" - topic")
        val isVevoChannel = lowerAuthor.contains("vevo")
        val isOfficialMusicAuthor = isVerifiedArtistOrTopic ||
            isTopicChannel ||
            isVevoChannel ||
            lowerAuthor.contains("official artist") ||
            lowerAuthor.endsWith("records") ||
            lowerAuthor.endsWith("music")

        if (lowerCategory.isNotBlank() && lowerCategory in EXCLUDED_CATEGORIES && !isTopicChannel && !isVevoChannel) {
            return false
        }

        val normalizedTags = tags.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }
        val matchingMusicTagsCount = normalizedTags.count { tag ->
            tag in MUSIC_TAGS || MUSIC_TAGS.any { musicTag -> tag.contains(musicTag) }
        }

        val hasStrongTitleKeyword = MUSIC_TITLE_KEYWORDS.any { lowerTitle.contains(it) }
        val hasArtistTitlePattern = ARTIST_TITLE_REGEX.matches(title.trim())
        val isStandardTrackDuration = durationSeconds == 0L || durationSeconds in 60L..720L

        if (isMusicCategory) {
            return durationSeconds == 0L || durationSeconds >= 45L
        }
        if (sourceUrl.contains("music.youtube.com", ignoreCase = true)) {
            return true
        }
        if (isTopicChannel || isVevoChannel) {
            return durationSeconds == 0L || durationSeconds >= 45L
        }
        if (isOfficialMusicAuthor && isStandardTrackDuration && (hasStrongTitleKeyword || hasArtistTitlePattern || matchingMusicTagsCount >= 1)) {
            return true
        }
        if (matchingMusicTagsCount >= 2 && isStandardTrackDuration) {
            return true
        }
        if (hasStrongTitleKeyword && isStandardTrackDuration) {
            return true
        }
        if (hasArtistTitlePattern && (durationSeconds in 75L..540L || (durationSeconds == 0L && matchingMusicTagsCount >= 1))) {
            return true
        }
        return false
    }
}
