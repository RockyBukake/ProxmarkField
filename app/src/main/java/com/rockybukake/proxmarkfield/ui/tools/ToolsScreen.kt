package com.rockybukake.proxmarkfield.ui.tools

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rockybukake.proxmarkfield.core.parser.AnsiUtils
import com.rockybukake.proxmarkfield.core.parser.AutopwnParser
import com.rockybukake.proxmarkfield.core.parser.BlankInfo
import com.rockybukake.proxmarkfield.core.parser.BlankParser
import com.rockybukake.proxmarkfield.core.parser.BwmInfo
import com.rockybukake.proxmarkfield.core.parser.BwmParser
import com.rockybukake.proxmarkfield.core.parser.CardProtocol
import com.rockybukake.proxmarkfield.core.parser.NdefRecord
import com.rockybukake.proxmarkfield.core.parser.SearchParser
import com.rockybukake.proxmarkfield.core.parser.TuneInfo
import com.rockybukake.proxmarkfield.core.parser.TuneParser
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.pm3.RfMode
import com.rockybukake.proxmarkfield.core.pm3.RfSessionManager
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.data.CardRepository
import com.rockybukake.proxmarkfield.ui.components.RawOutputSheet
import com.rockybukake.proxmarkfield.ui.components.copyToClipboard
import kotlinx.coroutines.launch

private enum class ToolCategory(val label: String) {
    ALL("All"),
    RF("RF & Attacks"),
    TAGS("Tags"),
    HARDWARE("Hardware"),
}

private enum class ToolId(
    val title: String,
    val shortSubtitle: String,
    val icon: ImageVector,
    val category: ToolCategory,
) {
    SNIFF("RF Sniff", "14A · MF · iCLASS · LF", Icons.Rounded.Radio, ToolCategory.RF),
    MFKEY("MFKey32", "Reader key attack", Icons.Rounded.Key, ToolCategory.RF),
    TUNE("Antenna Tune", "LF & HF voltage", Icons.Rounded.Speed, ToolCategory.HARDWARE),
    BLANK("Blank & Magic", "Gen1a/2/4 & T5577", Icons.Rounded.AutoAwesome, ToolCategory.TAGS),
    T5577("T5577 Tools", "Check & wipe LF", Icons.Rounded.Memory, ToolCategory.TAGS),
    NDEF("NDEF Reader", "URI & text records", Icons.Rounded.Nfc, ToolCategory.TAGS),
    CALYPSO("Calypso", "Transit card info", Icons.Rounded.CreditCard, ToolCategory.TAGS),
    BWM("PM5 Wireless", "Wi-Fi, BLE & mode", Icons.Rounded.Wifi, ToolCategory.HARDWARE),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    connectionManager: ConnectionManager,
    pm3Runner: Pm3Runner,
    cardRepository: CardRepository,
    rfSessionManager: RfSessionManager,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val connState by connectionManager.state.collectAsState()
    val runnerBusy by pm3Runner.isBusy.collectAsState()
    val rfState by rfSessionManager.state.collectAsState()
    val cards by cardRepository.cards.collectAsState()

    var filterCategory by remember { mutableStateOf(ToolCategory.ALL) }
    var activeSheetTool by remember { mutableStateOf<ToolId?>(null) }
    var runningTool by remember { mutableStateOf<ToolId?>(null) }

    // Per-tool state
    var sniffMode by remember { mutableStateOf("14a") }

    var mfkeyUid by remember { mutableStateOf("") }
    var mfkeySize by remember { mutableStateOf("1k") }
    val savedMfcCards = remember(cards) { cards.filter { it.summary.protocol == CardProtocol.MFC } }

    var tuneState by remember { mutableStateOf<Pair<TuneInfo?, String>?>(null) }
    var blankState by remember { mutableStateOf<Triple<BlankInfo?, BlankInfo?, String>?>(null) }
    var t5577Summary by remember { mutableStateOf<Pair<String, String>?>(null) }
    var ndefRecords by remember { mutableStateOf<Pair<List<NdefRecord>?, String>?>(null) }
    var calypsoRows by remember { mutableStateOf<Pair<List<Pair<String, String>>?, String>?>(null) }
    var bwmState by remember { mutableStateOf<Triple<Boolean, BwmInfo?, String>?>(null) }

    var wipeConfirmOpen by remember { mutableStateOf(false) }
    var standaloneConfirmOpen by remember { mutableStateOf(false) }

    var rawOpen by remember { mutableStateOf(false) }
    var rawTitle by remember { mutableStateOf("") }
    var rawCmd by remember { mutableStateOf("") }
    var rawBody by remember { mutableStateOf("") }

    val hardwareBusy = runnerBusy || runningTool != null || rfState.running

    fun requireConnected(): Boolean {
        if (connState.isConnected) return true
        connectionManager.setQuickConnectOpen(true)
        return false
    }

    fun badgeFor(tool: ToolId): String? = when (tool) {
        ToolId.SNIFF -> if (rfState.running && rfState.mode == RfMode.SNIFF) "Live" else sniffMode.uppercase()
        ToolId.MFKEY -> if (rfState.running && rfState.mode == RfMode.MFKEY32) "Live" else mfkeySize.uppercase()
        ToolId.TUNE -> tuneState?.first?.let { t ->
            val lf = t.lf125v?.let { "%.1fV".format(it) } ?: "—"
            val hf = t.hf1356v?.let { "%.1fV".format(it) } ?: "—"
            "$lf / $hf"
        }
        ToolId.BLANK -> blankState?.let { (hf, lf, _) ->
            hf?.magicGen?.takeIf { it.name != "NONE" }?.name ?: lf?.chipLabel ?: "Checked"
        }
        ToolId.T5577 -> t5577Summary?.first?.take(14)
        ToolId.NDEF -> ndefRecords?.first?.let { "${it.size} rec" }
        ToolId.CALYPSO -> calypsoRows?.first?.takeIf { it.isNotEmpty() }?.let { "Loaded" }
        ToolId.BWM -> bwmState?.let { (sup, info, _) ->
            if (!sup) "PM5 only" else info?.wifiState ?: if (info?.bleEnabled == true) "BLE On" else "Ready"
        }
    }

    val visibleTools = remember(filterCategory) {
        if (filterCategory == ToolCategory.ALL) ToolId.entries
        else ToolId.entries.filter { it.category == filterCategory }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Tools", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Tap any tool for controls, live telemetry, and raw output.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToolCategory.entries.forEach { cat ->
                FilterChip(
                    selected = filterCategory == cat,
                    onClick = { filterCategory = cat },
                    label = { Text(cat.label) },
                )
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(visibleTools, key = { it.name }) { tool ->
                val badge = badgeFor(tool)
                val isLive = (tool == ToolId.SNIFF && rfState.running && rfState.mode == RfMode.SNIFF) ||
                    (tool == ToolId.MFKEY && rfState.running && rfState.mode == RfMode.MFKEY32)

                Surface(
                    color = if (isLive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { activeSheetTool = tool },
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                color = if (isLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    tool.icon,
                                    contentDescription = null,
                                    tint = if (isLive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                            if (!badge.isNullOrBlank()) {
                                Surface(
                                    color = if (isLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(
                                        badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isLive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                tool.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                tool.shortSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    // Focused Bottom Sheet for whichever Tool tile is selected
    val selectedTool = activeSheetTool
    if (selectedTool != null) {
        ModalBottomSheet(
            onDismissRequest = { activeSheetTool = null },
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(selectedTool.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(selectedTool.title, style = MaterialTheme.typography.titleLarge)
                            Text(
                                selectedTool.shortSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row {
                        val toolRaw = when (selectedTool) {
                            ToolId.TUNE -> tuneState?.second
                            ToolId.BLANK -> blankState?.third
                            ToolId.T5577 -> t5577Summary?.second
                            ToolId.NDEF -> ndefRecords?.second
                            ToolId.CALYPSO -> calypsoRows?.second
                            ToolId.BWM -> bwmState?.third
                            else -> null
                        }
                        if (!toolRaw.isNullOrBlank()) {
                            IconButton(
                                onClick = {
                                    rawTitle = selectedTool.title
                                    rawCmd = selectedTool.shortSubtitle
                                    rawBody = toolRaw
                                    rawOpen = true
                                },
                            ) {
                                Icon(Icons.Rounded.Terminal, contentDescription = "Raw log")
                            }
                        }
                        IconButton(onClick = { activeSheetTool = null }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close")
                        }
                    }
                }

                when (selectedTool) {
                    ToolId.SNIFF -> {
                        Text(
                            "Capture reader-to-tag exchanges for offline trace analysis.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("14a" to "14A", "mf" to "MIFARE", "iclass" to "iCLASS", "lf" to "LF").forEach { (id, lbl) ->
                                FilterChip(selected = sniffMode == id, onClick = { sniffMode = id }, label = { Text(lbl) })
                            }
                        }
                        Button(
                            onClick = {
                                if (requireConnected() && !hardwareBusy) {
                                    activeSheetTool = null
                                    rfSessionManager.startSniff(sniffMode)
                                }
                            },
                            enabled = !hardwareBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Radio, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Start Sniff (${sniffMode.uppercase()})")
                        }
                    }

                    ToolId.MFKEY -> {
                        Text(
                            "Emulate a MIFARE Classic card to collect reader nonces and recover sector keys.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (savedMfcCards.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                savedMfcCards.take(5).forEach { card ->
                                    AssistChip(
                                        onClick = { mfkeyUid = card.summary.uid.replace(" ", "") },
                                        label = { Text("${card.name} (${card.summary.uid})") },
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = mfkeyUid,
                            onValueChange = { mfkeyUid = it.uppercase() },
                            label = { Text("Target UID (optional)") },
                            placeholder = { Text("A1B2C3D4") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("1k" to "1K", "4k" to "4K", "2k" to "2K", "mini" to "Mini").forEach { (id, lbl) ->
                                FilterChip(selected = mfkeySize == id, onClick = { mfkeySize = id }, label = { Text(lbl) })
                            }
                        }
                        Button(
                            onClick = {
                                if (requireConnected() && !hardwareBusy) {
                                    activeSheetTool = null
                                    rfSessionManager.startMfkey32(mfkeyUid, mfkeySize)
                                }
                            },
                            enabled = !hardwareBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Key, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Start MFKey32 Attack")
                        }
                    }

                    ToolId.TUNE -> {
                        val info = tuneState?.first
                        if (info != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TuneMeterRow("LF 125 kHz", info.lf125v, info.lfVerdict)
                                    TuneMeterRow("LF 134 kHz", info.lf134v, info.lfVerdict)
                                    TuneMeterRow("HF 13.56 MHz", info.hf1356v, info.hfVerdict)
                                }
                            }
                        }
                        Button(
                            onClick = {
                                if (requireConnected() && !hardwareBusy) {
                                    scope.launch {
                                        runningTool = ToolId.TUNE
                                        try {
                                            val res = pm3Runner.runCommand("hw tune", 30_000L)
                                            val parsed = TuneParser.parseHwTune(res.output).data
                                            tuneState = parsed to res.output
                                        } finally {
                                            runningTool = null
                                        }
                                    }
                                }
                            },
                            enabled = !hardwareBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (runningTool == ToolId.TUNE) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            } else {
                                Icon(Icons.Rounded.Speed, contentDescription = null)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Run Antenna Tune")
                        }
                    }

                    ToolId.BLANK -> {
                        blankState?.let { (hf, lf, _) ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (hf == null && lf == null) {
                                        Text("No blank or magic tag detected.", style = MaterialTheme.typography.bodySmall)
                                    }
                                    hf?.let {
                                        Text("HF: ${it.chipLabel} · ${if (it.writable) "Writable (${it.magicGen.name})" else "Non-magic"}", style = MaterialTheme.typography.titleSmall)
                                    }
                                    lf?.let {
                                        Text("LF: ${it.chipLabel} · ${if (it.writable) "Writable" else "Locked"}", style = MaterialTheme.typography.titleSmall)
                                    }
                                }
                            }
                        }
                        Button(
                            onClick = {
                                if (requireConnected() && !hardwareBusy) {
                                    scope.launch {
                                        runningTool = ToolId.BLANK
                                        try {
                                            val hfRes = pm3Runner.runCommand("hf 14a info", 20_000L)
                                            val lfRes = pm3Runner.runCommand("lf t55xx detect", 20_000L)
                                            val combined = "> hf 14a info\n${hfRes.output}\n\n> lf t55xx detect\n${lfRes.output}"
                                            blankState = Triple(
                                                BlankParser.parseHf14aInfo(hfRes.output).data,
                                                BlankParser.parseLfT55xxDetect(lfRes.output).data,
                                                combined,
                                            )
                                        } finally {
                                            runningTool = null
                                        }
                                    }
                                }
                            },
                            enabled = !hardwareBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (runningTool == ToolId.BLANK) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            else Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Probe Blank & Magic Tag")
                        }
                    }

                    ToolId.T5577 -> {
                        t5577Summary?.let { (summary, _) ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            FilledTonalButton(
                                onClick = {
                                    if (requireConnected() && !hardwareBusy) {
                                        scope.launch {
                                            runningTool = ToolId.T5577
                                            try {
                                                val res = pm3Runner.runCommand("lf t55xx chk -f t55xx_default_pwds", 45_000L)
                                                val clean = AnsiUtils.stripAnsi(res.output)
                                                val pwd = Regex("found\\s+valid\\s+password\\s*:\\s*\\[?\\s*([0-9A-Fa-f]{8})", RegexOption.IGNORE_CASE).find(clean)?.groupValues?.get(1)
                                                val msg = pwd?.let { "Found password: ${it.uppercase()}" }
                                                    ?: clean.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: "Check finished"
                                                t5577Summary = msg to res.output
                                            } finally {
                                                runningTool = null
                                            }
                                        }
                                    }
                                },
                                enabled = !hardwareBusy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Check Pwds")
                            }
                            Button(
                                onClick = { if (requireConnected() && !hardwareBusy) wipeConfirmOpen = true },
                                enabled = !hardwareBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Wipe Tag")
                            }
                        }
                    }

                    ToolId.NDEF -> {
                        ndefRecords?.first?.let { recs ->
                            if (recs.isEmpty()) {
                                Text("No NDEF records found.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                recs.forEach { rec ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(rec.type, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                                Text(rec.value, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                            }
                                            IconButton(onClick = { copyToClipboard(context, rec.type, rec.value) }) {
                                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                                            }
                                            if (rec.value.startsWith("http://", true) || rec.value.startsWith("https://", true)) {
                                                IconButton(
                                                    onClick = {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rec.value.trim())))
                                                    },
                                                ) {
                                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open link")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Button(
                            onClick = {
                                if (requireConnected() && !hardwareBusy) {
                                    scope.launch {
                                        runningTool = ToolId.NDEF
                                        try {
                                            val first = pm3Runner.runCommand("hf 14a ndefread", 20_000L)
                                            val p1 = AutopwnParser.parseNdefOutput(first.output)
                                            if (p1.ok && !p1.data.isNullOrEmpty()) {
                                                ndefRecords = p1.data to first.output
                                            } else {
                                                val second = pm3Runner.runCommand("hf mfu ndefread", 20_000L)
                                                val p2 = AutopwnParser.parseNdefOutput(second.output)
                                                ndefRecords = (p2.data ?: emptyList()) to "> hf 14a ndefread\n${first.output}\n\n> hf mfu ndefread\n${second.output}"
                                            }
                                        } finally {
                                            runningTool = null
                                        }
                                    }
                                }
                            },
                            enabled = !hardwareBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Nfc, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Read NDEF")
                        }
                    }

                    ToolId.CALYPSO -> {
                        calypsoRows?.first?.let { rows ->
                            if (rows.isEmpty()) {
                                Text("No Calypso card detected.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        rows.forEach { (k, v) ->
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Text(v, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    if (requireConnected() && !hardwareBusy) {
                                        scope.launch {
                                            runningTool = ToolId.CALYPSO
                                            try {
                                                val res = pm3Runner.runCommand("hf calypso info", 25_000L)
                                                val lines = AnsiUtils.cleanLines(res.output)
                                                val kvs = lines.mapNotNull { l ->
                                                    Regex("^([A-Za-z][A-Za-z0-9 ()/_.-]{1,36}?)\\s*(?:\\.{2,}|:)\\s*(.+)$").matchEntire(l)
                                                        ?.let { it.groupValues[1].trim() to it.groupValues[2].trim() }
                                                }.take(8)
                                                calypsoRows = kvs to res.output
                                            } finally {
                                                runningTool = null
                                            }
                                        }
                                    }
                                },
                                enabled = !hardwareBusy,
                                modifier = Modifier.weight(1f),
                            ) { Text("Read Info") }
                            FilledTonalButton(
                                onClick = {
                                    if (requireConnected() && !hardwareBusy) {
                                        scope.launch {
                                            runningTool = ToolId.CALYPSO
                                            try {
                                                val res = pm3Runner.runCommand("hf calypso dump", 35_000L)
                                                val prev = calypsoRows?.first ?: SearchParser.parseHfSearch(res.output).data?.let {
                                                    listOf("UID / PUPI" to it.uid)
                                                } ?: emptyList()
                                                calypsoRows = prev to res.output
                                            } finally {
                                                runningTool = null
                                            }
                                        }
                                    }
                                },
                                enabled = !hardwareBusy,
                                modifier = Modifier.weight(1f),
                            ) { Text("Dump Files") }
                        }
                    }

                    ToolId.BWM -> {
                        val bwm = bwmState
                        if (bwm != null && !bwm.first) {
                            Text("BWM commands are only supported on Proxmark5 BWM firmware.", style = MaterialTheme.typography.bodySmall)
                        } else if (bwm?.second != null) {
                            val info = bwm.second!!
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    BwmRow("Wi-Fi", listOfNotNull(info.wifiState, info.wifiIp).joinToString(" · ").ifEmpty { "—" })
                                    BwmRow("BLE", info.bleEnabled?.let { if (it) "On" else "Off" } ?: info.bleName ?: "—")
                                    BwmRow("Power Save", info.powerSave?.let { if (it) "On" else "Off" } ?: "—")
                                    BwmRow("Idle Timeout", info.idleTimeoutSec?.let { if (it == 0) "Off" else "${it}s" } ?: "—")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { scope.launch { runBwmCmd("pm5 bwm wifi on", pm3Runner) { bwmState = it } } },
                                    enabled = !hardwareBusy,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Wi-Fi On") }
                                OutlinedButton(
                                    onClick = { scope.launch { runBwmCmd("pm5 bwm wifi off", pm3Runner) { bwmState = it } } },
                                    enabled = !hardwareBusy,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Wi-Fi Off") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { scope.launch { runBwmCmd("pm5 bwm powersave --on", pm3Runner) { bwmState = it } } },
                                    enabled = !hardwareBusy,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Save On") }
                                OutlinedButton(
                                    onClick = { scope.launch { runBwmCmd("pm5 bwm powersave --off", pm3Runner) { bwmState = it } } },
                                    enabled = !hardwareBusy,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Save Off") }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    if (requireConnected() && !hardwareBusy) {
                                        scope.launch {
                                            runningTool = ToolId.BWM
                                            try {
                                                val r1 = pm3Runner.runCommand("pm5 bwm info", 15_000L)
                                                val r2 = pm3Runner.runCommand("pm5 bwm wifi status", 15_000L)
                                                val r3 = pm3Runner.runCommand("pm5 bwm ble status", 15_000L)
                                                val r4 = pm3Runner.runCommand("pm5 bwm idle", 15_000L)
                                                val parsed = BwmParser.parseBwmOutputs(r1.output, r2.output, r3.output, r4.output)
                                                val unsupported = BwmParser.isUnsupportedOutput(listOf(r1.output, r2.output, r3.output, r4.output))
                                                val raw = "${r1.output}\n${r2.output}\n${r3.output}\n${r4.output}"
                                                bwmState = Triple(parsed.ok && !unsupported, parsed.data, raw)
                                            } finally {
                                                runningTool = null
                                            }
                                        }
                                    }
                                },
                                enabled = !hardwareBusy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Refresh")
                            }
                            FilledTonalButton(
                                onClick = { if (requireConnected() && !hardwareBusy) standaloneConfirmOpen = true },
                                enabled = !hardwareBusy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Standalone")
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.size(8.dp))
            }
        }
    }

    if (wipeConfirmOpen) {
        AlertDialog(
            onDismissRequest = { wipeConfirmOpen = false },
            title = { Text("Wipe T5577 tag?") },
            text = { Text("This resets the T5577 configuration block and clears stored LF credential data.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        wipeConfirmOpen = false
                        scope.launch {
                            runningTool = ToolId.T5577
                            try {
                                val res = pm3Runner.runCommand("lf t55xx wipe", 30_000L)
                                val msg = AnsiUtils.cleanLines(res.output).lastOrNull() ?: "Wipe done"
                                t5577Summary = msg to res.output
                            } finally {
                                runningTool = null
                            }
                        }
                    },
                ) { Text("Wipe", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { wipeConfirmOpen = false }) { Text("Cancel") } },
        )
    }

    if (standaloneConfirmOpen) {
        AlertDialog(
            onDismissRequest = { standaloneConfirmOpen = false },
            title = { Text("Start standalone mode?") },
            text = { Text("Executes hw standalone on the Proxmark hardware.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        standaloneConfirmOpen = false
                        scope.launch {
                            runningTool = ToolId.BWM
                            try {
                                val res = pm3Runner.runCommand("hw standalone", 30_000L)
                                bwmState = Triple(true, bwmState?.second, res.output)
                            } finally {
                                runningTool = null
                            }
                        }
                    },
                ) { Text("Start") }
            },
            dismissButton = { TextButton(onClick = { standaloneConfirmOpen = false }) { Text("Cancel") } },
        )
    }

    RawOutputSheet(
        open = rawOpen,
        title = rawTitle,
        command = rawCmd,
        output = rawBody,
        onDismiss = { rawOpen = false },
    )
}

private suspend fun runBwmCmd(
    cmd: String,
    runner: Pm3Runner,
    onUpdate: (Triple<Boolean, BwmInfo?, String>) -> Unit,
) {
    val res = runner.runCommand(cmd, 15_000L)
    if (BwmParser.isUnsupportedOutput(listOf(res.output))) {
        onUpdate(Triple(false, null, res.output))
    } else {
        val r1 = runner.runCommand("pm5 bwm info", 15_000L)
        val r2 = runner.runCommand("pm5 bwm wifi status", 15_000L)
        val r3 = runner.runCommand("pm5 bwm ble status", 15_000L)
        val r4 = runner.runCommand("pm5 bwm idle", 15_000L)
        val parsed = BwmParser.parseBwmOutputs(r1.output, r2.output, r3.output, r4.output)
        onUpdate(Triple(true, parsed.data, "${res.output}\n${r1.output}\n${r2.output}\n${r3.output}"))
    }
}

@Composable
private fun TuneMeterRow(label: String, volts: Double?, verdict: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(
                volts?.let { "%.2f V (%s)".format(it, verdict) } ?: "—",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val progress = ((volts ?: 0.0) / 36.0).toFloat().coerceIn(0f, 1f)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun BwmRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
    }
}
