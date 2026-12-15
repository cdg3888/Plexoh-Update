package com.cdgapp.plexoh.capture

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.preferences.YouTubeHubQuality
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettingsStore
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.domain.model.ThemeAccentOption
import com.cdgapp.plexoh.ui.theme.PlexohTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * Handles Android Share Sheet (ACTION_SEND text/plain) for direct downloads without opening MainActivity.
 * Supports fixed target quality (480p / 720p / 1080p) with strict fallback to Capture Queue,
 * or an Ask-Always compact dark floating dialog with Plexoh lime green accent.
 */
@AndroidEntryPoint
class ShareDownloadActivity : ComponentActivity() {

    @Inject
    lateinit var settingsStore: YouTubeHubSettingsStore

    @Inject
    lateinit var mediaExtractorEngine: MediaExtractorEngine

    @Inject
    lateinit var libraryRepository: LibraryRepository

    @Inject
    lateinit var captureQueueRepository: CaptureQueueRepository

    @Inject
    lateinit var okHttpClient: OkHttpClient

    private data class VerifiedShareQuality(
        val quality: YouTubeHubQuality,
        val option: MediaFormatOption
    )

    private sealed interface ShareDialogUiState {
        data object Hidden : ShareDialogUiState
        data class Loading(val previewUrl: String) : ShareDialogUiState
        data class Ready(
            val resolvedUrl: String,
            val metadata: MediaMetadata?,
            val availableQualities: List<VerifiedShareQuality>,
            val selectedQuality: YouTubeHubQuality?,
            val errorMessage: String? = null
        ) : ShareDialogUiState
    }

    private var uiState by mutableStateOf<ShareDialogUiState>(ShareDialogUiState.Hidden)
    private var saveAsDefault by mutableStateOf(false)
    private var isSubmitting by mutableStateOf(false)
    private var handledIntentKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        processSharedIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handledIntentKey = null
        recreate()
    }

    private fun processSharedIntent(intent: Intent?) {
        val intentKey = intent?.let {
            "${it.action.orEmpty()}|${it.data}|${it.getStringExtra(Intent.EXTRA_TEXT).orEmpty()}|${it.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()}|${it.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT_READONLY)?.toString().orEmpty()}"
        } ?: "empty"
        if (intentKey == handledIntentKey) return
        handledIntentKey = intentKey

        val sharedText = buildString {
            append(intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
            append('\n')
            append(intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty())
            append('\n')
            append(intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT_READONLY)?.toString().orEmpty())
        }.trim()
        val subject = intent?.getStringExtra(Intent.EXTRA_SUBJECT)
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.startsWith("http", ignoreCase = true) }

        val candidateUrl = SocialUrlNormalizer.extractAllHttpUrls(sharedText).firstOrNull()
        if (candidateUrl.isNullOrBlank()) {
            Toast.makeText(
                applicationContext,
                "No se encontró una URL válida en el texto compartido",
                Toast.LENGTH_SHORT
            ).show()
            finishSilently()
            return
        }

        setContent {
            PlexohTheme(accent = ThemeAccentOption.LIME) {
                ShareDownloadModal(
                    state = uiState,
                    saveAsDefault = saveAsDefault,
                    isSubmitting = isSubmitting,
                    onToggleSaveAsDefault = { saveAsDefault = it },
                    onSelectQuality = { quality ->
                        val current = uiState as? ShareDialogUiState.Ready ?: return@ShareDownloadModal
                        uiState = current.copy(selectedQuality = quality)
                    },
                    onDownloadNow = {
                        val current = uiState as? ShareDialogUiState.Ready ?: return@ShareDownloadModal
                        val chosen = current.availableQualities.firstOrNull {
                            it.quality == current.selectedQuality
                        } ?: return@ShareDownloadModal
                        val meta = current.metadata ?: return@ShareDownloadModal
                        enqueueSelectedAndFinish(
                            resolvedUrl = current.resolvedUrl,
                            metadata = meta,
                            chosen = chosen
                        )
                    },
                    onSaveToCaptureQueue = {
                        val targetUrl = when (val current = uiState) {
                            is ShareDialogUiState.Ready -> current.resolvedUrl
                            is ShareDialogUiState.Loading -> current.previewUrl
                            ShareDialogUiState.Hidden -> candidateUrl
                        }
                        val titleHint = (uiState as? ShareDialogUiState.Ready)?.metadata?.title ?: subject
                        fallbackToCaptureQueue(
                            rawText = targetUrl,
                            titleHint = titleHint,
                            toastMessage = "Guardado en Cola de Captura"
                        )
                    },
                    onDismiss = { finishSilently() }
                )
            }
        }

        lifecycleScope.launch {
            val settings = runCatching { settingsStore.settings.first() }.getOrNull()
            val fixedQuality = when {
                settings == null -> null
                settings.downloadQuality != YouTubeHubQuality.AUTO -> settings.downloadQuality
                settings.directDownload1080p -> YouTubeHubQuality.P1080
                else -> null
            }

            if (fixedQuality != null) {
                handleFixedQualityShare(
                    rawUrl = candidateUrl,
                    targetQuality = fixedQuality,
                    titleHint = subject
                )
            } else {
                handleAskAlwaysShare(
                    rawUrl = candidateUrl,
                    titleHint = subject
                )
            }
        }
    }

    private suspend fun handleFixedQualityShare(
        rawUrl: String,
        targetQuality: YouTubeHubQuality,
        titleHint: String?
    ) {
        val resolvedUrl = resolveShareUrl(rawUrl)
        val duplicate = withContext(Dispatchers.IO) {
            libraryRepository.findExistingDownloadOrQueueMatch(resolvedUrl)
        }
        if (duplicate != null) {
            Toast.makeText(
                applicationContext,
                "Ya está en tu Biblioteca o cola de descargas",
                Toast.LENGTH_SHORT
            ).show()
            finishSilently()
            return
        }

        val metadata = withContext(Dispatchers.IO) {
            withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
                mediaExtractorEngine.extractMetadata(resolvedUrl).getOrNull()
            }
        }
        val exactMatch = metadata?.let { meta ->
            extractVerifiedShareQualities(meta).firstOrNull { it.quality == targetQuality }
        }

        if (metadata != null && exactMatch != null) {
            withContext(Dispatchers.IO) {
                libraryRepository.enqueueDownload(
                    sourceUrl = resolvedUrl,
                    title = metadata.title,
                    format = exactMatch.option,
                    thumbnailUrl = metadata.thumbnailUrl
                )
            }
            Toast.makeText(
                applicationContext,
                "Descargando en ${targetQuality.label}: ${metadata.title}",
                Toast.LENGTH_SHORT
            ).show()
            finishSilently()
            return
        }

        val res = withContext(Dispatchers.IO) {
            captureQueueRepository.captureFromText(
                rawText = resolvedUrl,
                source = SOURCE_SHARE_FALLBACK,
                titleHint = metadata?.title?.takeIf { it.isNotBlank() } ?: titleHint
            )
        }
        val msg = when {
            res.addedCount > 0 ->
                "${targetQuality.label} no disponible • Guardado en Cola de Captura"
            res.alreadyInLibraryCount > 0 ->
                "Ya está en tu Biblioteca o cola de descargas"
            res.duplicateCount > 0 ->
                "${targetQuality.label} no disponible • Ya estaba en Cola de Captura"
            else ->
                "No se pudo iniciar la descarga en ${targetQuality.label}"
        }
        Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        finishSilently()
    }

    private suspend fun handleAskAlwaysShare(
        rawUrl: String,
        titleHint: String?
    ) {
        uiState = ShareDialogUiState.Loading(previewUrl = rawUrl)
        val resolvedUrl = resolveShareUrl(rawUrl)
        val duplicate = withContext(Dispatchers.IO) {
            libraryRepository.findExistingDownloadOrQueueMatch(resolvedUrl)
        }
        if (duplicate != null) {
            Toast.makeText(
                applicationContext,
                "Ya está en tu Biblioteca o cola de descargas",
                Toast.LENGTH_SHORT
            ).show()
            finishSilently()
            return
        }

        val extractionResult = withContext(Dispatchers.IO) {
            withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
                mediaExtractorEngine.extractMetadata(resolvedUrl)
            }
        }
        val metadata = extractionResult?.getOrNull()
        val availableQualities = metadata?.let(::extractVerifiedShareQualities).orEmpty()
        val errorMessage = when {
            extractionResult == null ->
                "El análisis tardó demasiado. Puedes guardarlo en Cola de Captura."
            extractionResult.isFailure ->
                extractionResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                    ?: "No se pudieron obtener las calidades disponibles."
            availableQualities.isEmpty() ->
                "No se detectaron calidades estándar (480p / 720p / 1080p) disponibles para este enlace."
            else -> null
        }

        uiState = ShareDialogUiState.Ready(
            resolvedUrl = resolvedUrl,
            metadata = metadata ?: MediaMetadata(
                sourceUrl = resolvedUrl,
                title = titleHint ?: "Enlace compartido",
                authorOrSite = SocialUrlNormalizer.detectPlatform(resolvedUrl),
                durationSeconds = 0L
            ),
            availableQualities = availableQualities,
            selectedQuality = availableQualities.firstOrNull()?.quality,
            errorMessage = errorMessage
        )
    }

    private fun enqueueSelectedAndFinish(
        resolvedUrl: String,
        metadata: MediaMetadata,
        chosen: VerifiedShareQuality
    ) {
        if (isSubmitting) return
        isSubmitting = true
        lifecycleScope.launch {
            try {
                if (saveAsDefault) {
                    settingsStore.setDownloadQuality(chosen.quality)
                    settingsStore.setDirectDownload1080p(chosen.quality == YouTubeHubQuality.P1080)
                }
                withContext(Dispatchers.IO) {
                    libraryRepository.enqueueDownload(
                        sourceUrl = resolvedUrl,
                        title = metadata.title,
                        format = chosen.option,
                        thumbnailUrl = metadata.thumbnailUrl
                    )
                }
                Toast.makeText(
                    applicationContext,
                    "Descargando en ${chosen.quality.label}: ${metadata.title}",
                    Toast.LENGTH_SHORT
                ).show()
                finishSilently()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                fallbackToCaptureQueue(
                    rawText = resolvedUrl,
                    titleHint = metadata.title,
                    toastMessage = "${chosen.quality.label} falló • Guardado en Cola de Captura"
                )
            }
        }
    }

    private fun fallbackToCaptureQueue(
        rawText: String,
        titleHint: String?,
        toastMessage: String
    ) {
        if (isSubmitting) return
        isSubmitting = true
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                captureQueueRepository.captureFromText(
                    rawText = rawText,
                    source = SOURCE_SHARE_FALLBACK,
                    titleHint = titleHint
                )
            }
            val finalMsg = when {
                res.addedCount > 0 -> toastMessage
                res.alreadyInLibraryCount > 0 -> "Ya está en tu Biblioteca o cola de descargas"
                res.duplicateCount > 0 -> "Ya estaba en Cola de Captura"
                else -> "No se pudo guardar en Cola de Captura"
            }
            Toast.makeText(applicationContext, finalMsg, Toast.LENGTH_SHORT).show()
            finishSilently()
        }
    }

    private suspend fun resolveShareUrl(rawUrl: String): String {
        val normalized = SocialUrlNormalizer.normalize(rawUrl)
        return if (SocialUrlNormalizer.isShortShareRedirectCandidate(normalized)) {
            SocialUrlNormalizer.resolveShortShareUrl(normalized, okHttpClient)
        } else {
            normalized
        }
    }

    private fun extractVerifiedShareQualities(metadata: MediaMetadata): List<VerifiedShareQuality> {
        val videoOnlyOptions = metadata.videoOptions.filter { option ->
            option.category == MediaCategory.VIDEO &&
                !option.id.startsWith("image_", ignoreCase = true) &&
                !option.resolution.equals("IMG", ignoreCase = true)
        }
        if (videoOnlyOptions.isEmpty()) return emptyList()

        // YtDlpFormatMapper / YoutubeDLMediaEngine inject synthetic fallback options (video_1080p/840p/720p, size 0)
        // when formats could not be parsed. Never treat synthetic entries as verified resolutions.
        val isSyntheticFallback = videoOnlyOptions.all { option ->
            option.id.startsWith("video_") &&
                option.id.endsWith("p") &&
                option.estimatedSizeBytes == 0L
        }
        if (isSyntheticFallback) return emptyList()

        val byHeight = LinkedHashMap<Int, MediaFormatOption>()
        videoOnlyOptions.forEach { option ->
            val height = parseResolutionHeight(option) ?: return@forEach
            if (height in ALLOWED_HEIGHTS && !byHeight.containsKey(height)) {
                byHeight[height] = option
            }
        }

        return ALLOWED_SHARE_QUALITIES.mapNotNull { quality ->
            val height = quality.height ?: return@mapNotNull null
            byHeight[height]?.let { option ->
                VerifiedShareQuality(quality = quality, option = option)
            }
        }
    }

    private fun parseResolutionHeight(option: MediaFormatOption): Int? {
        val fromResolution = option.resolution?.filter(Char::isDigit)?.toIntOrNull()
        if (fromResolution != null && fromResolution > 0) return fromResolution
        val fromLabel = option.label.filter(Char::isDigit).toIntOrNull()
        return fromLabel?.takeIf { it > 0 }
    }

    @Suppress("DEPRECATION")
    private fun finishSilently() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ShareDownloadModal(
        state: ShareDialogUiState,
        saveAsDefault: Boolean,
        isSubmitting: Boolean,
        onToggleSaveAsDefault: (Boolean) -> Unit,
        onSelectQuality: (YouTubeHubQuality) -> Unit,
        onDownloadNow: () -> Unit,
        onSaveToCaptureQueue: () -> Unit,
        onDismiss: () -> Unit
    ) {
        if (state is ShareDialogUiState.Hidden) return

        Dialog(
            onDismissRequest = { if (!isSubmitting) onDismiss() },
            properties = DialogProperties(
                dismissOnBackPress = !isSubmitting,
                dismissOnClickOutside = !isSubmitting,
                usePlatformDefaultWidth = false
            )
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(22.dp),
                color = LIME_SURFACE_CARD,
                border = BorderStroke(1.dp, LIME_ACCENT.copy(alpha = 0.4f)),
                tonalElevation = 10.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = LIME_ACCENT,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.Download,
                                        contentDescription = null,
                                        tint = LIME_ON_ACCENT,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = "Descargar con Plexoh",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Calidad de video directa",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LIME_TEXT_SECONDARY
                                )
                            }
                        }
                        IconButton(onClick = onDismiss, enabled = !isSubmitting) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cerrar", tint = Color.White)
                        }
                    }

                    when (state) {
                        ShareDialogUiState.Hidden -> Unit
                        is ShareDialogUiState.Loading -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = LIME_ACCENT,
                                    modifier = Modifier.size(34.dp)
                                )
                                Text(
                                    text = "Analizando enlace y calidades...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White
                                )
                                Text(
                                    text = state.previewUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LIME_TEXT_SECONDARY,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = onSaveToCaptureQueue,
                                enabled = !isSubmitting,
                                border = BorderStroke(1.dp, LIME_ACCENT.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Rounded.BookmarkAdd,
                                    contentDescription = null,
                                    tint = LIME_ACCENT,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Guardar en Cola de Captura", color = LIME_ACCENT)
                            }
                        }

                        is ShareDialogUiState.Ready -> {
                            val meta = state.metadata
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(96.dp)
                                        .aspectRatio(16f / 9f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF0D110E)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!meta?.thumbnailUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = meta?.thumbnailUrl,
                                            contentDescription = meta?.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            Icons.Rounded.Download,
                                            contentDescription = null,
                                            tint = LIME_ACCENT.copy(alpha = 0.7f)
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = meta?.title?.takeIf { it.isNotBlank() } ?: "Enlace compartido",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subtitle = buildList {
                                        meta?.authorOrSite?.takeIf { it.isNotBlank() }?.let(::add)
                                        meta?.durationSeconds?.takeIf { it > 0L }?.let { secs ->
                                            add(formatDuration(secs))
                                        }
                                    }.joinToString(" • ")
                                    if (subtitle.isNotBlank()) {
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = LIME_TEXT_SECONDARY,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            if (state.availableQualities.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Calidad disponible (solo video)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        state.availableQualities.forEach { verified ->
                                            val isSelected = state.selectedQuality == verified.quality
                                            val chipLabel = if (verified.option.estimatedSizeBytes > 0L) {
                                                "${verified.quality.label} • ${verified.option.estimatedSizeLabel}"
                                            } else {
                                                verified.quality.label
                                            }
                                            FilterChip(
                                                selected = isSelected,
                                                onClick = { onSelectQuality(verified.quality) },
                                                enabled = !isSubmitting,
                                                label = {
                                                    Text(
                                                        chipLabel,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                    )
                                                },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = LIME_ACCENT,
                                                    selectedLabelColor = LIME_ON_ACCENT,
                                                    containerColor = LIME_SURFACE_ELEVATED,
                                                    labelColor = Color.White
                                                ),
                                                border = FilterChipDefaults.filterChipBorder(
                                                    enabled = !isSubmitting,
                                                    selected = isSelected,
                                                    borderColor = Color(0xFF334033),
                                                    selectedBorderColor = LIME_ACCENT
                                                )
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = LIME_SURFACE_ELEVATED,
                                    border = BorderStroke(1.dp, Color(0xFF2C3B2C)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Usar como calidad predeterminada",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "Si esta calidad no está disponible o falla, el enlace se guardará en Cola de Captura.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = LIME_TEXT_SECONDARY,
                                                lineHeight = 14.sp
                                            )
                                        }
                                        Switch(
                                            checked = saveAsDefault,
                                            onCheckedChange = onToggleSaveAsDefault,
                                            enabled = !isSubmitting,
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = LIME_ON_ACCENT,
                                                checkedTrackColor = LIME_ACCENT
                                            )
                                        )
                                    }
                                }

                                Button(
                                    onClick = onDownloadNow,
                                    enabled = !isSubmitting && state.selectedQuality != null,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = LIME_ACCENT,
                                        contentColor = LIME_ON_ACCENT
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(46.dp)
                                ) {
                                    if (isSubmitting) {
                                        CircularProgressIndicator(
                                            color = LIME_ON_ACCENT,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("Encolando...", fontWeight = FontWeight.Bold)
                                    } else {
                                        Icon(
                                            Icons.Rounded.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "Descargar ahora",
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                OutlinedButton(
                                    onClick = onSaveToCaptureQueue,
                                    enabled = !isSubmitting,
                                    border = BorderStroke(1.dp, Color(0xFF3A4A3A)),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        Icons.Rounded.BookmarkAdd,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Guardar en Cola de Captura", color = Color.White)
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = LIME_SURFACE_ELEVATED,
                                    border = BorderStroke(1.dp, LIME_ACCENT.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.WarningAmber,
                                            contentDescription = null,
                                            tint = LIME_ACCENT
                                        )
                                        Text(
                                            text = state.errorMessage
                                                ?: "No se encontraron calidades compatibles (480p / 720p / 1080p).",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White
                                        )
                                    }
                                }

                                Button(
                                    onClick = onSaveToCaptureQueue,
                                    enabled = !isSubmitting,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = LIME_ACCENT,
                                        contentColor = LIME_ON_ACCENT
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(46.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.BookmarkAdd,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Guardar en Cola de Captura", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun formatDuration(durationSeconds: Long): String {
        val total = durationSeconds.coerceAtLeast(0L)
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    companion object {
        private const val SOURCE_SHARE_FALLBACK = "SHARE_FALLBACK"
        private const val EXTRACTION_TIMEOUT_MS = 18_000L
        private val ALLOWED_SHARE_QUALITIES = listOf(
            YouTubeHubQuality.P1080,
            YouTubeHubQuality.P720,
            YouTubeHubQuality.P480
        )
        private val ALLOWED_HEIGHTS = setOf(1080, 720, 480)
        private val LIME_ACCENT = Color(0xFFAEEA00)
        private val LIME_ON_ACCENT = Color(0xFF08141A)
        private val LIME_SURFACE_CARD = Color(0xFF141914)
        private val LIME_SURFACE_ELEVATED = Color(0xFF1E261E)
        private val LIME_TEXT_SECONDARY = Color(0xFFA4B8A4)
    }
}
