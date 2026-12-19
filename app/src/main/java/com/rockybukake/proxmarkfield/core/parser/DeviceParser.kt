package com.rockybukake.proxmarkfield.core.parser

import kotlin.math.roundToInt

object DeviceParser {
    private val headingRegex = Regex("^\\[([^\\]]+)\\]$")
    private val labelledRegex = Regex("^([A-Za-z][A-Za-z0-9 /_().-]{1,40}?)\\s*(?:\\.{2,}|:)\\s*(.+)$")
    private val modelCodeRegex = Regex("^(?:PM3\\s+)?(?:RDV4|GENERIC|ULTIMATE|ICOPYX|PM5(?:_BWM)?|PROXSPACE)[A-Z0-9_ -]*$", RegexOption.IGNORE_CASE)
    private val clientVersionRegex = Regex("(?:Iceman/[A-Z]+/)?v\\d+\\.\\d+[^\\s]*", RegexOption.IGNORE_CASE)
    private val targetRegex = Regex("\\b(PM3\\s?(?:RDV4|GENERIC|ULTIMATE|ICOPYX|PM5(?:_BWM)?|PROXSPACE)[A-Z0-9_ -]*)", RegexOption.IGNORE_CASE)
    private val hardwareRegex = Regex("^(?:Proxmark3|PM3)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val pm3ModelRegex = Regex("\\bPM3\\s+(RDV4|GENERIC|ULTIMATE|ICOPYX|PM5(?:_BWM)?)\\b", RegexOption.IGNORE_CASE)
    private val osVersionFallbackRegex = Regex("(?:OS\\.{3,}|firmware)\\s*[:.]*\\s*(v?\\d+\\.\\d+[^\\s]*)", RegexOption.IGNORE_CASE)

    private val thermalRegex = Regex("thermal\\s*(?:limit|throttl|reg)|\\bTREG\\b", RegexOption.IGNORE_CASE)
    private val chargeLineRegex = Regex("^Charge\\s*(?:\\.{2,}|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val capLineRegex = Regex("^Capacity\\s*(?:\\.{2,}|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val batteryLineRegex = Regex("^Battery\\s*(?:\\.{2,}|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val pctRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*%")
    private val mvRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*mV\\b", RegexOption.IGNORE_CASE)
    private val vRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*V\\b", RegexOption.IGNORE_CASE)
    private val tempRegex = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(?:°\\s*)?C\\b", RegexOption.IGNORE_CASE)
    private val curRegex = Regex("(-?\\d+(?:\\.\\d+)?)\\s*mA\\b", RegexOption.IGNORE_CASE)
    private val mahRegex = Regex("(\\d+)\\s*/\\s*(\\d+)\\s*mAh", RegexOption.IGNORE_CASE)
    private val healthRegex = Regex("health\\s+(\\d+)\\s*%", RegexOption.IGNORE_CASE)

    private fun classifyField(label: String): String? {
        val normalized = label.lowercase()
        return when {
            normalized == "device" || normalized.contains("hardware") -> "hardware"
            normalized.contains("firmware") || normalized == "os" -> "firmware"
            normalized.contains("bootrom") || normalized.contains("boot") -> "bootrom"
            normalized.contains("target") -> "target"
            normalized.contains("mcu") || normalized.contains("microcontroller") -> "mcu"
            normalized.contains("protocol") -> "protocol"
            normalized.contains("fpga") -> "fpga"
            normalized.contains("bluetooth") || normalized.contains("ble") -> "bluetooth"
            normalized.contains("client") -> "client"
            else -> null
        }
    }

    fun parseDeviceInfo(versionOutput: String, statusOutput: String): DeviceInfo {
        val combinedRaw = listOf(versionOutput, statusOutput).filter { it.isNotEmpty() }.joinToString("\n\n")
        val cleanRaw = AnsiUtils.stripAnsi(combinedRaw).replace("\r\n", "\n")

        var firmware = ""
        var bootrom = ""
        var target = ""
        var hardware = ""
        var mcu = ""
        var protocol = ""
        var fpga = ""
        var bluetooth = ""
        var client = ""
        var section = ""

        for (rawLine in cleanRaw.split('\n')) {
            val line = AnsiUtils.cleanLine(rawLine)
            if (line.isEmpty()) continue

            val heading = headingRegex.matchEntire(line)
            if (heading != null) {
                section = heading.groupValues[1].trim().lowercase()
                continue
            }

            val labelled = labelledRegex.matchEntire(line)
            if (labelled != null) {
                val key = classifyField(labelled.groupValues[1].trim())
                val value = labelled.groupValues[2].trim().takeUnless { it.all { ch -> ch == '.' } }.orEmpty()
                if (key == "firmware" && section == "model" && modelCodeRegex.matches(value)) {
                    if (hardware.isEmpty()) hardware = value
                    continue
                }
                if (value.isNotEmpty()) {
                    when (key) {
                        "firmware" -> if (firmware.isEmpty()) firmware = value
                        "bootrom" -> if (bootrom.isEmpty()) bootrom = value
                        "target" -> if (target.isEmpty()) target = value
                        "hardware" -> if (hardware.isEmpty()) hardware = value
                        "mcu" -> if (mcu.isEmpty()) mcu = value
                        "protocol" -> if (protocol.isEmpty()) protocol = value
                        "fpga" -> if (fpga.isEmpty()) fpga = value
                        "bluetooth" -> if (bluetooth.isEmpty()) bluetooth = value
                        "client" -> if (client.isEmpty()) client = value
                    }
                }
                continue
            }

            if (section == "client" && client.isEmpty()) {
                clientVersionRegex.find(line)?.let { client = it.value }
            }
            if (target.isEmpty()) {
                targetRegex.find(line)?.let { target = it.groupValues[1].trim() }
            }
            if (hardware.isEmpty() && !line.contains("command", ignoreCase = true)) {
                hardwareRegex.matchEntire(line)?.let { hardware = "Proxmark3 ${it.groupValues[1].trim()}" }
            }
        }

        val pm3Model = pm3ModelRegex.find(cleanRaw)
        if (pm3Model != null) {
            val model = pm3Model.groupValues[1].uppercase()
            if (target.isEmpty()) target = "PM3 $model"
            if (hardware.isEmpty()) hardware = "Proxmark3 $model"
        }

        if (!firmware.any { it.isDigit() }) {
            firmware = osVersionFallbackRegex.find(cleanRaw)?.groupValues?.get(1) ?: ""
        }

        return DeviceInfo(
            firmware = firmware,
            bootrom = bootrom,
            target = target,
            hardware = hardware,
            mcu = mcu,
            protocol = protocol,
            fpga = fpga,
            bluetooth = bluetooth,
            client = client,
            raw = combinedRaw,
        )
    }

    private fun parseChargingState(text: String): ChargingState {
        val lower = text.lowercase()
        return when {
            lower.contains("pre-charge") || lower.contains("precharge") -> ChargingState.PRE_CHARGE
            lower.contains("discharging") -> ChargingState.DISCHARGING
            lower.contains("charge done") || lower.contains("charged") -> ChargingState.CHARGE_DONE
            lower.contains("charging") -> ChargingState.CHARGING
            lower.contains("idle") -> ChargingState.IDLE
            else -> ChargingState.UNKNOWN
        }
    }

    fun parseBatteryInfo(statusOutput: String): BatteryInfo? {
        val lines = AnsiUtils.cleanLines(statusOutput)
        var percent: Int? = null
        var voltageMv: Int? = null
        var currentMa: Int? = null
        var tempC: Double? = null
        var chargingState = ChargingState.UNKNOWN
        var runtimeText = ""
        var remainingMah: Int? = null
        var fullChargeMah: Int? = null
        var healthPercent: Int? = null
        var thermalLimit = false
        var foundTelemetry = false

        for (line in lines) {
            if (thermalRegex.containsMatchIn(line)) {
                thermalLimit = true
            }

            val chargeMatch = chargeLineRegex.matchEntire(line)
            if (chargeMatch != null) {
                foundTelemetry = true
                val rest = chargeMatch.groupValues[1]

                pctRegex.find(rest)?.let { percent = it.groupValues[1].toDouble().roundToInt() }

                val mv = mvRegex.find(rest)
                val v = vRegex.find(rest)
                if (mv != null) {
                    voltageMv = mv.groupValues[1].toDouble().roundToInt()
                } else if (v != null) {
                    voltageMv = (v.groupValues[1].toDouble() * 1000.0).roundToInt()
                }

                tempRegex.find(rest)?.let { tempC = it.groupValues[1].toDoubleOrNull() }
                curRegex.find(rest)?.let { currentMa = it.groupValues[1].toDouble().roundToInt() }

                val state = parseChargingState(rest)
                if (state != ChargingState.UNKNOWN) chargingState = state

                val commaIdx = rest.indexOf(',')
                if (commaIdx != -1) {
                    runtimeText = rest.substring(commaIdx + 1).trim()
                }
                continue
            }

            val capMatch = capLineRegex.matchEntire(line)
            if (capMatch != null) {
                foundTelemetry = true
                val rest = capMatch.groupValues[1]
                mahRegex.find(rest)?.let {
                    remainingMah = it.groupValues[1].toIntOrNull()
                    fullChargeMah = it.groupValues[2].toIntOrNull()
                }
                healthRegex.find(rest)?.let { healthPercent = it.groupValues[1].toIntOrNull() }
                continue
            }

            val batMatch = batteryLineRegex.matchEntire(line)
            if (batMatch != null) {
                val rest = batMatch.groupValues[1]
                val pct = pctRegex.find(rest)
                val mv = mvRegex.find(rest)
                val v = vRegex.find(rest)
                if (pct != null || mv != null || v != null) {
                    foundTelemetry = true
                    if (pct != null && percent == null) percent = pct.groupValues[1].toDouble().roundToInt()
                    if (mv != null && voltageMv == null) voltageMv = mv.groupValues[1].toDouble().roundToInt()
                    else if (v != null && voltageMv == null) voltageMv = (v.groupValues[1].toDouble() * 1000.0).roundToInt()
                    val state = parseChargingState(rest)
                    if (state != ChargingState.UNKNOWN && chargingState == ChargingState.UNKNOWN) {
                        chargingState = state
                    }
                }
            }
        }

        if (!foundTelemetry) return null

        return BatteryInfo(
            percent = percent,
            voltageMv = voltageMv,
            currentMa = currentMa,
            tempC = tempC,
            chargingState = chargingState,
            runtimeText = runtimeText,
            remainingMah = remainingMah,
            fullChargeMah = fullChargeMah,
            healthPercent = healthPercent,
            thermalLimit = thermalLimit,
        )
    }
}
