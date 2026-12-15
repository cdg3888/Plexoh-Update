package com.cdgapp.plexoh.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cdgapp.plexoh.data.preferences.DefaultSearchEngine
import com.cdgapp.plexoh.domain.model.*
import com.cdgapp.plexoh.ui.theme.PlexohColors
import com.cdgapp.plexoh.ui.theme.plexohPalettePreview

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenShieldSettings: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val components by viewModel.libraryComponents.collectAsStateWithLifecycle()
    val isCheckingUpdates by viewModel.isCheckingUpdates.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val diagnosticLogs by viewModel.diagnosticLogs.collectAsStateWithLifecycle()
    val cookieSessions by viewModel.cookieSessions.collectAsStateWithLifecycle()

    val cookieFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importCookiesFromUris(uris)
        }
    }

    val exportCookieLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            viewModel.exportCookiesToUri(uri)
        }
    }

    val exportDiagnosticLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            viewModel.exportDiagnosticLog(context, uri)
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackupJson(uri)
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importBackupJson(uri)
        }
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val msg = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeFeedback()
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Ajustes y Librerías",
                        color = PlexohColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Volver",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PlexohColors.Background
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. LIBRERÍAS INDEPENDIENTES
            item(key = "section_libraries") {
                SettingsSectionHeader(Icons.Rounded.Extension, "Librerías Independientes")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Frecuencia de búsqueda automática:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlexohColors.TextSecondary
                        )
                        Text(
                            text = "yt-dlp y las listas Shield pueden actualizarse sin reconstruir la app. NewPipe, FFmpeg, LibVLC y Media3 se actualizan mediante una nueva APK.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PlexohColors.TextSecondary
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            UpdateCheckInterval.entries.forEach { interval ->
                                SettingsChip(
                                    selected = settings.updateCheckInterval == interval,
                                    label = interval.label,
                                    onClick = { viewModel.setUpdateInterval(interval) }
                                )
                            }
                        }

                        Text(
                            text = "Canal de yt-dlp: NIGHTLY (parches rápidos)",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )

                        Button(
                            onClick = viewModel::checkLibraryUpdates,
                            enabled = !isCheckingUpdates,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlexohColors.ElectricCyan,
                                contentColor = PlexohColors.OnCyan
                            )
                        ) {
                            if (isCheckingUpdates) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = PlexohColors.OnCyan
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text("Buscar actualizaciones de librerías", fontWeight = FontWeight.Bold)
                        }
                    }

                    HorizontalDivider(color = PlexohColors.BorderSubtle)

                    components.forEachIndexed { index, component ->
                        LibraryComponentRow(
                            info = component,
                            onUpdate = { viewModel.updateSingleLibrary(component.id) }
                        )
                        if (index < components.lastIndex) {
                            HorizontalDivider(color = PlexohColors.BorderSubtle)
                        }
                    }

                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Actualización de Plexoh",
                            style = MaterialTheme.typography.titleMedium,
                            color = PlexohColors.TextPrimary
                        )
                        Text(
                            text = "Las nuevas versiones se publican en GitHub Releases. Android solicitará confirmación y conservará tus descargas y ajustes (requiere la misma firma de instalación).",
                            style = MaterialTheme.typography.bodySmall,
                            color = PlexohColors.TextSecondary
                        )
                        uiState.availableAppUpdate?.let { update ->
                            var showFullReleaseNotes by remember(update.versionName) { mutableStateOf(false) }
                            val sizeLabel = remember(update.assetSizeBytes) {
                                if (update.assetSizeBytes > 0L) {
                                    String.format(java.util.Locale.US, " • %.1f MB", update.assetSizeBytes / (1024.0 * 1024.0))
                                } else {
                                    ""
                                }
                            }
                            Text(
                                text = "Nueva versión ${update.versionName} disponible$sizeLabel",
                                style = MaterialTheme.typography.titleSmall,
                                color = PlexohColors.ElectricCyan
                            )
                            if (update.releaseNotes.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = PlexohColors.SurfaceElevated,
                                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Qué hay de nuevo",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = PlexohColors.TextPrimary
                                        )
                                        Text(
                                            text = update.releaseNotes,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = PlexohColors.TextSecondary,
                                            maxLines = if (showFullReleaseNotes) Int.MAX_VALUE else 4,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (update.releaseNotes.length > 160 || update.releaseNotes.lines().size > 4) {
                                            TextButton(
                                                onClick = { showFullReleaseNotes = !showFullReleaseNotes },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_toggle_release_notes_btn")
                                            ) {
                                                Text(
                                                    text = if (showFullReleaseNotes) "Ocultar notas" else "Ver notas completas",
                                                    color = PlexohColors.ElectricCyan
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Button(
                                onClick = { viewModel.installAppUpdate(context) },
                                enabled = !uiState.isInstallingAppUpdate,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_install_app_update_btn"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PlexohColors.ElectricCyan,
                                    contentColor = PlexohColors.OnCyan
                                )
                            ) {
                                if (uiState.isInstallingAppUpdate) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = PlexohColors.OnCyan
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                Text("Descargar e instalar", fontWeight = FontWeight.Bold)
                            }
                        }
                        uiState.appUpdateErrorGuidance?.let { guidance ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = PlexohColors.Error.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, PlexohColors.Error.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_app_update_guidance")
                            ) {
                                Text(
                                    text = guidance,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PlexohColors.Error,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        if (uiState.availableAppUpdate == null && uiState.hasCheckedAppUpdate) {
                            Text(
                                text = "No se encontró una release más reciente.",
                                style = MaterialTheme.typography.bodySmall,
                                color = PlexohColors.Success
                            )
                        }
                        if (uiState.availableAppUpdate != null || uiState.appUpdateErrorGuidance != null) {
                            OutlinedButton(
                                onClick = { viewModel.openReleasePageInBrowser(context) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_open_github_release_btn"),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = PlexohColors.TextPrimary
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Ver release en GitHub")
                            }
                        }
                        OutlinedButton(
                            onClick = viewModel::checkForAppUpdate,
                            enabled = !uiState.isCheckingAppUpdate,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_check_app_update_btn"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.ElectricCyan
                            )
                        ) {
                            if (uiState.isCheckingAppUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = PlexohColors.ElectricCyan
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text("Buscar actualización de Plexoh")
                        }
                    }
                }
            }

            // 2. COOKIES Y SESIÓN WEB
            item(key = "section_cookies") {
                SettingsSectionHeader(Icons.Rounded.Cookie, "Cookies y Sesiones Web")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val activeCookiesCount = cookieSessions.totalCookiesCount.coerceAtLeast(settings.importedCookiesCount)
                        Text(
                            text = "Importa o agrega múltiples archivos Netscape (cookies.txt). Las cookies nuevas se fusionan por dominio sin borrar las demás plataformas.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlexohColors.TextSecondary
                        )
                        Text(
                            text = "Cookies importadas activas: $activeCookiesCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.ElectricCyan
                        )

                        if (cookieSessions.detectedPlatforms.isNotEmpty()) {
                            Text(
                                text = "Sesiones cargadas: ${cookieSessions.detectedPlatforms.joinToString(", ")}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PlexohColors.TextPrimary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                cookieSessions.detectedPlatforms.forEach { platform ->
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = PlexohColors.ElectricCyanContainer,
                                        border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.6f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = PlexohColors.ElectricCyan,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = platform,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = PlexohColors.ElectricCyan
                                            )
                                        }
                                    }
                                }
                            }
                        } else if (cookieSessions.hasMissingSessionTokensWarning) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = PlexohColors.Error.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, PlexohColors.Error.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Advertencia: el archivo importado no contiene tokens de inicio de sesión activos (ej. sessionid, c_user/xs, SID, auth_token).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PlexohColors.Error,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { cookieFileLauncher.launch(arrayOf("text/plain", "*/*")) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = PlexohColors.ElectricCyan
                                )
                            ) {
                                Text(
                                    text = "Agregar archivo de cookies",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = viewModel::openPasteCookiesDialog,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = PlexohColors.TextPrimary
                                )
                            ) {
                                Text("Pegar texto")
                            }
                        }

                        if (activeCookiesCount > 0) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                TextButton(onClick = { exportCookieLauncher.launch("plexoh_cookies.txt") }) {
                                    Text("Exportar cookies.txt", color = PlexohColors.ElectricCyan)
                                }
                                TextButton(onClick = viewModel::clearCookies) {
                                    Text("Limpiar cookies", color = PlexohColors.Error)
                                }
                            }
                        }
                    }
                }
            }

            item(key = "section_cast") {
                SettingsSectionHeader(Icons.Rounded.Cast, "Transmitir a TV")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "El selector prioriza el protocolo elegido y muestra los dispositivos compatibles disponibles en la red local.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CastProtocolPreference.entries.forEach { preference ->
                                SettingsChip(
                                    selected = settings.castProtocolPreference == preference,
                                    label = preference.label,
                                    onClick = { viewModel.setCastProtocolPreference(preference) }
                                )
                            }
                        }
                    }
                }
            }

            // 3. NAVEGADOR WEB Y ESCUDO
            item(key = "section_browser") {
                SettingsSectionHeader(Icons.Rounded.Public, "Navegador Web")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = settings.browserHomeUrl,
                            onValueChange = viewModel::setBrowserHomeUrl,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Página inicial del Navegador (opcional)") },
                            placeholder = { Text("Vacío = pantalla inicial Plexoh") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PlexohColors.ElectricCyan,
                                unfocusedBorderColor = PlexohColors.BorderSubtle,
                                focusedLabelColor = PlexohColors.ElectricCyan,
                                unfocusedLabelColor = PlexohColors.TextSecondary,
                                focusedTextColor = PlexohColors.TextPrimary,
                                unfocusedTextColor = PlexohColors.TextPrimary
                            )
                        )

                        Text(
                            text = "Buscador predeterminado:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DefaultSearchEngine.entries.forEach { engine ->
                                SettingsChip(
                                    selected = settings.searchEngine == engine,
                                    label = engine.label,
                                    onClick = { viewModel.setSearchEngine(engine) }
                                )
                            }
                        }

                        Text(
                            text = "Modo de User-Agent:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            UserAgentMode.entries.forEach { mode ->
                                SettingsChip(
                                    selected = settings.userAgentMode == mode,
                                    label = mode.label,
                                    onClick = { viewModel.setUserAgentMode(mode) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenShieldSettings,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = PlexohColors.ElectricCyan
                                )
                            ) {
                                Icon(Icons.Rounded.Shield, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Escudo AdBlock")
                            }
                            OutlinedButton(
                                onClick = { viewModel.clearSessions(context) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = PlexohColors.TextPrimary
                                )
                            ) {
                                Text("Limpiar sesiones")
                            }
                        }
                    }
                }
            }

            // 4. MEDIA SNIFFER Y DESCARGAS
            item(key = "section_sniffer_downloads") {
                SettingsSectionHeader(Icons.Rounded.Radar, "Media Sniffer y Descargas")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Filtro de medios en Sniffer:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SnifferMediaTypeFilter.entries.forEach { type ->
                                SettingsChip(
                                    selected = settings.snifferFilter.mediaType == type,
                                    label = type.label,
                                    onClick = { viewModel.setSnifferMediaType(type) }
                                )
                            }
                        }

                        Text(
                            text = "Formato de audio en Sniffer:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SnifferAudioFormatFilter.entries.forEach { format ->
                                SettingsChip(
                                    selected = settings.snifferFilter.audioFormat == format,
                                    label = format.label,
                                    onClick = { viewModel.setSnifferAudioFormat(format) }
                                )
                            }
                        }

                        Text(
                            text = "Calidad mínima en Sniffer:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SnifferQualityFilter.entries.forEach { q ->
                                SettingsChip(
                                    selected = settings.snifferFilter.minQuality == q,
                                    label = q.label,
                                    onClick = { viewModel.setSnifferMinQuality(q) }
                                )
                            }
                        }

                        Text(
                            text = "Duración mínima de video en Sniffer:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SnifferDurationFilter.entries.forEach { duration ->
                                SettingsChip(
                                    selected = settings.snifferFilter.minDuration == duration,
                                    label = duration.label,
                                    onClick = { viewModel.setSnifferMinDuration(duration) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Ocultar .m3u8 de solo audio en Sniffer",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PlexohColors.TextPrimary
                                )
                                Text(
                                    text = "Filtra pistas de audio HLS aisladas cuando buscas video",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PlexohColors.TextSecondary
                                )
                            }
                            Switch(
                                checked = settings.snifferFilter.hideAudioOnlyHls,
                                onCheckedChange = viewModel::setSnifferHideAudioOnlyHls,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = PlexohColors.OnCyan,
                                    checkedTrackColor = PlexohColors.ElectricCyan,
                                    uncheckedThumbColor = PlexohColors.TextSecondary,
                                    uncheckedTrackColor = PlexohColors.SurfaceElevated
                                )
                            )
                        }

                        HorizontalDivider(color = PlexohColors.BorderSubtle)

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Download, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Motor para YouTube:", style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            YouTubeEnginePreference.entries.forEach { pref ->
                                SettingsChip(
                                    selected = settings.youtubeEngine == pref,
                                    label = pref.label,
                                    onClick = { viewModel.setYouTubeEngine(pref) }
                                )
                            }
                        }

                        Text(
                            text = "Motor de reproducción de Video:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VideoPlayerEngine.entries.forEach { engine ->
                                SettingsChip(
                                    selected = settings.videoPlayerEngine == engine,
                                    label = engine.label,
                                    onClick = { viewModel.setVideoPlayerEngine(engine) }
                                )
                            }
                        }

                        Text(
                            text = "Calidad predeterminada en Descarga Masiva:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BulkQualityOption.entries.forEach { q ->
                                SettingsChip(
                                    selected = settings.defaultBulkQuality == q,
                                    label = q.label,
                                    onClick = { viewModel.setDefaultBulkQuality(q) }
                                )
                            }
                        }

                        Text(
                            text = "Formato predeterminado de Plexoh Music Hub:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AudioQualityFormat.entries.forEach { format ->
                                SettingsChip(
                                    selected = settings.defaultMusicAudioFormat == format,
                                    label = format.label,
                                    onClick = { viewModel.setDefaultMusicAudioFormat(format) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = settings.downloadSubfolder,
                            onValueChange = viewModel::setDownloadSubfolder,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Carpeta destino base en Download/") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PlexohColors.ElectricCyan,
                                unfocusedBorderColor = PlexohColors.BorderSubtle,
                                focusedLabelColor = PlexohColors.ElectricCyan,
                                unfocusedLabelColor = PlexohColors.TextSecondary,
                                focusedTextColor = PlexohColors.TextPrimary,
                                unfocusedTextColor = PlexohColors.TextPrimary
                            )
                        )

                        Text(
                            text = "Límite de descargas simultáneas:",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2, 3).forEach { limit ->
                                SettingsChip(
                                    selected = settings.maxConcurrentDownloads == limit,
                                    label = "$limit",
                                    onClick = { viewModel.setMaxConcurrentDownloads(limit) }
                                )
                            }
                        }

                        SettingsSwitchRow(
                            title = "Solo descargar con Wi-Fi",
                            subtitle = "Pausa descargas nuevas si solo hay datos móviles",
                            checked = settings.wifiOnlyDownloads,
                            onCheckedChange = viewModel::setWifiOnlyDownloads
                        )

                        HorizontalDivider(color = PlexohColors.BorderSubtle)

                        SettingsSwitchRow(
                            title = "Priorizar compatibilidad H.264 (avc1)",
                            subtitle = "Ahorra batería y evita errores en galería; desactívalo para priorizar máxima calidad VP9/AV1 en LibVLC",
                            checked = settings.preferAvcCompatibility,
                            onCheckedChange = viewModel::setPreferAvcCompatibility
                        )

                        HorizontalDivider(color = PlexohColors.BorderSubtle)

                        SettingsSwitchRow(
                            title = "Ventana flotante automática (PiP)",
                            subtitle = "Activa Picture-in-Picture al salir de la app mientras se reproduce un video",
                            checked = settings.enableGlobalPictureInPicture,
                            onCheckedChange = viewModel::setEnableGlobalPictureInPicture
                        )
                    }
                }
            }

            // 5. PERSONALIZACIÓN DE INICIO
            item(key = "section_appearance") {
                SettingsSectionHeader(Icons.Rounded.Palette, "Personalización de Inicio")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsCard {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        ThemeSelectorDropdownRow(
                            selectedAccent = settings.themeAccent,
                            onSelectAccent = viewModel::setThemeAccent
                        )
                        HorizontalDivider(color = PlexohColors.BorderSubtle)
                        SettingsSwitchRow(
                            title = "Tarjeta inteligente de Portapapeles",
                            subtitle = "Muestra acceso rápido cuando copias un enlace",
                            checked = settings.showClipboardCardOnHome,
                            onCheckedChange = viewModel::setShowClipboardCardOnHome
                        )
                        HorizontalDivider(color = PlexohColors.BorderSubtle)
                        SettingsSwitchRow(
                            title = "Accesos directos a sitios web",
                            subtitle = "Muestra tus sitios favoritos fijados en Inicio",
                            checked = settings.showShortcutsOnHome,
                            onCheckedChange = viewModel::setShowShortcutsOnHome
                        )
                    }
                }
            }

            item(key = "section_turbo_capture") {
                TurboAndCaptureSettingsCard(
                    settings = settings,
                    onTurboThreadsChange = viewModel::setTurboThreadsPerDownload,
                    onDownloadSubtitlesChange = viewModel::setDownloadSubtitles,
                    onSubtitleLanguageChange = viewModel::setSubtitleLanguage,
                    onEmbedTagsChange = viewModel::setEmbedMediaTags,
                    onCaptureModeChange = viewModel::setCaptureModeEnabled,
                    onSimpleCacheMaxMbChange = viewModel::setSimpleCacheMaxMb,
                    cacheUsageLabel = uiState.cacheUsageLabel,
                    isClearingCache = uiState.isClearingCache,
                    onClearCacheClick = viewModel::clearMultimediaCache,
                    onFeedback = viewModel::notifyFeedback
                )
            }

            item(key = "section_security_backup") {
                SecurityAndBackupSettingsCard(
                    settings = settings,
                    onBiometricLockModeChange = viewModel::setBiometricLockMode,
                    onExportBackupClick = { exportBackupLauncher.launch("plexoh_respaldo.json") },
                    onImportBackupClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) }
                )
            }

            item(key = "section_diagnostics") {
                SettingsSectionHeader(Icons.Rounded.Description, "Diagnóstico")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val logLines = remember(diagnosticLogs) {
                            if (diagnosticLogs.isBlank()) listOf("Sin eventos registrados.")
                            else diagnosticLogs.trimEnd().lines()
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = PlexohColors.Background,
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                items(logLines) { line ->
                                    Text(
                                        text = line,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PlexohColors.ElectricCyan
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(diagnosticLogs))
                                    viewModel.notifyFeedback("Log copiado")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copiar")
                            }
                            OutlinedButton(
                                onClick = { exportDiagnosticLauncher.launch("plexoh_diagnostico.txt") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Exportar .txt")
                            }
                            TextButton(onClick = viewModel::clearDiagnosticLog) {
                                Text("Limpiar", color = PlexohColors.Error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (uiState.showPasteCookiesDialog) {
        PasteCookiesDialog(
            onDismiss = viewModel::dismissPasteCookiesDialog,
            onImport = viewModel::importRawCookies
        )
    }
}

@Composable
private fun LibraryComponentRow(info: LibraryComponentInfo, onUpdate: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = info.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = PlexohColors.TextPrimary
                )
                if (info.hasUpdateAvailable) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = PlexohColors.ElectricCyanContainer
                    ) {
                        Text(
                            text = "Nueva",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.ElectricCyan,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = "Versión: ${info.currentVersion}" +
                    (info.latestVersion?.let { " → Última: $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
                color = PlexohColors.TextSecondary
            )
            if (info.statusNote.isNotBlank()) {
                Text(
                    text = info.statusNote,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (info.hasUpdateAvailable) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                )
            }
        }

        if (info.canSelfUpdate) {
            OutlinedButton(
                onClick = onUpdate,
                enabled = !info.isCheckingOrUpdating,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = PlexohColors.ElectricCyan)
            ) {
                if (info.isCheckingOrUpdating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = PlexohColors.ElectricCyan
                    )
                } else {
                    Text("Actualizar", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PasteCookiesDialog(
    onDismiss: () -> Unit,
    onImport: (rawText: String, domain: String) -> Unit
) {
    var domain by remember { mutableStateOf("") }
    var rawCookies by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text("Importar Cookies", color = PlexohColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = domain,
                    onValueChange = { domain = it },
                    singleLine = true,
                    label = { Text("Dominio (solo si pegas nombre=valor)") },
                    placeholder = { Text("https://ejemplo.com") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rawCookies,
                    onValueChange = { rawCookies = it },
                    label = { Text("Contenido Netscape cookies.txt o pares") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onImport(rawCookies, domain) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = PlexohColors.ElectricCyan,
                    contentColor = PlexohColors.OnCyan
                )
            ) {
                Text("Importar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = PlexohColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun SettingsSectionHeader(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = title, style = MaterialTheme.typography.titleMedium, color = PlexohColors.ElectricCyan)
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        content()
    }
}

@Composable
private fun SettingsChip(selected: Boolean, label: String, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = PlexohColors.ElectricCyanContainer,
            selectedLabelColor = PlexohColors.ElectricCyan,
            containerColor = PlexohColors.SurfaceElevated,
            labelColor = PlexohColors.TextSecondary
        )
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.labelMedium, color = PlexohColors.TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PlexohColors.OnCyan,
                checkedTrackColor = PlexohColors.ElectricCyan,
                uncheckedThumbColor = PlexohColors.TextSecondary,
                uncheckedTrackColor = PlexohColors.SurfaceElevated
            )
        )
    }
}

@Composable
private fun ThemeSelectorDropdownRow(
    selectedAccent: ThemeAccentOption,
    onSelectAccent: (ThemeAccentOption) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "theme_dropdown_arrow_rotation"
    )
    val selectedPreview = remember(selectedAccent) { plexohPalettePreview(selectedAccent) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Tema y acento visual:",
            style = MaterialTheme.typography.labelMedium,
            color = PlexohColors.TextSecondary
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = true }
                    .testTag("theme_dropdown_button"),
                shape = RoundedCornerShape(12.dp),
                color = PlexohColors.SurfaceElevated,
                border = BorderStroke(
                    width = if (expanded) 1.5.dp else 1.dp,
                    color = if (expanded) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ThemeSwatchBadge(
                            background = selectedPreview.background,
                            accent = selectedPreview.accent,
                            border = selectedPreview.borderSubtle
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selectedAccent.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = PlexohColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${selectedAccent.category.label} · ${ThemeAccentOption.entries.size} temas",
                                style = MaterialTheme.typography.labelMedium,
                                color = PlexohColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Seleccionar tema",
                        tint = PlexohColors.ElectricCyan,
                        modifier = Modifier.rotate(arrowRotation)
                    )
                }
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier
                    .widthIn(min = 280.dp, max = 360.dp)
                    .heightIn(max = 380.dp)
                    .background(PlexohColors.SurfaceElevated)
            ) {
                ThemeCategory.entries.forEachIndexed { categoryIndex, category ->
                    if (categoryIndex > 0) {
                        HorizontalDivider(
                            color = PlexohColors.BorderSubtle,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                    Text(
                        text = category.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = PlexohColors.ElectricCyan,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    ThemeAccentOption.entries
                        .filter { it.category == category }
                        .forEach { accent ->
                            val isSelected = accent == selectedAccent
                            val preview = remember(accent) { plexohPalettePreview(accent) }
                            DropdownMenuItem(
                                modifier = Modifier.testTag("theme_option_${accent.name.lowercase()}"),
                                leadingIcon = {
                                    ThemeSwatchBadge(
                                        background = preview.background,
                                        accent = preview.accent,
                                        border = preview.borderSubtle
                                    )
                                },
                                text = {
                                    Text(
                                        text = accent.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) PlexohColors.ElectricCyan else PlexohColors.TextPrimary
                                    )
                                },
                                trailingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Tema activo",
                                            tint = PlexohColors.ElectricCyan,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
                                    null
                                },
                                onClick = {
                                    onSelectAccent(accent)
                                    expanded = false
                                }
                            )
                        }
                }
            }
        }
    }
}

@Composable
private fun ThemeSwatchBadge(
    background: androidx.compose.ui.graphics.Color,
    accent: androidx.compose.ui.graphics.Color,
    border: androidx.compose.ui.graphics.Color
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .border(1.dp, border, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(accent)
        )
    }
}

