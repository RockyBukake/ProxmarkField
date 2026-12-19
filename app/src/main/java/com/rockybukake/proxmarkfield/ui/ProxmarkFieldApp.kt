package com.rockybukake.proxmarkfield.ui

import android.widget.Toast
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Contactless
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.rockybukake.proxmarkfield.AppContainer
import com.rockybukake.proxmarkfield.core.transport.ConnectionStatus
import com.rockybukake.proxmarkfield.ui.cards.CardsScreen
import com.rockybukake.proxmarkfield.ui.components.ActiveRfBanner
import com.rockybukake.proxmarkfield.ui.components.ActiveRfSheet
import com.rockybukake.proxmarkfield.ui.connect.QuickConnectSheet
import com.rockybukake.proxmarkfield.ui.device.DeviceScreen
import com.rockybukake.proxmarkfield.ui.files.FilesScreen
import com.rockybukake.proxmarkfield.ui.scan.ScanScreen
import com.rockybukake.proxmarkfield.ui.terminal.TerminalScreen
import com.rockybukake.proxmarkfield.ui.theme.ProxmarkFieldTheme
import com.rockybukake.proxmarkfield.ui.tools.ToolsScreen

private enum class TopTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    SCAN("scan", "Scan", Icons.Rounded.Contactless),
    CARDS("cards", "Cards", Icons.Rounded.CreditCard),
    TOOLS("tools", "Tools", Icons.Rounded.Build),
    DEVICE("device", "Device", Icons.Rounded.Memory),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProxmarkFieldApp(
    container: AppContainer,
    onKeepScreenOnChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: TopTab.SCAN.route

    val settings by container.settingsRepository.settings.collectAsState()
    val connState by container.connectionManager.state.collectAsState()
    val battery by container.connectionManager.battery.collectAsState()
    val quickConnectOpen by container.connectionManager.quickConnectOpen.collectAsState()
    val rfState by container.rfSessionManager.state.collectAsState()
    val rfSheetOpen by container.rfSessionManager.sheetOpen.collectAsState()
    val keepScreenOn by container.rfSessionManager.keepScreenOn.collectAsState()

    LaunchedEffect(keepScreenOn) {
        onKeepScreenOnChanged(keepScreenOn)
    }

    val isFullScreen = currentRoute == "terminal" || currentRoute == "files"

    ProxmarkFieldTheme(
        themeMode = settings.themeMode,
        dynamicColor = settings.dynamicColor,
    ) {
        Scaffold(
            topBar = {
                if (!isFullScreen) {
                    Column {
                        TopAppBar(
                            title = {
                                ConnectionPill(
                                    connected = connState.isConnected,
                                    connecting = connState.status == ConnectionStatus.CONNECTING,
                                    label = when {
                                        connState.isConnected -> connState.portLabel.ifBlank { connState.transport?.name ?: "Connected" }
                                        connState.status == ConnectionStatus.CONNECTING -> "Connecting…"
                                        else -> "Tap to connect"
                                    },
                                    batteryPercent = battery?.percent,
                                    onClick = { container.connectionManager.setQuickConnectOpen(true) },
                                )
                            },
                            actions = {
                                FilledTonalIconButton(
                                    onClick = { navController.navigate("terminal") },
                                    modifier = Modifier.padding(end = 8.dp),
                                ) {
                                    Icon(Icons.Rounded.Terminal, contentDescription = "Open Terminal")
                                }
                            },
                        )
                        ActiveRfBanner(
                            rfState = rfState,
                            onOpenSheet = { container.rfSessionManager.setSheetOpen(true) },
                            onStop = { container.rfSessionManager.stopSession() },
                        )
                    }
                }
            },
            bottomBar = {
                if (!isFullScreen) {
                    NavigationBar {
                        TopTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    if (currentRoute != tab.route) {
                                        navController.navigate(tab.route) {
                                            popUpTo(TopTab.SCAN.route) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                NavHost(
                    navController = navController,
                    startDestination = TopTab.SCAN.route,
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None },
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = { ExitTransition.None },
                ) {
                    composable(TopTab.SCAN.route) {
                        ScanScreen(
                            connectionManager = container.connectionManager,
                            pm3Runner = container.pm3Runner,
                            cardRepository = container.cardRepository,
                            rfSessionManager = container.rfSessionManager,
                            resourcesManager = container.resourcesManager,
                            settingsRepository = container.settingsRepository,
                            onSeeAllCards = {
                                navController.navigate(TopTab.CARDS.route) {
                                    popUpTo(TopTab.SCAN.route) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                        )
                    }
                    composable(TopTab.CARDS.route) {
                        CardsScreen(
                            connectionManager = container.connectionManager,
                            pm3Runner = container.pm3Runner,
                            cardRepository = container.cardRepository,
                            rfSessionManager = container.rfSessionManager,
                            resourcesManager = container.resourcesManager,
                            settingsRepository = container.settingsRepository,
                            onOpenFiles = { navController.navigate("files") },
                            onGoToScan = {
                                navController.navigate(TopTab.SCAN.route) {
                                    popUpTo(TopTab.SCAN.route) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                        )
                    }
                    composable(TopTab.TOOLS.route) {
                        ToolsScreen(
                            connectionManager = container.connectionManager,
                            pm3Runner = container.pm3Runner,
                            cardRepository = container.cardRepository,
                            rfSessionManager = container.rfSessionManager,
                        )
                    }
                    composable(TopTab.DEVICE.route) {
                        DeviceScreen(
                            connectionManager = container.connectionManager,
                            pm3Runner = container.pm3Runner,
                            resourcesManager = container.resourcesManager,
                            settingsRepository = container.settingsRepository,
                        )
                    }
                    composable("terminal") {
                        TerminalScreen(
                            connectionManager = container.connectionManager,
                            pm3Runner = container.pm3Runner,
                            settingsRepository = container.settingsRepository,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable("files") {
                        FilesScreen(
                            cardRepository = container.cardRepository,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }

        QuickConnectSheet(
            open = quickConnectOpen,
            connectionManager = container.connectionManager,
            settingsRepository = container.settingsRepository,
            onDismiss = { container.connectionManager.setQuickConnectOpen(false) },
        )

        ActiveRfSheet(
            open = rfSheetOpen,
            rfState = rfState,
            onStop = { container.rfSessionManager.stopSession() },
            onSaveTrace = { name ->
                container.rfSessionManager.saveTrace(
                    name = name,
                    onSaved = { file -> Toast.makeText(context, "Saved $file", Toast.LENGTH_SHORT).show() },
                    onError = { err -> Toast.makeText(context, err, Toast.LENGTH_SHORT).show() },
                )
            },
            onDismiss = { container.rfSessionManager.dismiss() },
        )
    }
}

@Composable
private fun ConnectionPill(
    connected: Boolean,
    connecting: Boolean,
    label: String,
    batteryPercent: Int?,
    onClick: () -> Unit,
) {
    Surface(
        color = if (connected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            connected -> MaterialTheme.colorScheme.primary
                            connecting -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.outline
                        },
                    ),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (connected && batteryPercent != null) {
                Text(
                    "$batteryPercent%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Icon(Icons.Rounded.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
        }
    }
}
