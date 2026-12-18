import type { CardDumpDetail, CardDumpSector, ParsedResult } from './types'

function asRecord(value: unknown): Record<string, unknown> | null {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return value as Record<string, unknown>
  }
  return null
}

function asString(value: unknown): string | undefined {
  if (typeof value === 'string') return value
  if (typeof value === 'number') return String(value)
  return undefined
}

function inferFileType(obj: Record<string, unknown>, fileName: string): string {
  const ft = asString(obj.FileType)
  if (ft) return ft
  if (obj.SectorKeys) return 'mfc v2'
  const lower = fileName.toLowerCase()
  if (lower.includes('mfu') || lower.includes('ntag')) return 'mfu'
  if (lower.includes('iclass')) return 'iclass'
  if (lower.includes('t55')) return 't55x7'
  if (lower.includes('calypso') || lower.includes('14b')) return '14b'
  if (lower.includes('ndef')) return 'ndef'
  if (lower.includes('15')) return '15'
  if (lower.includes('mf')) return 'mfc'
  return 'unknown'
}

function extractTrailerFields(hex: string): {
  keyA?: string
  accessBits?: string
  keyB?: string
} {
  const clean = hex.replace(/\s+/g, '').toUpperCase()
  if (clean.length < 32) return {}
  return {
    keyA: clean.slice(0, 12),
    accessBits: clean.slice(12, 20),
    keyB: clean.slice(20, 32),
  }
}

function sectorBlockCount(sector: number): number {
  return sector < 32 ? 4 : 16
}

function parseMfcSectors(
  blocksObj: Record<string, unknown>,
  sectorKeysObj: Record<string, unknown> | null,
): CardDumpSector[] {
  const entries = Object.entries(blocksObj)
  if (entries.length === 0) return []

  // Detect nested mock format: blocks["0"] = { KeyA, KeyB, AccessBits, blocks: [...] }
  const firstVal = entries[0][1]
  if (asRecord(firstVal) && ('blocks' in (firstVal as Record<string, unknown>))) {
    const sectors: CardDumpSector[] = []
    const sorted = [...entries].sort(([a], [b]) => Number(a) - Number(b))
    for (const [secKey, secVal] of sorted) {
      const sectorNum = Number(secKey)
      if (Number.isNaN(sectorNum)) continue
      const secRec = asRecord(secVal)
      if (!secRec) continue

      const innerBlocks: Array<{ index: number; hex: string }> = []
      const rawInner = secRec.blocks
      if (Array.isArray(rawInner)) {
        rawInner.forEach((item, idx) => {
          const hex = asString(item)
          if (hex !== undefined) {
            const base = sectorNum < 32 ? sectorNum * 4 : 128 + (sectorNum - 32) * 16
            innerBlocks.push({ index: base + idx, hex: hex.toUpperCase() })
          }
        })
      } else {
        const innerRec = asRecord(rawInner)
        if (innerRec) {
          for (const [bk, bv] of Object.entries(innerRec).sort(([a], [b]) => Number(a) - Number(b))) {
            const hex = asString(bv)
            if (hex !== undefined) {
              innerBlocks.push({ index: Number(bk), hex: hex.toUpperCase() })
            }
          }
        }
      }

      const sk = asRecord(sectorKeysObj?.[String(sectorNum)])
      const trailerHex = innerBlocks[innerBlocks.length - 1]?.hex ?? ''
      const trailer = extractTrailerFields(trailerHex)

      const keyA =
        asString(secRec.KeyA ?? secRec.keyA ?? sk?.KeyA ?? sk?.keyA) ?? trailer.keyA
      const keyB =
        asString(secRec.KeyB ?? secRec.keyB ?? sk?.KeyB ?? sk?.keyB) ?? trailer.keyB
      const accessBits =
        asString(
          secRec.AccessBits ??
            secRec.accessBits ??
            secRec.AccessConditions ??
            sk?.AccessConditions ??
            sk?.AccessBits,
        ) ?? trailer.accessBits

      sectors.push({
        sector: sectorNum,
        ...(keyA ? { keyA: keyA.toUpperCase() } : {}),
        ...(keyB ? { keyB: keyB.toUpperCase() } : {}),
        ...(accessBits ? { accessBits: accessBits.toUpperCase() } : {}),
        blocks: innerBlocks,
      })
    }
    return sectors
  }

  // Standard flat map: blocks["0"] = "HEX...", blocks["1"] = "HEX..."
  const flatBlocks = entries
    .map(([k, v]) => ({ index: Number(k), hex: asString(v)?.toUpperCase() ?? '' }))
    .filter((b) => !Number.isNaN(b.index) && b.hex.length > 0)
    .sort((a, b) => a.index - b.index)

  const byBlockIndex = new Map<number, string>()
  for (const b of flatBlocks) {
    byBlockIndex.set(b.index, b.hex)
  }

  const maxBlock = flatBlocks.length > 0 ? flatBlocks[flatBlocks.length - 1].index : -1
  const sectors: CardDumpSector[] = []
  let blockCursor = 0
  let sectorNum = 0

  while (blockCursor <= maxBlock) {
    const count = sectorBlockCount(sectorNum)
    const blocks: Array<{ index: number; hex: string }> = []
    for (let offset = 0; offset < count; offset++) {
      const idx = blockCursor + offset
      const hex = byBlockIndex.get(idx)
      if (hex !== undefined) {
        blocks.push({ index: idx, hex })
      }
    }
    if (blocks.length > 0) {
      const sk = asRecord(sectorKeysObj?.[String(sectorNum)])
      const trailerHex = byBlockIndex.get(blockCursor + count - 1) ?? ''
      const trailer = extractTrailerFields(trailerHex)
      const keyA = asString(sk?.KeyA ?? sk?.keyA) ?? trailer.keyA
      const keyB = asString(sk?.KeyB ?? sk?.keyB) ?? trailer.keyB
      const accessBits =
        asString(sk?.AccessConditions ?? sk?.AccessBits ?? sk?.accessBits) ?? trailer.accessBits

      sectors.push({
        sector: sectorNum,
        ...(keyA ? { keyA: keyA.toUpperCase() } : {}),
        ...(keyB ? { keyB: keyB.toUpperCase() } : {}),
        ...(accessBits ? { accessBits: accessBits.toUpperCase() } : {}),
        blocks,
      })
    }
    blockCursor += count
    sectorNum += 1
  }

  return sectors
}

function parseBlockList(blocksObj: Record<string, unknown>): Array<{ index: number; hex: string }> {
  const result: Array<{ index: number; hex: string }> = []
  let fallbackIdx = 0
  for (const [k, v] of Object.entries(blocksObj)) {
    const hex = asString(v)
    if (hex === undefined) continue
    const parsedIdx = /^\d+$/.test(k) ? Number(k) : fallbackIdx
    result.push({ index: parsedIdx, hex: hex.toUpperCase() })
    fallbackIdx += 1
  }
  return result.sort((a, b) => a.index - b.index)
}

/**
 * Parses Proxmark3 `saveFileJSON` / `saveFileJSONroot` dump files across
 * MFC (`mfc v2`/`v3`), MFU/NTAG, iCLASS, T55x7, 14B/Calypso, ISO15693, and NDEF.
 * Never throws on invalid JSON.
 */
export function parseJsonDump(jsonText: string, fileName = ''): ParsedResult<CardDumpDetail> {
  const warnings: string[] = []
  let parsed: unknown

  try {
    parsed = JSON.parse(jsonText)
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err)
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw: jsonText,
      command: fileName,
      warnings: [`Invalid JSON: ${message}`],
    }
  }

  const obj = asRecord(parsed)
  if (!obj) {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw: jsonText,
      command: fileName,
      warnings: ['JSON dump root must be an object'],
    }
  }

  const fileType = inferFileType(obj, fileName)
  const card = asRecord(obj.Card)
  const uid = (
    asString(card?.UID ?? card?.CSN ?? card?.PUPI ?? obj.UID ?? obj.uid ?? '') ?? ''
  ).toUpperCase()
  const atqa = asString(card?.ATQA ?? obj.ATQA)?.toUpperCase()
  const sak = asString(card?.SAK ?? obj.SAK)?.toUpperCase()
  const chipType = asString(card?.Type ?? card?.ChipType ?? obj.ChipType ?? obj.CardType)

  const blocksObj = asRecord(obj.blocks ?? obj.Blocks)
  const pagesObj = asRecord(obj.pages ?? obj.Pages)
  const sectorKeysObj = asRecord(obj.SectorKeys)

  const ftLower = fileType.toLowerCase()
  let sectors: CardDumpSector[] | undefined
  let pages: Array<{ page: number; hex: string }> | undefined
  let rawBlocks: Array<{ index: number; hex: string }> | undefined

  if (ftLower.startsWith('mfc') || ftLower === 'mfcard' || sectorKeysObj) {
    if (blocksObj) {
      sectors = parseMfcSectors(blocksObj, sectorKeysObj)
    }
  } else if (ftLower.includes('mfu') || ftLower.includes('ultralight') || ftLower.includes('ntag')) {
    const src = pagesObj ?? blocksObj
    if (src) {
      pages = parseBlockList(src).map((b) => ({ page: b.index, hex: b.hex }))
    }
  } else if (blocksObj) {
    rawBlocks = parseBlockList(blocksObj)
  } else if (pagesObj) {
    pages = parseBlockList(pagesObj).map((b) => ({ page: b.index, hex: b.hex }))
  }

  const hasContent = Boolean(
    uid ||
      (sectors && sectors.length > 0) ||
      (pages && pages.length > 0) ||
      (rawBlocks && rawBlocks.length > 0) ||
      ftLower === 'ndef' ||
      obj.Created,
  )

  if (!hasContent) {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw: jsonText,
      command: fileName,
      warnings: ['JSON object does not match a recognized Proxmark3 dump structure'],
    }
  }

  const detail: CardDumpDetail = {
    fileType,
    uid,
    ...(atqa ? { atqa } : {}),
    ...(sak ? { sak } : {}),
    ...(chipType ? { chipType } : {}),
    ...(sectors ? { sectors } : {}),
    ...(pages ? { pages } : {}),
    ...(rawBlocks ? { rawBlocks } : {}),
    rawJson: obj,
  }

  return {
    ok: true,
    data: detail,
    confidence: fileType !== 'unknown' ? 'high' : 'medium',
    raw: jsonText,
    command: fileName,
    warnings,
  }
}
