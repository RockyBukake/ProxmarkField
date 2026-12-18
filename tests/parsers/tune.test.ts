import { describe, expect, it } from 'vitest'
import { parseHwTune } from '@/parsers/tune'
import {
  HW_TUNE_HF_ONLY_NO_VERDICT,
  HW_TUNE_MARGINAL_AND_UNUSABLE,
  HW_TUNE_OK,
} from '../fixtures/tune'

describe('parseHwTune', () => {
  it('parses full LF + HF hw tune output with ANSI and box-drawing chars', () => {
    const res = parseHwTune(HW_TUNE_OK)
    expect(res.ok).toBe(true)
    expect(res.confidence).toBe('high')
    expect(res.data).toEqual({
      lf125v: 29.84,
      lf134v: 24.12,
      lfPeakKhz: 125.0,
      lfPeakV: 31.1,
      hf1356v: 28.45,
      lfVerdict: 'OK',
      hfVerdict: 'OK',
      lfOk: true,
      hfOk: true,
    })
  })

  it('parses marginal and unusable verdicts', () => {
    const res = parseHwTune(HW_TUNE_MARGINAL_AND_UNUSABLE)
    expect(res.ok).toBe(true)
    expect(res.data?.lfVerdict).toBe('marginal')
    expect(res.data?.hfVerdict).toBe('unusable')
    expect(res.data?.lfOk).toBe(false)
    expect(res.data?.hfOk).toBe(false)
  })

  it('infers verdict when only HF voltage is present', () => {
    const res = parseHwTune(HW_TUNE_HF_ONLY_NO_VERDICT)
    expect(res.ok).toBe(true)
    expect(res.confidence).toBe('medium')
    expect(res.data?.hf1356v).toBe(22.3)
    expect(res.data?.hfVerdict).toBe('OK')
    expect(res.data?.hfOk).toBe(true)
    expect(res.data?.lf125v).toBeNull()
    expect(res.warnings.length).toBeGreaterThan(0)
  })

  it('returns ok: false on unrecognized output', () => {
    const res = parseHwTune('error: hardware unavailable')
    expect(res.ok).toBe(false)
    expect(res.data).toBeNull()
  })
})
