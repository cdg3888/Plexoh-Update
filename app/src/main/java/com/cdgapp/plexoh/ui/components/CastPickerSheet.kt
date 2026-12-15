package com.cdgapp.plexoh.ui.components

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.ContextThemeWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.app.MediaRouteButton
import androidx.mediarouter.app.MediaRouteChooserDialog
import androidx.mediarouter.app.MediaRouteChooserDialogFragment
import androidx.mediarouter.app.MediaRouteControllerDialog
import androidx.mediarouter.app.MediaRouteControllerDialogFragment
import androidx.mediarouter.app.MediaRouteDialogFactory
import com.cdgapp.plexoh.R
import com.cdgapp.plexoh.domain.contracts.ScreencastProvider
import com.cdgapp.plexoh.domain.model.CastProtocolPreference
import com.cdgapp.plexoh.domain.model.ScreencastDevice
import com.cdgapp.plexoh.domain.model.ScreencastState
import com.google.android.gms.cast.framework.CastButtonFactory
import kotlinx.coroutines.launch

@Composable
fun CastPickerSheet(
    streamUrl: String,
    title: String,
    mimeType: String,
    headers: Map<String, String>,
    protocolPreference: CastProtocolPreference = CastProtocolPreference.ASK_ALWAYS,
    provider: ScreencastProvider,
    onError: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var requestError by remember(streamUrl) { mutableStateOf<String?>(null) }
    val castDevices by provider.discoveredCastDevices.collectAsStateWithLifecycle()
    val dlnaDevices by provider.discoveredDlnaDevices.collectAsStateWithLifecycle()
    val castState by provider.castState.collectAsStateWithLifecycle()
    val discoveryPermission = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
    }
    var hasDiscoveryPermission by remember(discoveryPermission) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, discoveryPermission) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionRequested by remember(provider) { mutableStateOf(false) }
    var mediaRouteButtonRef by remember { mutableStateOf<MediaRouteButton?>(null) }
    val reportError: (String) -> Unit = { message ->
        requestError = message
        onError(message)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasDiscoveryPermission = granted
        if (granted) {
            scope.launch {
                provider.startDiscovery().onFailure { error ->
                    reportError(error.message ?: "No se pudieron buscar dispositivos de transmisión")
                }
            }
        }
    }

    LaunchedEffect(provider) {
        requestError = null
        if (!hasDiscoveryPermission && !permissionRequested) {
            permissionRequested = true
            runCatching { permissionLauncher.launch(discoveryPermission) }
        }
        provider.startDiscovery().onFailure { error ->
            reportError(error.message ?: "No se pudieron buscar dispositivos de transmisión")
        }
    }

    LaunchedEffect(provider, streamUrl, title, mimeType, headers) {
        if (streamUrl.isNotBlank()) {
            provider.castMedia(streamUrl, title, mimeType, headers).onFailure { error ->
                reportError(error.message ?: "No se pudo preparar el stream para Chromecast")
            }
        }
    }

    fun closePicker() {
        scope.launch {
            provider.cancelPendingCast()
            provider.stopDiscovery()
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = ::closePicker,
        title = { Text("Transmitir a TV") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Elige un Chromecast o una Smart TV DLNA conectada a la misma red.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (!hasDiscoveryPermission) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        tonalElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.WifiFind, contentDescription = null)
                                Text(
                                    text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        "Permite Dispositivos cercanos para encontrar tu Chromecast en la red Wi-Fi."
                                    } else {
                                        "Permite la ubicación mientras usas la app para detectar tu Chromecast en Wi-Fi."
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching { permissionLauncher.launch(discoveryPermission) }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("cast_permission_button")
                            ) {
                                Text("Permitir detección")
                            }
                        }
                    }
                }
                if (protocolPreference == CastProtocolPreference.DLNA) {
                    DlnaDeviceList(
                        devices = dlnaDevices,
                        castState = castState,
                        streamUrl = streamUrl,
                        title = title,
                        mimeType = mimeType,
                        headers = headers,
                        provider = provider,
                        onError = reportError,
                        onDismiss = onDismiss
                    )
                    ChromecastDeviceList(
                        devices = castDevices,
                        castState = castState,
                        streamUrl = streamUrl,
                        title = title,
                        mimeType = mimeType,
                        headers = headers,
                        provider = provider,
                        onError = reportError,
                        onDismiss = onDismiss
                    )
                    NativeMediaRouteCard(
                        onBindButton = { mediaRouteButtonRef = it },
                        onTriggerNativePicker = { mediaRouteButtonRef?.showDialog() }
                    )
                } else {
                    ChromecastDeviceList(
                        devices = castDevices,
                        castState = castState,
                        streamUrl = streamUrl,
                        title = title,
                        mimeType = mimeType,
                        headers = headers,
                        provider = provider,
                        onError = reportError,
                        onDismiss = onDismiss
                    )
                    NativeMediaRouteCard(
                        onBindButton = { mediaRouteButtonRef = it },
                        onTriggerNativePicker = { mediaRouteButtonRef?.showDialog() }
                    )
                    DlnaDeviceList(
                        devices = dlnaDevices,
                        castState = castState,
                        streamUrl = streamUrl,
                        title = title,
                        mimeType = mimeType,
                        headers = headers,
                        provider = provider,
                        onError = reportError,
                        onDismiss = onDismiss
                    )
                }
                if (streamUrl.isBlank()) {
                    Text(
                        text = "Abre un video en el Navegador, Sniffer, YouTube Hub o Biblioteca y usa el botón de transmisión del reproductor.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                (castState as? ScreencastState.Error)?.let { error ->
                    Text(error.message, color = MaterialTheme.colorScheme.error)
                }
                requestError?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                (castState as? ScreencastState.Connected)?.let { connected ->
                    Text(
                        text = "Transmitiendo a ${connected.deviceName}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                try {
                                    provider.disconnect()
                                } catch (error: Exception) {
                                    reportError(error.message ?: "No se pudo detener la transmisión")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cast_disconnect_button")
                    ) {
                        Text("Desconectar")
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
            }
        },
        confirmButton = {
            TextButton(
                onClick = ::closePicker,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("cast_close_button")
            ) {
                Text("Cerrar")
            }
        }
    )
}

@Composable
private fun NativeMediaRouteCard(
    onBindButton: (MediaRouteButton) -> Unit,
    onTriggerNativePicker: () -> Unit
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("native_cast_route_row")
            .clickable(onClick = onTriggerNativePicker),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AndroidView(
                modifier = Modifier.size(48.dp),
                factory = { viewContext ->
                    val themedContext = ContextThemeWrapper(
                        viewContext,
                        R.style.Theme_Plexoh_MediaRouteOpaque
                    )
                    MediaRouteButton(themedContext).apply {
                        contentDescription = "Buscar Chromecast"
                        runCatching {
                            CastButtonFactory.setUpMediaRouteButton(themedContext, this)
                        }
                        setDialogFactory(PlexohMediaRouteDialogFactory())
                        onBindButton(this)
                    }
                }
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Selector Google Cast",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Respaldo nativo para emparejar Chromecast",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ChromecastDeviceList(
    devices: List<ScreencastDevice>,
    castState: ScreencastState,
    streamUrl: String,
    title: String,
    mimeType: String,
    headers: Map<String, String>,
    provider: ScreencastProvider,
    onError: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Chromecast", style = MaterialTheme.typography.titleSmall)
        if (castState is ScreencastState.Discovering && devices.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.size(8.dp))
                Text("Buscando Chromecast…")
            }
        } else if (devices.isEmpty()) {
            Text(
                text = "No se encontraron dispositivos Chromecast activos.",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            devices.forEach { device ->
                DeviceButton(
                    device = device,
                    badge = "Google Cast",
                    enabled = streamUrl.isNotBlank(),
                    testTag = "chromecast_device_${device.id}",
                    onClick = {
                        scope.launch {
                            provider.castToChromecastDevice(
                                deviceId = device.id,
                                streamUrl = streamUrl,
                                title = title,
                                mimeType = mimeType,
                                headers = headers
                            ).fold(
                                onSuccess = {
                                    provider.stopDiscovery()
                                    onDismiss()
                                },
                                onFailure = { error ->
                                    onError(error.message ?: "No se pudo conectar a ${device.name}")
                                }
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun DlnaDeviceList(
    devices: List<ScreencastDevice>,
    castState: ScreencastState,
    streamUrl: String,
    title: String,
    mimeType: String,
    headers: Map<String, String>,
    provider: ScreencastProvider,
    onError: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Smart TVs (DLNA)", style = MaterialTheme.typography.titleSmall)
        if (castState is ScreencastState.Discovering && devices.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.size(8.dp))
                Text("Buscando dispositivos…")
            }
        } else if (devices.isEmpty()) {
            Text(
                text = "No se encontraron televisores DLNA.",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            devices.forEach { device ->
                DeviceButton(
                    device = device,
                    badge = "DLNA",
                    enabled = streamUrl.isNotBlank(),
                    testTag = "dlna_device_${device.id}",
                    onClick = {
                        scope.launch {
                            provider.castToDlnaDevice(
                                deviceId = device.id,
                                streamUrl = streamUrl,
                                title = title,
                                mimeType = mimeType,
                                headers = headers
                            ).fold(
                                onSuccess = {
                                    provider.stopDiscovery()
                                    onDismiss()
                                },
                                onFailure = { error ->
                                    onError(error.message ?: "No se pudo transmitir a ${device.name}")
                                }
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun DeviceButton(
    device: ScreencastDevice,
    badge: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = if (badge == "DLNA") Icons.Rounded.Tv else Icons.Rounded.Cast,
            contentDescription = null
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(device.name, modifier = Modifier.weight(1f))
        Text(
            text = badge,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

class PlexohMediaRouteDialogFactory : MediaRouteDialogFactory() {
    override fun onCreateChooserDialogFragment(): MediaRouteChooserDialogFragment =
        PlexohMediaRouteChooserDialogFragment()

    override fun onCreateControllerDialogFragment(): MediaRouteControllerDialogFragment =
        PlexohMediaRouteControllerDialogFragment()
}

class PlexohMediaRouteChooserDialogFragment : MediaRouteChooserDialogFragment() {
    override fun onCreateChooserDialog(
        context: Context,
        savedInstanceState: Bundle?
    ): MediaRouteChooserDialog {
        val opaqueContext = ContextThemeWrapper(context, R.style.Theme_Plexoh_MediaRouteOpaque)
        return MediaRouteChooserDialog(opaqueContext)
    }
}

class PlexohMediaRouteControllerDialogFragment : MediaRouteControllerDialogFragment() {
    override fun onCreateControllerDialog(
        context: Context,
        savedInstanceState: Bundle?
    ): MediaRouteControllerDialog {
        val opaqueContext = ContextThemeWrapper(context, R.style.Theme_Plexoh_MediaRouteOpaque)
        return MediaRouteControllerDialog(opaqueContext)
    }
}
