import { describe, expect, it } from 'vitest'
import { parseBwmOutputs } from '@/parsers/bwm'
import { BWM_BLE, BWM_IDLE, BWM_INFO, BWM_WIFI } from '../fixtures/bwm'

describe('parseBwmOutputs', () => {
  it('parses combined BWM info, wifi, ble, and idle outputs', () => {
    const res = parseBwmOutputs({
      info: BWM_INFO,
      wifi: BWM_WIFI,
      ble: BWM_BLE,
      idle: BWM_IDLE,
    })

    expect(res.ok).toBe(true)
    expect(res.confidence).toBe('high')
    expect(res.data).toEqual({
      chip: 'ESP32-C6',
      uptime: '01:23:45',
      heapFree: '142 KB',
      wifiState: 'connected',
      wifiIp: '192.168.4.1',
      bleEnabled: true,
      bleName: 'Proxmark5-BWM',
      blePairing: 'Just Works',
      bleTxPower: '+3 dBm',
      idleTimeoutSec: 300,
      unplugOff: true,
      powerSave: false,
    })
  })

  it('handles partial BWM outputs', () => {
    const res = parseBwmOutputs({ wifi: BWM_WIFI })
    expect(res.ok).toBe(true)
    expect(res.data).toEqual({
      wifiState: 'connected',
      wifiIp: '192.168.4.1',
    })
  })

  it('returns ok: false when no BWM fields are present', () => {
    const res = parseBwmOutputs({ info: '' })
    expect(res.ok).toBe(false)
    expect(res.data).toBeNull()
  })
})
