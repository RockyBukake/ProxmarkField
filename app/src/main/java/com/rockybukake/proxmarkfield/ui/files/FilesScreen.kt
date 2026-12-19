package com.rockybukake.proxmarkfield.ui.files

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.rockybukake.proxmarkfield.core.parser.CardDumpDetail
import com.rockybukake.proxmarkfield.core.parser.DumpParser
import com.rockybukake.proxmarkfield.data.CardRepository
import com.rockybukake.proxmarkfield.data.WorkspaceEntry
import com.rockybukake.proxmarkfield.ui.components.DumpInspectorSheet
import com.rockybukake.proxmarkfield.ui.components.RawOutputSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(
    cardRepository: CardRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentRelDir by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }
    var folderDialogOpen by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }

    var previewOpen by remember { mutableStateOf(false) }
    var previewTitle by remember { mutableStateOf("") }
    var previewText by remember { mutableStateOf("") }

    var dumpInspectorOpen by remember { mutableStateOf(false) }
    var dumpDetail by remember { mutableStateOf<CardDumpDetail?>(null) }
    var dumpTitle by remember { mutableStateOf("") }

    suspend fun reload() {
        entries = cardRepository.listWorkspaceDir(currentRelDir)
    }

    LaunchedEffect(currentRelDir) {
        reload()
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                cardRepository.importDocumentUris(currentRelDir, uris)
                reload()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (currentRelDir.isEmpty()) onBack()
                            else currentRelDir = currentRelDir.substringBeforeLast('/', "")
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text("Workspace Files", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (currentRelDir.isEmpty()) ".proxmark3/" else ".proxmark3/$currentRelDir",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { importPicker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = "Import")
                    }
                    IconButton(onClick = { folderDialogOpen = true }) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder")
                    }
                    IconButton(onClick = { scope.launch { reload() } }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (entries.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "This directory is empty.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(entries, key = { it.relativePath }) { entry ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entry.isDirectory) {
                                    currentRelDir = entry.relativePath
                                } else {
                                    scope.launch {
                                        val content = cardRepository.readWorkspaceText(entry.relativePath)
                                        if (entry.name.endsWith(".json", true)) {
                                            val parsed = DumpParser.parseJsonDump(content, entry.name)
                                            if (parsed.ok && parsed.data != null) {
                                                dumpTitle = entry.name
                                                dumpDetail = parsed.data
                                                dumpInspectorOpen = true
                                                return@launch
                                            }
                                        }
                                        previewTitle = entry.name
                                        previewText = content
                                        previewOpen = true
                                    }
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (entry.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Description,
                                contentDescription = null,
                                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (entry.isDirectory) "Folder" else "${entry.sizeBytes} B",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!entry.isDirectory) {
                                IconButton(
                                    onClick = {
                                        val file = cardRepository.resolveWorkspaceFile(entry.relativePath)
                                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "*/*"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Share ${entry.name}"))
                                    },
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Share", modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(onClick = { deleteTarget = entry }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (folderDialogOpen) {
        AlertDialog(
            onDismissRequest = { folderDialogOpen = false },
            title = { Text("Create folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = newFolderName
                        newFolderName = ""
                        folderDialogOpen = false
                        scope.launch {
                            cardRepository.createFolder(currentRelDir, name)
                            reload()
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { folderDialogOpen = false }) { Text("Cancel") } },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete ${target.name}?") },
            text = { Text("This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            cardRepository.deleteRelativePath(target.relativePath)
                            reload()
                        }
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }

    RawOutputSheet(
        open = previewOpen,
        title = previewTitle,
        command = "",
        output = previewText,
        onDismiss = { previewOpen = false },
    )

    DumpInspectorSheet(
        open = dumpInspectorOpen,
        fileName = dumpTitle,
        detail = dumpDetail,
        onDismiss = { dumpInspectorOpen = false },
    )
}
