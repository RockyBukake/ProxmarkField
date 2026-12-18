import { stripAnsi } from '@/utils/ansi'
import type { BatteryInfo, ChargingState } from './types'

export interface DeviceInfo {
  firmware: string
  bootrom: string
  target: string
  hardware: string
  mcu: string
  protocol: string
  fpga: string
  bluetooth: string
  client: string
  raw: string
}

const EMPTY: DeviceInfo = {
  firmware: '',
  bootrom: '',
  target: '',
  hardware: '',
  mcu: '',
  protocol: '',
  fpga: '',
  bluetooth: '',
  client: '',
  raw: '',
}

function classify(label: string): keyof Omit<DeviceInfo, 'raw'> | null {
  const normalized = label.toLowerCase()
  if (normalized === 'device' || normalized.includes('hardware')) return 'hardware'
  if (normalized.includes('firmware') || normalized === 'os') return 'firmware'
  if (normalized.includes('bootrom') || normalized.includes('boot')) return 'bootrom'
  if (normalized.includes('target')) return 'target'
  if (normalized.includes('mcu') || normalized.includes('microcontroller')) return 'mcu'
  if (normalized.includes('protocol')) return 'protocol'
  if (normalized.includes('fpga')) return 'fpga'
  if (normalized.includes('bluetooth') || normalized.includes('ble')) return 'bluetooth'
  if (normalized.includes('client')) return 'client'
  return null
}

function cleanLine(line: string): string {
  return stripAnsi(line)
    .replace(/^[\s\u2502\u251c\u2514\u2500]+/u, '')
    .replace(/^\[[=+!*?-]\]\s*/, '')
    .trim()
}

const MODEL_CODE = /^(?:PM3\s+)?(?:RDV4|GENERIC|ULTIMATE|ICOPYX|PM5(?:_BWM)?|PROXSPACE)[A-Z0-9_ -]*$/i

/**
 * The client prints human-oriented identification output. Rather than pinning
 * one firmware format, scan for labelled values and keep the first useful hit.
 */
export function parseDeviceInfo(versionOutput: string, statusOutput: string): DeviceInfo {
  const combinedRaw = [versionOutput, statusOutput].filter(Boolean).join('\n\n')
  const cleanRaw = stripAnsi(combinedRaw).replace(/\r\n/g, '\n')
  const info: DeviceInfo = { ...EMPTY, raw: combinedRaw }
  const lines = cleanRaw.split('\n')
  let section = ''

  for (const rawLine of lines) {
    const line = cleanLine(rawLine)
    if (!line) continue

    const heading = line.match(/^\[([^\]]+)\]$/)
    if (heading) {
      section = heading[1].trim().toLowerCase()
      continue
    }

    const labelled = line.match(/^([A-Za-z][A-Za-z0-9 /_().-]{1,40}?)\s*(?:\.{2,}|:)\s*(.+)$/)
    if (labelled) {
      const key = classify(labelled[1].trim())
      const value = labelled[2].trim()
      // `[ Model ] Firmware: RDV4` describes the hardware family, not the
      // client/ARM firmware version. The version comes from `[ ARM ] OS`.
      if (key === 'firmware' && section === 'model' && MODEL_CODE.test(value)) {
        if (!info.hardware) info.hardware = value
        continue
      }
      if (key && value && !info[key]) info[key] = value
      continue
    }

    if (section === 'client' && !info.client) {
      const clientVersion = line.match(/(?:Iceman\/[A-Z]+\/)?v\d+\.\d+[^\s]*/i)
      if (clientVersion) info.client = clientVersion[0]
    }

    if (!info.target) {
      const target = line.match(/\b(PM3\s?(?:RDV4|GENERIC|ULTIMATE|ICOPYX|PM5(?:_BWM)?|PROXSPACE)[A-Z0-9_ -]*)/i)
      if (target) info.target = target[1].trim()
    }
    if (!info.hardware) {
      const hardware = line.match(/^(?:Proxmark3|PM3)\s+(.+)$/i)
      if (hardware && !/command/i.test(line)) info.hardware = `Proxmark3 ${hardware[1]}`.trim()
    }
  }

  const pm3Model = cleanRaw.match(/\bPM3\s+(RDV4|GENERIC|ULTIMATE|ICOPYX|PM5(?:_BWM)?)\b/i)
  if (!info.target && pm3Model) info.target = `PM3 ${pm3Model[1].toUpperCase()}`
  if (!info.hardware && pm3Model) info.hardware = `Proxmark3 ${pm3Model[1].toUpperCase()}`

  // A model line can land in `firmware` if the output layout changes. Keep
  // only values that actually look like a firmware version, otherwise recover
  // the OS/firmware line from the raw output.
  if (!/\d/.test(info.firmware)) {
    const osVersion = cleanRaw.match(/(?:OS\.{3,}|firmware)\s*[:.]*\s*(v?\d+\.\d+[^\s]*)/i)
    info.firmware = osVersion ? osVersion[1] : ''
  }

  return info
}

export function hasDeviceDetails(info: DeviceInfo | null): boolean {
  if (!info) return false
  return Boolean(
    info.firmware || info.bootrom || info.target || info.hardware || info.protocol || info.mcu,
  )
}

function parseChargingState(text: string): ChargingState {
  const lower = text.toLowerCase()
  if (lower.includes('pre-charge') || lower.includes('precharge')) return 'pre-charge'
  if (lower.includes('discharging')) return 'discharging'
  if (lower.includes('charge done') || lower.includes('charged')) return 'charge done'
  if (lower.includes('charging')) return 'charging'
  if (lower.includes('idle')) return 'idle'
  return 'unknown'
}

/**
 * Parses battery/charger telemetry printed by `hw status` on devices using
 * `armsrc/bwm_charger.c`. Returns `null` when no battery telemetry is present.
 */
export function parseBatteryInfo(statusOutput: string): BatteryInfo | null {
  const clean = stripAnsi(statusOutput).replace(/\r\n/g, '\n')
  const lines = clean.split('\n').map(cleanLine).filter(Boolean)

  let percent: number | null = null
  let voltageMv: number | null = null
  let currentMa: number | null = null
  let tempC: number | null = null
  let chargingState: ChargingState = 'unknown'
  let runtimeText = ''
  let remainingMah: number | null = null
  let fullChargeMah: number | null = null
  let healthPercent: number | null = null
  let thermalLimit = false
  let foundTelemetry = false

  for (const line of lines) {
    if (/thermal\s*(?:limit|throttl|reg)|\bTREG\b/i.test(line)) {
      thermalLimit = true
    }

    const chargeMatch = line.match(/^Charge\s*(?:\.{2,}|:)\s*(.+)$/i)
    if (chargeMatch) {
      foundTelemetry = true
      const rest = chargeMatch[1]

      const pctMatch = rest.match(/(\d+(?:\.\d+)?)\s*%/)
      if (pctMatch) percent = Math.round(Number(pctMatch[1]))

      const mvMatch = rest.match(/(\d+(?:\.\d+)?)\s*mV\b/i)
      const vMatch = rest.match(/(\d+(?:\.\d+)?)\s*V\b/i)
      if (mvMatch) {
        voltageMv = Math.round(Number(mvMatch[1]))
      } else if (vMatch) {
        voltageMv = Math.round(Number(vMatch[1]) * 1000)
      }

      const tempMatch = rest.match(/(-?\d+(?:\.\d+)?)\s*(?:°\s*)?C\b/i)
      if (tempMatch) tempC = Number(tempMatch[1])

      const curMatch = rest.match(/(-?\d+(?:\.\d+)?)\s*mA\b/i)
      if (curMatch) currentMa = Math.round(Number(curMatch[1]))

      const parsedState = parseChargingState(rest)
      if (parsedState !== 'unknown') chargingState = parsedState

      const commaIdx = rest.indexOf(',')
      if (commaIdx !== -1) {
        runtimeText = rest.slice(commaIdx + 1).trim()
      }
      continue
    }

    const capMatch = line.match(/^Capacity\s*(?:\.{2,}|:)\s*(.+)$/i)
    if (capMatch) {
      foundTelemetry = true
      const rest = capMatch[1]
      const mahMatch = rest.match(/(\d+)\s*\/\s*(\d+)\s*mAh/i)
      if (mahMatch) {
        remainingMah = Number(mahMatch[1])
        fullChargeMah = Number(mahMatch[2])
      }
      const healthMatch = rest.match(/health\s+(\d+)\s*%/i)
      if (healthMatch) {
        healthPercent = Number(healthMatch[1])
      }
      continue
    }

    // Fallback for generic `Battery...` telemetry lines on other PM3 firmware variants
    const batteryMatch = line.match(/^Battery\s*(?:\.{2,}|:)\s*(.+)$/i)
    if (batteryMatch) {
      const rest = batteryMatch[1]
      const pctMatch = rest.match(/(\d+(?:\.\d+)?)\s*%/)
      const mvMatch = rest.match(/(\d+(?:\.\d+)?)\s*mV\b/i)
      const vMatch = rest.match(/(\d+(?:\.\d+)?)\s*V\b/i)
      if (pctMatch || mvMatch || vMatch) {
        foundTelemetry = true
        if (pctMatch && percent === null) percent = Math.round(Number(pctMatch[1]))
        if (mvMatch && voltageMv === null) voltageMv = Math.round(Number(mvMatch[1]))
        else if (vMatch && voltageMv === null) voltageMv = Math.round(Number(vMatch[1]) * 1000)
        const parsedState = parseChargingState(rest)
        if (parsedState !== 'unknown' && chargingState === 'unknown') chargingState = parsedState
      }
    }
  }

  if (!foundTelemetry) return null

  return {
    percent,
    voltageMv,
    currentMa,
    tempC,
    chargingState,
    runtimeText,
    remainingMah,
    fullChargeMah,
    healthPercent,
    thermalLimit,
  }
}
