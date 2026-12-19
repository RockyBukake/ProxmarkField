package com.rockybukake.proxmarkfield.core.pm3

import com.rockybukake.proxmarkfield.core.nativebridge.Pm3Native
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class CommandResult(
    val command: String,
    val status: Int,
    val output: String,
    val durationMs: Long,
)

data class CommandTranscript(
    val command: String,
    val status: Int,
    val output: String,
    val timestampMs: Long,
    val durationMs: Long,
)

interface Pm3BridgeApi {
    fun open(port: String?): Int
    fun close(): Int
    fun isOpen(): Boolean
    fun isOffline(): Boolean
    fun port(): String
    fun version(): String
    fun lastError(): String
    fun sendInput(data: String): Int
    fun execute(command: String): Pair<Int, String>
    fun executeStream(command: String, onChunk: (String) -> Unit): Int
}

object JniPm3BridgeApi : Pm3BridgeApi {
    override fun open(port: String?): Int = Pm3Native.nativeOpen(port)
    override fun close(): Int = Pm3Native.nativeClose()
    override fun isOpen(): Boolean = Pm3Native.nativeIsOpen()
    override fun isOffline(): Boolean = Pm3Native.nativeIsOffline()
    override fun port(): String = Pm3Native.port()
    override fun version(): String = Pm3Native.version()
    override fun lastError(): String = Pm3Native.lastError()
    override fun sendInput(data: String): Int = Pm3Native.nativeSendInput(data)
    override fun execute(command: String): Pair<Int, String> {
        val statusOut = IntArray(1)
        val bytes = Pm3Native.nativeExecute(command, statusOut)
        return statusOut[0] to bytes.decodeToString()
    }

    override fun executeStream(command: String, onChunk: (String) -> Unit): Int =
        Pm3Native.nativeExecuteStream(command) { chunk ->
            onChunk(chunk.decodeToString())
        }
}

class Pm3Runner(
    private val bridge: Pm3BridgeApi = JniPm3BridgeApi,
) {
    private val mutex = Mutex()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _activeCommand = MutableStateFlow<String?>(null)
    val activeCommand: StateFlow<String?> = _activeCommand.asStateFlow()

    private val _recentTranscripts = MutableStateFlow<List<CommandTranscript>>(emptyList())
    val recentTranscripts: StateFlow<List<CommandTranscript>> = _recentTranscripts.asStateFlow()

    suspend fun open(port: String?): Pair<Int, String> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val status = bridge.open(port)
            val err = if (status == 0) "" else bridge.lastError()
            status to err
        }
    }

    suspend fun close(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            bridge.close()
        }
    }

    fun isOpenSnapshot(): Boolean = bridge.isOpen()
    fun isOfflineSnapshot(): Boolean = bridge.isOffline()
    fun clientVersion(): String = bridge.version()

    suspend fun runCommand(command: String, timeoutMs: Long = 30_000L): CommandResult = mutex.withLock {
        val started = System.currentTimeMillis()
        _isBusy.value = true
        _activeCommand.value = command
        try {
            val pair = withContext(Dispatchers.IO) {
                val res = withTimeoutOrNull(timeoutMs) {
                    bridge.execute(command)
                }
                if (res == null) {
                    bridge.sendInput("\n")
                    -100 to "Command timed out after ${timeoutMs}ms"
                } else {
                    res
                }
            }
            val duration = System.currentTimeMillis() - started
            recordTranscript(command, pair.first, pair.second, duration)
            CommandResult(command = command, status = pair.first, output = pair.second, durationMs = duration)
        } finally {
            _isBusy.value = false
            _activeCommand.value = null
        }
    }

    suspend fun runStream(command: String, onChunk: (String) -> Unit): CommandResult = mutex.withLock {
        val started = System.currentTimeMillis()
        val accumulated = StringBuilder()
        _isBusy.value = true
        _activeCommand.value = command
        try {
            val status = withContext(Dispatchers.IO) {
                bridge.executeStream(command) { chunk ->
                    accumulated.append(chunk)
                    onChunk(chunk)
                }
            }
            val duration = System.currentTimeMillis() - started
            val output = accumulated.toString()
            recordTranscript(command, status, output, duration)
            CommandResult(command = command, status = status, output = output, durationMs = duration)
        } finally {
            _isBusy.value = false
            _activeCommand.value = null
        }
    }

    fun stopActive(): Boolean {
        return runCatching { bridge.sendInput("\n") == 0 }.getOrDefault(false)
    }

    private fun recordTranscript(command: String, status: Int, output: String, durationMs: Long) {
        val entry = CommandTranscript(
            command = command,
            status = status,
            output = output,
            timestampMs = System.currentTimeMillis(),
            durationMs = durationMs,
        )
        _recentTranscripts.value = (_recentTranscripts.value + entry).takeLast(25)
    }
}
