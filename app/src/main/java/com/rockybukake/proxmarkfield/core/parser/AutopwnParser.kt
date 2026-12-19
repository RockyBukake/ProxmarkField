package com.rockybukake.proxmarkfield.core.parser

object AutopwnParser {
    private val targetUidRegex = Regex("^(?:Target\\s+)?UID\\s*(?:\\.{2,}|:)\\s*([0-9A-Fa-f ]+)", RegexOption.IGNORE_CASE)
    private val typeRegex = Regex("(?:Executing\\s+autopwn\\s+on|Card\\s+type|Target\\s+type|TYPE)\\s*(?:\\.{2,}|:)?\\s*(MIFARE[^\\n]+)", RegexOption.IGNORE_CASE)
    private val secKeyRegex = Regex("Sector\\s+(\\d+)\\s+(?:key\\s+)?([AB])\\s*(?:\\.{2,}|:)\\s*\\[?([0-9A-Fa-f]{12})\\]?", RegexOption.IGNORE_CASE)
    private val tableRowRegex = Regex("^\\|?\\s*(\\d{1,3})\\s*\\|\\s*([0-9A-Fa-f]{12})\\s*\\|\\s*(?:1|0|found|ok)?\\s*\\|\\s*([0-9A-Fa-f]{12})?", RegexOption.IGNORE_CASE)
    private val foundCountRegex = Regex("Found\\s+(\\d+)\\s*/\\s*(\\d+)\\s+(?:sector\\s+)?keys?", RegexOption.IGNORE_CASE)
    private val fileRefRegex = Regex("([^\\s\"'`]+\\.(?:json|bin|eml))", RegexOption.IGNORE_CASE)
    private val fileUidRegex = Regex("hf-mf-([0-9A-Fa-f]{8,14})-", RegexOption.IGNORE_CASE)
    private val completedRegex = Regex("dump\\s+saved|saved\\s+(?:to|json|binary|dump)|finished|done!", RegexOption.IGNORE_CASE)

    private val uidLineRegex = Regex("^UID\\s*(?:\\.{2,}|:)\\s*([0-9A-Fa-f ]+)", RegexOption.IGNORE_CASE)
    private val pipeKeyRegex = Regex("^(\\d+)\\s*\\|\\s*([AB])\\s*\\|\\s*([0-9A-Fa-f]{12})", RegexOption.IGNORE_CASE)
    private val foundKeyRegex = Regex("Found\\s+Key\\s*:\\s*\\[?([0-9A-Fa-f]{12})\\]?", RegexOption.IGNORE_CASE)

    private val ndefCompactRegex = Regex("^Record\\s*#?\\d+\\s*:\\s*([A-Za-z0-9_ /]+?)\\s*-\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val ndefTypeRegex = Regex("^Type\\s*(?:\\.{2,}|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val ndefPayloadRegex = Regex("^(?:Payload|Text|URI|URL|Value|Data)\\s*(?:\\.{2,}|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val parenRegex = Regex("\\(([^)]+)\\)")

    private fun inferKeysTotal(cardType: String): Int {
        val lower = cardType.lowercase()
        return when {
            lower.contains("4k") -> 80
            lower.contains("2k") -> 64
            lower.contains("mini") -> 10
            lower.contains("1k") -> 32
            else -> 0
        }
    }

    fun parseAutopwnOutput(raw: String): ParsedResult<AutopwnSummary> {
        val command = "hf mf autopwn"
        val lines = AnsiUtils.cleanLines(raw)
        val joined = lines.joinToString("\n")
        val warnings = mutableListOf<String>()

        var uid = ""
        var cardType = ""
        var keysFound = 0
        var keysTotal = 0
        var explicitCount = false
        var dumpJsonFile: String? = null
        var dumpBinFile: String? = null
        var keyFile: String? = null
        var completed = false
        val discoveredKeys = linkedSetOf<String>()

        for (line in lines) {
            targetUidRegex.find(line)?.let {
                if (uid.isEmpty()) uid = it.groupValues[1].trim().uppercase()
            }
            typeRegex.find(line)?.let {
                if (cardType.isEmpty()) cardType = it.groupValues[1].trim()
            }

            val secKey = secKeyRegex.find(line)
            if (secKey != null) {
                discoveredKeys += "${secKey.groupValues[1]}:${secKey.groupValues[2].uppercase()}"
                continue
            }

            val row = tableRowRegex.find(line)
            if (row != null) {
                val secNum = row.groupValues[1].toIntOrNull()
                if (secNum != null) {
                    if (row.groupValues[2].isNotEmpty()) discoveredKeys += "$secNum:A"
                    if (row.groupValues[3].isNotEmpty()) discoveredKeys += "$secNum:B"
                }
                continue
            }

            val countMatch = foundCountRegex.find(line)
            if (countMatch != null) {
                keysFound = countMatch.groupValues[1].toInt()
                keysTotal = countMatch.groupValues[2].toInt()
                explicitCount = true
                continue
            }

            for (fm in fileRefRegex.findAll(line)) {
                val file = fm.groupValues[1]
                val lower = file.lowercase()
                when {
                    lower.endsWith(".json") && dumpJsonFile == null -> dumpJsonFile = file
                    lower.contains("key") && lower.endsWith(".bin") && keyFile == null -> keyFile = file
                    lower.endsWith(".bin") && dumpBinFile == null -> dumpBinFile = file
                }
            }

            if (completedRegex.containsMatchIn(line)) completed = true
        }

        if (!explicitCount) {
            keysFound = discoveredKeys.size
            keysTotal = inferKeysTotal(cardType).takeIf { it > 0 } ?: keysFound
        }

        if (uid.isEmpty()) {
            val ref = dumpJsonFile ?: dumpBinFile ?: keyFile ?: ""
            fileUidRegex.find(ref)?.let { uid = it.groupValues[1].uppercase() }
        }
        if (!completed && keysTotal > 0 && keysFound == keysTotal) completed = true

        val hasSignals = uid.isNotEmpty() || cardType.isNotEmpty() || keysFound > 0 ||
            dumpJsonFile != null || dumpBinFile != null || keyFile != null ||
            joined.contains("autopwn", ignoreCase = true)

        if (!hasSignals) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = raw,
                command = command,
                warnings = listOf("Unrecognized or empty autopwn output"),
            )
        }

        if (Regex("abort|error|failed|can'?t\\s+select", RegexOption.IGNORE_CASE).containsMatchIn(joined) &&
            !completed && keysFound == 0
        ) {
            warnings += "Autopwn did not complete"
        }

        return ParsedResult(
            ok = true,
            data = AutopwnSummary(
                uid = uid,
                cardType = cardType.ifEmpty { "MIFARE Classic" },
                keysFound = keysFound,
                keysTotal = keysTotal,
                dumpJsonFile = dumpJsonFile,
                dumpBinFile = dumpBinFile,
                keyFile = keyFile,
                completed = completed,
            ),
            confidence = if (uid.isNotEmpty() || keysFound > 0 || dumpBinFile != null || dumpJsonFile != null) ParseConfidence.HIGH else ParseConfidence.MEDIUM,
            raw = raw,
            command = command,
            warnings = warnings,
        )
    }

    fun parseMfkey32Output(raw: String): ParsedResult<ReaderAttackResult> {
        val command = "hf mf mfkey32"
        val lines = AnsiUtils.cleanLines(raw)
        val joined = lines.joinToString("\n")
        val warnings = mutableListOf<String>()

        var uid = ""
        val keys = mutableListOf<RecoveredKey>()
        val seen = linkedSetOf<String>()

        fun addKey(sector: Int, keyType: String, key: String) {
            val norm = key.uppercase()
            val sig = "$sector:$keyType:$norm"
            if (seen.add(sig)) keys += RecoveredKey(sector, keyType, norm)
        }

        for (line in lines) {
            uidLineRegex.find(line)?.let {
                if (uid.isEmpty()) uid = it.groupValues[1].trim().uppercase()
            }
            val sec = secKeyRegex.find(line)
            if (sec != null) {
                addKey(sec.groupValues[1].toInt(), sec.groupValues[2].uppercase(), sec.groupValues[3])
                continue
            }
            val pipe = pipeKeyRegex.find(line)
            if (pipe != null) {
                addKey(pipe.groupValues[1].toInt(), pipe.groupValues[2].uppercase(), pipe.groupValues[3])
                continue
            }
            val found = foundKeyRegex.find(line)
            if (found != null) {
                val secInline = Regex("sec(?:tor)?\\s*(\\d+)", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val typeInline = Regex("key\\s*([AB])", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.uppercase() ?: "A"
                addKey(secInline, typeInline, found.groupValues[1])
            }
        }

        val hasContext = keys.isNotEmpty() || Regex("mfkey32|no\\s+keys?\\s+found|reader\\s+attack", RegexOption.IGNORE_CASE).containsMatchIn(joined)
        if (!hasContext) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = raw,
                command = command,
                warnings = listOf("Unrecognized or empty mfkey32 output"),
            )
        }

        if (keys.isEmpty()) {
            warnings += "No keys recovered"
            return ParsedResult(
                ok = false,
                data = ReaderAttackResult(uid = uid, keys = emptyList(), hits = 0),
                confidence = ParseConfidence.HIGH,
                raw = raw,
                command = command,
                warnings = warnings,
            )
        }

        return ParsedResult(
            ok = true,
            data = ReaderAttackResult(uid = uid, keys = keys, hits = keys.size),
            confidence = ParseConfidence.HIGH,
            raw = raw,
            command = command,
            warnings = warnings,
        )
    }

    fun parseNdefOutput(raw: String): ParsedResult<List<NdefRecord>> {
        val command = "hf mfu ndefread"
        val lines = AnsiUtils.cleanLines(raw)
        val joined = lines.joinToString("\n")
        val records = mutableListOf<NdefRecord>()
        var currentType = ""

        for (line in lines) {
            val compact = ndefCompactRegex.matchEntire(line)
            if (compact != null) {
                records += NdefRecord(compact.groupValues[1].trim(), compact.groupValues[2].trim())
                currentType = ""
                continue
            }

            val typeMatch = ndefTypeRegex.matchEntire(line)
            if (typeMatch != null) {
                val rawType = typeMatch.groupValues[1].trim()
                currentType = parenRegex.find(rawType)?.groupValues?.get(1)?.trim() ?: rawType
                continue
            }

            val payloadMatch = ndefPayloadRegex.matchEntire(line)
            if (payloadMatch != null) {
                val fieldName = line.split(':', '.').first().trim().lowercase()
                val type = currentType.ifEmpty {
                    when (fieldName) {
                        "uri", "url" -> "URI"
                        "text" -> "Text"
                        else -> "Data"
                    }
                }
                records += NdefRecord(type, payloadMatch.groupValues[1].trim())
                currentType = ""
            }
        }

        if (records.isEmpty()) {
            val noNdef = Regex("no\\s+ndef|ndef\\s+not\\s+found|empty\\s+ndef", RegexOption.IGNORE_CASE).containsMatchIn(joined)
            return ParsedResult(
                ok = false,
                data = if (noNdef) emptyList() else null,
                confidence = if (noNdef) ParseConfidence.HIGH else ParseConfidence.LOW,
                raw = raw,
                command = command,
                warnings = if (noNdef) emptyList() else listOf("No NDEF records found"),
            )
        }

        return ParsedResult(
            ok = true,
            data = records,
            confidence = ParseConfidence.HIGH,
            raw = raw,
            command = command,
        )
    }
}
