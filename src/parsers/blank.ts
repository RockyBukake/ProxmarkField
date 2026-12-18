import { stripAnsi } from '@/utils/ansi'
import { parseHfSearch } from './search'
import type { BlankInfo, MagicGen, ParsedResult } from './types'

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

function detectMagicGen(text: string): MagicGen {
  if (/magic\s+capabilities\s*(?:\.{2,}|:)\s*(?:none|no)\b/i.test(text)) return 'none'
  if (/gen\s*4|\bgdm\b|\buscuid\b/i.test(text)) return 'gen4'
  if (/gen\s*3|magic.*\bapdu\b|\bapdu\b.*magic/i.test(text)) return 'gen3'
  if (/gen\s*2|\bcuid\b|directwrite|\bfuid\b/i.test(text)) return 'gen2'
  if (/gen\s*1a|chinese\s+magic|magic\s+wakeup/i.test(text)) return 'gen1a'
  return 'none'
}

function recommendedHfCloneCmd(magicGen: MagicGen): string | undefined {
  switch (magicGen) {
    case 'gen1a':
      return 'hf mf cload -f <dump>'
    case 'gen2':
      return 'hf mf restore --1k -f <dump>'
    case 'gen3':
      return 'hf mf gen3uid -u <uid>'
    case 'gen4':
      return 'hf mf gdmsetblk'
    default:
      return undefined
  }
}

/**
 * Parses `hf 14a info` output to determine blank / magic card suitability for cloning.
 */
export function parseHf14aInfo(raw: string): ParsedResult<BlankInfo> {
  const command = 'hf 14a info'
  const clean = stripAnsi(raw).replace(/\r\n/g, '\n')
  const searchRes = parseHfSearch(raw, command)

  if (!searchRes.ok || !searchRes.data) {
    return {
      ok: false,
      data: null,
      confidence: searchRes.confidence,
      raw,
      command,
      warnings: searchRes.warnings,
    }
  }

  const card = searchRes.data
  const magicGen = detectMagicGen(`${card.magicType ?? ''}\n${clean}`)
  const writable = magicGen !== 'none'
  const recommendedCloneCmd = recommendedHfCloneCmd(magicGen)

  const blankInfo: BlankInfo = {
    band: 'hf',
    writable,
    chipLabel: card.chipType || card.magicType || card.protocolLabel,
    magicGen,
    ...(card.uid ? { currentUid: card.uid } : {}),
    ...(card.prng ? { prng: card.prng } : {}),
    ...(recommendedCloneCmd ? { recommendedCloneCmd } : {}),
  }

  return {
    ok: true,
    data: blankInfo,
    confidence: searchRes.confidence,
    raw,
    command,
    warnings: searchRes.warnings,
  }
}

/**
 * Parses `lf t55xx detect` output to determine blank T55x7/T5555 status and lock state.
 */
export function parseLfT55xxDetect(raw: string): ParsedResult<BlankInfo> {
  const command = 'lf t55xx detect'
  const lines = cleanLines(raw)
  const joined = lines.join('\n')
  const warnings: string[] = []

  let chipLabel = ''
  let modulation: string | undefined
  let passwordProtected: boolean | undefined

  for (const line of lines) {
    const kv = line.match(/^([A-Za-z][A-Za-z0-9 /_.-]{1,36}?)\s*(?:\.{2,}|:)\s*(.+)$/)
    if (!kv) continue
    const key = kv[1].trim().toLowerCase()
    const val = kv[2].trim()

    if ((key === 'chip type' || key === 'chip' || key === 'chipset') && !chipLabel) {
      chipLabel = val
    } else if (key === 'modulation' && !modulation) {
      modulation = val
    } else if (key.includes('password')) {
      if (/^(?:yes|true|set|enabled|1)\b/i.test(val)) passwordProtected = true
      else if (/^(?:no|false|none|disabled|0)\b/i.test(val)) passwordProtected = false
    }
  }

  if (!chipLabel) {
    const inlineChip = joined.match(/\b(T55x7|T5577|T5555|T55xx|Q5)\b/i)
    if (inlineChip && !/no\s+t55xx|could\s+not\s+detect/i.test(joined)) {
      chipLabel = inlineChip[1]
    }
  }

  if (/password\s+protected/i.test(joined)) {
    passwordProtected = true
  }

  const notDetected =
    /could\s+not\s+detect|no\s+t55xx\s+tag\s+found|no\s+chip\s+detected/i.test(joined)

  if (!chipLabel && notDetected) {
    return {
      ok: false,
      data: null,
      confidence: 'high',
      raw,
      command,
      warnings,
    }
  }

  if (!chipLabel) {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw,
      command,
      warnings: ['Unrecognized or empty lf t55xx detect output'],
    }
  }

  const isLocked = passwordProtected === true
  if (isLocked) {
    warnings.push('T55xx chip appears password protected')
  }

  const blankInfo: BlankInfo = {
    band: 'lf',
    writable: !isLocked,
    chipLabel,
    magicGen: 't5577',
    ...(passwordProtected !== undefined ? { passwordProtected } : {}),
    ...(modulation ? { modulation } : {}),
    recommendedCloneCmd: isLocked
      ? 'lf t55xx wipe -p <password>'
      : 'lf em 410x clone --id <id>',
  }

  return {
    ok: true,
    data: blankInfo,
    confidence: 'high',
    raw,
    command,
    warnings,
  }
}
