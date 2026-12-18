import { describe, expect, it } from 'vitest'
import { parseAutopwnOutput, parseMfkey32Output, parseNdefOutput } from '@/parsers/autopwn'
import {
  AUTOPWN_COMPLETE,
  AUTOPWN_PARTIAL,
  MFKEY32_EMPTY,
  MFKEY32_SUCCESS,
  NDEF_EMPTY,
  NDEF_MULTI,
} from '../fixtures/autopwn'

describe('autopwn, mfkey32, and ndef parsers', () => {
  it('parses completed hf mf autopwn output with dump/key files', () => {
    const res = parseAutopwnOutput(AUTOPWN_COMPLETE)
    expect(res.ok).toBe(true)
    expect(res.data).toEqual({
      uid: 'A1 B2 C3 D4',
      cardType: 'MIFARE Classic 1K',
      keysFound: 32,
      keysTotal: 32,
      dumpBinFile: 'hf-mf-A1B2C3D4-dump.bin',
      dumpJsonFile: 'hf-mf-A1B2C3D4-dump.json',
      keyFile: 'hf-mf-A1B2C3D4-key.bin',
      completed: true,
    })
  })

  it('parses partial/aborted autopwn output', () => {
    const res = parseAutopwnOutput(AUTOPWN_PARTIAL)
    expect(res.ok).toBe(true)
    expect(res.data?.keysFound).toBe(2)
    expect(res.data?.keysTotal).toBe(32)
    expect(res.data?.completed).toBe(false)
  })

  it('parses mfkey32 recovered keys', () => {
    const res = parseMfkey32Output(MFKEY32_SUCCESS)
    expect(res.ok).toBe(true)
    expect(res.data).toEqual({
      uid: 'A1 B2 C3 D4',
      hits: 3,
      keys: [
        { sector: 0, keyType: 'A', key: 'FFFFFFFFFFFF' },
        { sector: 1, keyType: 'B', key: 'A0A1A2A3A4A5' },
        { sector: 2, keyType: 'A', key: 'D3F7D3F7D3F7' },
      ],
    })
  })

  it('handles mfkey32 with no keys found', () => {
    const res = parseMfkey32Output(MFKEY32_EMPTY)
    expect(res.ok).toBe(false)
    expect(res.data).toEqual({ uid: '', keys: [], hits: 0 })
  })

  it('parses multi-record NDEF output', () => {
    const res = parseNdefOutput(NDEF_MULTI)
    expect(res.ok).toBe(true)
    expect(res.data?.records).toEqual([
      { type: 'URI', value: 'https://proxmark.org' },
      { type: 'Text', value: 'Proxmark Field' },
    ])
  })

  it('handles empty NDEF output gracefully', () => {
    const res = parseNdefOutput(NDEF_EMPTY)
    expect(res.ok).toBe(false)
    expect(res.data).toEqual({ records: [] })
  })
})
