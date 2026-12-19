package com.rockybukake.proxmarkfield.core.parser

object SearchParser {
    private val bracketRegex = Regex("\\[[^\\]]*\\]")
    private val parenRegex = Regex("\\([^)]*\\)")
    private val multiSpaceRegex = Regex("\\s+")
    private val sizeRegex1 = Regex("\\b(1K|2K|4K|8K|16K|32K|Mini)\\b", RegexOption.IGNORE_CASE)
    private val sizeRegex2 = Regex("\\b(\\d+\\s*bytes?)\\b", RegexOption.IGNORE_CASE)
    private val sizeRegex3 = Regex("\\b(\\d+K\\s*bits?)\\b", RegexOption.IGNORE_CASE)
    private val kvRegex = Regex("^([A-Za-z][A-Za-z0-9 /_.-]{1,36}?)\\s*(?:\\.{2,}|:)\\s*(.+)$")
    private val possibleTypesRegex = Regex("^Possible types\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val possibleTypeItemRegex = Regex("^(?:MIFARE|NTAG|DESFire|Calypso|ISO|JCOP|Plus|Ultralight)", RegexOption.IGNORE_CASE)
    private val noHfTagRegex = Regex(
        "no\\s+known(?:/supported)?\\s+(?:13\\.56\\s*mhz|iso\\s*14443[^\\n]*|hf)?\\s*tags?\\s+found|no\\s+tag\\s+found|can'?t\\s+select\\s+card",
        RegexOption.IGNORE_CASE,
    )
    private val mfcSakRegex = Regex("^(?:08|18|09|19|88|28)$", RegexOption.IGNORE_CASE)

    private val chipLineRegex = Regex("^Chipset(?:\\s+detection)?\\s*(?:\\.{2,}|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val emRegex1 = Regex("^EM\\s*410x\\s+ID\\s+([0-9A-Fa-f]{6,16})", RegexOption.IGNORE_CASE)
    private val emRegex2 = Regex("^(?:EM\\s+TAG\\s+ID|Unique\\s+TAG\\s+ID)\\s*(?:\\.{2,}|:)\\s*([0-9A-Fa-f]{6,16})", RegexOption.IGNORE_CASE)
    private val hidLineRegex = Regex("HID\\s+Prox|HID\\s+H\\d+|\\[H\\d+\\s*\\]", RegexOption.IGNORE_CASE)
    private val hidTagRegex = Regex("HID\\s+Prox\\s+TAG\\s+ID\\s*:\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE)
    private val hidFmtBracketRegex = Regex("\\[(H\\d+)\\s*\\]", RegexOption.IGNORE_CASE)
    private val hidFmtWordRegex = Regex("\\b(H\\d{4,6})\\b", RegexOption.IGNORE_CASE)
    private val hidFmtLenRegex = Regex("Format\\s+Len\\s*:\\s*([^\\s-]+)", RegexOption.IGNORE_CASE)
    private val fcInlineRegex = Regex("\\bFC\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val cnInlineRegex = Regex("\\b(?:CN|Card)\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val rawInlineRegex = Regex("\\bRaw\\s*:\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE)
    private val lenInlineRegex = Regex("\\bLen\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val wiegandInlineRegex = Regex("\\bWiegand\\s*:\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE)
    private val indalaUidRegex = Regex("Indala\\s+(?:UID|TAG\\s+ID|ID)\\s*:\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE)
    private val indalaLenRegex = Regex("\\(len\\s+(\\d+)\\)", RegexOption.IGNORE_CASE)
    private val vikingIdRegex = Regex("Viking\\s+(?:TAG\\s+)?ID\\s*:\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE)
    private val rawLineRegex = Regex("^Raw\\s*(?:\\.{2,}|:)\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE)
    private val fcLineRegex = Regex("^FC\\s*(?:\\.{2,}|:)\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val cnLineRegex = Regex("^(?:CN|Card)\\s*(?:\\.{2,}|:)\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val t55InlineRegex = Regex("\\bT55(?:x7|77|55|xx)\\b", RegexOption.IGNORE_CASE)
    private val noLfTagRegex = Regex(
        "no\\s+known(?:/supported)?\\s+(?:125(?:/134)?\\s*khz|lf)?\\s*tags?\\s+found|no\\s+tag\\s+found",
        RegexOption.IGNORE_CASE,
    )

    private fun normalizeHexUid(value: String): String {
        val noBrackets = bracketRegex.replace(value, "")
        val noParens = parenRegex.replace(noBrackets, "").trim().uppercase()
        return multiSpaceRegex.replace(noParens, " ").trim()
    }

    private fun extractSizeLabel(text: String): String? {
        val match = sizeRegex1.find(text) ?: sizeRegex2.find(text) ?: sizeRegex3.find(text) ?: return null
        val value = match.groupValues[1]
        return if (value.equals("mini", ignoreCase = true)) "Mini" else multiSpaceRegex.replace(value, " ")
    }

    private fun detectHfProtocol(
        text: String,
        chipType: String?,
        sak: String?,
    ): Pair<CardProtocol, String> {
        val haystack = "${chipType.orEmpty()}\n$text"
        return when {
            Regex("\\bcalypso\\b|navigo|innovatron", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ->
                CardProtocol.CALYPSO to "Calypso"
            haystack.contains("desfire", ignoreCase = true) ->
                CardProtocol.DESFIRE to (chipType ?: "MIFARE DESFire")
            Regex("ultralight|\\bntag\\b|\\bmfu\\b", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ->
                CardProtocol.MFU to (chipType ?: "MIFARE Ultralight / NTAG")
            Regex("mifare\\s*(?:classic|mini)|mf1s", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ->
                CardProtocol.MFC to (chipType ?: "MIFARE Classic")
            Regex("iclass|picopass", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ->
                CardProtocol.ICLASS to "iCLASS"
            Regex("iso\\s*15693|icode", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ->
                CardProtocol.ISO15693 to "ISO 15693"
            Regex("iso\\s*14443-?b|\\b14b\\b|\\bpupi\\b", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ->
                CardProtocol.ISO14443B to "ISO 14443-B"
            Regex("iso\\s*14443-?a|\\b14a\\b", RegexOption.IGNORE_CASE).containsMatchIn(haystack) || sak != null -> {
                if (sak != null && mfcSakRegex.matches(sak)) {
                    CardProtocol.MFC to (chipType ?: "MIFARE Classic")
                } else {
                    CardProtocol.ISO14443A to (chipType ?: "ISO 14443-A")
                }
            }
            else -> CardProtocol.UNKNOWN to (chipType ?: "Unknown HF")
        }
    }

    fun parseHfSearch(raw: String, command: String = "hf search"): ParsedResult<CardSummary> {
        val lines = AnsiUtils.cleanLines(raw)
        val joined = lines.joinToString("\n")
        val warnings = mutableListOf<String>()

        var uid = ""
        var atqa: String? = null
        var sak: String? = null
        var manufacturer: String? = null
        var chipType: String? = null
        var prng: PrngStrength? = null
        var magicType: String? = null
        var ndefSummary: String? = null
        var inPossibleTypes = false

        for (line in lines) {
            if (line.startsWith("Possible types", ignoreCase = true) && line.contains(':')) {
                inPossibleTypes = true
                val inline = possibleTypesRegex.replace(line, "").trim()
                if (inline.isNotEmpty() && chipType == null) chipType = inline
                continue
            }

            val kv = kvRegex.matchEntire(line)
            if (kv != null) {
                inPossibleTypes = false
                val key = kv.groupValues[1].trim().lowercase()
                val value = kv.groupValues[2].trim()

                when {
                    (key == "uid" || key == "csn" || key == "pupi" || key == "uid / pupi") && uid.isEmpty() ->
                        uid = normalizeHexUid(value)
                    key == "atqa" && atqa == null -> atqa = normalizeHexUid(value)
                    key == "sak" && sak == null -> sak = normalizeHexUid(value)
                    (key == "manufacturer" || key == "vendor") && manufacturer == null -> manufacturer = value
                    (key == "type" || key == "tag type" || key == "chip") && chipType == null -> chipType = value
                    key.contains("prng") -> {
                        val lower = value.lowercase()
                        prng = when {
                            lower.contains("weak") -> PrngStrength.WEAK
                            lower.contains("hard") -> PrngStrength.HARD
                            lower.contains("static") -> PrngStrength.STATIC
                            else -> prng
                        }
                    }
                    key.contains("magic") -> {
                        if (!value.equals("none", ignoreCase = true) && !value.equals("no", ignoreCase = true)) {
                            magicType = value
                        }
                    }
                    key.contains("ndef") && ndefSummary == null -> ndefSummary = value
                }
                continue
            }

            if (inPossibleTypes) {
                if (possibleTypeItemRegex.containsMatchIn(line)) {
                    if (chipType == null) chipType = line
                    continue
                }
                inPossibleTypes = false
            }

            if (chipType == null && line.contains("calypso", ignoreCase = true)) {
                chipType = line
            }
            if (ndefSummary == null && Regex("ndef\\s+(?:message|data|found)", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                ndefSummary = line
            }
        }

        if (uid.isEmpty() && noHfTagRegex.containsMatchIn(joined)) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.HIGH,
                raw = raw,
                command = command,
                warnings = warnings,
            )
        }

        val (protocol, protocolLabel) = detectHfProtocol(joined, chipType, sak)
        val sizeLabel = extractSizeLabel(chipType ?: joined)

        if (uid.isEmpty() && protocol == CardProtocol.UNKNOWN) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = raw,
                command = command,
                warnings = listOf("Unrecognized or empty hf search output"),
            )
        }

        if (uid.isEmpty()) {
            warnings += "Tag type detected without UID/CSN/PUPI"
        }

        val summary = CardSummary(
            band = Band.HF,
            protocol = protocol,
            protocolLabel = protocolLabel,
            uid = uid,
            atqa = atqa,
            sak = sak,
            manufacturer = manufacturer,
            chipType = chipType,
            sizeLabel = sizeLabel,
            prng = prng,
            magicType = magicType,
            ndefSummary = ndefSummary,
        )

        return ParsedResult(
            ok = true,
            data = summary,
            confidence = if (uid.isNotEmpty() && protocol != CardProtocol.UNKNOWN) ParseConfidence.HIGH else ParseConfidence.MEDIUM,
            raw = raw,
            command = command,
            warnings = warnings,
        )
    }

    fun parseLfSearch(raw: String, command: String = "lf search"): ParsedResult<CardSummary> {
        val lines = AnsiUtils.cleanLines(raw)
        val joined = lines.joinToString("\n")
        val warnings = mutableListOf<String>()

        var protocol = CardProtocol.UNKNOWN
        var protocolLabel = ""
        var uid = ""
        var fc: String? = null
        var cn: String? = null
        var wiegandFormat: String? = null
        var rawHex: String? = null
        var chipType: String? = null

        for (line in lines) {
            val chipMatch = chipLineRegex.matchEntire(line)
            if (chipMatch != null) {
                chipType = chipMatch.groupValues[1].trim()
                continue
            }

            val emMatch = emRegex1.find(line) ?: emRegex2.find(line)
            if (emMatch != null) {
                protocol = CardProtocol.EM410X
                protocolLabel = "EM410x"
                uid = emMatch.groupValues[1].uppercase()
                continue
            }

            if (hidLineRegex.containsMatchIn(line)) {
                protocol = CardProtocol.HID
                protocolLabel = "HID Prox"
                hidTagRegex.find(line)?.let { uid = it.groupValues[1].uppercase() }
                hidFmtBracketRegex.find(line)?.let { wiegandFormat = it.groupValues[1].uppercase() }
                    ?: (hidFmtWordRegex.find(line) ?: hidFmtLenRegex.find(line))?.let {
                        wiegandFormat = it.groupValues[1]
                    }
                fcInlineRegex.find(line)?.let { fc = it.groupValues[1] }
                cnInlineRegex.find(line)?.let { cn = it.groupValues[1] }
                rawInlineRegex.find(line)?.let { rawHex = it.groupValues[1].uppercase() }
                continue
            }

            if (Regex("\\bAWID\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                protocol = CardProtocol.AWID
                protocolLabel = "AWID"
                fcInlineRegex.find(line)?.let { fc = it.groupValues[1] }
                cnInlineRegex.find(line)?.let { cn = it.groupValues[1] }
                lenInlineRegex.find(line)?.let { wiegandFormat = "${it.groupValues[1]}-bit" }
                rawInlineRegex.find(line)?.let { rawHex = it.groupValues[1].uppercase() }
                if (uid.isEmpty()) wiegandInlineRegex.find(line)?.let { uid = it.groupValues[1].uppercase() }
                continue
            }

            if (Regex("\\bIndala\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                protocol = CardProtocol.INDALA
                protocolLabel = "Indala"
                indalaUidRegex.find(line)?.let { uid = it.groupValues[1].uppercase() }
                rawInlineRegex.find(line)?.let { rawHex = it.groupValues[1].uppercase() }
                indalaLenRegex.find(line)?.let { wiegandFormat = "${it.groupValues[1]}-bit" }
                continue
            }

            if (Regex("\\bViking\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                protocol = CardProtocol.VIKING
                protocolLabel = "Viking"
                vikingIdRegex.find(line)?.let { uid = it.groupValues[1].uppercase() }
                continue
            }

            val rawLine = rawLineRegex.find(line)
            if (rawLine != null && rawHex == null) {
                rawHex = rawLine.groupValues[1].uppercase()
                continue
            }
            val fcLine = fcLineRegex.find(line)
            if (fcLine != null && fc == null) {
                fc = fcLine.groupValues[1]
                continue
            }
            val cnLine = cnLineRegex.find(line)
            if (cnLine != null && cn == null) {
                cn = cnLine.groupValues[1]
                continue
            }
        }

        if (uid.isEmpty()) {
            when {
                rawHex != null -> uid = rawHex
                fc != null && cn != null -> uid = "$fc:$cn"
            }
        }

        if (protocol == CardProtocol.UNKNOWN && (chipType != null || t55InlineRegex.containsMatchIn(joined))) {
            protocol = CardProtocol.T5577
            protocolLabel = "T5577"
            if (chipType == null) chipType = "T55xx"
        }

        if (protocol == CardProtocol.UNKNOWN && noLfTagRegex.containsMatchIn(joined)) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.HIGH,
                raw = raw,
                command = command,
                warnings = warnings,
            )
        }

        if (protocol == CardProtocol.UNKNOWN) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = raw,
                command = command,
                warnings = listOf("Unrecognized or empty lf search output"),
            )
        }

        val summary = CardSummary(
            band = Band.LF,
            protocol = protocol,
            protocolLabel = protocolLabel,
            uid = uid,
            fc = fc,
            cn = cn,
            wiegandFormat = wiegandFormat,
            rawHex = rawHex,
            chipType = chipType,
        )

        return ParsedResult(
            ok = true,
            data = summary,
            confidence = if (uid.isNotEmpty() || protocol == CardProtocol.T5577) ParseConfidence.HIGH else ParseConfidence.MEDIUM,
            raw = raw,
            command = command,
            warnings = warnings,
        )
    }
}
