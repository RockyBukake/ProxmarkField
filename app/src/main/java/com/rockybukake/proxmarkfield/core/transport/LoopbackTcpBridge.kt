package com.rockybukake.proxmarkfield.core.transport

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Localhost TCP bridge between `libpm3` (`tcp:127.0.0.1:<port>`) and an external
 * byte transport (BLE GATT, USB CDC-ACM, or Bluetooth SPP).
 */
class LoopbackTcpBridge(
    private val onOutgoing: (ByteArray) -> Unit,
    private val onClosed: () -> Unit,
) {
    private val stopped = AtomicBoolean(false)
    private val incomingQueue = LinkedBlockingQueue<ByteArray>()
    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null

    val port: Int

    init {
        val srv = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        srv.soTimeout = 500
        serverSocket = srv
        port = srv.localPort

        thread(name = "pm3-tcp-accept", isDaemon = true) {
            acceptAndPump(srv)
        }
    }

    private fun acceptAndPump(srv: ServerSocket) {
        var accepted: Socket? = null
        while (!stopped.get() && accepted == null) {
            try {
                accepted = srv.accept()
            } catch (_: java.net.SocketTimeoutException) {
                continue
            } catch (_: IOException) {
                break
            }
        }

        if (stopped.get() || accepted == null) {
            runCatching { accepted?.close() }
            return
        }

        clientSocket = accepted
        runCatching {
            accepted.tcpNoDelay = true
            accepted.soTimeout = 50
        }

        val input: InputStream
        val output: OutputStream
        try {
            input = accepted.getInputStream()
            output = accepted.getOutputStream()
        } catch (_: IOException) {
            close()
            return
        }

        val writerThread = thread(name = "pm3-tcp-in", isDaemon = true) {
            try {
                while (!stopped.get()) {
                    val chunk = incomingQueue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    output.write(chunk)
                    while (true) {
                        val next = incomingQueue.poll() ?: break
                        output.write(next)
                    }
                    output.flush()
                }
            } catch (_: Exception) {
                if (!stopped.get()) close()
            }
        }

        val buffer = ByteArray(4096)
        try {
            while (!stopped.get()) {
                val read = try {
                    input.read(buffer)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
                if (read <= 0) break
                onOutgoing(buffer.copyOf(read))
            }
        } catch (_: Exception) {
            /* socket closed */
        } finally {
            writerThread.interrupt()
            close()
        }
    }

    fun feedIncoming(bytes: ByteArray) {
        if (stopped.get() || bytes.isEmpty()) return
        incomingQueue.offer(bytes)
    }

    fun close() {
        if (!stopped.compareAndSet(false, true)) return
        runCatching { clientSocket?.close() }
        runCatching { serverSocket?.close() }
        clientSocket = null
        serverSocket = null
        incomingQueue.clear()
        onClosed()
    }
}
