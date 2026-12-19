package com.rockybukake.proxmarkfield.core.parser

object BwmParser {
    private val kvRegex = Regex("^([A-Za-z][A-Za-z0-9 /_.-]{1,36}?)\\s*(?:\\.{2,}|:)\\s*(.+)$")
    private val boolTrueRegex = Regex("^(?:on|yes|true|enabled|active|1)\\b", RegexOption.IGNORE_CASE)
    private val boolFalseRegex = Regex("^(?:off|no|false|disabled|inactive|0)\\b", RegexOption.IGNORE_CASE)
    private val ipRegex = Regex("\\b(\\d{1,3}(?:\\.\\d{1,3}){3})\\b")

    private fun parseBoolToken(value: String): Boolean? {
        val trimmed = value.trim()
        return when {
            boolTrueRegex.containsMatchIn(trimmed) -> true
            boolFalseRegex.containsMatchIn(trimmed) -> false
            else -> null
        }
    }

    private fun parseDurationSeconds(value: String): Int? {
        val trimmed = value.trim().lowercase()
        if (Regex("^(?:off|disabled|never|none)\\b").containsMatchIn(trimmed)) return 0
        Regex("(\\d+)\\s*(?:m|min|mins|minutes?)\\b").find(trimmed)?.let {
            return it.groupValues[1].toInt() * 60
        }
        Regex("(\\d+)\\s*(?:s|sec|secs|seconds?)?\\b").find(trimmed)?.let {
            return it.groupValues[1].toInt()
        }
        return null
    }

    private fun kvPairs(text: String?): List<Pair<String, String>> =
        AnsiUtils.cleanLines(text).mapNotNull { line ->
            kvRegex.matchEntire(line)?.let { it.groupValues[1].trim().lowercase() to it.groupValues[2].trim() }
        }

    fun isUnsupportedOutput(outputs: List<String>): Boolean =
        Regex("unknown\\s+command|unrecognized\\s+command|not\\s+(?:a\\s+)?pm5|bwm\\s+not\\s+supported", RegexOption.IGNORE_CASE)
            .containsMatchIn(outputs.joinToString("\n"))

    fun parseBwmOutputs(
        info: String? = null,
        wifi: String? = null,
        ble: String? = null,
        idle: String? = null,
    ): ParsedResult<BwmInfo> {
        val raw = listOfNotNull(info, wifi, ble, idle).filter { it.isNotBlank() }.joinToString("\n\n")
        var chip: String? = null
        var uptime: String? = null
        var heapFree: String? = null
        var wifiState: String? = null
        var wifiIp: String? = null
        var bleEnabled: Boolean? = null
        var bleName: String? = null
        var blePairing: String? = null
        var bleTxPower: String? = null
        var idleTimeoutSec: Int? = null
        var unplugOff: Boolean? = null
        var powerSave: Boolean? = null
        var parsedFields = 0

        for ((k, v) in kvPairs(info)) {
            when {
                k.contains("chip") || k == "mcu" || k == "target" -> { chip = v; parsedFields++ }
                k.contains("uptime") -> { uptime = v; parsedFields++ }
                k.contains("heap") -> { heapFree = v; parsedFields++ }
            }
        }

        for ((k, v) in kvPairs(wifi)) {
            when {
                k == "state" || k == "status" || k == "wifi" || k == "mode" -> { wifiState = v; parsedFields++ }
                k == "ip" || k == "ipv4" || k.contains("address") -> { wifiIp = v; parsedFields++ }
            }
        }
        if (wifiIp == null && wifi != null) {
            ipRegex.find(AnsiUtils.stripAnsi(wifi))?.let { wifiIp = it.groupValues[1]; parsedFields++ }
        }

        for ((k, v) in kvPairs(ble)) {
            when {
                k == "ble" || k == "bluetooth" || k == "state" || k == "status" || k == "enabled" -> {
                    val b = parseBoolToken(v)
                    if (b != null) {
                        bleEnabled = b; parsedFields++
                    } else if (Regex("advertising|connected|ready", RegexOption.IGNORE_CASE).containsMatchIn(v)) {
                        bleEnabled = true; parsedFields++
                    }
                }
                k == "name" || k.contains("device name") || k.contains("adv name") -> { bleName = v; parsedFields++ }
                k.contains("pairing") || k.contains("bond") || k.contains("passkey") -> { blePairing = v; parsedFields++ }
                k.contains("tx") || k.contains("power") -> { bleTxPower = v; parsedFields++ }
            }
        }

        for ((k, v) in kvPairs(idle)) {
            when {
                k.contains("idle") || k.contains("timeout") -> { idleTimeoutSec = parseDurationSeconds(v); parsedFields++ }
                k.contains("unplug") -> { unplugOff = parseBoolToken(v); parsedFields++ }
                k.contains("power save") || k.contains("powersave") || k.contains("sleep") -> { powerSave = parseBoolToken(v); parsedFields++ }
            }
        }

        if (parsedFields == 0) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = raw,
                command = "pm5 bwm",
                warnings = listOf("No BWM status fields recognized"),
            )
        }

        return ParsedResult(
            ok = true,
            data = BwmInfo(
                chip = chip,
                uptime = uptime,
                heapFree = heapFree,
                wifiState = wifiState,
                wifiIp = wifiIp,
                bleEnabled = bleEnabled,
                bleName = bleName,
                blePairing = blePairing,
                bleTxPower = bleTxPower,
                idleTimeoutSec = idleTimeoutSec,
                unplugOff = unplugOff,
                powerSave = powerSave,
            ),
            confidence = ParseConfidence.HIGH,
            raw = raw,
            command = "pm5 bwm",
        )
    }
}
