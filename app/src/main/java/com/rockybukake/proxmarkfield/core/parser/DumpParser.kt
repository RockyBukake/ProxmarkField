package com.rockybukake.proxmarkfield.core.parser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object DumpParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val digitsRegex = Regex("^\\d+$")

    private fun JsonElement?.asStr(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.str(vararg keys: String): String? {
        for (k in keys) {
            val v = this[k].asStr()
            if (v != null) return v
        }
        return null
    }

    private fun inferFileType(obj: JsonObject, fileName: String): String {
        obj.str("FileType")?.let { return it }
        if (obj.containsKey("SectorKeys")) return "mfc v2"
        val lower = fileName.lowercase()
        return when {
            lower.contains("mfu") || lower.contains("ntag") -> "mfu"
            lower.contains("iclass") -> "iclass"
            lower.contains("t55") -> "t55x7"
            lower.contains("calypso") || lower.contains("14b") -> "14b"
            lower.contains("ndef") -> "ndef"
            lower.contains("15") -> "15"
            lower.contains("mf") -> "mfc"
            else -> "unknown"
        }
    }

    private data class TrailerFields(
        val keyA: String? = null,
        val accessBits: String? = null,
        val keyB: String? = null,
    )

    private fun extractTrailerFields(hex: String): TrailerFields {
        val clean = hex.replace(" ", "").uppercase()
        if (clean.length < 32) return TrailerFields()
        return TrailerFields(
            keyA = clean.substring(0, 12),
            accessBits = clean.substring(12, 20),
            keyB = clean.substring(20, 32),
        )
    }

    private fun sectorBlockCount(sector: Int): Int = if (sector < 32) 4 else 16

    private fun parseMfcSectors(
        blocksObj: JsonObject,
        sectorKeysObj: JsonObject?,
    ): List<CardDumpSector> {
        if (blocksObj.isEmpty()) return emptyList()

        val firstVal = blocksObj.entries.first().value
        if (firstVal is JsonObject && firstVal.containsKey("blocks")) {
            val sectors = mutableListOf<CardDumpSector>()
            val sorted = blocksObj.entries.sortedBy { it.key.toIntOrNull() ?: Int.MAX_VALUE }
            for ((secKey, secElem) in sorted) {
                val sectorNum = secKey.toIntOrNull() ?: continue
                val secRec = secElem as? JsonObject ?: continue
                val innerBlocks = mutableListOf<DumpBlock>()
                when (val rawInner = secRec["blocks"]) {
                    is JsonArray -> {
                        val base = if (sectorNum < 32) sectorNum * 4 else 128 + (sectorNum - 32) * 16
                        rawInner.forEachIndexed { idx, item ->
                            val hex = item.asStr() ?: return@forEachIndexed
                            innerBlocks += DumpBlock(base + idx, hex.uppercase())
                        }
                    }
                    is JsonObject -> {
                        rawInner.entries
                            .sortedBy { it.key.toIntOrNull() ?: Int.MAX_VALUE }
                            .forEach { (bk, bv) ->
                                val idx = bk.toIntOrNull() ?: return@forEach
                                val hex = bv.asStr() ?: return@forEach
                                innerBlocks += DumpBlock(idx, hex.uppercase())
                            }
                    }
                    else -> {}
                }

                val sk = sectorKeysObj?.get(sectorNum.toString()) as? JsonObject
                val trailerHex = innerBlocks.lastOrNull()?.hex.orEmpty()
                val trailer = extractTrailerFields(trailerHex)
                val keyA = secRec.str("KeyA", "keyA") ?: sk?.str("KeyA", "keyA") ?: trailer.keyA
                val keyB = secRec.str("KeyB", "keyB") ?: sk?.str("KeyB", "keyB") ?: trailer.keyB
                val accessBits = secRec.str("AccessBits", "accessBits", "AccessConditions")
                    ?: sk?.str("AccessConditions", "AccessBits")
                    ?: trailer.accessBits

                sectors += CardDumpSector(
                    sector = sectorNum,
                    keyA = keyA?.uppercase(),
                    keyB = keyB?.uppercase(),
                    accessBits = accessBits?.uppercase(),
                    blocks = innerBlocks,
                )
            }
            return sectors
        }

        val flatBlocks = blocksObj.entries
            .mapNotNull { (k, v) ->
                val idx = k.toIntOrNull() ?: return@mapNotNull null
                val hex = v.asStr()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                DumpBlock(idx, hex)
            }
            .sortedBy { it.index }

        val byBlock = flatBlocks.associateBy({ it.index }, { it.hex })
        val maxBlock = flatBlocks.lastOrNull()?.index ?: -1
        val sectors = mutableListOf<CardDumpSector>()
        var blockCursor = 0
        var sectorNum = 0

        while (blockCursor <= maxBlock) {
            val count = sectorBlockCount(sectorNum)
            val blocks = mutableListOf<DumpBlock>()
            for (offset in 0 until count) {
                val idx = blockCursor + offset
                val hex = byBlock[idx]
                if (hex != null) blocks += DumpBlock(idx, hex)
            }
            if (blocks.isNotEmpty()) {
                val sk = sectorKeysObj?.get(sectorNum.toString()) as? JsonObject
                val trailerHex = byBlock[blockCursor + count - 1].orEmpty()
                val trailer = extractTrailerFields(trailerHex)
                val keyA = sk?.str("KeyA", "keyA") ?: trailer.keyA
                val keyB = sk?.str("KeyB", "keyB") ?: trailer.keyB
                val accessBits = sk?.str("AccessConditions", "AccessBits", "accessBits") ?: trailer.accessBits
                sectors += CardDumpSector(
                    sector = sectorNum,
                    keyA = keyA?.uppercase(),
                    keyB = keyB?.uppercase(),
                    accessBits = accessBits?.uppercase(),
                    blocks = blocks,
                )
            }
            blockCursor += count
            sectorNum += 1
        }
        return sectors
    }

    private fun parseBlockList(blocksObj: JsonObject): List<DumpBlock> {
        val result = mutableListOf<DumpBlock>()
        var fallbackIdx = 0
        for ((k, v) in blocksObj) {
            val hex = v.asStr() ?: continue
            val parsedIdx = if (digitsRegex.matches(k)) k.toInt() else fallbackIdx
            result += DumpBlock(parsedIdx, hex.uppercase())
            fallbackIdx += 1
        }
        return result.sortedBy { it.index }
    }

    fun parseJsonDump(jsonText: String, fileName: String = ""): ParsedResult<CardDumpDetail> {
        val root = try {
            json.parseToJsonElement(jsonText)
        } catch (err: Exception) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = jsonText,
                command = fileName,
                warnings = listOf("Invalid JSON: ${err.message ?: "parse error"}"),
            )
        }

        val obj = root as? JsonObject
            ?: return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = jsonText,
                command = fileName,
                warnings = listOf("JSON dump root must be an object"),
            )

        val fileType = inferFileType(obj, fileName)
        val card = obj["Card"] as? JsonObject
        val uid = (card?.str("UID", "CSN", "PUPI") ?: obj.str("UID", "uid") ?: "").uppercase()
        val atqa = (card?.str("ATQA") ?: obj.str("ATQA"))?.uppercase()
        val sak = (card?.str("SAK") ?: obj.str("SAK"))?.uppercase()
        val chipType = card?.str("Type", "ChipType") ?: obj.str("ChipType", "CardType")

        val blocksObj = (obj["blocks"] ?: obj["Blocks"]) as? JsonObject
        val pagesObj = (obj["pages"] ?: obj["Pages"]) as? JsonObject
        val sectorKeysObj = obj["SectorKeys"] as? JsonObject

        val ftLower = fileType.lowercase()
        var sectors: List<CardDumpSector>? = null
        var pages: List<DumpPage>? = null
        var rawBlocks: List<DumpBlock>? = null

        when {
            ftLower.startsWith("mfc") || ftLower == "mfcard" || sectorKeysObj != null -> {
                if (blocksObj != null) sectors = parseMfcSectors(blocksObj, sectorKeysObj)
            }
            ftLower.contains("mfu") || ftLower.contains("ultralight") || ftLower.contains("ntag") -> {
                val src = pagesObj ?: blocksObj
                if (src != null) pages = parseBlockList(src).map { DumpPage(it.index, it.hex) }
            }
            blocksObj != null -> rawBlocks = parseBlockList(blocksObj)
            pagesObj != null -> pages = parseBlockList(pagesObj).map { DumpPage(it.index, it.hex) }
        }

        val hasContent = uid.isNotEmpty() ||
            !sectors.isNullOrEmpty() ||
            !pages.isNullOrEmpty() ||
            !rawBlocks.isNullOrEmpty() ||
            ftLower == "ndef" ||
            obj.containsKey("Created")

        if (!hasContent) {
            return ParsedResult(
                ok = false,
                data = null,
                confidence = ParseConfidence.LOW,
                raw = jsonText,
                command = fileName,
                warnings = listOf("JSON object does not match a recognized Proxmark3 dump structure"),
            )
        }

        val detail = CardDumpDetail(
            fileType = fileType,
            uid = uid,
            atqa = atqa,
            sak = sak,
            chipType = chipType,
            sectors = sectors,
            pages = pages,
            rawBlocks = rawBlocks,
            rawJson = obj,
        )

        return ParsedResult(
            ok = true,
            data = detail,
            confidence = if (fileType != "unknown") ParseConfidence.HIGH else ParseConfidence.MEDIUM,
            raw = jsonText,
            command = fileName,
        )
    }
}
