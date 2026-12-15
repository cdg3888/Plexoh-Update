package com.cdgapp.plexoh.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cdgapp.plexoh.data.engines.LibraryUpdateManager
import com.cdgapp.plexoh.domain.model.LibraryComponentId
import com.cdgapp.plexoh.domain.model.LibraryComponentInfo
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun FirstRunSetupDialog(libraryUpdateManager: LibraryUpdateManager, onCompleted: () -> Unit) {
    var step by remember { mutableIntStateOf(1) }
    var isChecking by remember { mutableStateOf(false) }
    var isUpdating by remember { mutableStateOf(false) }
    var components by remember { mutableStateOf<List<LibraryComponentInfo>>(emptyList()) }
    var statusResult by remember { mutableStateOf<String?>(null) }
    val selectedUpdates = remember { mutableStateMapOf<LibraryComponentId, Boolean>() }
    val scope = rememberCoroutineScope()

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    fun startLibraryCheck() {
        step = 2
        isChecking = true
        scope.launch {
            try {
                val found = libraryUpdateManager.checkAllUpdates(promptUserIfAvailable = false)
                components = found
                found.filter { it.hasUpdateAvailable && it.canSelfUpdate }.forEach {
                    selectedUpdates[it.id] = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                statusResult = error.message ?: "No se pudieron comprobar las librerías."
            } finally {
                isChecking = false
            }
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        startLibraryCheck()
    }

    LaunchedEffect(step) {
        if (step == 1 && requiredPermissions.isEmpty()) {
            startLibraryCheck()
        }
    }

    AlertDialog(
        onDismissRequest = {},
        containerColor = PlexohColors.SurfaceCard,
        icon = {
            Icon(
                imageVector = if (step == 1) Icons.Rounded.Security else Icons.Rounded.SystemUpdateAlt,
                contentDescription = null,
                tint = PlexohColors.ElectricCyan,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = if (step == 1) "Configuración inicial de Plexoh" else "Librerías principales",
                color = PlexohColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (step == 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Esta configuración inicial se realiza una única vez para que Plexoh funcione correctamente:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexohColors.TextSecondary
                    )
                    Text(
                        text = "• Notificaciones para el progreso de descargas en segundo plano.\n• Acceso de almacenamiento para guardar archivos en Download/Plexoh.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexohColors.TextPrimary
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isChecking) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = PlexohColors.ElectricCyan
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Comprobando versiones de yt-dlp, NewPipeExtractor, FFmpeg y filtros...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = PlexohColors.TextSecondary
                            )
                        }
                    } else {
                        val updatable = components.filter { it.hasUpdateAvailable && it.canSelfUpdate }
                        if (updatable.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = PlexohColors.Success)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Todas las librerías principales están listas.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PlexohColors.TextPrimary
                                )
                            }
                        } else {
                            Text(
                                text = "Se detectaron actualizaciones disponibles. ¿Deseas actualizarlas ahora?",
                                style = MaterialTheme.typography.bodyMedium,
                                color = PlexohColors.TextPrimary
                            )
                            updatable.forEach { comp ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = PlexohColors.SurfaceElevated,
                                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = selectedUpdates[comp.id] == true,
                                            onCheckedChange = { selectedUpdates[comp.id] = it },
                                            colors = CheckboxDefaults.colors(checkedColor = PlexohColors.ElectricCyan)
                                        )
                                        Column {
                                            Text(comp.name, style = MaterialTheme.typography.titleSmall, color = PlexohColors.TextPrimary)
                                            Text(
                                                "${comp.currentVersion} → ${comp.latestVersion ?: "Nueva"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = PlexohColors.ElectricCyan
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (statusResult != null) {
                            Text(
                                text = statusResult.orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = PlexohColors.ElectricCyan
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (step == 1) {
                Button(
                    onClick = {
                        if (requiredPermissions.isNotEmpty()) {
                            permissionsLauncher.launch(requiredPermissions)
                        } else {
                            startLibraryCheck()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    )
                ) {
                    Text("Conceder permisos", fontWeight = FontWeight.Bold)
                }
            } else {
                val updatable = components.filter { it.hasUpdateAvailable && it.canSelfUpdate }
                if (!isChecking && updatable.isNotEmpty() && statusResult == null) {
                    Button(
                        enabled = !isUpdating,
                        onClick = {
                            isUpdating = true
                            scope.launch {
                                val ids = selectedUpdates.filterValues { it }.keys
                                statusResult = libraryUpdateManager.applyPromptedUpdates(ids)
                                isUpdating = false
                                onCompleted()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PlexohColors.ElectricCyan,
                            contentColor = PlexohColors.OnCyan
                        )
                    ) {
                        if (isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = PlexohColors.OnCyan
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text("Actualizar ahora", fontWeight = FontWeight.Bold)
                    }
                } else if (!isChecking) {
                    Button(
                        onClick = onCompleted,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PlexohColors.ElectricCyan,
                            contentColor = PlexohColors.OnCyan
                        )
                    ) {
                        Text("Empezar", fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            if (step == 2 && !isChecking && !isUpdating && components.any {
                    it.hasUpdateAvailable && it.canSelfUpdate
                }
            ) {
                TextButton(onClick = onCompleted) {
                    Text("Ahora no", color = PlexohColors.TextSecondary)
                }
            }
        }
    )
}

@Composable
fun LibraryUpdatesPromptDialog(
    updatableComponents: List<LibraryComponentInfo>,
    onUpdateNow: (Set<LibraryComponentId>) -> Unit,
    onDismiss: () -> Unit
) {
    val selections = remember(updatableComponents) {
        mutableStateMapOf<LibraryComponentId, Boolean>().apply {
            updatableComponents.forEach { put(it.id, true) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        icon = {
            Icon(
                imageVector = Icons.Rounded.SystemUpdateAlt,
                contentDescription = null,
                tint = PlexohColors.ElectricCyan
            )
        },
        title = {
            Text(
                text = "Actualizaciones de librerías disponibles",
                color = PlexohColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "¿Deseas actualizar ahora los motores independientes seleccionados?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlexohColors.TextSecondary
                )
                updatableComponents.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = selections[item.id] == true,
                            onCheckedChange = { selections[item.id] = it },
                            colors = CheckboxDefaults.colors(checkedColor = PlexohColors.ElectricCyan)
                        )
                        Column {
                            Text(item.name, style = MaterialTheme.typography.titleSmall, color = PlexohColors.TextPrimary)
                            Text(
                                "${item.currentVersion} → ${item.latestVersion ?: "Nueva"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.ElectricCyan
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onUpdateNow(selections.filterValues { it }.keys) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = PlexohColors.ElectricCyan,
                    contentColor = PlexohColors.OnCyan
                )
            ) {
                Text("Actualizar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Más tarde", color = PlexohColors.TextSecondary)
            }
        }
    )
}
