import { describe, expect, it } from 'vitest'
import { hasDeviceDetails, parseBatteryInfo, parseDeviceInfo } from '@/parsers/device'
import {
  hasDeviceDetails as serviceHasDeviceDetails,
  parseBatteryInfo as serviceParseBatteryInfo,
  parseDeviceInfo as serviceParseDeviceInfo,
} from '@/services/deviceInfo'
import {
  HW_STATUS_CHARGING,
  HW_STATUS_CHARGE_DONE,
  HW_STATUS_DISCHARGING,
  HW_STATUS_IDLE,
  HW_STATUS_NO_BATTERY,
  HW_STATUS_PRECHARGE_THERMAL,
  HW_VERSION_PM5_BWM,
} from '../fixtures/device'

describe('device & battery parser', () => {
  it('re-exports deviceInfo symbols from @/services/deviceInfo', () => {
    expect(serviceParseDeviceInfo).toBe(parseDeviceInfo)
    expect(serviceHasDeviceDetails).toBe(hasDeviceDetails)
    expect(serviceParseBatteryInfo).toBe(parseBatteryInfo)
  })

  it('parses PM5_BWM hw version and hw status including ANSI codes', () => {
    const info = parseDeviceInfo(HW_VERSION_PM5_BWM, HW_STATUS_DISCHARGING)
    expect(hasDeviceDetails(info)).toBe(true)
    expect(info.client).toBe('Iceman/HEAD/v4.23346-227-gd596fe6b0')
    expect(info.bootrom).toBe('v4.23346-227-gd596fe6b0')
    expect(info.firmware).toBe('v4.23346-227-gd596fe6b0')
    expect(info.target).toBe('PM5_BWM')
    expect(info.mcu).toBe('AT91SAM7S512')
    expect(info.fpga).toBe('Spartan-6 XC6SLX25')
    expect(info.bluetooth).toBe('present')
  })

  it('handles empty device output gracefully', () => {
    const info = parseDeviceInfo('', '')
    expect(hasDeviceDetails(info)).toBe(false)
    expect(hasDeviceDetails(null)).toBe(false)
  })

  it('parses discharging battery telemetry from bwm_charger.c', () => {
    const bat = parseBatteryInfo(HW_STATUS_DISCHARGING)
    expect(bat).toEqual({
      percent: 78,
      voltageMv: 3980,
      currentMa: 145,
      tempC: 28.5,
      chargingState: 'discharging',
      runtimeText: '~2 h 40 min left',
      remainingMah: 320,
      fullChargeMah: 415,
      healthPercent: 83,
      thermalLimit: false,
    })
  })

  it('parses charging state', () => {
    const bat = parseBatteryInfo(HW_STATUS_CHARGING)
    expect(bat).not.toBeNull()
    expect(bat!.percent).toBe(92)
    expect(bat!.voltageMv).toBe(4120)
    expect(bat!.tempC).toBe(30.1)
    expect(bat!.currentMa).toBe(250)
    expect(bat!.chargingState).toBe('charging')
    expect(bat!.runtimeText).toBe('')
  })

  it('parses charge done state', () => {
    const bat = parseBatteryInfo(HW_STATUS_CHARGE_DONE)
    expect(bat).not.toBeNull()
    expect(bat!.percent).toBe(100)
    expect(bat!.voltageMv).toBe(4190)
    expect(bat!.chargingState).toBe('charge done')
    expect(bat!.currentMa).toBeNull()
  })

  it('parses idle state', () => {
    const bat = parseBatteryInfo(HW_STATUS_IDLE)
    expect(bat).not.toBeNull()
    expect(bat!.percent).toBe(85)
    expect(bat!.voltageMv).toBe(4040)
    expect(bat!.chargingState).toBe('idle')
  })

  it('parses pre-charge state and thermal limit flag', () => {
    const bat = parseBatteryInfo(HW_STATUS_PRECHARGE_THERMAL)
    expect(bat).not.toBeNull()
    expect(bat!.chargingState).toBe('pre-charge')
    expect(bat!.thermalLimit).toBe(true)
    expect(bat!.currentMa).toBe(48)
  })

  it('returns null when no battery/charge/capacity telemetry exists', () => {
    expect(parseBatteryInfo(HW_STATUS_NO_BATTERY)).toBeNull()
    expect(parseBatteryInfo('')).toBeNull()
  })
})
