package com.rockybukake.proxmarkfield.core.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class BleDiscoveredDevice(
    val address: String,
    val name: String,
    val rssi: Int,
)

@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
) {
    companion object {
        const val PM5_SERVICE = "0000AE86-0000-1000-8000-00805F9B34FB"
        const val PM5_CHAR = "0000AE88-0000-1000-8000-00805F9B34FB"
        const val NUS_SERVICE = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
        const val NUS_RX = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
        const val NUS_TX = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"
        private const val TAG = "Pm3Ble"
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val foundMap = ConcurrentHashMap<String, BleDiscoveredDevice>()

    private val _scannedDevices = MutableStateFlow<List<BleDiscoveredDevice>>(emptyList())
    val scannedDevices: StateFlow<List<BleDiscoveredDevice>> = _scannedDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var activeScanCallback: ScanCallback? = null
    private var scanStopJob: Job? = null

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var chunkSize = 20
    @Volatile private var onDataCallback: ((ByteArray) -> Unit)? = null
    @Volatile private var onDisconnectCallback: ((String) -> Unit)? = null

    private val disconnectedGuard = AtomicBoolean(true)
    private var writeChannel: Channel<ByteArray>? = null
    private var writeLoopJob: Job? = null
    @Volatile private var pendingWriteAck: CompletableDeferred<Int>? = null

    private fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isBluetoothEnabled(): Boolean = adapter()?.isEnabled == true

    fun startScan(durationMs: Long = 10_000L) {
        val btAdapter = adapter() ?: throw IllegalStateException("Bluetooth is unavailable")
        if (!btAdapter.isEnabled) throw IllegalStateException("Bluetooth is disabled")
        val scanner = btAdapter.bluetoothLeScanner ?: throw IllegalStateException("BLE scanner unavailable")

        stopScan()
        foundMap.clear()
        _scannedDevices.value = emptyList()
        _isScanning.value = true

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val rawName = result.scanRecord?.deviceName ?: runCatching { dev.name }.getOrNull()
                val label = rawName?.takeIf { it.isNotBlank() } ?: dev.address
                foundMap[dev.address] = BleDiscoveredDevice(
                    address = dev.address,
                    name = label,
                    rssi = result.rssi,
                )
                publishScanResults()
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                _isScanning.value = false
            }
        }
        activeScanCallback = callback
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, callback)

        scanStopJob = scope.launch {
            delay(durationMs)
            stopScan()
        }
    }

    private fun publishScanResults() {
        _scannedDevices.value = foundMap.values.sortedWith(
            compareByDescending<BleDiscoveredDevice> {
                val lower = it.name.lowercase()
                lower.contains("pm5") || lower.contains("pxmk") || lower.contains("proxmark")
            }.thenByDescending { it.rssi },
        )
    }

    fun stopScan() {
        scanStopJob?.cancel()
        scanStopJob = null
        val cb = activeScanCallback
        activeScanCallback = null
        if (cb != null) {
            runCatching { adapter()?.bluetoothLeScanner?.stopScan(cb) }
        }
        _isScanning.value = false
    }

    suspend fun connect(
        address: String,
        serviceUuidStr: String,
        rxUuidStr: String,
        txUuidStr: String,
        onData: (ByteArray) -> Unit,
        onDisconnect: (String) -> Unit,
    ) {
        val btAdapter = adapter() ?: throw IllegalStateException("Bluetooth is unavailable")
        if (!btAdapter.isEnabled) throw IllegalStateException("Bluetooth is disabled")

        disconnect()
        stopScan()

        val device = btAdapter.getRemoteDevice(address)
        onDataCallback = onData
        onDisconnectCallback = onDisconnect
        chunkSize = 20
        disconnectedGuard.set(false)

        val readyDeferred = CompletableDeferred<Unit>()
        val serviceUuid = UUID.fromString(serviceUuidStr.trim())
        val rxUuid = UUID.fromString(rxUuidStr.trim())
        val txUuid = UUID.fromString(txUuidStr.trim())

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS && newState != BluetoothProfile.STATE_CONNECTED) {
                    val err = IllegalStateException("BLE GATT error ($status)")
                    if (!readyDeferred.isCompleted) readyDeferred.completeExceptionally(err)
                    handleDisconnect("BLE disconnected (status $status)")
                    return
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        Log.d(TAG, "GATT connected to $address, discovering services")
                        gatt.discoverServices()
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        Log.w(TAG, "GATT disconnected (status=$status)")
                        if (!readyDeferred.isCompleted) {
                            readyDeferred.completeExceptionally(IllegalStateException("BLE connection dropped ($status)"))
                        }
                        handleDisconnect("BLE device disconnected ($status)")
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                Log.d(TAG, "onMtuChanged mtu=$mtu status=$status")
                if (status == BluetoothGatt.GATT_SUCCESS && mtu > 23) {
                    chunkSize = (mtu - 3).coerceIn(20, 512)
                }
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                Log.d(TAG, "onServicesDiscovered status=$status services=${gatt.services.size}")
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    readyDeferred.completeExceptionally(IllegalStateException("Service discovery failed ($status)"))
                    return
                }

                val targetService = gatt.getService(serviceUuid)
                    ?: gatt.getService(UUID.fromString(PM5_SERVICE))
                    ?: gatt.getService(UUID.fromString(NUS_SERVICE))
                if (targetService == null) {
                    readyDeferred.completeExceptionally(IllegalStateException("UART GATT service not found on device"))
                    return
                }

                val resolvedRx = targetService.getCharacteristic(rxUuid)
                    ?: targetService.getCharacteristic(UUID.fromString(PM5_CHAR))
                    ?: targetService.getCharacteristic(UUID.fromString(NUS_RX))
                val resolvedTx = targetService.getCharacteristic(txUuid)
                    ?: targetService.getCharacteristic(UUID.fromString(PM5_CHAR))
                    ?: targetService.getCharacteristic(UUID.fromString(NUS_TX))

                if (resolvedRx == null || resolvedTx == null) {
                    readyDeferred.completeExceptionally(IllegalStateException("UART characteristics missing on BLE service"))
                    return
                }

                writeChar = resolvedRx
                if (!gatt.setCharacteristicNotification(resolvedTx, true)) {
                    readyDeferred.completeExceptionally(IllegalStateException("Could not enable BLE notifications"))
                    return
                }
                val cccd = resolvedTx.getDescriptor(CCCD_UUID)
                if (cccd == null) {
                    Log.d(TAG, "CCCD missing, completing readyDeferred directly")
                    readyDeferred.complete(Unit)
                    return
                }
                val descStatus = if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    if (gatt.writeDescriptor(cccd)) BluetoothStatusCodes.SUCCESS else -1
                }
                Log.d(TAG, "writeDescriptor status=$descStatus")
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                Log.d(TAG, "onDescriptorWrite status=$status")
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    if (!readyDeferred.isCompleted) readyDeferred.complete(Unit)
                } else if (!readyDeferred.isCompleted) {
                    readyDeferred.completeExceptionally(IllegalStateException("Notification setup failed ($status)"))
                }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                if (value.isNotEmpty()) onDataCallback?.invoke(value)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (value.isNotEmpty()) onDataCallback?.invoke(value)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                pendingWriteAck?.complete(status)
            }
        }

        val createdGatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IllegalStateException("Android refused GATT connection")
        gatt = createdGatt

        try {
            withTimeout(15_000L) { readyDeferred.await() }
        } catch (err: Exception) {
            disconnect()
            throw err
        }

        startWritePump()
    }

    private fun startWritePump() {
        writeLoopJob?.cancel()
        writeChannel?.close()
        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        writeChannel = ch
        writeLoopJob = scope.launch {
            for (payload in ch) {
                val g = gatt ?: break
                val chWrite = writeChar ?: break
                var offset = 0
                while (offset < payload.size && !disconnectedGuard.get()) {
                    val end = (offset + chunkSize).coerceAtMost(payload.size)
                    val slice = payload.copyOfRange(offset, end)
                    val sent = writeSliceWithRetry(g, chWrite, slice)
                    if (!sent) break
                    offset = end
                }
            }
        }
    }

    private suspend fun writeSliceWithRetry(
        g: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        slice: ByteArray,
    ): Boolean {
        var transientRetries = 0
        for (busyAttempt in 0 until 30) {
            if (disconnectedGuard.get()) return false
            val ack = CompletableDeferred<Int>()
            pendingWriteAck = ack
            val initStatus = writeSlice(g, ch, slice)
            if (initStatus == BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY) {
                pendingWriteAck = null
                delay(40L)
                continue
            }
            if (initStatus != BluetoothStatusCodes.SUCCESS) {
                Log.w(TAG, "writeCharacteristic failed immediately status=$initStatus len=${slice.size}")
                pendingWriteAck = null
                return false
            }
            val callbackStatus = runCatching { withTimeout(3_000L) { ack.await() } }.getOrElse { -1 }
            pendingWriteAck = null
            if (callbackStatus == BluetoothGatt.GATT_SUCCESS) {
                return true
            }
            if ((callbackStatus == 133 || callbackStatus == 129 || callbackStatus == BluetoothGatt.GATT_CONNECTION_CONGESTED) &&
                transientRetries == 0
            ) {
                transientRetries++
                Log.w(TAG, "Retrying write after transient callback status=$callbackStatus")
                delay(50L)
                continue
            }
            Log.w(TAG, "onCharacteristicWrite failed status=$callbackStatus len=${slice.size}")
            return false
        }
        Log.w(TAG, "writeSlice exceeded busy retry limit")
        return false
    }

    private fun writeSlice(
        g: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        slice: ByteArray,
    ): Int {
        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, slice, writeType)
        } else {
            @Suppress("DEPRECATION")
            ch.writeType = writeType
            @Suppress("DEPRECATION")
            ch.value = slice
            @Suppress("DEPRECATION")
            if (g.writeCharacteristic(ch)) BluetoothStatusCodes.SUCCESS else -1
        }
    }

    fun write(bytes: ByteArray) {
        if (disconnectedGuard.get() || bytes.isEmpty()) return
        writeChannel?.trySend(bytes)
    }

    private fun handleDisconnect(reason: String) {
        if (!disconnectedGuard.compareAndSet(false, true)) return
        cleanupGatt()
        onDisconnectCallback?.invoke(reason)
    }

    fun disconnect() {
        disconnectedGuard.set(true)
        onDisconnectCallback = null
        onDataCallback = null
        cleanupGatt()
    }

    private fun cleanupGatt() {
        writeLoopJob?.cancel()
        writeLoopJob = null
        writeChannel?.close()
        writeChannel = null
        pendingWriteAck?.cancel()
        pendingWriteAck = null
        val g = gatt
        gatt = null
        writeChar = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }
}
