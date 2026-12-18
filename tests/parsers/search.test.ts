import { describe, expect, it } from 'vitest'
import { parseHfSearch, parseLfSearch } from '@/parsers/search'
import {
  HF_SEARCH_14B,
  HF_SEARCH_CALYPSO,
  HF_SEARCH_DESFIRE,
  HF_SEARCH_ICLASS,
  HF_SEARCH_ISO15693,
  HF_SEARCH_MFC_1K,
  HF_SEARCH_MFC_4K,
  HF_SEARCH_NO_TAG,
  HF_SEARCH_NTAG215,
  LF_SEARCH_AWID,
  LF_SEARCH_EM410X,
  LF_SEARCH_HID_PROX,
  LF_SEARCH_INDALA,
  LF_SEARCH_NO_TAG,
  LF_SEARCH_T5577_BLANK,
  LF_SEARCH_VIKING,
} from '../fixtures/search'

describe('parseHfSearch', () => {
  it('parses MIFARE Classic 1K with ANSI, box-drawing chars, PRNG, and Magic gen', () => {
    const res = parseHfSearch(HF_SEARCH_MFC_1K)
    expect(res.ok).toBe(true)
    expect(res.confidence).toBe('high')
    expect(res.data).toMatchObject({
      band: 'hf',
      protocol: 'mfc',
      uid: 'A1 B2 C3 D4',
      atqa: '00 04',
      sak: '08',
      manufacturer: 'NXP Semiconductors',
      chipType: 'MIFARE Classic 1K',
      sizeLabel: '1K',
      prng: 'weak',
      magicType: 'Gen 1a',
    })
  })

  it('parses MIFARE Classic 4K dotted format with hard PRNG', () => {
    const res = parseHfSearch(HF_SEARCH_MFC_4K)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'hf',
      protocol: 'mfc',
      uid: 'DE AD BE EF',
      atqa: '00 02',
      sak: '18',
      sizeLabel: '4K',
      prng: 'hard',
    })
  })

  it('parses NTAG 215 under Possible types and detects NDEF summary', () => {
    const res = parseHfSearch(HF_SEARCH_NTAG215)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'hf',
      protocol: 'mfu',
      uid: '04 11 22 33 44 55 66',
      sizeLabel: '504 bytes',
      ndefSummary: 'NDEF data found (URL)',
    })
  })

  it('parses DESFire EV1', () => {
    const res = parseHfSearch(HF_SEARCH_DESFIRE)
    expect(res.ok).toBe(true)
    expect(res.data?.protocol).toBe('desfire')
    expect(res.data?.uid).toBe('04 88 77 66 55 44 33')
  })

  it('parses Calypso / Navigo ISO 14443-B card', () => {
    const res = parseHfSearch(HF_SEARCH_CALYPSO)
    expect(res.ok).toBe(true)
    expect(res.data?.protocol).toBe('calypso')
    expect(res.data?.uid).toBe('12 34 56 78')
  })

  it('parses generic ISO 14443-B card', () => {
    const res = parseHfSearch(HF_SEARCH_14B)
    expect(res.ok).toBe(true)
    expect(res.data?.protocol).toBe('iso14443b')
    expect(res.data?.uid).toBe('AA BB CC DD')
  })

  it('parses iCLASS CSN', () => {
    const res = parseHfSearch(HF_SEARCH_ICLASS)
    expect(res.ok).toBe(true)
    expect(res.data?.protocol).toBe('iclass')
    expect(res.data?.uid).toBe('12 34 56 78 9A BC DE F0')
  })

  it('parses ISO 15693 tag', () => {
    const res = parseHfSearch(HF_SEARCH_ISO15693)
    expect(res.ok).toBe(true)
    expect(res.data?.protocol).toBe('iso15693')
    expect(res.data?.uid).toBe('E0 04 01 00 12 34 56 78')
  })

  it('handles no-tag-found with ok: false and high confidence', () => {
    const res = parseHfSearch(HF_SEARCH_NO_TAG)
    expect(res).toMatchObject({ ok: false, data: null, confidence: 'high', command: 'hf search' })
  })

  it('gracefully falls back on malformed output', () => {
    const res = parseHfSearch('random garbage output')
    expect(res.ok).toBe(false)
    expect(res.data).toBeNull()
    expect(res.confidence).toBe('low')
  })
})

describe('parseLfSearch', () => {
  it('parses EM410x', () => {
    const res = parseLfSearch(LF_SEARCH_EM410X)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'lf',
      protocol: 'em410x',
      protocolLabel: 'EM410x',
      uid: '0F0368568B',
    })
  })

  it('parses HID Prox with format, FC, CN, and Raw hex', () => {
    const res = parseLfSearch(LF_SEARCH_HID_PROX)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'lf',
      protocol: 'hid',
      wiegandFormat: 'H10301',
      fc: '113',
      cn: '12345',
      rawHex: '00000000002006E22F12',
      uid: '00000000002006E22F12',
    })
  })

  it('parses Indala', () => {
    const res = parseLfSearch(LF_SEARCH_INDALA)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'lf',
      protocol: 'indala',
      uid: '12345678',
      wiegandFormat: '26-bit',
      rawHex: 'A0000000A0002021',
    })
  })

  it('parses AWID', () => {
    const res = parseLfSearch(LF_SEARCH_AWID)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'lf',
      protocol: 'awid',
      fc: '123',
      cn: '45678',
      wiegandFormat: '26-bit',
      rawHex: '010E829140111111',
    })
  })

  it('parses Viking', () => {
    const res = parseLfSearch(LF_SEARCH_VIKING)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'lf',
      protocol: 'viking',
      uid: '0A1B2C3D',
    })
  })

  it('detects standalone T5577 blank chipset even when no modulated format matched', () => {
    const res = parseLfSearch(LF_SEARCH_T5577_BLANK)
    expect(res.ok).toBe(true)
    expect(res.data).toMatchObject({
      band: 'lf',
      protocol: 't5577',
      chipType: 'T55xx',
    })
  })

  it('handles no-tag-found cleanly', () => {
    const res = parseLfSearch(LF_SEARCH_NO_TAG)
    expect(res).toMatchObject({ ok: false, data: null, confidence: 'high' })
  })

  it('handles malformed LF output cleanly', () => {
    const res = parseLfSearch('')
    expect(res).toMatchObject({ ok: false, data: null, confidence: 'low' })
  })
})
