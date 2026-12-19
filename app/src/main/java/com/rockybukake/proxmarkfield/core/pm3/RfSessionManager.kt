package com.rockybukake.proxmarkfield.core.pm3

import android.content.Context
import com.rockybukake.proxmarkfield.core.parser.AnsiUtils
import com.rockybukake.proxmarkfield.core.parser.AutopwnParser
import com.rockybukake.proxmarkfield.core.parser.AutopwnSummary
import com.rockybukake.proxmarkfield.core.parser.CardProtocol
import com.rockybukake.proxmarkfield.core.parser.CardSummary
import com.rockybukake.proxmarkfield.core.parser.RecoveredKey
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

enum class RfMode {
    IDLE,
    EMULATE,
    SNIFF,
    MFKEY32,
    AUTOPWN,
}

data class RfSessionState(
    val running: Boolean = false,
    val stopping: Boolean = false,
    val mode: RfMode = RfMode.IDLE,
    val title: String = "",
    val command: String = "",
    val startedAtMs: Long = 0L,
    val elapsedSec: Int = 0,
    val hits: Int = 0,
    val keysRecovered: Int = 0,
    val recoveredKeys: List<RecoveredKey> = emptyList(),
    val autopwn: AutopwnSummary? = null,
    val logLines: List<String> = emptyList(),
    val traceSavedFile: String? = null,
    val error: String? = null,
    val completed: Boolean = false,
)

class RfSessionManager(
    private val context: Context,
    private val runner: Pm3Runner,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timerJob: Job? = null

    private val _state = MutableStateFlow(RfSessionState())
    val state: StateFlow<RfSessionState> = _state.asStateFlow()

    private val _sheetOpen = MutableStateFlow(false)
    val sheetOpen: StateFlow<Boolean> = _sheetOpen.asStateFlow()

    private val _keepScreenOn = MutableStateFlow(false)
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn.asStateFlow()

    fun setSheetOpen(open: Boolean) {
        _sheetOpen.value = open
    }

    companion object {
        fun buildEmulateCommand(summary: CardSummary): List<String>? {
            val cleanUid = summary.uid.replace(Regex("[^0-9A-Fa-f]"), "")
            val cleanRaw = (summary.rawHex ?: "").replace(Regex("[^0-9A-Fa-f]"), "")
            return when (summary.protocol) {
                CardProtocol.EM410X -> (cleanRaw.ifEmpty { cleanUid }).takeIf { it.isNotEmpty() }
                    ?.let { listOf("lf em 410x sim --id $it") }
                CardProtocol.HID -> when {
                    cleanRaw.isNotEmpty() -> listOf("lf hid sim -r $cleanRaw")
                    summary.fc != null && summary.cn != null ->
                        listOf("lf hid sim -w H10301 --fc ${summary.fc} --cn ${summary.cn}")
                    else -> null
                }
                CardProtocol.INDALA -> (cleanRaw.ifEmpty { cleanUid }).takeIf { it.isNotEmpty() }
                    ?.let { listOf("lf indala sim --raw $it") }
                CardProtocol.VIKING -> cleanUid.takeIf { it.isNotEmpty() }
                    ?.let { listOf("lf viking sim --id $it") }
                CardProtocol.MFC -> {
                    if (!summary.dumpFile.isNullOrBlank()) {
                        listOf(
                            "hf mf eload -f ${summary.dumpFile}",
                            "hf mf sim",
                        )
                    } else if (cleanUid.isNotEmpty()) {
                        listOf("hf mf sim -u $cleanUid")
                    } else null
                }
                CardProtocol.MFU -> when {
                    !summary.dumpFile.isNullOrBlank() -> listOf(
                        "hf mfu eload -f ${summary.dumpFile}",
                        "hf mfu sim -t 2",
                    )
                    cleanUid.isNotEmpty() -> listOf("hf mfu sim -t 2 -u $cleanUid")
                    else -> null
                }
                CardProtocol.ICLASS -> cleanUid.takeIf { it.isNotEmpty() }
                    ?.let { listOf("hf iclass sim -t 2 --csn $it") }
                CardProtocol.ISO14443A -> cleanUid.takeIf { it.isNotEmpty() }
                    ?.let { listOf("hf 14a sim -t 1 -u $it") }
                else -> null
            }
        }
    }

    fun startEmulate(summary: CardSummary) {
        val commands = buildEmulateCommand(summary) ?: throw IllegalStateException("Emulation unsupported for ${summary.protocolLabel}")
        val title = "Emulate · ${summary.protocolLabel}"
        val mainCmd = commands.joinToString(" && ")
        startSession(RfMode.EMULATE, title, mainCmd) {
            if (commands.size > 1) {
                for (prep in commands.dropLast(1)) {
                    appendLog("> $prep")
                    val prepRes = runner.runCommand(prep, 20_000L)
                    appendLog(prepRes.output)
                    if (prepRes.status != 0) throw IllegalStateException(prepRes.output.ifBlank { "Setup command failed" })
                }
            }
            val simCmd = commands.last()
            appendLog("> $simCmd")
            runner.runStream(simCmd) { chunk -> appendLog(chunk) }
        }
    }

    fun startSniff(mode: String) {
        val cmd = when (mode.lowercase()) {
            "mf" -> "hf mf sniff"
            "iclass" -> "hf iclass sniff"
            "lf" -> "lf sniff"
            else -> "hf 14a sniff"
        }
        startSession(RfMode.SNIFF, "RF Sniff · ${mode.uppercase()}", cmd) {
            appendLog("> $cmd")
            runner.runStream(cmd) { chunk -> appendLog(chunk) }
        }
    }

    fun startMfkey32(uid: String, size: String) {
        val cleanUid = uid.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
        val sizeFlag = when (size.lowercase()) {
            "4k" -> "--4k"
            "2k" -> "--2k"
            "mini" -> "--mini"
            else -> "--1k"
        }
        val uidArg = if (cleanUid.isNotEmpty()) "-u $cleanUid " else ""
        val cmd = "hf mf sim $sizeFlag ${uidArg}--nk".replace(Regex("\\s+"), " ").trim()
        startSession(RfMode.MFKEY32, "MFKey32 Attack", cmd) {
            appendLog("> $cmd")
            runner.runStream(cmd) { chunk -> appendLog(chunk) }
        }
    }

    fun startAutopwn(summary: CardSummary, onComplete: (AutopwnSummary?) -> Unit = {}) {
        val sizeFlag = when {
            summary.sizeLabel?.contains("4K", ignoreCase = true) == true -> "--4k"
            summary.sizeLabel?.contains("2K", ignoreCase = true) == true -> "--2k"
            summary.sizeLabel?.contains("Mini", ignoreCase = true) == true -> "--mini"
            else -> "--1k"
        }
        val cmd = "hf mf autopwn $sizeFlag"
        startSession(RfMode.AUTOPWN, "Autopwn · ${summary.uid}", cmd) {
            appendLog("> $cmd")
            runner.runStream(cmd) { chunk -> appendLog(chunk) }
            onComplete(_state.value.autopwn)
        }
    }

    private fun startSession(
        mode: RfMode,
        title: String,
        command: String,
        block: suspend () -> Unit,
    ) {
        if (_state.value.running) {
            _sheetOpen.value = true
            return
        }
        _keepScreenOn.value = true
        _sheetOpen.value = true
        _state.value = RfSessionState(
            running = true,
            mode = mode,
            title = title,
            command = command,
            startedAtMs = System.currentTimeMillis(),
        )
        runCatching { RfSessionService.start(context, title) }
        startTimer()

        scope.launch {
            try {
                block()
                _state.value = _state.value.copy(running = false, stopping = false, completed = true)
            } catch (err: Exception) {
                _state.value = _state.value.copy(
                    running = false,
                    stopping = false,
                    completed = true,
                    error = err.message ?: "RF session error",
                )
            } finally {
                timerJob?.cancel()
                _keepScreenOn.value = false
                runCatching { RfSessionService.stop(context) }
            }
        }
    }

    fun stopSession() {
        if (!_state.value.running) return
        _state.value = _state.value.copy(stopping = true)
        runner.stopActive()
    }

    fun saveTrace(name: String, onSaved: (String) -> Unit, onError: (String) -> Unit) {
        val cleanName = name.trim().replace(Regex("[^A-Za-z0-9_.-]"), "_")
        if (cleanName.isEmpty()) return
        scope.launch {
            try {
                val res = runner.runCommand("trace save -f $cleanName", 15_000L)
                if (res.status == 0) {
                    _state.value = _state.value.copy(traceSavedFile = "$cleanName.trace")
                    onSaved("$cleanName.trace")
                } else {
                    onError(res.output.ifBlank { "Could not save trace" })
                }
            } catch (e: Exception) {
                onError(e.message ?: "Could not save trace")
            }
        }
    }

    fun dismiss() {
        if (_state.value.running) {
            _sheetOpen.value = false
            return
        }
        _sheetOpen.value = false
        _state.value = RfSessionState()
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive && _state.value.running) {
                delay(1000L)
                val elapsed = ((System.currentTimeMillis() - _state.value.startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                _state.value = _state.value.copy(elapsedSec = elapsed)
            }
        }
    }

    @Synchronized
    private fun appendLog(chunk: String) {
        val cleanChunk = AnsiUtils.stripAnsi(chunk).replace("\r\n", "\n")
        val newLines = cleanChunk.split('\n').map { it.trimEnd() }.filter { it.isNotEmpty() }
        if (newLines.isEmpty()) return

        val current = _state.value
        val updatedLines = (current.logLines + newLines).takeLast(400)
        val joined = updatedLines.joinToString("\n")

        var hits = current.hits
        var keysRecovered = current.keysRecovered
        var recoveredKeys = current.recoveredKeys
        var autopwn = current.autopwn

        for (line in newLines) {
            if (Regex("auth|nonce|uid|select|trace", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                hits++
            }
        }

        if (current.mode == RfMode.MFKEY32) {
            val mf = AutopwnParser.parseMfkey32Output(joined)
            if (mf.data != null) {
                recoveredKeys = mf.data.keys
                keysRecovered = mf.data.keys.size
            }
        } else if (current.mode == RfMode.AUTOPWN) {
            val ap = AutopwnParser.parseAutopwnOutput(joined)
            if (ap.ok && ap.data != null) {
                autopwn = ap.data
                keysRecovered = ap.data.keysFound
            }
        }

        _state.value = current.copy(
            logLines = updatedLines,
            hits = hits,
            keysRecovered = keysRecovered,
            recoveredKeys = recoveredKeys,
            autopwn = autopwn,
        )
    }
}
