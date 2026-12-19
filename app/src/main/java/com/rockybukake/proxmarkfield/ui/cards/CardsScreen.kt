package com.rockybukake.proxmarkfield.ui.cards

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CopyAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.FileProvider
import com.rockybukake.proxmarkfield.core.parser.Band
import com.rockybukake.proxmarkfield.core.parser.CardSummary
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.pm3.ResourcesManager
import com.rockybukake.proxmarkfield.core.pm3.RfSessionManager
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.data.CardRepository
import com.rockybukake.proxmarkfield.data.SavedCard
import com.rockybukake.proxmarkfield.data.SettingsRepository
import com.rockybukake.proxmarkfield.ui.scan.CardResultSheet
import com.rockybukake.proxmarkfield.ui.scan.CloneWizardSheet
import kotlinx.coroutines.launch

@Composable
fun CardsScreen(
    connectionManager: ConnectionManager,
    pm3Runner: Pm3Runner,
    cardRepository: CardRepository,
    rfSessionManager: RfSessionManager,
    resourcesManager: ResourcesManager,
    settingsRepository: SettingsRepository,
    onOpenFiles: () -> Unit,
    onGoToScan: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cards by cardRepository.cards.collectAsState()
    val connState by connectionManager.state.collectAsState()

    var query by remember { mutableStateOf("") }
    var bandFilter by remember { mutableStateOf<Band?>(null) }
    var selectedEngagement by remember { mutableStateOf("") }

    var sheetOpen by remember { mutableStateOf(false) }
    var sheetCard by remember { mutableStateOf<SavedCard?>(null) }
    var cloneOpen by remember { mutableStateOf(false) }
    var cloneSource by remember { mutableStateOf<CardSummary?>(null) }

    LaunchedEffect(Unit) {
        cardRepository.syncWithWorkspace()
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                cardRepository.importDocumentUris("", uris)
            }
        }
    }

    val engagements = remember(cards) {
        cards.mapNotNull { it.engagement.trim().takeIf { e -> e.isNotEmpty() } }.distinct().sorted()
    }

    val filtered = remember(cards, query, bandFilter, selectedEngagement) {
        val q = query.trim().lowercase()
        cards.filter { card ->
            if (bandFilter != null && card.summary.band != bandFilter) return@filter false
            if (selectedEngagement.isNotEmpty() && !card.engagement.equals(selectedEngagement, ignoreCase = true)) return@filter false
            if (q.isEmpty()) return@filter true
            listOf(card.name, card.engagement, card.notes, card.summary.uid, card.summary.protocolLabel)
                .joinToString(" ")
                .lowercase()
                .contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Cards", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Saved tags, dumps, and engagement captures (${cards.size}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = onOpenFiles, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Files")
                }
                FilledTonalButton(
                    onClick = { importPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Import")
                }
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            val zip = cardRepository.exportEngagementZip(selectedEngagement)
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", zip)
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Export archive"))
                        }
                    },
                    enabled = cards.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("ZIP")
                }
            }
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text("Search UID, card name, protocol…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = bandFilter == null, onClick = { bandFilter = null }, label = { Text("All") })
                FilterChip(selected = bandFilter == Band.HF, onClick = { bandFilter = Band.HF }, label = { Text("HF") })
                FilterChip(selected = bandFilter == Band.LF, onClick = { bandFilter = Band.LF }, label = { Text("LF") })
                engagements.forEach { tag ->
                    FilterChip(
                        selected = selectedEngagement == tag,
                        onClick = { selectedEngagement = if (selectedEngagement == tag) "" else tag },
                        label = { Text(tag) },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("No matching cards", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Scan a tag or import a JSON/BIN dump to populate your library.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onGoToScan) {
                            Text("Scan a card")
                        }
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { card ->
                val emulatable = remember(card.summary) { RfSessionManager.buildEmulateCommand(card.summary) != null }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            sheetCard = card
                            sheetOpen = true
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(card.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                card.summary.uid.ifBlank { card.summary.rawHex ?: card.summary.protocolLabel },
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AssistChip(onClick = {}, label = { Text(card.summary.band.name) })
                                if (card.engagement.isNotBlank()) {
                                    AssistChip(onClick = {}, label = { Text(card.engagement) })
                                }
                            }
                        }
                        if (emulatable) {
                            IconButton(
                                onClick = {
                                    if (!connState.isConnected) connectionManager.setQuickConnectOpen(true)
                                    else rfSessionManager.startEmulate(card.summary)
                                },
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Emulate")
                            }
                        }
                        IconButton(
                            onClick = {
                                cloneSource = card.summary
                                cloneOpen = true
                            },
                        ) {
                            Icon(Icons.Rounded.CopyAll, contentDescription = "Clone")
                        }
                    }
                }
            }
        }
    }

    CardResultSheet(
        open = sheetOpen,
        initialSummary = sheetCard?.summary,
        initialSavedCard = sheetCard,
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
}
