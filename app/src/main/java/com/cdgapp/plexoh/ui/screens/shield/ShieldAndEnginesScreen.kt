package com.cdgapp.plexoh.ui.screens.shield

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cdgapp.plexoh.domain.model.ShieldDohMode
import com.cdgapp.plexoh.domain.model.ShieldProtectionMode
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShieldAndEnginesScreen(onBack: () -> Unit, viewModel: ShieldViewModel = hiltViewModel()) {
    val shieldConfig by viewModel.shieldConfig.collectAsStateWithLifecycle()
    val filterStats by viewModel.filterStats.collectAsStateWithLifecycle()
    val dohStats by viewModel.dohStats.collectAsStateWithLifecycle()
    val extractorStatus by viewModel.extractorStatus.collectAsStateWithLifecycle()
    val allowlistedHosts by viewModel.allowlistedHosts.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val activeMode = shieldConfig.protectionMode
    val isDohEnabled = shieldConfig.dohMode == ShieldDohMode.ADGUARD_DOH

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.loadFilterFile(uri.toString())
        }
    }

    LaunchedEffect(uiState.feedbackBanner) {
        val banner = uiState.feedbackBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(banner)
        viewModel.dismissBanner()
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Escudo y Motores",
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Hero Protection Level Selector Card
            SectionTitle(
                icon = Icons.Rounded.Shield,
                title = "Nivel de Protección"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Perfil del Escudo",
                                style = MaterialTheme.typography.titleMedium,
                                color = PlexohColors.TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = activeMode.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = PlexohColors.TextSecondary
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = when (activeMode) {
                                ShieldProtectionMode.OFF -> PlexohColors.SurfaceElevated
                                ShieldProtectionMode.STRICT -> PlexohColors.CyberVioletContainer
                                ShieldProtectionMode.BALANCED,
                                ShieldProtectionMode.CUSTOM -> PlexohColors.ElectricCyanContainer
                            },
                            border = BorderStroke(
                                1.dp,
                                when (activeMode) {
                                    ShieldProtectionMode.OFF -> PlexohColors.BorderSubtle
                                    ShieldProtectionMode.STRICT -> PlexohColors.CyberViolet
                                    ShieldProtectionMode.BALANCED,
                                    ShieldProtectionMode.CUSTOM -> PlexohColors.ElectricCyan
                                }
                            )
                        ) {
                            Text(
                                text = activeMode.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = when (activeMode) {
                                    ShieldProtectionMode.OFF -> PlexohColors.TextSecondary
                                    ShieldProtectionMode.STRICT -> PlexohColors.CyberViolet
                                    ShieldProtectionMode.BALANCED,
                                    ShieldProtectionMode.CUSTOM -> PlexohColors.ElectricCyan
                                },
                                modifier = Modifier
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                    .testTag("shield_active_mode_badge")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProtectionModeOptionCard(
                            title = "Equilibrado",
                            badge = "Recomendado",
                            selected = activeMode == ShieldProtectionMode.BALANCED,
                            accentViolet = false,
                            testTag = "shield_mode_balanced_btn",
                            onClick = { viewModel.applyProtectionMode(ShieldProtectionMode.BALANCED) },
                            modifier = Modifier.weight(1f)
                        )
                        ProtectionModeOptionCard(
                            title = "Estricto",
                            badge = "Máximo",
                            selected = activeMode == ShieldProtectionMode.STRICT,
                            accentViolet = true,
                            testTag = "shield_mode_strict_btn",
                            onClick = { viewModel.applyProtectionMode(ShieldProtectionMode.STRICT) },
                            modifier = Modifier.weight(1f)
                        )
                        ProtectionModeOptionCard(
                            title = "Desactivado",
                            badge = "Sin filtro",
                            selected = activeMode == ShieldProtectionMode.OFF,
                            accentViolet = false,
                            testTag = "shield_mode_off_btn",
                            onClick = { viewModel.applyProtectionMode(ShieldProtectionMode.OFF) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 2. Private DNS over HTTPS (AdGuard DoH)
            SectionTitle(
                icon = Icons.Rounded.Dns,
                title = "DNS Privado (DoH)"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(
                    1.dp,
                    if (isDohEnabled) PlexohColors.ElectricCyan.copy(alpha = 0.6f) else PlexohColors.BorderSubtle
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ShieldToggleRow(
                        title = "AdGuard DNS cifrado (DoH)",
                        subtitle = "Resuelve hosts mediante dns.adguard-dns.com para bloquear publicidad y rastreadores de red sin VPN externa",
                        checked = isDohEnabled,
                        switchTestTag = "shield_doh_adguard_switch",
                        onCheckedChange = { enabled ->
                            viewModel.setDohMode(if (enabled) ShieldDohMode.ADGUARD_DOH else ShieldDohMode.OFF)
                        }
                    )
                    if (isDohEnabled || dohStats.queriesResolved > 0) {
                        HorizontalDivider(color = PlexohColors.BorderSubtle)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Consultas DoH: ${dohStats.queriesResolved}",
                                style = MaterialTheme.typography.labelMedium,
                                color = PlexohColors.TextSecondary
                            )
                            Text(
                                text = "Dominios bloqueados: ${dohStats.domainsBlocked}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (dohStats.domainsBlocked > 0) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                            )
                        }
                    }
                }
            }

            // 3. Grouped Modular Controls
            SectionTitle(
                icon = Icons.Rounded.Block,
                title = "Anuncios y Anti-AdBlock"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ShieldToggleRow(
                        title = "Bloquear Anuncios",
                        subtitle = "Filtra hosts publicitarios y elementos cosméticos con protección de miniaturas y reproductores",
                        checked = shieldConfig.blockAds,
                        switchTestTag = "shield_global_ads_switch",
                        onCheckedChange = viewModel::setBlockAds
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Defensa Anti-AdBlock",
                        subtitle = "Neutraliza detectores (BlockAdBlock / FuckAdBlock / muros) con respuestas compatibles",
                        checked = shieldConfig.enableAntiAdblockDefuser,
                        switchTestTag = "shield_global_anti_adblock_switch",
                        onCheckedChange = viewModel::setAntiAdblockDefuserEnabled
                    )
                }
            }

            SectionTitle(
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                title = "Popups y Redirecciones"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ShieldToggleRow(
                        title = "Bloquear Popups Emergentes",
                        subtitle = "Impide ventanas emergentes sin interacción real",
                        checked = shieldConfig.blockPopups,
                        onCheckedChange = viewModel::setBlockPopups
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Bloquear Pestañas en Segundo Plano",
                        subtitle = "Evita aperturas ocultas o tab-unders",
                        checked = shieldConfig.blockBackgroundTabs,
                        onCheckedChange = viewModel::setBlockBackgroundTabs
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Bloquear Redirecciones por Clic",
                        subtitle = "Detiene desvíos forzados y esquemas externos (desactívalo para permitir redirecciones manuales)",
                        checked = shieldConfig.blockClickRedirects,
                        onCheckedChange = viewModel::setBlockClickRedirects
                    )
                }
            }

            SectionTitle(
                icon = Icons.Rounded.PlayCircle,
                title = "Video y Streaming"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                ShieldToggleRow(
                    title = "Bloquear Anuncios al Reproducir Video",
                    subtitle = "Bloquea anuncios pre-roll, overlays invisibles y popups al dar Play preservando botones y miniaturas",
                    checked = shieldConfig.blockVideoPlayAds,
                    switchTestTag = "shield_global_video_ads_switch",
                    onCheckedChange = viewModel::setBlockVideoPlayAds
                )
            }

            SectionTitle(
                icon = Icons.Rounded.Lock,
                title = "Privacidad y Red Avanzada"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ShieldToggleRow(
                        title = "Bloquear Rastreadores",
                        subtitle = "Detiene analíticas, telemetría, píxeles y llamadas sendBeacon de terceros",
                        checked = shieldConfig.blockTrackers,
                        switchTestTag = "shield_global_trackers_switch",
                        onCheckedChange = viewModel::setBlockTrackers
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Bloquear Cookies de Terceros",
                        subtitle = "Impide que dominios externos guarden o lean cookies entre sitios distintos",
                        checked = shieldConfig.blockThirdPartyCookies,
                        switchTestTag = "shield_global_third_party_cookies_switch",
                        onCheckedChange = viewModel::setBlockThirdPartyCookies
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Blindaje Estricto de Red",
                        subtitle = "Bloquea fetch/XHR externos, clics sintéticos en descargas y popups same-origin (activo en modo Estricto)",
                        checked = shieldConfig.blockStrictNetwork,
                        switchTestTag = "shield_global_strict_network_switch",
                        onCheckedChange = viewModel::setBlockStrictNetwork
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Anti-Huella Digital y WebRTC",
                        subtitle = "Mitiga fugas de IP local por WebRTC, fingerprinting de Canvas y lectura de hardware (activo en modo Estricto)",
                        checked = shieldConfig.blockFingerprinting,
                        switchTestTag = "shield_global_fingerprinting_switch",
                        onCheckedChange = viewModel::setBlockFingerprinting
                    )
                }
            }

            SectionTitle(
                icon = Icons.Rounded.SystemUpdateAlt,
                title = "Motores Independientes (Hot-Swap)"
            )

            // Independent Extractor Engine Update Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = extractorStatus.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlexohColors.TextPrimary
                    )
                    Text(
                        text = "Versión actual: ${extractorStatus.version} • ${extractorStatus.lastUpdatedLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexohColors.TextSecondary
                    )
                    Button(
                        onClick = viewModel::updateExtractorEngine,
                        enabled = !extractorStatus.isUpdating,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PlexohColors.ElectricCyan,
                            contentColor = PlexohColors.OnCyan
                        )
                    ) {
                        if (extractorStatus.isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = PlexohColors.OnCyan
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = "Actualizar Motor Extractor",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Independent Filter Lists Update Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = null,
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Listas de Filtros Dinámicos",
                            style = MaterialTheme.typography.titleMedium,
                            color = PlexohColors.TextPrimary
                        )
                    }

                    Text(
                        text = "Hosts cargados: ${filterStats.loadedHostRules} • Patrones redirección: ${filterStats.loadedRedirectPatterns}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexohColors.TextSecondary
                    )
                    Text(
                        text = "Origen: ${filterStats.activeSourceLabel} (${filterStats.lastUpdatedLabel})",
                        style = MaterialTheme.typography.labelMedium,
                        color = PlexohColors.TextSecondary
                    )

                    OutlinedTextField(
                        value = uiState.customFilterUrl,
                        onValueChange = viewModel::onCustomFilterUrlChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("URL de lista externa (opcional)") },
                        placeholder = { Text("https://.../hosts.txt") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PlexohColors.ElectricCyan,
                            unfocusedBorderColor = PlexohColors.BorderSubtle,
                            focusedLabelColor = PlexohColors.ElectricCyan,
                            unfocusedLabelColor = PlexohColors.TextSecondary,
                            focusedTextColor = PlexohColors.TextPrimary,
                            unfocusedTextColor = PlexohColors.TextPrimary
                        )
                    )

                    OutlinedButton(
                        onClick = viewModel::updateFilterLists,
                        enabled = !filterStats.isUpdating,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = PlexohColors.ElectricCyan
                        )
                    ) {
                        if (filterStats.isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = PlexohColors.ElectricCyan
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = "Actualizar Listas de Filtros",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                filePickerLauncher.launch(arrayOf("text/plain", "application/json", "*/*"))
                            },
                            enabled = !filterStats.isUpdating,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.TextPrimary
                            )
                        ) {
                            Text(text = "Cargar .txt / .json")
                        }
                        OutlinedButton(
                            onClick = viewModel::resetDefaultFilters,
                            enabled = !filterStats.isUpdating,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.TextSecondary
                            )
                        ) {
                            Text(text = "Restaurar base")
                        }
                    }
                }
            }

            SectionTitle(
                icon = Icons.Rounded.CheckCircle,
                title = "Sitios Permitidos (Lista Blanca)"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Los dominios agregados omiten el bloqueo de anuncios, DoH y redirecciones en el navegador.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlexohColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = uiState.manualAllowlistHost,
                            onValueChange = viewModel::onManualAllowlistHostChange,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("shield_allowlist_input"),
                            singleLine = true,
                            label = { Text("Dominio (ej. ejemplo.com)") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PlexohColors.ElectricCyan,
                                unfocusedBorderColor = PlexohColors.BorderSubtle,
                                focusedLabelColor = PlexohColors.ElectricCyan,
                                unfocusedLabelColor = PlexohColors.TextSecondary,
                                focusedTextColor = PlexohColors.TextPrimary,
                                unfocusedTextColor = PlexohColors.TextPrimary
                            )
                        )
                        Button(
                            onClick = viewModel::addAllowlistHost,
                            modifier = Modifier.testTag("shield_allowlist_add_btn"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlexohColors.ElectricCyan,
                                contentColor = PlexohColors.OnCyan
                            )
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Agregar dominio")
                        }
                    }

                    if (allowlistedHosts.isEmpty()) {
                        Text(
                            text = "No hay sitios en la lista blanca.",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                    } else {
                        allowlistedHosts.forEach { host ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = host,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PlexohColors.TextPrimary
                                )
                                IconButton(
                                    onClick = { viewModel.removeAllowlistHost(host) },
                                    modifier = Modifier.testTag("shield_allowlist_remove_$host")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Quitar $host",
                                        tint = PlexohColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ProtectionModeOptionCard(
    title: String,
    badge: String,
    selected: Boolean,
    accentViolet: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeBorder = if (accentViolet) PlexohColors.CyberViolet else PlexohColors.ElectricCyan
    val activeContainer = if (accentViolet) PlexohColors.CyberVioletContainer else PlexohColors.ElectricCyanContainer

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) activeContainer else PlexohColors.SurfaceElevated,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) activeBorder else PlexohColors.BorderSubtle
        ),
        modifier = modifier.testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (selected) activeBorder else PlexohColors.TextPrimary,
                maxLines = 1
            )
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) PlexohColors.TextPrimary else PlexohColors.TextSecondary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SectionTitle(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = PlexohColors.ElectricCyan,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = PlexohColors.ElectricCyan
        )
    }
}

@Composable
private fun ShieldToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    switchTestTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (switchTestTag != null) Modifier.testTag(switchTestTag) else Modifier,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PlexohColors.OnCyan,
                checkedTrackColor = PlexohColors.ElectricCyan,
                uncheckedThumbColor = PlexohColors.TextSecondary,
                uncheckedTrackColor = PlexohColors.SurfaceElevated
            )
        )
    }
}
