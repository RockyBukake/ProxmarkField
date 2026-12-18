import { describe, expect, it } from 'vitest'
import { parseHf14aInfo, parseLfT55xxDetect } from '@/parsers/blank'
import {
  HF_14A_GEN1A,
  HF_14A_GEN2,
  HF_14A_GEN3,
  HF_14A_GEN4,
  HF_14A_NON_MAGIC,
  HF_14A_NO_TAG,
  LF_T55XX_LOCKED,
  LF_T55XX_NO_TAG,
  LF_T55XX_UNLOCKED,
} from '../fixtures/blank'

describe('blank card parsers', () => {
  it('identifies Magic Gen1a, Gen2, Gen3, and Gen4 cards as writable', () => {
    const g1 = parseHf14aInfo(HF_14A_GEN1A)
    expect(g1.ok).toBe(true)
    expect(g1.data).toMatchObject({
      band: 'hf',
      writable: true,
      magicGen: 'gen1a',
      currentUid: 'A1 B2 C3 D4',
      prng: 'weak',
    })
    expect(g1.data?.recommendedCloneCmd).toContain('cload')

    const g2 = parseHf14aInfo(HF_14A_GEN2)
    expect(g2.data?.magicGen).toBe('gen2')
    expect(g2.data?.writable).toBe(true)
    expect(g2.data?.prng).toBe('static')

    const g3 = parseHf14aInfo(HF_14A_GEN3)
    expect(g3.data?.magicGen).toBe('gen3')
    expect(g3.data?.writable).toBe(true)

    const g4 = parseHf14aInfo(HF_14A_GEN4)
    expect(g4.data?.magicGen).toBe('gen4')
    expect(g4.data?.writable).toBe(true)
  })

  it('marks standard non-magic MIFARE Classic as non-writable', () => {
    const res = parseHf14aInfo(HF_14A_NON_MAGIC)
    expect(res.ok).toBe(true)
    expect(res.data?.writable).toBe(false)
    expect(res.data?.magicGen).toBe('none')
    expect(res.data?.prng).toBe('hard')
  })

  it('handles missing HF card gracefully', () => {
    const res = parseHf14aInfo(HF_14A_NO_TAG)
    expect(res.ok).toBe(false)
    expect(res.data).toBeNull()
  })

  it('parses unlocked T55x7 chip', () => {
    const res = parseLfT55xxDetect(LF_T55XX_UNLOCKED)
    expect(res.ok).toBe(true)
    expect(res.data).toEqual({
      band: 'lf',
      writable: true,
      chipLabel: 'T55x7',
      magicGen: 't5577',
      passwordProtected: false,
      modulation: 'ASK',
      recommendedCloneCmd: 'lf em 410x clone --id <id>',
    })
  })

  it('parses password-locked T55x7 chip as not directly writable', () => {
    const res = parseLfT55xxDetect(LF_T55XX_LOCKED)
    expect(res.ok).toBe(true)
    expect(res.data?.writable).toBe(false)
    expect(res.data?.passwordProtected).toBe(true)
    expect(res.data?.modulation).toBe('FSK2a')
    expect(res.data?.recommendedCloneCmd).toContain('wipe -p')
  })

  it('handles missing T55xx tag cleanly', () => {
    const res = parseLfT55xxDetect(LF_T55XX_NO_TAG)
    expect(res.ok).toBe(false)
    expect(res.data).toBeNull()
  })
})
