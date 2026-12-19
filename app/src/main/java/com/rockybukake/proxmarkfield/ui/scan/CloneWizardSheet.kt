package com.rockybukake.proxmarkfield.ui.scan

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CopyAll
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.rockybukake.proxmarkfield.core.parser.Band
import com.rockybukake.proxmarkfield.core.parser.BlankInfo
import com.rockybukake.proxmarkfield.core.parser.BlankParser
import com.rockybukake.proxmarkfield.core.parser.CardProtocol
import com.rockybukake.proxmarkfield.core.parser.CardSummary
import com.rockybukake.proxmarkfield.core.parser.MagicGen
import com.rockybukake.proxmarkfield.core.parser.SearchParser
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.ui.components.RawOutputSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloneWizardSheet(
    open: Boolean,
    source: CardSummary?,
    connectionManager: ConnectionManager,
    pm3Runner: Pm3Runner,
    onDismiss: () -> Unit,
) {
    if (!open || source == null) return

    val scope = rememberCoroutineScope()
    val connState by connectionManager.state.collectAsState()

    var busyPhase by remember(source) { mutableStateOf<String?>(null) }
    var blank by remember(source) { mutableStateOf<BlankInfo?>(null) }
    var detectError by remember(source) { mutableStateOf<String?>(null) }
    var overrideConfirm by remember(source) { mutableStateOf(false) }
    var verifyAfterWrite by remember(source) { mutableStateOf(true) }
    var writeSuccess by remember(source) { mutableStateOf(false) }
    var verifyMessage by remember(source) { mutableStateOf<String?>(null) }
    var writeError by remember(source) { mutableStateOf<String?>(null) }
    var rawLog by remember(source) { mutableStateOf("") }
    var lastCmd by remember(source) { mutableStateOf("") }
    var rawOpen by remember { mutableStateOf(false) }

    val cleanUid = source.uid.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
    val cleanRaw = (source.rawHex ?: "").replace(Regex("[^0-9A-Fa-f]"), "").uppercase()

    val writeCommand = remember(source, blank) {
        when (source.protocol) {
            CardProtocol.EM410X -> (cleanRaw.ifEmpty { cleanUid }).takeIf { it.isNotEmpty() }
                ?.let { "lf em 410x clone --id $it" }
            CardProtocol.HID -> when {
                cleanRaw.isNotEmpty() -> "lf hid clone -r $cleanRaw"
                source.fc != null && source.cn != null -> "lf hid clone -w H10301 --fc ${source.fc} --cn ${source.cn}"
                else -> null
            }
            CardProtocol.MFC -> when {
                !source.dumpFile.isNullOrBlank() && blank?.magicGen == MagicGen.GEN1A -> "hf mf cload -f ${source.dumpFile}"
                !source.dumpFile.isNullOrBlank() -> "hf mf restore -f ${source.dumpFile} --uid"
                cleanUid.isNotEmpty() -> "hf mf csetuid -u $cleanUid"
                else -> null
            }
            CardProtocol.MFU -> source.dumpFile?.let { "hf mfu cload -f $it" }
            else -> null
        }
    }

    val needsOverride = blank != null && (!blank!!.writable || blank!!.passwordProtected == true)
    val canWrite = busyPhase == null && blank != null && writeCommand != null && (!needsOverride || overrideConfirm)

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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Clone Card", style = MaterialTheme.typography.titleLarge)
                    Text("${source.protocolLabel} · ${source.uid}", style = MaterialTheme.typography.bodySmall)
                }
                Row {
                    if (rawLog.isNotBlank()) {
                        IconButton(onClick = { rawOpen = true }) {
                            Icon(Icons.Rounded.Terminal, contentDescription = "Raw log")
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                }
            }

            if (writeCommand == null) {
                Text(
                    "Direct cloning is not supported for ${source.protocolLabel} without a dump or UID.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Step 1 · Detect Target Blank", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Place a writable ${if (source.band == Band.LF) "T5577" else "Magic HF"} blank on the antenna.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            onClick = {
                                if (!connState.isConnected) {
                                    connectionManager.setQuickConnectOpen(true)
                                    return@FilledTonalButton
                                }
                                scope.launch {
                                    busyPhase = "Detecting target blank…"
                                    detectError = null
                                    blank = null
                                    overrideConfirm = false
                                    writeSuccess = false
                                    verifyMessage = null
                                    writeError = null
                                    val cmd = if (source.band == Band.LF) "lf t55xx detect" else "hf 14a info"
                                    lastCmd = cmd
                                    try {
                                        val res = pm3Runner.runCommand(cmd, 25_000L)
                                        rawLog = if (rawLog.isBlank()) "> $cmd\n${res.output}" else "$rawLog\n\n> $cmd\n${res.output}"
                                        val parsed = if (source.band == Band.LF) {
                                            BlankParser.parseLfT55xxDetect(res.output)
                                        } else {
                                            BlankParser.parseHf14aInfo(res.output)
                                        }
                                        if (parsed.ok && parsed.data != null) {
                                            blank = parsed.data
                                        } else {
                                            detectError = parsed.warnings.firstOrNull() ?: "No target card detected"
                                        }
                                    } finally {
                                        busyPhase = null
                                    }
                                }
                            },
                            enabled = busyPhase == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Detect blank")
                        }
                    }
                }

                if (detectError != null) {
                    Text(detectError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                blank?.let { target ->
                    Surface(
                        color = if (target.writable) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(
                                    if (target.writable) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                    contentDescription = null,
                                )
                                Text(
                                    "${target.chipLabel} · ${if (target.writable) "Writable" else "Not blank / protected"}",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            if (needsOverride) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = overrideConfirm, onCheckedChange = { overrideConfirm = it })
                                    Text("Overwrite existing tag data anyway", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Step 2 · Write Command", style = MaterialTheme.typography.titleSmall)
                        Text(
                            writeCommand,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Verify after write", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = verifyAfterWrite, onCheckedChange = { verifyAfterWrite = it })
                        }
                    }
                }

                if (writeError != null) {
                    Text(writeError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (verifyMessage != null) {
                    Text(
                        verifyMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (writeSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }

                Button(
                    onClick = {
                        if (!connState.isConnected) {
                            connectionManager.setQuickConnectOpen(true)
                            return@Button
                        }
                        scope.launch {
                            busyPhase = "Writing tag…"
                            writeSuccess = false
                            verifyMessage = null
                            writeError = null
                            lastCmd = writeCommand
                            try {
                                val res = pm3Runner.runCommand(writeCommand, 60_000L)
                                rawLog = "$rawLog\n\n> $writeCommand\n${res.output}"
                                if (res.status != 0 && Regex("error|failed|cannot", RegexOption.IGNORE_CASE).containsMatchIn(res.output)) {
                                    writeError = "Write failed (code ${res.status})"
                                    return@launch
                                }
                                if (verifyAfterWrite) {
                                    busyPhase = "Verifying…"
                                    val verifyCmd = if (source.band == Band.LF) "lf search" else "hf search"
                                    val verRes = pm3Runner.runCommand(verifyCmd, 25_000L)
                                    rawLog = "$rawLog\n\n> $verifyCmd\n${verRes.output}"
                                    val verParsed = if (source.band == Band.LF) {
                                        SearchParser.parseLfSearch(verRes.output)
                                    } else {
                                        SearchParser.parseHfSearch(verRes.output)
                                    }
                                    val verUid = verParsed.data?.uid?.replace(Regex("[^0-9A-Fa-f]"), "").orEmpty()
                                    val matched = verUid.isNotEmpty() && verUid.equals(cleanUid, ignoreCase = true)
                                    writeSuccess = matched
                                    verifyMessage = if (matched) {
                                        "Verified match: $verUid"
                                    } else {
                                        "Verify mismatch (read: ${verParsed.data?.uid ?: "none"})"
                                    }
                                } else {
                                    writeSuccess = true
                                    verifyMessage = "Write completed"
                                }
                            } finally {
                                busyPhase = null
                            }
                        }
                    },
                    enabled = canWrite,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busyPhase != null) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(busyPhase!!)
                    } else {
                        Icon(Icons.Rounded.CopyAll, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Write to tag")
                    }
                }
            }
            Spacer(modifier = Modifier.size(8.dp))
        }
    }

    RawOutputSheet(
        open = rawOpen,
        title = "Clone Log",
        command = lastCmd,
        output = rawLog,
        onDismiss = { rawOpen = false },
    )
}
