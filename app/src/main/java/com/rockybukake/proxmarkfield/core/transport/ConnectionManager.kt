package com.rockybukake.proxmarkfield.core.transport

import android.content.Context
import android.util.Log
import com.rockybukake.proxmarkfield.core.parser.BatteryInfo
import com.rockybukake.proxmarkfield.core.parser.DeviceInfo
import com.rockybukake.proxmarkfield.core.parser.DeviceParser
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.data.LastDevice
import com.rockybukake.proxmarkfield.data.SettingsRepository
import com.rockybukake.proxmarkfield.data.TransportKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

data class ConnectionState(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val transport: TransportKind? = null,
    val portLabel: String = "",
    val connectedAtMs: Long? = null,
    val error: String? = null,
    val probing: Boolean = false,
) {
    val isConnected: Boolean get() = status == ConnectionStatus.CONNECTED
}

class ConnectionManager(
    context: Context,
    private val runner: Pm3Runner,
    private val settings: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val bleTransport = BleTransport(context)
    val usbTransport = UsbSerialTransport(context)
    val sppTransport = SppTransport(context)

    private var activeBridge: LoopbackTcpBridge? = null
    private var connectJob: Job? = null
    private var batteryPollJob: Job? = null

    private val _state = MutableStateFlow(ConnectionState())
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _deviceInfo = MutableStateFlow<DeviceInfo?>(null)
    val deviceInfo: StateFlow<DeviceInfo?> = _deviceInfo.asStateFlow()

    private val _battery = MutableStateFlow<BatteryInfo?>(null)
    val battery: StateFlow<BatteryInfo?> = _battery.asStateFlow()

    private val _usbDevices = MutableStateFlow<List<UsbSerialDevice>>(emptyList())
    val usbDevices: StateFlow<List<UsbSerialDevice>> = _usbDevices.asStateFlow()

    private val _sppDevices = MutableStateFlow<List<SppDevice>>(emptyList())
    val sppDevices: StateFlow<List<SppDevice>> = _sppDevices.asStateFlow()

    private val _quickConnectOpen = MutableStateFlow(false)
    val quickConnectOpen: StateFlow<Boolean> = _quickConnectOpen.asStateFlow()

    fun setQuickConnectOpen(open: Boolean) {
        _quickConnectOpen.value = open
        if (open) refreshDevices(scanClassic = false)
    }

    fun refreshDevices(scanClassic: Boolean = false) {
        _usbDevices.value = runCatching { usbTransport.listDevices() }.getOrDefault(emptyList())
        _sppDevices.value = runCatching { sppTransport.listPairedSpp() }.getOrDefault(emptyList())
        if (bleTransport.isBluetoothEnabled()) {
            runCatching { bleTransport.startScan() }
        }
        if (scanClassic && bleTransport.isBluetoothEnabled()) {
            scope.launch {
                runCatching { _sppDevices.value = sppTransport.scanSpp() }
            }
        }
    }

    fun initAutoConnect() {
        val currentSettings = settings.settings.value
        val last = currentSettings.lastDevice
        if (currentSettings.autoReconnect && last != null) {
            scope.launch {
                runCatching {
                    when (last.transport) {
                        TransportKind.BLE -> connectBle(last.id, last.name)
                        TransportKind.USB -> connectUsb(last.id, last.name)
                        TransportKind.SPP -> connectSpp(last.id, last.name)
                        TransportKind.TCP -> connectTcp(last.host ?: "Proxmark5.local", last.port ?: 18888)
                    }
                }.onFailure {
                    if (_state.value.status == ConnectionStatus.ERROR) {
                        _quickConnectOpen.value = true
                    }
                }
            }
        } else {
            _quickConnectOpen.value = true
        }
    }

    fun connectBle(address: String, displayName: String) {
        launchConnect(TransportKind.BLE, displayName.ifBlank { address }) {
            val s = settings.settings.value
            var bridge: LoopbackTcpBridge? = null
            bleTransport.connect(
                address = address,
                serviceUuidStr = s.bleServiceUuid,
                rxUuidStr = s.bleRxUuid,
                txUuidStr = s.bleTxUuid,
                onData = { bytes -> bridge?.feedIncoming(bytes) },
                onDisconnect = { reason ->
                    handleUnexpectedDrop(reason)
                },
            )
            bridge = LoopbackTcpBridge(
                onOutgoing = { bytes -> bleTransport.write(bytes) },
                onClosed = { bleTransport.disconnect() },
            )
            activeBridge = bridge
            openPm3OnPort("tcp:127.0.0.1:${bridge.port}")
            settings.setLastDevice(LastDevice(TransportKind.BLE, address, displayName.ifBlank { address }))
            finishConnected(TransportKind.BLE, displayName.ifBlank { address })
        }
    }

    fun connectUsb(path: String, displayName: String) {
        launchConnect(TransportKind.USB, displayName.ifBlank { path }) {
            var bridge: LoopbackTcpBridge? = null
            usbTransport.open(
                path = path,
                onData = { bytes -> bridge?.feedIncoming(bytes) },
                onDisconnect = { handleUnexpectedDrop("USB device disconnected") },
            )
            bridge = LoopbackTcpBridge(
                onOutgoing = { bytes -> usbTransport.write(bytes) },
                onClosed = { usbTransport.close() },
            )
            activeBridge = bridge
            openPm3OnPort("tcp:127.0.0.1:${bridge.port}")
            settings.setLastDevice(LastDevice(TransportKind.USB, path, displayName.ifBlank { path }))
            finishConnected(TransportKind.USB, displayName.ifBlank { path })
        }
    }

    fun connectSpp(address: String, displayName: String) {
        launchConnect(TransportKind.SPP, displayName.ifBlank { address }) {
            var bridge: LoopbackTcpBridge? = null
            sppTransport.open(
                address = address,
                onData = { bytes -> bridge?.feedIncoming(bytes) },
                onDisconnect = { handleUnexpectedDrop("Bluetooth SPP disconnected") },
            )
            bridge = LoopbackTcpBridge(
                onOutgoing = { bytes -> sppTransport.write(bytes) },
                onClosed = { sppTransport.close() },
            )
            activeBridge = bridge
            openPm3OnPort("tcp:127.0.0.1:${bridge.port}")
            settings.setLastDevice(LastDevice(TransportKind.SPP, address, displayName.ifBlank { address }))
            finishConnected(TransportKind.SPP, displayName.ifBlank { address })
        }
    }

    fun connectTcp(host: String, port: Int) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return
        val label = "$cleanHost:$port"
        launchConnect(TransportKind.TCP, label) {
            openPm3OnPort("tcp:$cleanHost:$port")
            settings.saveTcpEndpoint(cleanHost, port)
            settings.setLastDevice(LastDevice(TransportKind.TCP, label, label, host = cleanHost, port = port))
            finishConnected(TransportKind.TCP, label)
        }
    }

    private fun launchConnect(kind: TransportKind, label: String, block: suspend () -> Unit) {
        connectJob?.cancel()
        connectJob = scope.launch {
            teardownTransportsOnly()
            _state.value = ConnectionState(
                status = ConnectionStatus.CONNECTING,
                transport = kind,
                portLabel = label,
            )
            try {
                block()
            } catch (_: CancellationException) {
                teardownTransportsOnly()
                _state.value = ConnectionState(status = ConnectionStatus.DISCONNECTED)
            } catch (err: Exception) {
                teardownTransportsOnly()
                _state.value = ConnectionState(
                    status = ConnectionStatus.ERROR,
                    error = err.message ?: "Connection failed",
                )
            }
        }
    }

    private suspend fun openPm3OnPort(portSpec: String) {
        Log.d("Pm3Conn", "openPm3OnPort($portSpec) start")
        val (status, err) = runner.open(portSpec)
        Log.d("Pm3Conn", "openPm3OnPort($portSpec) done status=$status err=$err")
        if (status != 0) {
            throw IllegalStateException(err.ifBlank { "Failed to open Proxmark on $portSpec (code $status)" })
        }
    }

    private suspend fun finishConnected(kind: TransportKind, label: String) {
        _state.value = ConnectionState(
            status = ConnectionStatus.CONNECTED,
            transport = kind,
            portLabel = label,
            connectedAtMs = System.currentTimeMillis(),
        )
        _quickConnectOpen.value = false
        probeDevice()
        // Avoid triggering PM3's 69KB `hw status` transfer-speed flood every 60s over BLE.
        if (kind != TransportKind.BLE) {
            startBatteryPolling()
        }
    }

    fun cancelConnect() {
        connectJob?.cancel()
        connectJob = null
        scope.launch {
            teardownTransportsOnly()
            _state.value = ConnectionState(status = ConnectionStatus.DISCONNECTED)
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        batteryPollJob?.cancel()
        batteryPollJob = null
        scope.launch {
            teardownTransportsOnly()
            _deviceInfo.value = null
            _battery.value = null
            _state.value = ConnectionState(status = ConnectionStatus.DISCONNECTED)
        }
    }

    private fun handleUnexpectedDrop(reason: String) {
        Log.w("Pm3Conn", "handleUnexpectedDrop: $reason")
        batteryPollJob?.cancel()
        batteryPollJob = null
        scope.launch {
            teardownTransportsOnly()
            _deviceInfo.value = null
            _battery.value = null
            _state.value = ConnectionState(status = ConnectionStatus.ERROR, error = reason)
        }
    }

    private suspend fun teardownTransportsOnly() {
        runCatching { runner.close() }
        runCatching { activeBridge?.close() }
        activeBridge = null
        runCatching { bleTransport.disconnect() }
        runCatching { usbTransport.close() }
        runCatching { sppTransport.close() }
    }

    suspend fun probeDevice() {
        if (!_state.value.isConnected) return
        _state.value = _state.value.copy(probing = true)
        try {
            Log.d("Pm3Conn", "probeDevice: running hw version")
            val verRes = runner.runCommand("hw version", 12_000L)
            Log.d("Pm3Conn", "probeDevice: hw version status=${verRes.status} len=${verRes.output.length}")
            val baseInfo = DeviceParser.parseDeviceInfo(verRes.output, "")
            _deviceInfo.value = baseInfo

            delay(300L)
            if (!_state.value.isConnected) return

            Log.d("Pm3Conn", "probeDevice: running hw status")
            val statRes = runner.runCommand("hw status", 15_000L)
            Log.d("Pm3Conn", "probeDevice: hw status status=${statRes.status} len=${statRes.output.length}")
            _deviceInfo.value = DeviceParser.parseDeviceInfo(verRes.output, statRes.output)
            _battery.value = DeviceParser.parseBatteryInfo(statRes.output)
        } catch (err: Exception) {
            Log.w("Pm3Conn", "probeDevice exception: ${err.message}")
        } finally {
            _state.value = _state.value.copy(probing = false)
        }
    }

    suspend fun refreshBattery() {
        if (!_state.value.isConnected || runner.isBusy.value) return
        runCatching {
            val statRes = runner.runCommand("hw status", 12_000L)
            _battery.value = DeviceParser.parseBatteryInfo(statRes.output)
        }
    }

    private fun startBatteryPolling() {
        batteryPollJob?.cancel()
        batteryPollJob = scope.launch {
            while (isActive && _state.value.isConnected) {
                delay(60_000L)
                if (!runner.isBusy.value) {
                    refreshBattery()
                }
            }
        }
    }

    fun clearError() {
        if (_state.value.status == ConnectionStatus.ERROR) {
            _state.value = ConnectionState(status = ConnectionStatus.DISCONNECTED)
        } else {
            _state.value = _state.value.copy(error = null)
        }
    }
}
