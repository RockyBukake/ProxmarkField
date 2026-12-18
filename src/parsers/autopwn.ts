import { stripAnsi } from '@/utils/ansi'
import type { AutopwnSummary, ParsedResult, ReaderAttackResult } from './types'

function cleanLines(raw: string): string[] {
  return stripAnsi(raw)
    .replace(/\r\n/g, '\n')
    .split('\n')
    .map((line) =>
      line
        .replace(/^[\s\u2502\u251c\u2514\u2500]+/u, '')
        .replace(/^\[[=+!*?-]\]\s*/, '')
        .trim(),
    )
    .filter(Boolean)
}

function inferKeysTotalFromCardType(cardType: string): number {
  const lower = cardType.toLowerCase()
  if (lower.includes('4k')) return 80
  if (lower.includes('2k')) return 64
  if (lower.includes('mini')) return 10
  if (lower.includes('1k')) return 32
  return 0
}

/**
 * Parses `hf mf autopwn` command output into key recovery counts and dump paths.
 */
export function parseAutopwnOutput(raw: string): ParsedResult<AutopwnSummary> {
  const command = 'hf mf autopwn'
  const lines = cleanLines(raw)
  const joined = lines.join('\n')
  const warnings: string[] = []

  let uid = ''
  let cardType = ''
  let keysFound = 0
  let keysTotal = 0
  let explicitFoundCount = false
  let dumpJsonFile: string | undefined
  let dumpBinFile: string | undefined
  let keyFile: string | undefined
  let completed = false

  const discoveredKeys = new Set<string>()

  for (const line of lines) {
    const uidMatch = line.match(/^(?:Target\s+)?UID\s*(?:\.{2,}|:)\s*([0-9A-Fa-f ]+)/i)
    if (uidMatch && !uid) {
      uid = uidMatch[1].trim().toUpperCase()
      continue
    }

    const typeMatch = line.match(
      /(?:Executing\s+autopwn\s+on|Card\s+type|Target\s+type|TYPE)\s*(?:\.{2,}|:)?\s*(MIFARE[^\n]+)/i,
    )
    if (typeMatch && !cardType) {
      cardType = typeMatch[1].trim()
    }

    // e.g. `Sector 0 key A... FFFFFFFFFFFF (found)`
    const secKeyMatch = line.match(
      /Sector\s+(\d+)\s+key\s+([AB])\s*(?:\.{2,}|:)\s*([0-9A-Fa-f]{12})(?:\s*\(found\))?/i,
    )
    if (secKeyMatch) {
      discoveredKeys.add(`${secKeyMatch[1]}:${secKeyMatch[2].toUpperCase()}`)
      continue
    }

    // e.g. table row `| 000 | FFFFFFFFFFFF | ... |`
    const tableRow = line.match(
      /^\|?\s*(\d{1,3})\s*\|\s*([0-9A-Fa-f]{12})\s*\|\s*(?:1|0|found|ok)?\s*\|\s*([0-9A-Fa-f]{12})?/i,
    )
    if (tableRow) {
      if (tableRow[2]) discoveredKeys.add(`${Number(tableRow[1])}:A`)
      if (tableRow[3]) discoveredKeys.add(`${Number(tableRow[1])}:B`)
      continue
    }

    // e.g. `Found 4/4 sector keys` or `Found keys: 32 / 32`
    const foundMatch = line.match(/Found\s+(\d+)\s*\/\s*(\d+)\s+(?:sector\s+)?keys?/i)
    if (foundMatch) {
      keysFound = Number(foundMatch[1])
      keysTotal = Number(foundMatch[2])
      explicitFoundCount = true
      continue
    }

    // Saved file references
    const fileMatches = line.matchAll(/([^\s"'`]+\.(?:json|bin|eml))/gi)
    for (const fm of fileMatches) {
      const file = fm[1]
      const lower = file.toLowerCase()
      if (lower.endsWith('.json') && !dumpJsonFile) dumpJsonFile = file
      else if (lower.includes('key') && lower.endsWith('.bin') && !keyFile) keyFile = file
      else if (lower.endsWith('.bin') && !dumpBinFile) dumpBinFile = file
    }

    if (/dump\s+saved|saved\s+(?:to|json|binary|dump)|finished|done!/i.test(line)) {
      completed = true
    }
  }

  if (!explicitFoundCount) {
    keysFound = discoveredKeys.size
    keysTotal = inferKeysTotalFromCardType(cardType) || keysFound
  }

  // Fallback UID from dump filename like `hf-mf-A1B2C3D4-dump.bin`
  if (!uid) {
    const fileForUid = dumpJsonFile ?? dumpBinFile ?? keyFile ?? ''
    const fileUid = fileForUid.match(/hf-mf-([0-9A-Fa-f]{8,14})-/i)
    if (fileUid) uid = fileUid[1].toUpperCase()
  }

  if (!completed && keysTotal > 0 && keysFound === keysTotal) {
    completed = true
  }

  const hasAutopwnSignals = Boolean(
    uid ||
      cardType ||
      keysFound > 0 ||
      dumpJsonFile ||
      dumpBinFile ||
      keyFile ||
      /autopwn/i.test(joined),
  )

  if (!hasAutopwnSignals) {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw,
      command: 'hf mf autopwn',
      warnings: ['Unrecognized or empty autopwn output'],
    }
  }

  if (/abort|error|failed|can'?t\s+select/i.test(joined) && !completed && keysFound === 0) {
    warnings.push('Autopwn did not complete')
  }

  return {
    ok: true,
    data: {
      uid,
      cardType: cardType || 'MIFARE Classic',
      keysFound,
      keysTotal,
      ...(dumpJsonFile ? { dumpJsonFile } : {}),
      ...(dumpBinFile ? { dumpBinFile } : {}),
      ...(keyFile ? { keyFile } : {}),
      completed,
    },
    confidence: uid || keysFound > 0 || dumpBinFile || dumpJsonFile ? 'high' : 'medium',
    raw,
    command,
    warnings,
  }
}

/**
 * Parses `hf mf mfkey32` / `hf mf hardnested` / reader-attack output for recovered keys.
 */
export function parseMfkey32Output(raw: string): ParsedResult<ReaderAttackResult> {
  const command = 'hf mf mfkey32'
  const lines = cleanLines(raw)
  const joined = lines.join('\n')
  const warnings: string[] = []

  let uid = ''
  const keys: Array<{ sector: number; keyType: 'A' | 'B'; key: string }> = []
  const seen = new Set<string>()

  const addKey = (sector: number, keyType: 'A' | 'B', key: string) => {
    const norm = key.toUpperCase()
    const sig = `${sector}:${keyType}:${norm}`
    if (!seen.has(sig)) {
      seen.add(sig)
      keys.push({ sector, keyType, key: norm })
    }
  }

  for (const line of lines) {
    const uidMatch = line.match(/^UID\s*(?:\.{2,}|:)\s*([0-9A-Fa-f ]+)/i)
    if (uidMatch && !uid) {
      uid = uidMatch[1].trim().toUpperCase()
      continue
    }

    // `Sector 0 key A : FFFFFFFFFFFF` or `Sector 0 key A... FFFFFFFFFFFF`
    const secKeyMatch = line.match(
      /Sector\s+(\d+)\s+(?:key\s+)?([AB])\s*(?:\.{2,}|:)\s*\[?([0-9A-Fa-f]{12})\]?/i,
    )
    if (secKeyMatch) {
      addKey(Number(secKeyMatch[1]), secKeyMatch[2].toUpperCase() as 'A' | 'B', secKeyMatch[3])
      continue
    }

    // Table format: `00 | A | FFFFFFFFFFFF`
    const pipeMatch = line.match(/^(\d+)\s*\|\s*([AB])\s*\|\s*([0-9A-Fa-f]{12})/i)
    if (pipeMatch) {
      addKey(Number(pipeMatch[1]), pipeMatch[2].toUpperCase() as 'A' | 'B', pipeMatch[3])
      continue
    }

    // `Found Key: [FFFFFFFFFFFF]` (without explicit sector -> sector 0, keyType 'A' default or parsed)
    const foundKeyMatch = line.match(/Found\s+Key\s*:\s*\[?([0-9A-Fa-f]{12})\]?/i)
    if (foundKeyMatch) {
      const secInline = line.match(/sec(?:tor)?\s*(\d+)/i)
      const typeInline = line.match(/key\s*([AB])/i)
      addKey(
        secInline ? Number(secInline[1]) : 0,
        (typeInline ? typeInline[1].toUpperCase() : 'A') as 'A' | 'B',
        foundKeyMatch[1],
      )
    }
  }

  const hasAttackContext =
    keys.length > 0 || /mfkey32|no\s+keys?\s+found|reader\s+attack/i.test(joined)

  if (!hasAttackContext) {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw,
      command,
      warnings: ['Unrecognized or empty mfkey32 output'],
    }
  }

  if (keys.length === 0) {
    warnings.push('No keys recovered')
    return {
      ok: false,
      data: { uid, keys: [], hits: 0 },
      confidence: 'high',
      raw,
      command,
      warnings,
    }
  }

  return {
    ok: true,
    data: {
      uid,
      keys,
      hits: keys.length,
    },
    confidence: 'high',
    raw,
    command,
    warnings,
  }
}

/**
 * Parses `hf mfu ndefread` / `hf mf ndefread` NDEF record output.
 */
export function parseNdefOutput(
  raw: string,
): ParsedResult<{ records: Array<{ type: string; value: string }> }> {
  const command = 'hf mfu ndefread'
  const lines = cleanLines(raw)
  const joined = lines.join('\n')
  const warnings: string[] = []

  const records: Array<{ type: string; value: string }> = []
  let currentType = ''

  for (const line of lines) {
    // Compact single-line format: `Record #1: URI - https://example.com`
    const compactMatch = line.match(/^Record\s*#?\d+\s*:\s*([A-Za-z0-9_ /]+?)\s*-\s*(.+)$/i)
    if (compactMatch) {
      records.push({ type: compactMatch[1].trim(), value: compactMatch[2].trim() })
      currentType = ''
      continue
    }

    const typeMatch = line.match(/^Type\s*(?:\.{2,}|:)\s*(.+)$/i)
    if (typeMatch) {
      const rawType = typeMatch[1].trim()
      const paren = rawType.match(/\(([^)]+)\)/)
      currentType = paren ? paren[1].trim() : rawType
      continue
    }

    const payloadMatch = line.match(/^(?:Payload|Text|URI|URL|Value|Data)\s*(?:\.{2,}|:)\s*(.+)$/i)
    if (payloadMatch) {
      const fieldName = line.split(/[:.]/)[0].trim()
      const value = payloadMatch[1].trim()
      const type =
        currentType ||
        (/^(?:uri|url)$/i.test(fieldName) ? 'URI' : /^text$/i.test(fieldName) ? 'Text' : 'Data')
      records.push({ type, value })
      currentType = ''
      continue
    }
  }

  if (records.length === 0) {
    const noNdef = /no\s+ndef|ndef\s+not\s+found|empty\s+ndef/i.test(joined)
    return {
      ok: false,
      data: noNdef ? { records: [] } : null,
      confidence: noNdef ? 'high' : 'low',
      raw,
      command,
      warnings: noNdef ? [] : ['No NDEF records found'],
    }
  }

  return {
    ok: true,
    data: { records },
    confidence: 'high',
    raw,
    command,
    warnings,
  }
}
