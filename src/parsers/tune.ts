import { stripAnsi } from '@/utils/ansi'
import type { ParsedResult, TuneInfo } from './types'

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

function classifyVerdict(line: string): string {
  const lower = line.toLowerCase()
  if (lower.includes('not ok') || lower.includes('unusable') || lower.includes('bad') || lower.includes('fault')) {
    return 'unusable'
  }
  if (lower.includes('marginal') || lower.includes('weak') || lower.includes('low')) {
    return 'marginal'
  }
  if (/\bok\b/.test(lower) || lower.includes('good')) {
    return 'OK'
  }
  return ''
}

function inferVerdict(voltage: number | null): string {
  if (voltage === null) return 'unknown'
  if (voltage >= 10) return 'OK'
  if (voltage >= 3) return 'marginal'
  return 'unusable'
}

/**
 * Parses `hw tune` antenna voltage measurements and health verdicts.
 */
export function parseHwTune(raw: string, command = 'hw tune'): ParsedResult<TuneInfo> {
  const lines = cleanLines(raw)
  const warnings: string[] = []

  let lf125v: number | null = null
  let lf134v: number | null = null
  let lfPeakKhz: number | null = null
  let lfPeakV: number | null = null
  let hf1356v: number | null = null
  let lfVerdict = ''
  let hfVerdict = ''

  for (const line of lines) {
    // LF antenna: 29.84 V - 125.00 kHz  (or @ 125.00 kHz, or 125 kHz: 29.84 V)
    const lfMatch =
      line.match(/LF\s+antenna\s*:\s*(\d+(?:\.\d+)?)\s*V\s*[-@]\s*(\d+(?:\.\d+)?)\s*kHz/i) ??
      line.match(/(\d+(?:\.\d+)?)\s*kHz\s*:\s*(\d+(?:\.\d+)?)\s*V/i)
    if (lfMatch) {
      let v: number
      let khz: number
      if (/kHz\s*:/i.test(line) && !/LF\s+antenna/i.test(line)) {
        khz = Number(lfMatch[1])
        v = Number(lfMatch[2])
      } else {
        v = Number(lfMatch[1])
        khz = Number(lfMatch[2])
      }
      if (Math.abs(khz - 125) <= 3) lf125v = v
      else if (Math.abs(khz - 134.2) <= 3 || Math.abs(khz - 134.8) <= 3 || Math.round(khz) === 134) {
        lf134v = v
      }
      continue
    }

    // LF optimal: 31.10 V - 125.00 kHz
    const optimalMatch = line.match(
      /LF\s+(?:optimal|peak)\s*:\s*(\d+(?:\.\d+)?)\s*V\s*[-@]\s*(\d+(?:\.\d+)?)\s*kHz/i,
    )
    if (optimalMatch) {
      lfPeakV = Number(optimalMatch[1])
      lfPeakKhz = Number(optimalMatch[2])
      continue
    }

    // HF antenna: 28.45 V - 13.56 MHz
    const hfMatch =
      line.match(/HF\s+antenna\s*:\s*(\d+(?:\.\d+)?)\s*V(?:\s*[-@]\s*13\.56\s*MHz)?/i) ??
      line.match(/13\.56\s*MHz\s*:\s*(\d+(?:\.\d+)?)\s*V/i)
    if (hfMatch) {
      hf1356v = Number(hfMatch[1])
      continue
    }

    // Verdicts
    if (/LF\s+antenna\s+is\b/i.test(line)) {
      const verdict = classifyVerdict(line)
      if (verdict) lfVerdict = verdict
      continue
    }
    if (/HF\s+antenna\s+is\b/i.test(line)) {
      const verdict = classifyVerdict(line)
      if (verdict) hfVerdict = verdict
      continue
    }
  }

  const hasAnyMeasurement =
    lf125v !== null ||
    lf134v !== null ||
    lfPeakV !== null ||
    hf1356v !== null ||
    Boolean(lfVerdict) ||
    Boolean(hfVerdict)

  if (!hasAnyMeasurement) {
    return {
      ok: false,
      data: null,
      confidence: 'low',
      raw,
      command,
      warnings: ['No antenna tuning measurements found'],
    }
  }

  if (!lfVerdict) {
    const refLf = lfPeakV ?? lf125v ?? lf134v
    lfVerdict = inferVerdict(refLf)
    if (refLf !== null) warnings.push('LF verdict inferred from measured voltage')
  }
  if (!hfVerdict) {
    hfVerdict = inferVerdict(hf1356v)
    if (hf1356v !== null) warnings.push('HF verdict inferred from measured voltage')
  }

  const lfOk = lfVerdict.toLowerCase() === 'ok'
  const hfOk = hfVerdict.toLowerCase() === 'ok'

  return {
    ok: true,
    data: {
      lf125v,
      lf134v,
      lfPeakKhz,
      lfPeakV,
      hf1356v,
      lfVerdict,
      hfVerdict,
      lfOk,
      hfOk,
    },
    confidence: lf125v !== null && hf1356v !== null ? 'high' : 'medium',
    raw,
    command,
    warnings,
  }
}
