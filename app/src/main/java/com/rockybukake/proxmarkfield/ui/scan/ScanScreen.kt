package com.rockybukake.proxmarkfield.ui.scan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Contactless
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.rockybukake.proxmarkfield.core.parser.BlankParser
import com.rockybukake.proxmarkfield.core.parser.CardSummary
import com.rockybukake.proxmarkfield.core.parser.SearchParser
import com.rockybukake.proxmarkfield.core.parser.TuneParser
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.pm3.ResourcesManager
import com.rockybukake.proxmarkfield.core.pm3.RfSessionManager
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.data.CardRepository
import com.rockybukake.proxmarkfield.data.SavedCard
import com.rockybukake.proxmarkfield.data.SettingsRepository
import com.rockybukake.proxmarkfield.ui.components.RawOutputSheet
import kotlinx.coroutines.launch

private enum class ScanBandOption(val label: String) {
    AUTO("Auto"),
    HF("HF 13.56"),
    LF("LF 125k"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    connectionManager: ConnectionManager,
    pm3Runner: Pm3Runner,
    cardRepository: CardRepository,
    rfSessionManager: RfSessionManager,
    resourcesManager: ResourcesManager,
    settingsRepository: SettingsRepository,
    onSeeAllCards: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val connState by connectionManager.state.collectAsState()
    val busy by pm3Runner.isBusy.collectAsState()
    val cards by cardRepository.cards.collectAsState()
    val settings by settingsRepository.settings.collectAsState()

    var selectedBand by remember { mutableStateOf(ScanBandOption.AUTO) }
    var scanning by remember { mutableStateOf(false) }
    var quickNote by remember { mutableStateOf<String?>(null) }

    var sheetOpen by remember { mutableStateOf(false) }
    var sheetSummary by remember { mutableStateOf<CardSummary?>(null) }
    var sheetSavedCard by remember { mutableStateOf<SavedCard?>(null) }
    var sheetRawOutput by remember { mutableStateOf("") }
    var sheetCmd by remember { mutableStateOf("") }

    var cloneOpen by remember { mutableStateOf(false) }
    var cloneSource by remember { mutableStateOf<CardSummary?>(null) }

    var rawOpen by remember { mutableStateOf(false) }
    var rawTitle by remember { mutableStateOf("") }
    var rawCommand by remember { mutableStateOf("") }
    var rawBody by remember { mutableStateOf("") }

    fun ensureConnected(): Boolean {
        if (connState.isConnected) return true
        connectionManager.setQuickConnectOpen(true)
        return false
    }

    fun runScan() {
        if (!ensureConnected() || scanning || busy) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            scanning = true
            quickNote = null
            try {
                var foundSummary: CardSummary? = null
                var combinedOut = ""
                var usedCmd = ""

                if (selectedBand == ScanBandOption.AUTO || selectedBand == ScanBandOption.HF) {
                    usedCmd = "hf search"
                    val hfRes = pm3Runner.runCommand(usedCmd, 25_000L)
                    combinedOut = "> hf search\n${hfRes.output}"
                    val parsedHf = SearchParser.parseHfSearch(hfRes.output)
                    if (parsedHf.ok && parsedHf.data != null) {
                        foundSummary = parsedHf.data
                    }
                }

                if (foundSummary == null && (selectedBand == ScanBandOption.AUTO || selectedBand == ScanBandOption.LF)) {
                    usedCmd = if (usedCmd.isEmpty()) "lf search" else "$usedCmd && lf search"
                    val lfRes = pm3Runner.runCommand("lf search", 25_000L)
                    combinedOut = if (combinedOut.isEmpty()) "> lf search\n${lfRes.output}" else "$combinedOut\n\n> lf search\n${lfRes.output}"
                    val parsedLf = SearchParser.parseLfSearch(lfRes.output)
                    if (parsedLf.ok && parsedLf.data != null) {
                        foundSummary = parsedLf.data
                    }
                }

                if (foundSummary != null) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val saved = cardRepository.saveCard(
                        summary = foundSummary,
                        engagement = settings.activeEngagement,
                        rawOutput = combinedOut,
                    )
                    sheetSummary = foundSummary
                    sheetSavedCard = saved
                    sheetRawOutput = combinedOut
                    sheetCmd = usedCmd
                    sheetOpen = true
                } else {
                    quickNote = "No tag detected. Check antenna alignment and retry."
                }
            } finally {
                scanning = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Scan", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Read HF and LF tags, inspect identifiers, and run field actions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ScanBandOption.entries.forEachIndexed { index, opt ->
                    SegmentedButton(
                        selected = selectedBand == opt,
                        onClick = { selectedBand = opt },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = ScanBandOption.entries.size),
                    ) {
                        Text(opt.label)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (connState.isConnected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !scanning && !busy) { runScan() },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Surface(
                        color = if (connState.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.size(56.dp),
                    ) {
                        if (scanning) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(14.dp),
                                strokeWidth = 3.dp,
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Contactless,
                                contentDescription = null,
                                tint = if (connState.isConnected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !connState.isConnected -> "Tap to connect"
                                scanning -> "Scanning…"
                                else -> "Scan card"
                            },
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = if (connState.isConnected) {
                                "Hold tag flat against the Proxmark antenna"
                            } else {
                                "Connect via BLE, USB, or Wi-Fi before scanning"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (connState.isConnected) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        if (quickNote != null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        quickNote!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        if (!ensureConnected() || busy) return@FilledTonalButton
                        scope.launch {
                            quickNote = "Checking blank / magic tag…"
                            val hf = pm3Runner.runCommand("hf 14a info", 20_000L)
                            val lf = pm3Runner.runCommand("lf t55xx detect", 20_000L)
                            val hfBlank = BlankParser.parseHf14aInfo(hf.output).data
                            val lfBlank = BlankParser.parseLfT55xxDetect(lf.output).data
                            val parts = buildList {
                                hfBlank?.let { add("HF: ${it.chipLabel} (${if (it.writable) it.magicGen.name else "Locked"})") }
                                lfBlank?.let { add("LF: ${it.chipLabel} (${if (it.writable) "Writable" else "Locked"})") }
                            }
                            quickNote = if (parts.isEmpty()) "No blank or magic tag found." else parts.joinToString(" · ")
                            rawTitle = "Blank & Magic Check"
                            rawCommand = "hf 14a info && lf t55xx detect"
                            rawBody = "> hf 14a info\n${hf.output}\n\n> lf t55xx detect\n${lf.output}"
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Check blank")
                }

                FilledTonalButton(
                    onClick = {
                        if (!ensureConnected() || busy) return@FilledTonalButton
                        scope.launch {
                            quickNote = "Running antenna tune…"
                            val res = pm3Runner.runCommand("hw tune", 30_000L)
                            val tune = TuneParser.parseHwTune(res.output).data
                            quickNote = if (tune != null) {
                                "LF ${tune.lf125v?.let { "%.1fV".format(it) } ?: "—"} (${tune.lfVerdict}) · HF ${tune.hf1356v?.let { "%.1fV".format(it) } ?: "—"} (${tune.hfVerdict})"
                            } else {
                                "Antenna tune completed"
                            }
                            rawTitle = "Quick Tune"
                            rawCommand = "hw tune"
                            rawBody = res.output
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Quick tune")
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Recent cards", style = MaterialTheme.typography.titleMedium)
                Row {
                    if (rawBody.isNotBlank()) {
                        TextButton(onClick = { rawOpen = true }) { Text("Raw log") }
                    }
                    TextButton(onClick = onSeeAllCards) {
                        Text("See all")
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (cards.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "Scan a tag or import an existing dump to build your field card library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(cards.take(6), key = { it.id }) { card ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            sheetSummary = card.summary
                            sheetSavedCard = card
                            sheetRawOutput = card.rawOutput.orEmpty()
                            sheetCmd = ""
                            sheetOpen = true
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(card.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                card.summary.uid.ifBlank { card.summary.rawHex ?: card.summary.protocolLabel },
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        AssistChip(onClick = {}, label = { Text(card.summary.band.name) })
                    }
                }
            }
        }
    }

    CardResultSheet(
        open = sheetOpen,
        initialSummary = sheetSummary,
        initialSavedCard = sheetSavedCard,
        initialRawOutput = sheetRawOutput,
        initialCommand = sheetCmd,
        connectionManager = connectionManager,
        pm3Runner = pm3Runner,
        cardRepository = cardRepository,
        rfSessionManager = rfSessionManager,
        resourcesManager = resourcesManager,
        settingsRepository = settingsRepository,
        onDismiss = { sheetOpen = false },
        onOpenClone = { s ->
            cloneSource = s
            cloneOpen = true
        },
    )

    CloneWizardSheet(
        open = cloneOpen,
        source = cloneSource,
        connectionManager = connectionManager,
        pm3Runner = pm3Runner,
        onDismiss = { cloneOpen = false },
    )

    RawOutputSheet(
        open = rawOpen,
        title = rawTitle.ifBlank { "Output" },
        command = rawCommand,
        output = rawBody,
        onDismiss = { rawOpen = false },
    )
}
