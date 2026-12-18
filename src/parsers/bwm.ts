import { stripAnsi } from '@/utils/ansi'
import type { BwmInfo, ParsedResult } from './types'

function cleanLines(text?: string): string[] {
  if (!text) return []
  return stripAnsi(text)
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

function parseBoolToken(val: string): boolean | null {
  const lower = val.trim().toLowerCase()
  if (/^(?:on|yes|true|enabled|active|1)\b/.test(lower)) return true
  if (/^(?:off|no|false|disabled|inactive|0)\b/.test(lower)) return false
  return null
}

function parseDurationSeconds(val: string): number | null {
  const trimmed = val.trim().toLowerCase()
  if (/^(?:off|disabled|never|none)\b/.test(trimmed)) return 0
  const minMatch = trimmed.match(/(\d+)\s*(?:m|min|mins|minutes?)\b/)
  if (minMatch) return Number(minMatch[1]) * 60
  const secMatch = trimmed.match(/(\d+)\s*(?:s|sec|secs|seconds?)?\b/)
  if (secMatch) return Number(secMatch[1])
  return null
}

/**
 * Parses BWM wireless bridge outputs (`info`, `wifi`, `ble`, `idle` subcommands).
 */
export function parseBwmOutputs(parts: {
  info?: string
  wifi?: string
  ble?: string
  idle?: string
}): ParsedResult<BwmInfo> {
  const raw = [parts.info, parts.wifi, parts.ble, parts.idle].filter(Boolean).join('\n\n')
  const command = 'bwm'
  const warnings: string[] = []
  const info: BwmInfo = {}

  const parseKvLines = (lines: string[]) =>
    lines
      .map((line) => line.match(/^([A-Za-z][A-Za-z0-9 /_.-]{1,36}?)\s*(?:\.{2,}|:)\s*(.+)$/))
      .filter((m): m is RegExpMatchArray => Boolean(m))
      .map((m) => ({ key: m[1].trim().toLowerCase(), val: m[2].trim() }))

  for (const { key, val } of parseKvLines(cleanLines(parts.info))) {
    if (key.includes('chip') || key === 'mcu' || key === 'target') info.chip = val
    else if (key.includes('uptime')) info.uptime = val
    else if (key.includes('heap')) info.heapFree = val
  }

  for (const { key, val } of parseKvLines(cleanLines(parts.wifi))) {
    if (key === 'state' || key === 'status' || key === 'wifi' || key === 'mode') {
      info.wifiState = val
    } else if (key === 'ip' || key === 'ipv4' || key.includes('address')) {
      info.wifiIp = val
    }
  }
  // Inline IPv4 fallback in wifi output
  if (!info.wifiIp && parts.wifi) {
    const ipMatch = stripAnsi(parts.wifi).match(/\b(\d{1,3}(?:\.\d{1,3}){3})\b/)
    if (ipMatch) info.wifiIp = ipMatch[1]
  }

  for (const { key, val } of parseKvLines(cleanLines(parts.ble))) {
    if (key === 'ble' || key === 'bluetooth' || key === 'state' || key === 'status' || key === 'enabled') {
      const b = parseBoolToken(val)
      if (b !== null) info.bleEnabled = b
      else if (/advertising|connected|ready/i.test(val)) info.bleEnabled = true
    } else if (key === 'name' || key.includes('device name') || key.includes('adv name')) {
      info.bleName = val
    } else if (key.includes('pairing') || key.includes('bond') || key.includes('passkey')) {
      info.blePairing = val
    } else if (key.includes('tx') || key.includes('power')) {
      info.bleTxPower = val
    }
  }

  for (const { key, val } of parseKvLines(cleanLines(parts.idle))) {
    if (key.includes('idle') || key.includes('timeout')) {
      info.idleTimeoutSec = parseDurationSeconds(val)
    } else if (key.includes('unplug')) {
      info.unplugOff = parseBoolToken(val)
    } else if (key.includes('power save') || key.includes('powersave') || key.includes('sleep')) {
      info.powerSave = parseBoolToken(val)
    }
  }

  const hasAnyField = Object.keys(info).length > 0
  if (!hasAnyField) {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw,
      command,
      warnings: ['No BWM status fields recognized'],
    }
  }

  return {
    ok: true,
    data: info,
    confidence: 'high',
    raw,
    command,
    warnings,
  }
}
