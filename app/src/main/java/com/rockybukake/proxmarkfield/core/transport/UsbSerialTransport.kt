package com.rockybukake.proxmarkfield.core.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class UsbSerialDevice(
    val path: String,
    val name: String,
    val manufacturer: String,
    val vid: Int,
    val pid: Int,
)

class UsbSerialTransport(
    private val context: Context,
) {
    companion object {
        private const val ACTION_USB_PERMISSION = "com.rockybukake.proxmarkfield.USB_PERMISSION"
    }

    private val usbManager: UsbManager
        get() = context.getSystemService(Context.USB_SERVICE) as UsbManager

    @Volatile private var closed = true
    private var usbConnection: UsbDeviceConnection? = null
    private var usbOut: UsbEndpoint? = null
    private var readerThread: Thread? = null

    fun listDevices(): List<UsbSerialDevice> =
        usbManager.deviceList.values.mapNotNull { device ->
            val cdc = (0 until device.interfaceCount).any { index ->
                val intf = device.getInterface(index)
                intf.interfaceClass == UsbConstants.USB_CLASS_COMM ||
                    intf.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA
            }
            if (!cdc) return@mapNotNull null
            UsbSerialDevice(
                path = device.deviceName,
                name = device.productName ?: device.deviceName,
                manufacturer = device.manufacturerName.orEmpty(),
                vid = device.vendorId,
                pid = device.productId,
            )
        }

    suspend fun open(
        path: String,
        baudRate: Int = 115200,
        onData: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
    ) {
        val device = usbManager.deviceList.values.firstOrNull { it.deviceName == path }
            ?: throw IllegalStateException("USB device not found: $path")

        if (!usbManager.hasPermission(device)) {
            requestUsbPermission(device)
        }

        close()
        closed = false

        val connection = usbManager.openDevice(device)
            ?: throw IllegalStateException("Android refused to open ${device.deviceName}")

        var selected: UsbInterface? = null
        var input: UsbEndpoint? = null
        var output: UsbEndpoint? = null

        for (index in 0 until device.interfaceCount) {
            val intf = device.getInterface(index)
            var candidateIn: UsbEndpoint? = null
            var candidateOut: UsbEndpoint? = null
            for (epIndex in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(epIndex)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) candidateIn = ep else candidateOut = ep
            }
            if (candidateIn != null && candidateOut != null) {
                selected = intf
                input = candidateIn
                output = candidateOut
                break
            }
        }

        if (selected == null || input == null || output == null) {
            connection.close()
            throw IllegalStateException("No CDC-ACM bulk endpoints on ${device.deviceName}")
        }
        if (!connection.claimInterface(selected, true)) {
            connection.close()
            throw IllegalStateException("Could not claim USB serial interface")
        }

        val lineCoding = byteArrayOf(
            (baudRate and 0xff).toByte(),
            ((baudRate shr 8) and 0xff).toByte(),
            ((baudRate shr 16) and 0xff).toByte(),
            ((baudRate shr 24) and 0xff).toByte(),
            0,
            0,
            8,
        )
        connection.controlTransfer(0x21, 0x20, 0, selected.id, lineCoding, lineCoding.size, 0)
        connection.controlTransfer(0x21, 0x22, 3, selected.id, null, 0, 0)

        usbConnection = connection
        usbOut = output
        readerThread = thread(name = "pm3-usb-read", isDaemon = true) {
            val buffer = ByteArray(4096)
            var misses = 0
            while (!closed) {
                try {
                    val read = connection.bulkTransfer(input, buffer, buffer.size, 1000)
                    if (read > 0) {
                        misses = 0
                        onData(buffer.copyOf(read))
                    } else {
                        misses++
                        if (misses >= 3 && usbManager.deviceList.values.none { it.deviceName == device.deviceName }) {
                            break
                        }
                    }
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

    private suspend fun requestUsbPermission(device: UsbDevice) {
        val granted = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_USB_PERMISSION) return
                val hasPerm = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) ||
                    usbManager.hasPermission(device)
                if (!granted.isCompleted) granted.complete(hasPerm)
            }
        }
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        try {
            val pi = PendingIntent.getBroadcast(
                context,
                0,
                Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE,
            )
            usbManager.requestPermission(device, pi)
            val ok = withTimeout(25_000L) { granted.await() }
            if (!ok) throw IllegalStateException("USB permission was not granted")
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    @Synchronized
    fun write(bytes: ByteArray) {
        if (closed || bytes.isEmpty()) return
        val conn = usbConnection ?: return
        val ep = usbOut ?: return
        conn.bulkTransfer(ep, bytes, bytes.size, 1000)
    }

    fun close() {
        closed = true
        runCatching { readerThread?.interrupt() }
        runCatching { usbConnection?.close() }
        readerThread = null
        usbConnection = null
        usbOut = null
    }
}
