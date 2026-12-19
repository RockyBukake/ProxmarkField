package com.rockybukake.proxmarkfield.ui.device

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.rockybukake.proxmarkfield.BuildConfig
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.pm3.ResourcesManager
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.data.SettingsRepository
import com.rockybukake.proxmarkfield.data.ThemeMode
import com.rockybukake.proxmarkfield.data.TransportKind
import com.rockybukake.proxmarkfield.ui.components.RawOutputSheet
import com.rockybukake.proxmarkfield.ui.components.copyToClipboard
import kotlinx.coroutines.launch

@Composable
fun DeviceScreen(
    connectionManager: ConnectionManager,
    pm3Runner: Pm3Runner,
    resourcesManager: ResourcesManager,
    settingsRepository: SettingsRepository,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val connState by connectionManager.state.collectAsState()
    val devInfo by connectionManager.deviceInfo.collectAsState()
    val battery by connectionManager.battery.collectAsState()
    val resState by resourcesManager.state.collectAsState()
    val settings by settingsRepository.settings.collectAsState()
    val busy by pm3Runner.isBusy.collectAsState()

    var bleService by remember(settings.bleServiceUuid) { mutableStateOf(settings.bleServiceUuid) }
    var bleRx by remember(settings.bleRxUuid) { mutableStateOf(settings.bleRxUuid) }
    var bleTx by remember(settings.bleTxUuid) { mutableStateOf(settings.bleTxUuid) }
    var resetConfirm by remember { mutableStateOf(false) }
    var rawOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (resState.release == null && !resState.checking) {
            resourcesManager.checkForRelease()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Device", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Hardware status, Material You appearance, and client resources.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Session & Battery
        item {
            SectionCard(title = "Session", icon = Icons.Rounded.Memory) {
                if (connState.isConnected) {
                    Text(
                        "${connState.transport?.name ?: "—"} · ${connState.portLabel}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { connectionManager.setQuickConnectOpen(true) },
                            modifier = Modifier.weight(1f),
                        ) { Text("Switch") }
                        OutlinedButton(
                            onClick = { scope.launch { connectionManager.probeDevice() } },
                            enabled = !connState.probing && !busy,
                            modifier = Modifier.weight(1f),
                        ) { Text(if (connState.probing) "Probing…" else "Probe") }
                        OutlinedButton(
                            onClick = { connectionManager.disconnect() },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f),
                        ) { Text("Disconnect") }
                    }
                } else {
                    if (!connState.error.isNullOrBlank()) {
                        Text(
                            connState.error!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text("No Proxmark connected.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(
                        onClick = { connectionManager.setQuickConnectOpen(true) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Cable, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Connect Device")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Battery Telemetry", style = MaterialTheme.typography.titleSmall)
                    }
                    IconButton(
                        onClick = { scope.launch { connectionManager.refreshBattery() } },
                        enabled = connState.isConnected && !busy,
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh battery")
                    }
                }
                if (battery != null) {
                    val b = battery!!
                    InfoRow("Charge", "${b.percent?.let { "$it%" } ?: "—"} (${b.chargingState.name.lowercase()})")
                    b.voltageMv?.let { InfoRow("Voltage", "%.2f V".format(it / 1000.0)) }
                    b.currentMa?.let { InfoRow("Draw", "$it mA") }
                    if (b.remainingMah != null && b.fullChargeMah != null) {
                        InfoRow("Capacity", "${b.remainingMah} / ${b.fullChargeMah} mAh")
                    }
                } else {
                    Text(
                        "No battery telemetry reported by this hardware.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Hardware Info
        if (devInfo != null) {
            item {
                SectionCard(
                    title = "Hardware & Firmware",
                    icon = Icons.Rounded.Memory,
                    trailing = {
                        IconButton(onClick = { rawOpen = true }) {
                            Icon(Icons.Rounded.Terminal, contentDescription = "Raw hardware output")
                        }
                    },
                ) {
                    val d = devInfo!!
                    if (d.firmware.isNotBlank()) InfoRow("Firmware", d.firmware)
                    if (d.bootrom.isNotBlank()) InfoRow("Bootrom", d.bootrom)
                    if (d.hardware.isNotBlank()) InfoRow("Hardware", d.hardware)
                    if (d.target.isNotBlank()) InfoRow("Target", d.target)
                    InfoRow("Client", d.client.ifBlank { pm3Runner.clientVersion().ifBlank { "Embedded libpm3" } })
                }
            }
        }

        // Material You & Appearance
        item {
            SectionCard(title = "Appearance & Material You", icon = Icons.Rounded.Palette) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Dynamic Wallpaper Colors", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Follow Android Material You palette",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.dynamicColor,
                            onCheckedChange = { settingsRepository.setDynamicColor(it) },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEach { mode ->
                        val lbl = when (mode) {
                            ThemeMode.SYSTEM -> "System"
                            ThemeMode.DARK -> "Dark"
                            ThemeMode.LIGHT -> "Light"
                            ThemeMode.DAYLIGHT -> "Daylight"
                        }
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { settingsRepository.setThemeMode(mode) },
                            label = { Text(lbl) },
                        )
                    }
                }
            }
        }

        // Client Resources
        item {
            SectionCard(title = "Client Dictionaries & Scripts", icon = Icons.Rounded.Download) {
                InfoRow("Status", if (resState.status.installed) "Installed (${resState.status.fileCount} files)" else "Not installed")
                resState.release?.let { rel ->
                    InfoRow("Release", "${rel.tag} · ${rel.assetName}")
                }
                if (resState.downloading) {
                    LinearProgressIndicator(progress = { resState.progressPercent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("${resState.stage} ${resState.progressPercent}%", style = MaterialTheme.typography.bodySmall)
                }
                if (!resState.error.isNullOrBlank()) {
                    Text(resState.error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { scope.launch { resourcesManager.installRelease() } },
                        enabled = !resState.downloading && !resState.checking,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (resState.status.installed) "Reinstall" else "Download")
                    }
                    OutlinedButton(
                        onClick = { scope.launch { resourcesManager.checkForRelease() } },
                        enabled = !resState.checking && !resState.downloading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (resState.checking) "Checking…" else "Check release")
                    }
                }
            }
        }

        // Connection Defaults & BLE UUIDs
        item {
            SectionCard(title = "Transport Preferences", icon = Icons.Rounded.Cable) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-reconnect last device", style = MaterialTheme.typography.titleSmall)
                        Text("Reconnect automatically on launch", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = settings.autoReconnect,
                        onCheckedChange = { settingsRepository.setAutoReconnect(it) },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(TransportKind.BLE, TransportKind.USB, TransportKind.SPP).forEach { kind ->
                        FilterChip(
                            selected = settings.preferredTransport == kind,
                            onClick = { settingsRepository.setPreferredTransport(kind) },
                            label = { Text(kind.name) },
                        )
                    }
                }
                OutlinedTextField(value = bleService, onValueChange = { bleService = it }, label = { Text("BLE Service UUID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = bleRx, onValueChange = { bleRx = it }, label = { Text("BLE Write UUID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = bleTx, onValueChange = { bleTx = it }, label = { Text("BLE Notify UUID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { settingsRepository.setBleUuids(bleService, bleRx, bleTx) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Save UUIDs") }
                    TextButton(
                        onClick = {
                            settingsRepository.resetBleUuids()
                            val updated = settingsRepository.settings.value
                            bleService = updated.bleServiceUuid
                            bleRx = updated.bleRxUuid
                            bleTx = updated.bleTxUuid
                        },
                    ) { Text("Restore PM5") }
                }
            }
        }

        // About & Diagnostics
        item {
            SectionCard(title = "About & Diagnostics", icon = Icons.Rounded.RestartAlt) {
                InfoRow("App", "Proxmark Field ${BuildConfig.VERSION_NAME}")
                InfoRow("Package", BuildConfig.APPLICATION_ID)
                InfoRow("Workspace", resourcesManager.pm3Dir.absolutePath)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val diag = buildString {
                                appendLine("Proxmark Field ${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
                                appendLine("Android SDK ${Build.VERSION.SDK_INT}")
                                appendLine("Client: ${pm3Runner.clientVersion()}")
                                appendLine("Connection: ${connState.status} ${connState.transport ?: ""} ${connState.portLabel}")
                                devInfo?.let { appendLine("Firmware: ${it.firmware}") }
                            }
                            copyToClipboard(context, "Diagnostics", diag)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Diag")
                    }
                    OutlinedButton(
                        onClick = { resetConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f),
                    ) { Text("Reset Prefs") }
                }
            }
        }
    }

    if (resetConfirm) {
        AlertDialog(
            onDismissRequest = { resetConfirm = false },
            title = { Text("Reset preferences?") },
            text = { Text("Restore theme, BLE UUIDs, and saved endpoints to defaults.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        settingsRepository.reset()
                        resetConfirm = false
                    },
                ) { Text("Reset", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { resetConfirm = false }) { Text("Cancel") } },
        )
    }

    RawOutputSheet(
        open = rawOpen,
        title = "Hardware Output",
        command = "hw version && hw status",
        output = devInfo?.raw.orEmpty(),
        onDismiss = { rawOpen = false },
    )
}

@Composable
private fun SectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
