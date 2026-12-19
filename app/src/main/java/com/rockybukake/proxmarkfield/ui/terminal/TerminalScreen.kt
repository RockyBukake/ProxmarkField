package com.rockybukake.proxmarkfield.ui.terminal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rockybukake.proxmarkfield.core.parser.AnsiUtils
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.data.SettingsRepository
import com.rockybukake.proxmarkfield.ui.components.copyToClipboard
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    connectionManager: ConnectionManager,
    pm3Runner: Pm3Runner,
    settingsRepository: SettingsRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val connState by connectionManager.state.collectAsState()
    val busy by pm3Runner.isBusy.collectAsState()
    val settings by settingsRepository.settings.collectAsState()

    val lines = remember {
        mutableStateListOf(
            "Proxmark Field Terminal ready.",
            "Type any proxmark3 client command (e.g. hw status, hf search, help).",
        )
    }
    var commandInput by remember { mutableStateOf("") }
    var historyCursor by remember { mutableIntStateOf(-1) }

    val quickCommands = remember {
        listOf("hw status", "hw tune", "hf search", "lf search", "hf mf autopwn", "lf t55xx detect")
    }

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
        }
    }

    fun submitCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        if (!connState.isConnected) {
            lines += "! Not connected — open Quick Connect first."
            connectionManager.setQuickConnectOpen(true)
            return
        }
        commandInput = ""
        historyCursor = -1
        settingsRepository.pushTerminalHistory(cmd)
        lines += "pm3 --> $cmd"
        scope.launch {
            val res = pm3Runner.runStream(cmd) { chunk ->
                val clean = AnsiUtils.stripAnsi(chunk).replace("\r\n", "\n")
                clean.split('\n').forEach { line ->
                    if (line.isNotEmpty()) lines += line
                }
            }
            if (res.status != 0) {
                lines += "[exit ${res.status}]"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text("Terminal", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (connState.isConnected) connState.portLabel else "Disconnected",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { copyToClipboard(context, "Terminal", lines.joinToString("\n")) }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy all")
                    }
                    IconButton(onClick = { lines.clear() }) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(lines) { line ->
                        val color = when {
                            line.startsWith("pm3 -->") -> MaterialTheme.colorScheme.primary
                            line.startsWith("!") || line.startsWith("[exit") -> MaterialTheme.colorScheme.error
                            line.startsWith("[+]") -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            ),
                            color = color,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                quickCommands.forEach { qc ->
                    AssistChip(
                        onClick = { submitCommand(qc) },
                        label = { Text(qc, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = {
                        val hist = settings.terminalHistory
                        if (hist.isNotEmpty()) {
                            val nextIdx = if (historyCursor == -1) hist.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                            historyCursor = nextIdx
                            commandInput = hist[nextIdx]
                        }
                    },
                    modifier = Modifier.size(36.dp),
                ) { Icon(Icons.Rounded.ArrowUpward, contentDescription = "History up", modifier = Modifier.size(18.dp)) }

                IconButton(
                    onClick = {
                        val hist = settings.terminalHistory
                        if (historyCursor >= 0) {
                            if (historyCursor >= hist.lastIndex) {
                                historyCursor = -1
                                commandInput = ""
                            } else {
                                historyCursor++
                                commandInput = hist[historyCursor]
                            }
                        }
                    },
                    modifier = Modifier.size(36.dp),
                ) { Icon(Icons.Rounded.ArrowDownward, contentDescription = "History down", modifier = Modifier.size(18.dp)) }

                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    placeholder = { Text("Enter pm3 command…") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCommand(commandInput) }),
                    modifier = Modifier.weight(1f),
                )

                if (busy) {
                    FilledTonalIconButton(onClick = { pm3Runner.stopActive() }) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop command", tint = MaterialTheme.colorScheme.error)
                    }
                } else {
                    FilledTonalIconButton(onClick = { submitCommand(commandInput) }) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send")
                    }
                }
            }
        }
    }
}
