import { describe, expect, it } from 'vitest'
import { parseJsonDump } from '@/parsers/dump'
import {
  DUMP_CALYPSO_14B_JSON,
  DUMP_ICLASS_JSON,
  DUMP_ISO15_JSON,
  DUMP_MFC_NESTED_MOCK_JSON,
  DUMP_MFC_V2_JSON,
  DUMP_MFU_JSON,
  DUMP_NDEF_JSON,
  DUMP_T55X7_JSON,
} from '../fixtures/dumps'

describe('parseJsonDump', () => {
  it('parses standard mfc v2 JSON dump into sectors and keys', () => {
    const res = parseJsonDump(DUMP_MFC_V2_JSON, 'hf-mf-A1B2C3D4-dump.json')
    expect(res.ok).toBe(true)
    expect(res.confidence).toBe('high')
    expect(res.data?.fileType).toBe('mfc v2')
    expect(res.data?.uid).toBe('A1B2C3D4')
    expect(res.data?.atqa).toBe('0004')
    expect(res.data?.sak).toBe('08')
    expect(res.data?.sectors).toHaveLength(2)
    expect(res.data?.sectors?.[0]).toMatchObject({
      sector: 0,
      keyA: 'FFFFFFFFFFFF',
      keyB: 'A0A1A2A3A4A5',
      accessBits: '78778800',
    })
    expect(res.data?.sectors?.[0].blocks).toHaveLength(4)
    // Sector 1 derives keys from trailer block 7 when SectorKeys omits sector 1
    expect(res.data?.sectors?.[1]).toMatchObject({
      sector: 1,
      keyA: 'D3F7D3F7D3F7',
      keyB: 'FFFFFFFFFFFF',
      accessBits: '78778800',
    })
  })

  it('parses fallback nested blocks["0"].blocks mock format', () => {
    const res = parseJsonDump(DUMP_MFC_NESTED_MOCK_JSON)
    expect(res.ok).toBe(true)
    expect(res.data?.sectors).toHaveLength(1)
    expect(res.data?.sectors?.[0].blocks).toHaveLength(4)
    expect(res.data?.sectors?.[0].accessBits).toBe('FF078069')
  })

  it('parses MFU, iCLASS, T55x7, 14B/Calypso, ISO15, and NDEF dumps', () => {
    const mfu = parseJsonDump(DUMP_MFU_JSON)
    expect(mfu.ok).toBe(true)
    expect(mfu.data?.pages).toHaveLength(4)

    const iclass = parseJsonDump(DUMP_ICLASS_JSON)
    expect(iclass.ok).toBe(true)
    expect(iclass.data?.uid).toBe('123456789ABCDEF0')
    expect(iclass.data?.rawBlocks).toHaveLength(2)

    const t55 = parseJsonDump(DUMP_T55X7_JSON)
    expect(t55.ok).toBe(true)
    expect(t55.data?.rawBlocks).toHaveLength(2)

    const calypso = parseJsonDump(DUMP_CALYPSO_14B_JSON)
    expect(calypso.ok).toBe(true)
    expect(calypso.data?.uid).toBe('AABBCCDD')

    const iso15 = parseJsonDump(DUMP_ISO15_JSON)
    expect(iso15.ok).toBe(true)
    expect(iso15.data?.uid).toBe('E004010012345678')

    const ndef = parseJsonDump(DUMP_NDEF_JSON)
    expect(ndef.ok).toBe(true)
    expect(ndef.data?.fileType).toBe('ndef')
  })

  it('never throws on invalid or non-object JSON', () => {
    const bad = parseJsonDump('{ not valid json', 'broken.json')
    expect(bad.ok).toBe(false)
    expect(bad.data).toBeNull()
    expect(bad.warnings[0]).toContain('Invalid JSON')

    const arr = parseJsonDump('[1, 2, 3]')
    expect(arr.ok).toBe(false)
    expect(arr.data).toBeNull()
  })
})
