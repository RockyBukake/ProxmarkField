package com.rockybukake.proxmarkfield.core.parser

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class Band {
    HF,
    LF,
}

@Serializable
enum class CardProtocol {
    MFC,
    MFU,
    DESFIRE,
    ISO14443A,
    ISO14443B,
    CALYPSO,
    ICLASS,
    ISO15693,
    EM410X,
    HID,
    INDALA,
    AWID,
    VIKING,
    T5577,
    UNKNOWN,
}

@Serializable
enum class PrngStrength {
    WEAK,
    HARD,
    STATIC,
}

enum class MagicGen {
    NONE,
    GEN1A,
    GEN2,
    GEN3,
    GEN4,
    T5577,
}

enum class ChargingState {
    CHARGING,
    DISCHARGING,
    CHARGE_DONE,
    IDLE,
    PRE_CHARGE,
    UNKNOWN,
}

enum class ParseConfidence {
    HIGH,
    MEDIUM,
    LOW,
}

data class ParsedResult<T>(
    val ok: Boolean,
    val data: T?,
    val confidence: ParseConfidence,
    val raw: String,
    val command: String,
    val warnings: List<String> = emptyList(),
)

data class DeviceInfo(
    val firmware: String = "",
    val bootrom: String = "",
    val target: String = "",
    val hardware: String = "",
    val mcu: String = "",
    val protocol: String = "",
    val fpga: String = "",
    val bluetooth: String = "",
    val client: String = "",
    val raw: String = "",
) {
    val hasDetails: Boolean
        get() = firmware.isNotBlank() ||
            bootrom.isNotBlank() ||
            target.isNotBlank() ||
            hardware.isNotBlank() ||
            protocol.isNotBlank() ||
            mcu.isNotBlank()
}

data class BatteryInfo(
    val percent: Int? = null,
    val voltageMv: Int? = null,
    val currentMa: Int? = null,
    val tempC: Double? = null,
    val chargingState: ChargingState = ChargingState.UNKNOWN,
    val runtimeText: String = "",
    val remainingMah: Int? = null,
    val fullChargeMah: Int? = null,
    val healthPercent: Int? = null,
    val thermalLimit: Boolean = false,
)

@Serializable
data class CardSummary(
    val band: Band,
    val protocol: CardProtocol,
    val protocolLabel: String,
    val uid: String = "",
    val atqa: String? = null,
    val sak: String? = null,
    val fc: String? = null,
    val cn: String? = null,
    val wiegandFormat: String? = null,
    val rawHex: String? = null,
    val manufacturer: String? = null,
    val chipType: String? = null,
    val sizeLabel: String? = null,
    val prng: PrngStrength? = null,
    val magicType: String? = null,
    val keysFound: Int? = null,
    val keysTotal: Int? = null,
    val dumpFile: String? = null,
    val ndefSummary: String? = null,
)

data class TuneInfo(
    val lf125v: Double? = null,
    val lf134v: Double? = null,
    val lfPeakKhz: Double? = null,
    val lfPeakV: Double? = null,
    val hf1356v: Double? = null,
    val lfVerdict: String = "unknown",
    val hfVerdict: String = "unknown",
    val lfOk: Boolean = false,
    val hfOk: Boolean = false,
)

data class BlankInfo(
    val band: Band,
    val writable: Boolean,
    val chipLabel: String,
    val magicGen: MagicGen,
    val currentUid: String? = null,
    val prng: PrngStrength? = null,
    val passwordProtected: Boolean? = null,
    val modulation: String? = null,
    val recommendedCloneCmd: String? = null,
)

data class AutopwnSummary(
    val uid: String,
    val cardType: String,
    val keysFound: Int,
    val keysTotal: Int,
    val dumpJsonFile: String? = null,
    val dumpBinFile: String? = null,
    val keyFile: String? = null,
    val completed: Boolean = false,
)

data class RecoveredKey(
    val sector: Int,
    val keyType: String,
    val key: String,
)

data class ReaderAttackResult(
    val uid: String,
    val keys: List<RecoveredKey>,
    val hits: Int,
)

data class NdefRecord(
    val type: String,
    val value: String,
)

data class BwmInfo(
    val chip: String? = null,
    val uptime: String? = null,
    val heapFree: String? = null,
    val wifiState: String? = null,
    val wifiIp: String? = null,
    val bleEnabled: Boolean? = null,
    val bleName: String? = null,
    val blePairing: String? = null,
    val bleTxPower: String? = null,
    val idleTimeoutSec: Int? = null,
    val unplugOff: Boolean? = null,
    val powerSave: Boolean? = null,
)

data class DumpBlock(
    val index: Int,
    val hex: String,
)

data class DumpPage(
    val page: Int,
    val hex: String,
)

data class CardDumpSector(
    val sector: Int,
    val keyA: String? = null,
    val keyB: String? = null,
    val accessBits: String? = null,
    val blocks: List<DumpBlock>,
)

data class CardDumpDetail(
    val fileType: String,
    val uid: String,
    val atqa: String? = null,
    val sak: String? = null,
    val chipType: String? = null,
    val sectors: List<CardDumpSector>? = null,
    val pages: List<DumpPage>? = null,
    val rawBlocks: List<DumpBlock>? = null,
    val rawJson: JsonObject,
)
