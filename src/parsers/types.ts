export interface ParsedResult<T> {
  ok: boolean
  data: T | null
  confidence: 'high' | 'medium' | 'low'
  raw: string
  command: string
  warnings: string[]
}

export type ChargingState =
  | 'charging'
  | 'pre-charge'
  | 'discharging'
  | 'charge done'
  | 'idle'
  | 'unknown'

export interface BatteryInfo {
  percent: number | null
  voltageMv: number | null
  currentMa: number | null
  tempC: number | null
  chargingState: ChargingState
  runtimeText: string
  remainingMah: number | null
  fullChargeMah: number | null
  healthPercent: number | null
  thermalLimit: boolean
}

export type CardBand = 'hf' | 'lf'

export type CardProtocol =
  | 'mfc'
  | 'mfu'
  | 'desfire'
  | 'calypso'
  | 'iso14443a'
  | 'iso14443b'
  | 'iclass'
  | 'iso15693'
  | 'em410x'
  | 'hid'
  | 'indala'
  | 'awid'
  | 'viking'
  | 't5577'
  | 'unknown'

export type PrngStrength = 'weak' | 'hard' | 'static'

export interface CardSummary {
  band: CardBand
  protocol: CardProtocol
  protocolLabel: string
  uid: string
  atqa?: string
  sak?: string
  manufacturer?: string
  chipType?: string
  sizeLabel?: string
  prng?: PrngStrength
  fc?: string
  cn?: string
  wiegandFormat?: string
  rawHex?: string
  magicType?: string
  keysFound?: number
  keysTotal?: number
  dumpFile?: string
  keyFile?: string
  ndefSummary?: string
}

export interface TuneInfo {
  lf125v: number | null
  lf134v: number | null
  lfPeakKhz: number | null
  lfPeakV: number | null
  hf1356v: number | null
  lfVerdict: string
  hfVerdict: string
  lfOk: boolean
  hfOk: boolean
}

export type MagicGen = 'gen1a' | 'gen2' | 'gen3' | 'gen4' | 't5577' | 'none'

export interface BlankInfo {
  band: CardBand
  writable: boolean
  chipLabel: string
  magicGen?: MagicGen
  currentUid?: string
  prng?: PrngStrength
  passwordProtected?: boolean
  modulation?: string
  recommendedCloneCmd?: string
}

export interface CardDumpSector {
  sector: number
  keyA?: string
  keyB?: string
  accessBits?: string
  blocks: Array<{ index: number; hex: string }>
}

export interface CardDumpDetail {
  fileType: string
  uid: string
  atqa?: string
  sak?: string
  chipType?: string
  sectors?: CardDumpSector[]
  pages?: Array<{ page: number; hex: string }>
  rawBlocks?: Array<{ index: number; hex: string }>
  rawJson?: Record<string, unknown>
}

export interface AutopwnSummary {
  uid: string
  cardType: string
  keysFound: number
  keysTotal: number
  dumpJsonFile?: string
  dumpBinFile?: string
  keyFile?: string
  completed: boolean
}

export interface ReaderAttackResult {
  uid: string
  keys: Array<{ sector: number; keyType: 'A' | 'B'; key: string }>
  hits: number
}

export interface BwmInfo {
  chip?: string
  uptime?: string
  heapFree?: string
  wifiState?: string
  wifiIp?: string
  bleEnabled?: boolean
  bleName?: string
  blePairing?: string
  bleTxPower?: string
  idleTimeoutSec?: number | null
  unplugOff?: boolean | null
  powerSave?: boolean | null
}
