package com.rockybukake.proxmarkfield.ui.scan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CopyAll
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.rockybukake.proxmarkfield.core.parser.AnsiUtils
import com.rockybukake.proxmarkfield.core.parser.CardDumpDetail
import com.rockybukake.proxmarkfield.core.parser.CardProtocol
import com.rockybukake.proxmarkfield.core.parser.CardSummary
import com.rockybukake.proxmarkfield.core.parser.PrngStrength
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.pm3.ResourcesManager
import com.rockybukake.proxmarkfield.core.pm3.RfSessionManager
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.data.CardRepository
import com.rockybukake.proxmarkfield.data.SavedCard
import com.rockybukake.proxmarkfield.data.SettingsRepository
import com.rockybukake.proxmarkfield.ui.components.DumpInspectorSheet
import com.rockybukake.proxmarkfield.ui.components.RawOutputSheet
import com.rockybukake.proxmarkfield.ui.components.copyToClipboard
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardResultSheet(
    open: Boolean,
    initialSummary: CardSummary?,
    initialSavedCard: SavedCard?,
    initialRawOutput: String = "",
    initialCommand: String = "",
    connectionManager: ConnectionManager,
    pm3Runner: Pm3Runner,
    cardRepository: CardRepository,
    rfSessionManager: RfSessionManager,
    resourcesManager: ResourcesManager,
    settingsRepository: SettingsRepository,
    onDismiss: () -> Unit,
    onOpenClone: (CardSummary) -> Unit,
) {
    if (!open || initialSummary == null) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by connectionManager.state.collectAsState()
    val resState by resourcesManager.state.collectAsState()
    val appSettings by settingsRepository.settings.collectAsState()

    var summary by remember(initialSummary, initialSavedCard) {
        mutableStateOf(initialSavedCard?.summary ?: initialSummary)
    }
    var savedRecord by remember(initialSummary, initialSavedCard) {
        mutableStateOf(initialSavedCard ?: cardRepository.findBySummary(initialSummary))
    }
    var cardName by remember(initialSummary, initialSavedCard) {
        mutableStateOf(savedRecord?.name ?: cardRepository.defaultCardName(summary))
    }
    var engagement by remember(initialSummary, initialSavedCard) {
        mutableStateOf(savedRecord?.engagement ?: appSettings.activeEngagement)
    }
    var notes by remember(initialSummary, initialSavedCard) {
        mutableStateOf(savedRecord?.notes ?: "")
    }
    var rawLog by remember(initialRawOutput, initialSavedCard) {
        mutableStateOf(initialRawOutput.ifBlank { initialSavedCard?.rawOutput.orEmpty() })
    }
    var lastCmd by remember(initialCommand) { mutableStateOf(initialCommand) }

    var dumping by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var rawOpen by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf(false) }
    var dumpDetail by remember { mutableStateOf<CardDumpDetail?>(null) }
    var inspectorOpen by remember { mutableStateOf(false) }

    val canEmulate = remember(summary) { RfSessionManager.buildEmulateCommand(summary) != null }
    val isMfc = summary.protocol == CardProtocol.MFC
    val isCalypso = summary.protocol == CardProtocol.CALYPSO
    val simpleDumpCmd = when (summary.protocol) {
        CardProtocol.MFU -> "hf mfu dump"
        CardProtocol.ICLASS -> "hf iclass dump"
        CardProtocol.ISO15693 -> "hf 15 dump"
        CardProtocol.T5577 -> "lf t55xx dump"
        CardProtocol.CALYPSO -> "hf calypso dump"
        else -> null
    }

    fun requireConnected(): Boolean {
        if (connState.isConnected) return true
        connectionManager.setQuickConnectOpen(true)
        return false
    }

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
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(summary.protocolLabel, style = MaterialTheme.typography.titleLarge)
                    Text(
                        summary.uid.ifBlank { summary.rawHex ?: "—" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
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

            // Badges
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssistChip(onClick = {}, label = { Text(summary.band.name) })
                summary.sizeLabel?.let { AssistChip(onClick = {}, label = { Text(it) }) }
                summary.prng?.let { prng ->
                    val label = when (prng) {
                        PrngStrength.WEAK -> "PRNG: Weak"
                        PrngStrength.HARD -> "PRNG: Hardnested"
                        PrngStrength.STATIC -> "PRNG: Static"
                    }
                    AssistChip(onClick = {}, label = { Text(label) })
                }
                summary.magicType?.let { AssistChip(onClick = {}, label = { Text("Magic: $it") }) }
            }

            // Identifier KV rows
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val rows = buildList {
                        if (summary.uid.isNotBlank()) add("UID" to summary.uid)
                        summary.atqa?.let { add("ATQA" to it) }
                        summary.sak?.let { add("SAK" to it) }
                        summary.fc?.let { add("Facility Code" to it) }
                        summary.cn?.let { add("Card Number" to it) }
                        summary.wiegandFormat?.let { add("Format" to it) }
                        summary.rawHex?.let { add("Raw Hex" to it) }
                        summary.manufacturer?.let { add("Vendor" to it) }
                        summary.ndefSummary?.let { add("NDEF" to it) }
                        summary.dumpFile?.let { add("Dump file" to it) }
                    }
                    rows.forEachIndexed { idx, (k, v) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    v,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                )
                                IconButton(
                                    onClick = { copyToClipboard(context, k, v) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy $k", modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                        if (idx < rows.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }

            if (isMfc && summary.dumpFile == null && !resState.status.installed) {
                FilledTonalButton(
                    onClick = { scope.launch { resourcesManager.installRelease() } },
                    enabled = !resState.downloading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (resState.downloading) "Installing dictionaries (${resState.progressPercent}%)…"
                        else "Download MIFARE dictionaries first",
                    )
                }
            }

            if (statusNotice != null) {
                Text(statusNotice!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            // Protocol Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isMfc) {
                    FilledTonalButton(
                        onClick = {
                            if (requireConnected()) {
                                val target = summary
                                onDismiss()
                                rfSessionManager.startAutopwn(target) { ap ->
                                    scope.launch {
                                        if (ap?.dumpJsonFile != null) {
                                            cardRepository.saveCard(
                                                target.copy(
                                                    dumpFile = ap.dumpJsonFile,
                                                    keysFound = ap.keysFound,
                                                    keysTotal = ap.keysTotal,
                                                ),
                                                name = cardName,
                                                engagement = engagement,
                                                notes = notes,
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Autopwn")
                    }
                }

                if (simpleDumpCmd != null) {
                    FilledTonalButton(
                        onClick = {
                            if (requireConnected() && !dumping) {
                                scope.launch {
                                    dumping = true
                                    lastCmd = simpleDumpCmd
                                    try {
                                        val res = pm3Runner.runCommand(simpleDumpCmd, 90_000L)
                                        val clean = AnsiUtils.stripAnsi(res.output)
                                        rawLog = if (rawLog.isBlank()) "> $simpleDumpCmd\n$clean" else "$rawLog\n\n> $simpleDumpCmd\n$clean"
                                        val jsonMatch = Regex("([^\\s\"'`<>]+\\.json)\\b", RegexOption.IGNORE_CASE)
                                            .findAll(clean).lastOrNull()?.groupValues?.get(1)
                                        if (jsonMatch != null) {
                                            val updated = summary.copy(dumpFile = jsonMatch)
                                            summary = updated
                                            val saved = cardRepository.saveCard(updated, cardName, engagement, notes, rawLog)
                                            savedRecord = saved
                                            statusNotice = "Dump saved: $jsonMatch"
                                        } else {
                                            statusNotice = if (res.status == 0) "Completed" else "Dump failed (code ${res.status})"
                                        }
                                    } finally {
                                        dumping = false
                                    }
                                }
                            }
                        },
                        enabled = !dumping,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (dumping) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isCalypso) "Calypso dump" else "Dump memory")
                    }
                }

                if (!summary.dumpFile.isNullOrBlank()) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                dumpDetail = cardRepository.readDumpDetail(summary.dumpFile!!)
                                inspectorOpen = true
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Inspect dump")
                    }
                }
            }

            // Emulate & Clone
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canEmulate) {
                    Button(
                        onClick = {
                            if (requireConnected()) {
                                val target = summary
                                onDismiss()
                                rfSessionManager.startEmulate(target)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Emulate")
                    }
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenClone(summary)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.CopyAll, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Clone")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Save / Edit Metadata
            OutlinedTextField(
                value = cardName,
                onValueChange = { cardName = it },
                label = { Text("Card label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = engagement,
                onValueChange = { engagement = it },
                label = { Text("Engagement / Group (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Field notes") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            saving = true
                            try {
                                val existing = savedRecord
                                if (existing != null) {
                                    cardRepository.updateCard(existing.id, cardName, engagement, notes, summary)
                                } else {
                                    savedRecord = cardRepository.saveCard(summary, cardName, engagement, notes, rawLog.ifBlank { null })
                                }
                                if (engagement.isNotBlank()) settingsRepository.setActiveEngagement(engagement)
                                statusNotice = "Saved to library"
                            } finally {
                                saving = false
                            }
                        }
                    },
                    enabled = !saving,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (savedRecord != null) "Update card" else "Save card")
                }

                if (savedRecord != null) {
                    OutlinedButton(
                        onClick = { deleteConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete")
                    }
                }
            }

            Spacer(modifier = Modifier.size(8.dp))
        }
    }

    if (deleteConfirm && savedRecord != null) {
        AlertDialog(
            onDismissRequest = { deleteConfirm = false },
            title = { Text("Delete saved card?") },
            text = { Text("Remove ${savedRecord!!.name} from the card library.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = savedRecord!!.id
                        deleteConfirm = false
                        scope.launch {
                            cardRepository.deleteCard(id)
                            onDismiss()
                        }
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = false }) { Text("Cancel") }
            },
        )
    }

    RawOutputSheet(
        open = rawOpen,
        title = summary.protocolLabel,
        command = lastCmd,
        output = rawLog,
        onDismiss = { rawOpen = false },
    )

    DumpInspectorSheet(
        open = inspectorOpen,
        fileName = summary.dumpFile.orEmpty(),
        detail = dumpDetail,
        onDismiss = { inspectorOpen = false },
    )
}
