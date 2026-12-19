package com.rockybukake.proxmarkfield.ui.connect

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.core.transport.ConnectionStatus
import com.rockybukake.proxmarkfield.data.SettingsRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickConnectSheet(
    open: Boolean,
    connectionManager: ConnectionManager,
    settingsRepository: SettingsRepository,
    onDismiss: () -> Unit,
) {
    if (!open) return

    val connState by connectionManager.state.collectAsState()
    val bleDevices by connectionManager.bleTransport.scannedDevices.collectAsState()
    val bleScanning by connectionManager.bleTransport.isScanning.collectAsState()
    val usbDevices by connectionManager.usbDevices.collectAsState()
    val sppDevices by connectionManager.sppDevices.collectAsState()
    val settings by settingsRepository.settings.collectAsState()

    var tcpHost by remember(settings.tcpHost) { mutableStateOf(settings.tcpHost.ifBlank { "Proxmark5.local" }) }
    var tcpPortText by remember(settings.tcpPort) { mutableStateOf(settings.tcpPort.toString()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Quick Connect", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "USB, Bluetooth BLE/SPP, and Wi-Fi TCP",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row {
                    IconButton(onClick = { connectionManager.refreshDevices(scanClassic = true) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Scan devices")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                }
            }

            if (connState.status == ConnectionStatus.CONNECTING) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Connecting to ${connState.portLabel}…", style = MaterialTheme.typography.titleSmall)
                            Text("Opening bridge and probing PM3 firmware", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { connectionManager.cancelConnect() }) {
                            Text("Cancel")
                        }
                    }
                }
            }

            if (connState.status == ConnectionStatus.ERROR && !connState.error.isNullOrBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            connState.error!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { connectionManager.clearError() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }

            // USB Devices
            usbDevices.forEach { usb ->
                DeviceRowCard(
                    title = usb.name,
                    subtitle = "${usb.path} · VID:${usb.vid.toString(16)} PID:${usb.pid.toString(16)}",
                    badge = "USB",
                    icon = Icons.Rounded.Usb,
                    onClick = { connectionManager.connectUsb(usb.path, usb.name) },
                )
            }

            // BLE Section Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Bluetooth",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = {
                        if (bleScanning) connectionManager.bleTransport.stopScan()
                        else connectionManager.refreshDevices(scanClassic = true)
                    },
                ) {
                    Icon(Icons.AutoMirrored.Rounded.BluetoothSearching, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (bleScanning) "Stop scan" else "Scan nearby")
                }
            }

            if (bleDevices.isEmpty() && sppDevices.isEmpty() && usbDevices.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (bleScanning) "Scanning for Proxmark5 / BLE / USB devices…" else "No USB or Bluetooth hardware detected yet. Tap Refresh to scan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                bleDevices.take(10).forEach { dev ->
                    DeviceRowCard(
                        title = dev.name,
                        subtitle = "${dev.address} · ${dev.rssi} dBm",
                        badge = "BLE",
                        icon = Icons.Rounded.Bluetooth,
                        onClick = { connectionManager.connectBle(dev.address, dev.name) },
                    )
                }
                sppDevices.forEach { spp ->
                    DeviceRowCard(
                        title = spp.name,
                        subtitle = if (spp.paired) "${spp.address} · Paired SPP" else spp.address,
                        badge = "SPP",
                        icon = Icons.Rounded.Bluetooth,
                        onClick = { connectionManager.connectSpp(spp.address, spp.name) },
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Wi-Fi / TCP Section
            Text(
                "Wi-Fi / TCP Bridge",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (settings.savedTcpEndpoints.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    settings.savedTcpEndpoints.forEach { ep ->
                        AssistChip(
                            onClick = {
                                tcpHost = ep.host
                                tcpPortText = ep.port.toString()
                                connectionManager.connectTcp(ep.host, ep.port)
                            },
                            label = { Text("${ep.host}:${ep.port}") },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = tcpHost,
                    onValueChange = { tcpHost = it },
                    label = { Text("Host") },
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                )
                OutlinedTextField(
                    value = tcpPortText,
                    onValueChange = { tcpPortText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }

            Button(
                onClick = {
                    val port = tcpPortText.toIntOrNull()?.takeIf { it in 1..65535 } ?: 18888
                    connectionManager.connectTcp(tcpHost, port)
                },
                enabled = tcpHost.isNotBlank() && connState.status != ConnectionStatus.CONNECTING,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Connect via TCP")
            }

            if (connState.isConnected) {
                OutlinedButton(
                    onClick = {
                        connectionManager.disconnect()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Disconnect current device")
                }
            }

            Spacer(modifier = Modifier.size(8.dp))
        }
    }
}

@Composable
private fun DeviceRowCard(
    title: String,
    subtitle: String,
    badge: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(9.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
