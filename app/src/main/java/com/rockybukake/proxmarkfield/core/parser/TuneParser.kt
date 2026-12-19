package com.rockybukake.proxmarkfield.core.parser

import kotlin.math.abs
import kotlin.math.roundToInt

object TuneParser {
    private val lfAntRegex1 = Regex("LF\\s+antenna\\s*:\\s*(\\d+(?:\\.\\d+)?)\\s*V\\s*[-@]\\s*(\\d+(?:\\.\\d+)?)\\s*kHz", RegexOption.IGNORE_CASE)
    private val lfAntRegex2 = Regex("(\\d+(?:\\.\\d+)?)\\s*kHz\\s*[.:]+\\s*(\\d+(?:\\.\\d+)?)\\s*V", RegexOption.IGNORE_CASE)
    private val lfOptRegex1 = Regex("LF\\s+(?:optimal|peak)\\s*:\\s*(\\d+(?:\\.\\d+)?)\\s*V\\s*[-@]\\s*(\\d+(?:\\.\\d+)?)\\s*kHz", RegexOption.IGNORE_CASE)
    private val lfOptRegex2 = Regex("(\\d+(?:\\.\\d+)?)\\s*kHz\\s+(?:optimal|peak)\\s*[.:]*\\s*(\\d+(?:\\.\\d+)?)\\s*V", RegexOption.IGNORE_CASE)
    private val hfAntRegex1 = Regex("HF\\s+antenna\\s*:\\s*(\\d+(?:\\.\\d+)?)\\s*V(?:\\s*[-@]\\s*13\\.56\\s*MHz)?", RegexOption.IGNORE_CASE)
    private val hfAntRegex2 = Regex("13\\.56\\s*MHz\\s*[.:]+\\s*(\\d+(?:\\.\\d+)?)\\s*V", RegexOption.IGNORE_CASE)
    private val okWordRegex = Regex("\\bok\\b", RegexOption.IGNORE_CASE)
    private val lfVerdictRegex = Regex("^LF\\s+antenna\\b(?:\\s+is\\b|[\\s.:()]+)", RegexOption.IGNORE_CASE)
    private val hfVerdictRegex = Regex("^HF\\s+antenna\\b(?:\\s+is\\b|[\\s.:()]+)", RegexOption.IGNORE_CASE)

    private fun classifyVerdict(line: String): String {
        val lower = line.lowercase()
        return when {
            lower.contains("not ok") || lower.contains("unusable") || lower.contains("bad") || lower.contains("fault") -> "unusable"
            lower.contains("marginal") || lower.contains("weak") || lower.contains("low") -> "marginal"
            okWordRegex.containsMatchIn(lower) || lower.contains("good") -> "OK"
            else -> ""
        }
    }

    private fun inferVerdict(voltage: Double?): String = when {
        voltage == null -> "unknown"
        voltage >= 10.0 -> "OK"
        voltage >= 3.0 -> "marginal"
        else -> "unusable"
    }

    fun parseHwTune(raw: String, command: String = "hw tune"): ParsedResult<TuneInfo> {
        val lines = AnsiUtils.cleanLines(raw)
        val warnings = mutableListOf<String>()

        var lf125v: Double? = null
        var lf134v: Double? = null
        var lfPeakKhz: Double? = null
        var lfPeakV: Double? = null
        var hf1356v: Double? = null
        var lfVerdict = ""
        var hfVerdict = ""

        for (line in lines) {
            val lf1 = lfAntRegex1.find(line)
            val lf2 = if (lf1 == null) lfAntRegex2.find(line) else null
            if (lf1 != null || lf2 != null) {
                val (v, khz) = if (lf1 != null) {
                    lf1.groupValues[1].toDouble() to lf1.groupValues[2].toDouble()
                } else {
                    lf2!!.groupValues[2].toDouble() to lf2.groupValues[1].toDouble()
                }
                when {
                    abs(khz - 125.0) <= 3.0 -> lf125v = v
                    abs(khz - 134.2) <= 3.0 || abs(khz - 134.8) <= 3.0 || khz.roundToInt() == 134 -> lf134v = v
                }
                continue
            }

            val opt1 = lfOptRegex1.find(line)
            val opt2 = if (opt1 == null) lfOptRegex2.find(line) else null
            if (opt1 != null || opt2 != null) {
                if (opt1 != null) {
                    lfPeakV = opt1.groupValues[1].toDouble()
                    lfPeakKhz = opt1.groupValues[2].toDouble()
                } else {
                    lfPeakKhz = opt2!!.groupValues[1].toDouble()
                    lfPeakV = opt2.groupValues[2].toDouble()
                }
                continue
            }

            val hf = hfAntRegex1.find(line) ?: hfAntRegex2.find(line)
            if (hf != null) {
                hf1356v = hf.groupValues[1].toDouble()
                continue
            }

            if (lfVerdictRegex.containsMatchIn(line)) {
                val verdict = classifyVerdict(line)
                if (verdict.isNotEmpty()) lfVerdict = verdict
                continue
            }
            if (hfVerdictRegex.containsMatchIn(line)) {
                val verdict = classifyVerdict(line)
                if (verdict.isNotEmpty()) hfVerdict = verdict
                continue
            }
        }

        val hasAny = lf125v != null || lf134v != null || lfPeakV != null || hf1356v != null ||
            lfVerdict.isNotEmpty() || hfVerdict.isNotEmpty()
        if (!hasAny) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = raw,
                command = command,
                warnings = listOf("No antenna tuning measurements found"),
            )
        }

        if (lfVerdict.isEmpty()) {
            val refLf = lfPeakV ?: lf125v ?: lf134v
            lfVerdict = inferVerdict(refLf)
            if (refLf != null) warnings += "LF verdict inferred from measured voltage"
        }
        if (hfVerdict.isEmpty()) {
            hfVerdict = inferVerdict(hf1356v)
            if (hf1356v != null) warnings += "HF verdict inferred from measured voltage"
        }

        val info = TuneInfo(
            lf125v = lf125v,
            lf134v = lf134v,
            lfPeakKhz = lfPeakKhz,
            lfPeakV = lfPeakV,
            hf1356v = hf1356v,
            lfVerdict = lfVerdict,
            hfVerdict = hfVerdict,
            lfOk = lfVerdict.equals("OK", ignoreCase = true),
            hfOk = hfVerdict.equals("OK", ignoreCase = true),
        )

        return ParsedResult(
            ok = true,
            data = info,
            confidence = if (lf125v != null && hf1356v != null) ParseConfidence.HIGH else ParseConfidence.MEDIUM,
            raw = raw,
            command = command,
            warnings = warnings,
        )
    }
}
