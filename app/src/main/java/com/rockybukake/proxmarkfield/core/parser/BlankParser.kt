package com.rockybukake.proxmarkfield.core.parser

object BlankParser {
    private val magicNoneRegex = Regex("magic\\s+capabilities\\s*(?:\\.{2,}|:)\\s*(?:none|no)\\b", RegexOption.IGNORE_CASE)
    private val gen4Regex = Regex("gen\\s*4|\\bgdm\\b|\\buscuid\\b", RegexOption.IGNORE_CASE)
    private val gen3Regex = Regex("gen\\s*3|magic.*\\bapdu\\b|\\bapdu\\b.*magic", RegexOption.IGNORE_CASE)
    private val gen2Regex = Regex("gen\\s*2|\\bcuid\\b|directwrite|\\bfuid\\b", RegexOption.IGNORE_CASE)
    private val gen1aRegex = Regex("gen\\s*1a|chinese\\s+magic|magic\\s+wakeup", RegexOption.IGNORE_CASE)

    private val kvRegex = Regex("^([A-Za-z][A-Za-z0-9 /_.-]{1,36}?)\\s*(?:\\.{2,}|:)\\s*(.+)$")
    private val yesPwdRegex = Regex("^(?:yes|true|set|enabled|1)\\b", RegexOption.IGNORE_CASE)
    private val noPwdRegex = Regex("^(?:no|false|none|disabled|0)\\b", RegexOption.IGNORE_CASE)
    private val inlineChipRegex = Regex("\\b(T55x7|T5577|T5555|T55xx|Q5)\\b", RegexOption.IGNORE_CASE)
    private val notDetectedRegex = Regex("could\\s+not\\s+detect|no\\s+t55xx\\s+tag\\s+found|no\\s+chip\\s+detected", RegexOption.IGNORE_CASE)

    private fun detectMagicGen(text: String): MagicGen = when {
        magicNoneRegex.containsMatchIn(text) -> MagicGen.NONE
        gen4Regex.containsMatchIn(text) -> MagicGen.GEN4
        gen3Regex.containsMatchIn(text) -> MagicGen.GEN3
        gen2Regex.containsMatchIn(text) -> MagicGen.GEN2
        gen1aRegex.containsMatchIn(text) -> MagicGen.GEN1A
        else -> MagicGen.NONE
    }

    private fun recommendedHfCloneCmd(gen: MagicGen): String? = when (gen) {
        MagicGen.GEN1A -> "hf mf cload -f <dump>"
        MagicGen.GEN2 -> "hf mf restore --1k -f <dump>"
        MagicGen.GEN3 -> "hf mf gen3uid -u <uid>"
        MagicGen.GEN4 -> "hf mf gdmsetblk"
        else -> null
    }

    fun parseHf14aInfo(raw: String): ParsedResult<BlankInfo> {
        val command = "hf 14a info"
        val clean = AnsiUtils.stripAnsi(raw).replace("\r\n", "\n")
        val searchRes = SearchParser.parseHfSearch(raw, command)

        if (!searchRes.ok || searchRes.data == null) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = searchRes.confidence,
                raw = raw,
                command = command,
                warnings = searchRes.warnings,
            )
        }

        val card = searchRes.data
        val magicGen = detectMagicGen("${card.magicType.orEmpty()}\n$clean")
        val blankInfo = BlankInfo(
            band = Band.HF,
            writable = magicGen != MagicGen.NONE,
            chipLabel = card.chipType ?: card.magicType ?: card.protocolLabel,
            magicGen = magicGen,
            currentUid = card.uid.takeIf { it.isNotEmpty() },
            prng = card.prng,
            recommendedCloneCmd = recommendedHfCloneCmd(magicGen),
        )
        return ParsedResult(
            ok = true,
            data = blankInfo,
            confidence = searchRes.confidence,
            raw = raw,
            command = command,
            warnings = searchRes.warnings,
        )
    }

    fun parseLfT55xxDetect(raw: String): ParsedResult<BlankInfo> {
        val command = "lf t55xx detect"
        val lines = AnsiUtils.cleanLines(raw)
        val joined = lines.joinToString("\n")
        val warnings = mutableListOf<String>()

        var chipLabel = ""
        var modulation: String? = null
        var passwordProtected: Boolean? = null

        for (line in lines) {
            val kv = kvRegex.matchEntire(line) ?: continue
            val key = kv.groupValues[1].trim().lowercase()
            val value = kv.groupValues[2].trim()
            when {
                (key == "chip type" || key == "chip" || key == "chipset") && chipLabel.isEmpty() -> chipLabel = value
                key == "modulation" && modulation == null -> modulation = value
                key.contains("password") -> when {
                    yesPwdRegex.containsMatchIn(value) -> passwordProtected = true
                    noPwdRegex.containsMatchIn(value) -> passwordProtected = false
                }
            }
        }

        if (chipLabel.isEmpty()) {
            val inlineChip = inlineChipRegex.find(joined)
            if (inlineChip != null && !Regex("no\\s+t55xx|could\\s+not\\s+detect", RegexOption.IGNORE_CASE).containsMatchIn(joined)) {
                chipLabel = inlineChip.groupValues[1]
            }
        }

        if (joined.contains("password protected", ignoreCase = true)) {
            passwordProtected = true
        }

        if (chipLabel.isEmpty() && notDetectedRegex.containsMatchIn(joined)) {
            return ParsedResult(ok = false, data = null, confidence = ParseConfidence.HIGH, raw = raw, command = command)
        }
        if (chipLabel.isEmpty()) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = raw,
                command = command,
                warnings = listOf("Unrecognized or empty lf t55xx detect output"),
            )
        }

        val isLocked = passwordProtected == true
        if (isLocked) warnings += "T55xx chip appears password protected"

        return ParsedResult(
            ok = true,
            data = BlankInfo(
                band = Band.LF,
                writable = !isLocked,
                chipLabel = chipLabel,
                magicGen = MagicGen.T5577,
                passwordProtected = passwordProtected,
                modulation = modulation,
                recommendedCloneCmd = if (isLocked) "lf t55xx wipe -p <password>" else "lf em 410x clone --id <id>",
            ),
            confidence = ParseConfidence.HIGH,
            raw = raw,
            command = command,
            warnings = warnings,
        )
    }
}
