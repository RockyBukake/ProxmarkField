package com.rockybukake.proxmarkfield.core.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class SppDevice(
    val address: String,
    val name: String,
    val paired: Boolean,
)

@SuppressLint("MissingPermission")
class SppTransport(
    private val context: Context,
) {
    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }

    @Volatile private var closed = true
    private var sppSocket: BluetoothSocket? = null
    private var sppInput: InputStream? = null
    private var sppOutput: OutputStream? = null
    private var readerThread: Thread? = null

    private fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun isLikelySpp(device: BluetoothDevice): Boolean {
        val isBleOnly = runCatching { device.type == BluetoothDevice.DEVICE_TYPE_LE }.getOrDefault(false)
        if (isBleOnly) return false
        val major = device.bluetoothClass?.majorDeviceClass ?: return true
        return major != BluetoothClass.Device.Major.AUDIO_VIDEO &&
            major != BluetoothClass.Device.Major.PERIPHERAL &&
            major != BluetoothClass.Device.Major.IMAGING &&
            major != BluetoothClass.Device.Major.WEARABLE &&
            major != BluetoothClass.Device.Major.HEALTH
    }

    fun listPairedSpp(): List<SppDevice> {
        val btAdapter = adapter() ?: return emptyList()
        if (!btAdapter.isEnabled) return emptyList()
        return btAdapter.bondedDevices
            .filter(::isLikelySpp)
            .map { SppDevice(address = it.address, name = it.name ?: it.address, paired = true) }
    }

    suspend fun scanSpp(timeoutMs: Long = 10_000L): List<SppDevice> = withContext(Dispatchers.IO) {
        val btAdapter = adapter() ?: throw IllegalStateException("Bluetooth is unavailable")
        if (!btAdapter.isEnabled) throw IllegalStateException("Bluetooth is disabled")

        val found = LinkedHashMap<String, SppDevice>()
        btAdapter.bondedDevices
            .filter(::isLikelySpp)
            .forEach { d ->
                val name = d.name?.takeIf { it.isNotBlank() } ?: return@forEach
                found[d.address] = SppDevice(d.address, name, paired = true)
            }

        val done = CompletableDeferred<Unit>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        @Suppress("DEPRECATION")
                        val dev = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                        if (dev != null && isLikelySpp(dev)) {
                            val name = dev.name
                            if (!name.isNullOrBlank()) {
                                found[dev.address] = SppDevice(
                                    address = dev.address,
                                    name = name,
                                    paired = dev.bondState == BluetoothDevice.BOND_BONDED,
                                )
                            }
                        }
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        if (!done.isCompleted) done.complete(Unit)
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }

        try {
            if (btAdapter.startDiscovery()) {
                withTimeoutOrNull(timeoutMs) { done.await() }
            }
        } finally {
            runCatching { btAdapter.cancelDiscovery() }
            runCatching { context.unregisterReceiver(receiver) }
        }
        found.values.toList()
    }

    private fun ensureBonded(device: BluetoothDevice, timeoutMs: Long = 30_000L): Boolean {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return true
        val latch = CountDownLatch(1)
        var bonded = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                @Suppress("DEPRECATION")
                val changed = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if (changed?.address != device.address) return
                val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                if (state == BluetoothDevice.BOND_BONDED) {
                    bonded = true
                    latch.countDown()
                } else if (state != BluetoothDevice.BOND_BONDING) {
                    latch.countDown()
                }
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        return try {
            val started = device.bondState == BluetoothDevice.BOND_BONDING || device.createBond()
            if (!started) return false
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            bonded
        } catch (_: Exception) {
            false
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    suspend fun open(
        address: String,
        onData: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
    ) = withContext(Dispatchers.IO) {
        val btAdapter = adapter() ?: throw IllegalStateException("Bluetooth is unavailable")
        if (!btAdapter.isEnabled) throw IllegalStateException("Bluetooth is disabled")

        close()
        closed = false
        val device = btAdapter.getRemoteDevice(address)
        btAdapter.cancelDiscovery()

        if (device.bondState != BluetoothDevice.BOND_BONDED && !ensureBonded(device)) {
            throw IllegalStateException("Bluetooth device is not paired")
        }

        val factories: List<() -> BluetoothSocket> = listOf(
            { device.createRfcommSocketToServiceRecord(SPP_UUID) },
            { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            },
        )

        var lastError: Exception? = null
        var connected: BluetoothSocket? = null

        for (factory in factories) {
            val candidate = try {
                factory()
            } catch (e: Exception) {
                lastError = e
                continue
            }
            var failure: Exception? = null
            val latch = CountDownLatch(1)
            thread(name = "pm3-spp-conn", isDaemon = true) {
                try {
                    candidate.connect()
                } catch (e: Exception) {
                    failure = e
                } finally {
                    latch.countDown()
                }
            }
            val finished = latch.await(6, TimeUnit.SECONDS)
            if (finished && failure == null) {
                connected = candidate
                break
            }
            lastError = failure ?: IllegalStateException("Bluetooth SPP connection timed out")
            thread(isDaemon = true) { runCatching { candidate.close() } }
        }

        val socket = connected ?: throw IllegalStateException(lastError?.message ?: "Failed to connect SPP")
        sppSocket = socket
        sppInput = socket.inputStream
        sppOutput = socket.outputStream

        readerThread = thread(name = "pm3-spp-read", isDaemon = true) {
            val buffer = ByteArray(4096)
            while (!closed) {
                try {
                    val read = socket.inputStream.read(buffer)
                    if (read <= 0) break
                    onData(buffer.copyOf(read))
                } catch (_: Exception) {
                    break
                }
            }
            if (!closed) {
                close()
                onDisconnect()
            }
        }
    }

    @Synchronized
    fun write(bytes: ByteArray) {
        if (closed || bytes.isEmpty()) return
        val out = sppOutput ?: return
        runCatching {
            out.write(bytes)
            out.flush()
        }
    }

    fun close() {
        closed = true
        runCatching { readerThread?.interrupt() }
        runCatching { sppSocket?.close() }
        readerThread = null
        sppSocket = null
        sppInput = null
        sppOutput = null
    }
}
