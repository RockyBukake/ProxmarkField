import { stripAnsi } from '@/utils/ansi'
import type { CardProtocol, CardSummary, ParsedResult, PrngStrength } from './types'

function cleanLines(raw: string): string[] {
  return stripAnsi(raw)
    .replace(/\r\n/g, '\n')
    .split('\n')
    .map((line) =>
      line
        .replace(/^[\s\u2502\u251c\u2514\u2500]+/u, '')
        .replace(/^\[[=+!*?-]\]\s*/, '')
        .replace(/^[\s\u2502\u251c\u2514\u2500]+/u, '')
        .trim(),
    )
    .filter(Boolean)
}

function normalizeHexUid(value: string): string {
  const cleaned = value
    .replace(/\[[^\]]*\]/g, '')
    .replace(/\([^)]*\)/g, '')
    .trim()
    .toUpperCase()
  return cleaned.replace(/\s+/g, ' ').trim()
}

function extractSizeLabel(text: string): string | undefined {
  const match =
    text.match(/\b(1K|2K|4K|8K|16K|32K|Mini)\b/i) ??
    text.match(/\b(\d+\s*bytes?)\b/i) ??
    text.match(/\b(\d+K\s*bits?)\b/i)
  if (!match) return undefined
  const val = match[1]
  return /^mini$/i.test(val) ? 'Mini' : val.replace(/\s+/g, ' ')
}

function detectHfProtocol(
  text: string,
  chipType: string | undefined,
  sak: string | undefined,
): { protocol: CardProtocol; protocolLabel: string } {
  const haystack = `${chipType ?? ''}\n${text}`
  if (/\bcalypso\b|navigo|innovatron/i.test(haystack)) {
    return { protocol: 'calypso', protocolLabel: 'Calypso' }
  }
  if (/desfire/i.test(haystack)) {
    return { protocol: 'desfire', protocolLabel: chipType || 'MIFARE DESFire' }
  }
  if (/ultralight|\bntag\b|\bmfu\b/i.test(haystack)) {
    return { protocol: 'mfu', protocolLabel: chipType || 'MIFARE Ultralight / NTAG' }
  }
  if (/mifare\s*(?:classic|mini)|mf1s/i.test(haystack)) {
    return { protocol: 'mfc', protocolLabel: chipType || 'MIFARE Classic' }
  }
  if (/iclass|picopass/i.test(haystack)) {
    return { protocol: 'iclass', protocolLabel: 'iCLASS' }
  }
  if (/iso\s*15693|icode/i.test(haystack)) {
    return { protocol: 'iso15693', protocolLabel: 'ISO 15693' }
  }
  if (/iso\s*14443-?b|\b14b\b|\bpupi\b/i.test(haystack)) {
    return { protocol: 'iso14443b', protocolLabel: 'ISO 14443-B' }
  }
  if (/iso\s*14443-?a|\b14a\b/i.test(haystack) || sak !== undefined) {
    if (sak && /^(?:08|18|09|19|88|28)$/i.test(sak)) {
      return { protocol: 'mfc', protocolLabel: chipType || 'MIFARE Classic' }
    }
    return { protocol: 'iso14443a', protocolLabel: chipType || 'ISO 14443-A' }
  }
  return { protocol: 'unknown', protocolLabel: chipType || 'Unknown HF' }
}

/**
 * Parses `hf search` (and `hf 14a info` / `hf 14b info` / `hf iclass info` / `hf 15 info`) output.
 */
export function parseHfSearch(raw: string, command = 'hf search'): ParsedResult<CardSummary> {
  const lines = cleanLines(raw)
  const joined = lines.join('\n')
  const warnings: string[] = []

  let uid = ''
  let atqa: string | undefined
  let sak: string | undefined
  let manufacturer: string | undefined
  let chipType: string | undefined
  let prng: PrngStrength | undefined
  let magicType: string | undefined
  let ndefSummary: string | undefined
  let inPossibleTypes = false

  for (const line of lines) {
    if (/^Possible types\s*:/i.test(line)) {
      inPossibleTypes = true
      const inline = line.replace(/^Possible types\s*:\s*/i, '').trim()
      if (inline && !chipType) chipType = inline
      continue
    }

    const kv = line.match(/^([A-Za-z][A-Za-z0-9 /_.-]{1,36}?)\s*(?:\.{2,}|:)\s*(.+)$/)
    if (kv) {
      inPossibleTypes = false
      const key = kv[1].trim().toLowerCase()
      const val = kv[2].trim()

      if ((key === 'uid' || key === 'csn' || key === 'pupi' || key === 'uid / pupi') && !uid) {
        uid = normalizeHexUid(val)
      } else if (key === 'atqa' && !atqa) {
        atqa = normalizeHexUid(val)
      } else if (key === 'sak' && !sak) {
        sak = normalizeHexUid(val)
      } else if ((key === 'manufacturer' || key === 'vendor') && !manufacturer) {
        manufacturer = val
      } else if ((key === 'type' || key === 'tag type' || key === 'chip') && !chipType) {
        chipType = val
      } else if (key.includes('prng')) {
        const p = val.toLowerCase()
        if (p.includes('weak')) prng = 'weak'
        else if (p.includes('hard')) prng = 'hard'
        else if (p.includes('static')) prng = 'static'
      } else if (key.includes('magic')) {
        if (!/^(?:none|no)$/i.test(val)) magicType = val
      } else if (key.includes('ndef') && !ndefSummary) {
        ndefSummary = val
      }
      continue
    }

    if (inPossibleTypes) {
      if (/^(?:MIFARE|NTAG|DESFire|Calypso|ISO|JCOP|Plus|Ultralight)/i.test(line)) {
        if (!chipType) chipType = line
        continue
      }
      inPossibleTypes = false
    }

    if (!chipType && /calypso/i.test(line)) {
      chipType = line
    }
    if (!ndefSummary && /ndef\s+(?:message|data|found)/i.test(line)) {
      ndefSummary = line
    }
  }

  const noTag =
    /no\s+known(?:\/supported)?\s+(?:13\.56\s*mhz|iso\s*14443[^\n]*|hf)?\s*tags?\s+found/i.test(
      joined,
    ) || /no\s+tag\s+found|can'?t\s+select\s+card/i.test(joined)

  if (!uid && noTag) {
    return {
      ok: false,
      data: null,
      confidence: 'high',
      raw,
      command,
      warnings,
    }
  }

  const { protocol, protocolLabel } = detectHfProtocol(joined, chipType, sak)
  const sizeLabel = extractSizeLabel(chipType ?? joined)

  if (!uid && protocol === 'unknown') {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw,
      command,
      warnings: ['Unrecognized or empty hf search output'],
    }
  }

  if (!uid) {
    warnings.push('Tag type detected without UID/CSN/PUPI')
  }

  const summary: CardSummary = {
    band: 'hf',
    protocol,
    protocolLabel,
    uid,
    ...(atqa ? { atqa } : {}),
    ...(sak ? { sak } : {}),
    ...(manufacturer ? { manufacturer } : {}),
    ...(chipType ? { chipType } : {}),
    ...(sizeLabel ? { sizeLabel } : {}),
    ...(prng ? { prng } : {}),
    ...(magicType ? { magicType } : {}),
    ...(ndefSummary ? { ndefSummary } : {}),
  }

  return {
    ok: true,
    data: summary,
    confidence: uid && protocol !== 'unknown' ? 'high' : 'medium',
    raw,
    command,
    warnings,
  }
}

/**
 * Parses `lf search` output across EM410x, HID Prox, Indala, AWID, Viking, and T5577.
 */
export function parseLfSearch(raw: string, command = 'lf search'): ParsedResult<CardSummary> {
  const lines = cleanLines(raw)
  const joined = lines.join('\n')
  const warnings: string[] = []

  let protocol: CardProtocol = 'unknown'
  let protocolLabel = ''
  let uid = ''
  let fc: string | undefined
  let cn: string | undefined
  let wiegandFormat: string | undefined
  let rawHex: string | undefined
  let chipType: string | undefined

  for (const line of lines) {
    // Chipset detection (may accompany another protocol or stand alone for blank T5577)
    const chipMatch = line.match(/^Chipset(?:\s+detection)?\s*(?:\.{2,}|:)\s*(.+)$/i)
    if (chipMatch) {
      chipType = chipMatch[1].trim()
      continue
    }

    // EM410x
    const emIdMatch =
      line.match(/^EM\s*410x\s+ID\s+([0-9A-Fa-f]{6,16})/i) ??
      line.match(/^(?:EM\s+TAG\s+ID|Unique\s+TAG\s+ID)\s*(?:\.{2,}|:)\s*([0-9A-Fa-f]{6,16})/i)
    if (emIdMatch) {
      protocol = 'em410x'
      protocolLabel = 'EM410x'
      uid = emIdMatch[1].toUpperCase()
      continue
    }

    // HID Prox
    if (/HID\s+Prox|HID\s+H\d+|\[H\d+\s*\]/i.test(line)) {
      protocol = 'hid'
      protocolLabel = 'HID Prox'

      const hidTagId = line.match(/HID\s+Prox\s+TAG\s+ID\s*:\s*([0-9A-Fa-f]+)/i)
      if (hidTagId) uid = hidTagId[1].toUpperCase()

      const fmtBracket = line.match(/\[(H\d+)\s*\]/i)
      const fmtWord = line.match(/\b(H\d{4,6})\b/i) ?? line.match(/Format\s+Len\s*:\s*([^\s-]+)/i)
      if (fmtBracket) wiegandFormat = fmtBracket[1].toUpperCase()
      else if (fmtWord) wiegandFormat = fmtWord[1]

      const fcMatch = line.match(/\bFC\s*:\s*(\d+)/i)
      if (fcMatch) fc = fcMatch[1]

      const cnMatch = line.match(/\b(?:CN|Card)\s*:\s*(\d+)/i)
      if (cnMatch) cn = cnMatch[1]

      const rawInline = line.match(/\bRaw\s*:\s*([0-9A-Fa-f]+)/i)
      if (rawInline) rawHex = rawInline[1].toUpperCase()
      continue
    }

    // AWID
    if (/\bAWID\b/i.test(line)) {
      protocol = 'awid'
      protocolLabel = 'AWID'
      const fcMatch = line.match(/\bFC\s*:\s*(\d+)/i)
      if (fcMatch) fc = fcMatch[1]
      const cnMatch = line.match(/\b(?:CN|Card)\s*:\s*(\d+)/i)
      if (cnMatch) cn = cnMatch[1]
      const fmtMatch = line.match(/\bLen\s*:\s*(\d+)/i)
      if (fmtMatch) wiegandFormat = `${fmtMatch[1]}-bit`
      const rawInline = line.match(/\bRaw\s*:\s*([0-9A-Fa-f]+)/i)
      if (rawInline) rawHex = rawInline[1].toUpperCase()
      const wiegandInline = line.match(/\bWiegand\s*:\s*([0-9A-Fa-f]+)/i)
      if (wiegandInline && !uid) uid = wiegandInline[1].toUpperCase()
      continue
    }

    // Indala
    if (/\bIndala\b/i.test(line)) {
      protocol = 'indala'
      protocolLabel = 'Indala'
      const uidMatch = line.match(/Indala\s+(?:UID|TAG\s+ID|ID)\s*:\s*([0-9A-Fa-f]+)/i)
      if (uidMatch) uid = uidMatch[1].toUpperCase()
      const rawInline = line.match(/\bRaw\s*:\s*([0-9A-Fa-f]+)/i)
      if (rawInline) rawHex = rawInline[1].toUpperCase()
      const lenMatch = line.match(/\(len\s+(\d+)\)/i)
      if (lenMatch) wiegandFormat = `${lenMatch[1]}-bit`
      continue
    }

    // Viking
    if (/\bViking\b/i.test(line)) {
      protocol = 'viking'
      protocolLabel = 'Viking'
      const idMatch = line.match(/Viking\s+(?:TAG\s+)?ID\s*:\s*([0-9A-Fa-f]+)/i)
      if (idMatch) uid = idMatch[1].toUpperCase()
      continue
    }

    // Generic Raw / FC / CN lines following a protocol header
    const rawLine = line.match(/^Raw\s*(?:\.{2,}|:)\s*([0-9A-Fa-f]+)/i)
    if (rawLine && !rawHex) {
      rawHex = rawLine[1].toUpperCase()
      continue
    }
    const fcLine = line.match(/^FC\s*(?:\.{2,}|:)\s*(\d+)/i)
    if (fcLine && !fc) {
      fc = fcLine[1]
      continue
    }
    const cnLine = line.match(/^(?:CN|Card)\s*(?:\.{2,}|:)\s*(\d+)/i)
    if (cnLine && !cn) {
      cn = cnLine[1]
      continue
    }
  }

  // Fallback UID construction for HID/AWID/Indala when only rawHex or FC+CN is present
  if (!uid) {
    if (rawHex) uid = rawHex
    else if (fc && cn) uid = `${fc}:${cn}`
  }

  // Standalone T5577/T55xx detection when no modulated tag format matched
  if (protocol === 'unknown' && (chipType || /\bT55(?:x7|77|55|xx)\b/i.test(joined))) {
    protocol = 't5577'
    protocolLabel = 'T5577'
    chipType = chipType || 'T55xx'
  }

  const noTag =
    /no\s+known(?:\/supported)?\s+(?:125(?:\/134)?\s*khz|lf)?\s*tags?\s+found/i.test(joined) ||
    /no\s+tag\s+found/i.test(joined)

  if (protocol === 'unknown' && noTag) {
    return {
      ok: false,
      data: null,
      confidence: 'high',
      raw,
      command,
      warnings,
    }
  }

  if (protocol === 'unknown') {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw,
      command,
      warnings: ['Unrecognized or empty lf search output'],
    }
  }

  const summary: CardSummary = {
    band: 'lf',
    protocol,
    protocolLabel,
    uid,
    ...(chipType ? { chipType } : {}),
    ...(fc ? { fc } : {}),
    ...(cn ? { cn } : {}),
    ...(wiegandFormat ? { wiegandFormat } : {}),
    ...(rawHex ? { rawHex } : {}),
  }

  return {
    ok: true,
    data: summary,
    confidence: uid || protocol === 't5577' ? 'high' : 'medium',
    raw,
    command,
    warnings,
  }
}
