package com.rockybukake.proxmarkfield.data

import android.content.Context
import com.rockybukake.proxmarkfield.core.transport.BleTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT,
    DAYLIGHT,
}

enum class TransportKind {
    BLE,
    USB,
    SPP,
    TCP,
}

@Serializable
data class LastDevice(
    val transport: TransportKind,
    val id: String,
    val name: String,
    val host: String? = null,
    val port: Int? = null,
)

@Serializable
data class SavedTcpEndpoint(
    val host: String,
    val port: Int = 18888,
    val label: String? = null,
)

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val preferredTransport: TransportKind = TransportKind.BLE,
    val autoReconnect: Boolean = true,
    val lastDevice: LastDevice? = null,
    val savedTcpEndpoints: List<SavedTcpEndpoint> = emptyList(),
    val tcpHost: String = "Proxmark5.local",
    val tcpPort: Int = 18888,
    val bleServiceUuid: String = BleTransport.PM5_SERVICE,
    val bleRxUuid: String = BleTransport.PM5_CHAR,
    val bleTxUuid: String = BleTransport.PM5_CHAR,
    val terminalHistory: List<String> = emptyList(),
    val activeEngagement: String = "",
)

class SettingsRepository(context: Context) {
    companion object {
        private const val PREFS_NAME = "pm3_field_prefs"
        private const val KEY_SETTINGS = "settings_json"
        private const val MAX_HISTORY = 200
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        return runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(AppSettings.serializer(), next)).apply()
    }

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }
    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }
    fun setPreferredTransport(transport: TransportKind) = update { it.copy(preferredTransport = transport) }
    fun setAutoReconnect(enabled: Boolean) = update { it.copy(autoReconnect = enabled) }
    fun setLastDevice(device: LastDevice?) = update { it.copy(lastDevice = device) }
    fun setActiveEngagement(name: String) = update { it.copy(activeEngagement = name.trim()) }

    fun setBleUuids(service: String, rx: String, tx: String) = update {
        it.copy(
            bleServiceUuid = service.trim().ifEmpty { BleTransport.PM5_SERVICE },
            bleRxUuid = rx.trim().ifEmpty { BleTransport.PM5_CHAR },
            bleTxUuid = tx.trim().ifEmpty { BleTransport.PM5_CHAR },
        )
    }

    fun resetBleUuids() = setBleUuids(BleTransport.PM5_SERVICE, BleTransport.PM5_CHAR, BleTransport.PM5_CHAR)

    fun saveTcpEndpoint(host: String, port: Int, label: String? = null) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return
        update { cur ->
            val filtered = cur.savedTcpEndpoints.filterNot {
                it.host.equals(cleanHost, ignoreCase = true) && it.port == port
            }
            val nextList = (listOf(SavedTcpEndpoint(cleanHost, port, label?.trim())) + filtered).take(8)
            cur.copy(tcpHost = cleanHost, tcpPort = port, savedTcpEndpoints = nextList)
        }
    }

    fun removeTcpEndpoint(host: String, port: Int) = update { cur ->
        cur.copy(
            savedTcpEndpoints = cur.savedTcpEndpoints.filterNot {
                it.host.equals(host, ignoreCase = true) && it.port == port
            },
        )
    }

    fun pushTerminalHistory(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        update { cur ->
            val next = (cur.terminalHistory.filterNot { it == trimmed } + trimmed).takeLast(MAX_HISTORY)
            cur.copy(terminalHistory = next)
        }
    }

    fun clearTerminalHistory() = update { it.copy(terminalHistory = emptyList()) }

    fun reset() {
        _settings.value = AppSettings()
        prefs.edit().remove(KEY_SETTINGS).apply()
    }
}
