import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { useSettingsStore } from './settings'
import { useToastStore } from './toast'
import * as pm3 from '@/services/pm3'
import type { SessionInfo } from '@/services/pm3'
import * as pm3Runner from '@/services/pm3Runner'
import {
  listSerialPortsDetailed,
  isAndroid,
  type SerialPortInfo,
} from '@/services/backend'
import { openAndroidTransport, type AndroidTransport } from '@/services/androidTransport'
import {
  openBleBridge,
  type BleBridge,
  type BleDeviceInfo,
  type BleUartConfig,
} from '@/services/ble'
import {
  parseDeviceInfo,
  parseBatteryInfo,
  hasDeviceDetails as deviceHasDetails,
  type DeviceInfo,
} from '@/parsers/device'
import type { BatteryInfo } from '@/parsers/types'
import { errorMessage } from '@/utils/format'
import {
  buildTcpEndpoint,
  formatTcpEndpoint,
  parseTcpEndpointString,
  type TcpEndpoint,
} from '@/utils/tcp'
import type { TranslationKey } from '@/i18n/en'

export type ConnectionStatus = 'idle' | 'connecting' | 'connected' | 'error'
export type Transport = 'usb' | 'ble' | 'spp' | 'tcp'

function withTimeout<T>(promise: Promise<T>, ms: number, message: string): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(message)), ms)
    promise.then(
      (value) => {
        clearTimeout(timer)
        resolve(value)
      },
      (error) => {
        clearTimeout(timer)
        reject(error)
      },
    )
  })
}

export const useConnectionStore = defineStore('connection', () => {
  const settings = useSettingsStore()
  const toast = useToastStore()

  const status = ref<ConnectionStatus>('idle')
  const transport = ref<Transport | null>(null)
  const portLabel = ref('')
  const session = ref<SessionInfo | null>(null)
  const device = ref<DeviceInfo | null>(null)
  const battery = ref<BatteryInfo | null>(null)
  const clientVersion = ref('')
  const connectedAt = ref<number | null>(null)
  const lastError = ref('')
  const probing = ref(false)
  const disconnecting = ref(false)
  const cancelling = ref(false)
  const autoReconnecting = ref(false)
  const quickConnectOpen = ref(false)
  const serialPorts = ref<SerialPortInfo[]>([])
  const bluetoothDisabled = ref(false)
  const portScanError = ref('')
  const loadingPorts = ref(false)
  const bridgePort = ref<number | null>(null)
  const lastBleDevice = ref<BleDeviceInfo | null>(null)
  const lastSerial = ref('')
  const lastSerialTransport = ref<'usb' | 'spp' | null>(null)
  const lastTcp = ref<TcpEndpoint | null>(null)
  const initialised = ref(false)

  let bridge: BleBridge | null = null
  let androidTransport: AndroidTransport | null = null
  let bleDisconnectInFlight = false
  let tcpDisconnectInFlight = false
  let deviceWatchTimer: number | null = null
  let deviceCheckBusy = false
  let activeConnectToken = 0

  const DEVICE_WATCH_INTERVAL = 2500

  function portKey(value: string): string {
    return value
      .trim()
      .replace(/^\\\\\.\\/, '')
      .toLowerCase()
  }

  function stopDeviceWatch() {
    if (deviceWatchTimer !== null) {
      window.clearInterval(deviceWatchTimer)
      deviceWatchTimer = null
    }
  }

  async function checkDevicePresence() {
    if (!isConnected.value || (transport.value !== 'usb' && transport.value !== 'spp')) {
      stopDeviceWatch()
      return
    }
    if (deviceCheckBusy) return
    deviceCheckBusy = true
    try {
      const result = await listSerialPortsDetailed()
      serialPorts.value = result.ports
      bluetoothDisabled.value = result.bluetoothDisabled
      if (!isConnected.value) return

      const expected = [session.value?.port, lastSerial.value, portLabel.value]
        .filter((value): value is string => Boolean(value))
        .map(portKey)
      if (!expected.length) return

      const present = result.ports.some((port) => expected.includes(portKey(port.path)))
      if (!present) await handleDeviceLost()
    } catch {
      /* transient enumeration failure */
    } finally {
      deviceCheckBusy = false
    }
  }

  function startDeviceWatch() {
    stopDeviceWatch()
    if (transport.value !== 'usb' && transport.value !== 'spp') return
    deviceWatchTimer = window.setInterval(() => {
      void checkDevicePresence()
    }, DEVICE_WATCH_INTERVAL)
  }

  async function handleDeviceLost() {
    if (transport.value !== 'usb' && transport.value !== 'spp') return
    if (!session.value?.open) return

    stopDeviceWatch()
    lastError.value = settings.t('home.deviceLost')
    status.value = 'error'
    session.value = null
    device.value = null
    battery.value = null
    connectedAt.value = null
    toast.error(settings.t('home.deviceLostToast'), settings.t('home.deviceLostBody'))

    const nativeTransport = androidTransport
    androidTransport = null
    if (nativeTransport) await nativeTransport.close().catch(() => {})

    try {
      await withTimeout(pm3.disconnect(), 3000, 'disconnect timed out')
    } catch {
      /* already gone */
    }
  }

  const isConnected = computed(
    () => status.value === 'connected' && Boolean(session.value?.open) && !session.value?.offline,
  )
  const isBusy = computed(() => status.value === 'connecting' || probing.value)
  const hasDeviceDetails = computed(() => deviceHasDetails(device.value))
  const usbPorts = computed(() => serialPorts.value.filter((port) => port.kind !== 'bluetooth'))
  const sppPorts = computed(() => serialPorts.value.filter((port) => port.kind === 'bluetooth'))
  const transportKey = computed<TranslationKey>(() => {
    switch (transport.value) {
      case 'usb':
        return 'home.transportUsb'
      case 'ble':
        return 'home.transportBle'
      case 'spp':
        return 'home.transportSpp'
      case 'tcp':
        return 'home.transportTcp'
      default:
        return 'home.transportOffline'
    }
  })

  function applySession(info: SessionInfo, chosenTransport: Transport, label: string) {
    session.value = info
    transport.value = chosenTransport
    portLabel.value = label || info.port
    status.value = 'connected'
    connectedAt.value = Date.now()
    lastError.value = ''
    cancelling.value = false
    autoReconnecting.value = false
    startDeviceWatch()
  }

  function resetSession() {
    stopDeviceWatch()
    session.value = null
    device.value = null
    battery.value = null
    status.value = 'idle'
    transport.value = null
    portLabel.value = ''
    connectedAt.value = null
    bridgePort.value = null
    cancelling.value = false
    autoReconnecting.value = false
  }

  async function init() {
    if (initialised.value) return
    initialised.value = true
    try {
      clientVersion.value = await pm3.version()
    } catch {
      /* browser preview */
    }
    try {
      const info = await pm3.status()
      if (info.open && !info.offline) {
        const loopback = /^tcp:(127\.0\.0\.1|localhost|\[::1\]):/i.test(info.port)
        let detected: Transport = loopback ? 'ble' : info.port.startsWith('tcp:') ? 'tcp' : 'usb'
        if (loopback && settings.lastDevice && settings.lastDevice.transport !== 'tcp') {
          detected = settings.lastDevice.transport
        }
        let label = settings.lastDevice?.name || info.port
        if (detected === 'tcp') {
          const endpoint = parseTcpEndpointString(info.port)
          if (endpoint) {
            lastTcp.value = endpoint
            label = formatTcpEndpoint(endpoint)
          }
        }
        applySession(info, detected, label)
        void probeDevice()
        return
      }
    } catch {
      /* no session yet */
    }

    if (settings.autoReconnect && settings.lastDevice) {
      void attemptAutoReconnect()
    }
  }

  async function attemptAutoReconnect() {
    const saved = settings.lastDevice
    if (!saved || isConnected.value || status.value === 'connecting') return
    autoReconnecting.value = true
    try {
      if (saved.transport === 'tcp' && saved.host && saved.port) {
        await connectTcp(saved.host, saved.port, false)
      } else if (saved.transport === 'ble') {
        await connectBle(
          {
            address: saved.id,
            name: saved.name,
            rssi: -70,
            isConnected: false,
            isBonded: true,
          },
          undefined,
          false,
        )
      } else if (saved.transport === 'spp') {
        await connectSpp(saved.id, false)
      } else if (saved.transport === 'usb') {
        await connectUsb(saved.id, false)
      }
    } catch {
      // Auto-reconnect is best-effort on startup; stay quiet if device is off.
      if (status.value === 'error') {
        status.value = 'idle'
        lastError.value = ''
      }
    } finally {
      autoReconnecting.value = false
    }
  }

  async function refreshSession() {
    try {
      const info = await pm3.status()
      if (info.open && !info.offline) {
        if (status.value === 'connected') session.value = info
      } else if (status.value === 'connected') {
        if (transport.value === 'ble') await handleBleDisconnect()
        else if (transport.value === 'tcp') await handleTcpDisconnect()
        else await handleDeviceLost()
      }
      return info
    } catch {
      return null
    }
  }

  async function refreshPorts() {
    loadingPorts.value = true
    portScanError.value = ''
    try {
      const result = await listSerialPortsDetailed()
      serialPorts.value = result.ports
      bluetoothDisabled.value = result.bluetoothDisabled
      portScanError.value = result.error
    } catch (error) {
      serialPorts.value = []
      portScanError.value = errorMessage(error)
      lastError.value = portScanError.value
    } finally {
      loadingPorts.value = false
    }
  }

  async function probeDevice() {
    if (!isConnected.value) return
    probing.value = true
    try {
      let versionOut = ''
      let statusOut = ''
      try {
        const res = await pm3Runner.runCommand('hw version', 20000)
        versionOut = res.output
      } catch (err) {
        if (!statusOut) lastError.value = errorMessage(err)
      }
      if (!isConnected.value) return
      try {
        const res = await pm3Runner.runCommand('hw status', 20000)
        statusOut = res.output
      } catch (err) {
        if (!versionOut) lastError.value = errorMessage(err)
      }
      if (!isConnected.value) return
      device.value = parseDeviceInfo(versionOut, statusOut)
      battery.value = parseBatteryInfo(statusOut)
      if (!versionOut && !statusOut && !lastError.value) {
        lastError.value = 'No identification output'
      }
    } finally {
      probing.value = false
    }
  }

  async function refreshBattery(): Promise<BatteryInfo | null> {
    if (!isConnected.value || pm3Runner.isBusy.value) return battery.value
    try {
      const res = await pm3Runner.runCommand('hw status', 15000)
      if (!isConnected.value) return null
      const parsed = parseBatteryInfo(res.output)
      battery.value = parsed
      return parsed
    } catch {
      return battery.value
    }
  }

  function isCancelled(token: number): boolean {
    return cancelling.value || token !== activeConnectToken
  }

  async function cancelConnect() {
    if (status.value !== 'connecting') return
    cancelling.value = true
    autoReconnecting.value = false
    activeConnectToken += 1
    const bleBridge = bridge
    const native = androidTransport
    bridge = null
    androidTransport = null
    if (bleBridge) await bleBridge.close().catch(() => {})
    if (native) await native.close().catch(() => {})
    await pm3.disconnect().catch(() => {})
    resetSession()
  }

  async function openSession(port: string, chosenTransport: Transport, label: string, token: number) {
    status.value = 'connecting'
    lastError.value = ''
    transport.value = chosenTransport
    portLabel.value = label || port
    try {
      const info = await withTimeout(pm3.connect(port), 45000, 'Connection timed out')
      if (isCancelled(token)) {
        await pm3.disconnect().catch(() => {})
        throw new Error('Connection cancelled')
      }
      if (!info.open || info.offline) {
        throw new Error('The client opened an offline session instead of connecting to the device.')
      }
      applySession(info, chosenTransport, label || port)
      void probeDevice()
      return info
    } catch (error) {
      if (isCancelled(token)) {
        resetSession()
        throw error
      }
      status.value = 'error'
      lastError.value = errorMessage(error)
      session.value = null
      transport.value = chosenTransport
      portLabel.value = label || port
      try {
        await pm3.disconnect()
      } catch {
        /* ignore */
      }
      throw error
    }
  }

  async function connectUsb(port: string, notifyError = true) {
    if (isConnected.value) await disconnect(true)
    const token = ++activeConnectToken
    cancelling.value = false
    lastSerial.value = port
    lastSerialTransport.value = 'usb'
    lastBleDevice.value = null
    lastTcp.value = null
    try {
      if (isAndroid) {
        status.value = 'connecting'
        transport.value = 'usb'
        portLabel.value = port
        lastError.value = ''
        androidTransport = await openAndroidTransport('usb', port, () => {
          void handleDeviceLost()
        })
        if (isCancelled(token)) {
          await androidTransport.close().catch(() => {})
          androidTransport = null
          throw new Error('Connection cancelled')
        }
        const info = await openSession(`tcp:127.0.0.1:${androidTransport.port}`, 'usb', port, token)
        settings.setLastDevice({ transport: 'usb', id: port, name: port })
        if (notifyError) toast.success(settings.t('home.connectedToast', { port }))
        return info
      }
      const info = await openSession(port, 'usb', port, token)
      settings.setLastDevice({ transport: 'usb', id: port, name: port })
      if (notifyError) toast.success(settings.t('home.connectedToast', { port }))
      return info
    } catch (error) {
      if (androidTransport) {
        const current = androidTransport
        androidTransport = null
        await current.close().catch(() => {})
      }
      if (!isCancelled(token)) {
        status.value = 'error'
        lastError.value = errorMessage(error)
        transport.value = 'usb'
        portLabel.value = port
        if (notifyError) toast.error(settings.t('home.connectionFailed'), errorMessage(error))
      }
      throw error
    }
  }

  async function connectSpp(port: string, notifyError = true) {
    if (isConnected.value) await disconnect(true)
    const token = ++activeConnectToken
    cancelling.value = false
    lastSerial.value = port
    lastSerialTransport.value = 'spp'
    lastBleDevice.value = null
    lastTcp.value = null
    try {
      if (isAndroid) {
        status.value = 'connecting'
        transport.value = 'spp'
        portLabel.value = port
        lastError.value = ''
        androidTransport = await openAndroidTransport('spp', port, () => {
          void handleDeviceLost()
        })
        if (isCancelled(token)) {
          await androidTransport.close().catch(() => {})
          androidTransport = null
          throw new Error('Connection cancelled')
        }
        const info = await openSession(`tcp:127.0.0.1:${androidTransport.port}`, 'spp', port, token)
        settings.setLastDevice({ transport: 'spp', id: port, name: port })
        if (notifyError) toast.success(settings.t('home.connectedToast', { port }))
        return info
      }
      const info = await openSession(port, 'spp', port, token)
      settings.setLastDevice({ transport: 'spp', id: port, name: port })
      if (notifyError) toast.success(settings.t('home.connectedToast', { port }))
      return info
    } catch (error) {
      if (androidTransport) {
        const current = androidTransport
        androidTransport = null
        await current.close().catch(() => {})
      }
      if (!isCancelled(token)) {
        status.value = 'error'
        lastError.value = errorMessage(error)
        transport.value = 'spp'
        portLabel.value = port
        if (notifyError) toast.error(settings.t('home.connectionFailed'), errorMessage(error))
      }
      throw error
    }
  }

  async function connectTcp(host: string, port: number, notifyError = true) {
    if (isConnected.value) await disconnect(true)
    const token = ++activeConnectToken
    cancelling.value = false
    const endpoint: TcpEndpoint = { host, port }
    const label = formatTcpEndpoint(endpoint)
    lastBleDevice.value = null
    lastSerial.value = ''
    lastSerialTransport.value = null
    lastTcp.value = endpoint
    try {
      const info = await openSession(buildTcpEndpoint(endpoint), 'tcp', label, token)
      settings.setLastDevice({ transport: 'tcp', id: label, name: label, host, port })
      if (notifyError) toast.success(settings.t('home.tcpConnectedToast', { endpoint: label }))
      return info
    } catch (error) {
      if (!isCancelled(token) && notifyError) {
        toast.error(settings.t('home.connectionFailed'), errorMessage(error))
      }
      throw error
    }
  }

  async function connectBle(bleDevice: BleDeviceInfo, config?: BleUartConfig, notifyError = true) {
    if (isConnected.value) await disconnect(true)
    const token = ++activeConnectToken
    cancelling.value = false
    status.value = 'connecting'
    transport.value = 'ble'
    portLabel.value = `BLE · ${bleDevice.name}`
    lastError.value = ''
    lastBleDevice.value = bleDevice
    lastSerial.value = ''
    lastSerialTransport.value = null
    lastTcp.value = null

    try {
      bridge = await openBleBridge(bleDevice, {
        config,
        onDisconnect: () => {
          void handleBleDisconnect()
        },
      })
      if (isCancelled(token)) {
        await bridge.close().catch(() => {})
        bridge = null
        throw new Error('Connection cancelled')
      }
      bridgePort.value = bridge.port
      const info = await withTimeout(
        pm3.connect(`tcp:127.0.0.1:${bridge.port}`),
        45000,
        'Timed out while opening the Proxmark session over BLE',
      )
      if (isCancelled(token)) {
        await pm3.disconnect().catch(() => {})
        throw new Error('Connection cancelled')
      }
      if (!info.open || info.offline) throw new Error('The client could not start a hardware session over BLE.')
      applySession(info, 'ble', `BLE · ${bleDevice.name}`)
      settings.setLastDevice({ transport: 'ble', id: bleDevice.address, name: bleDevice.name })
      if (notifyError) toast.success(settings.t('toast.bleConnected'))
      void probeDevice()
      return info
    } catch (error) {
      await bridge?.close().catch(() => {})
      bridge = null
      bridgePort.value = null
      try {
        await pm3.disconnect()
      } catch {
        /* ignore */
      }
      if (!isCancelled(token)) {
        lastError.value = errorMessage(error)
        status.value = 'error'
        if (notifyError) toast.error(settings.t('home.connectionFailed'), lastError.value)
      } else {
        resetSession()
      }
      throw error
    }
  }

  async function handleBleDisconnect() {
    if (transport.value !== 'ble' || bleDisconnectInFlight) return
    bleDisconnectInFlight = true
    try {
      lastError.value = 'Bluetooth LE link lost'
      status.value = 'error'
      session.value = null
      device.value = null
      battery.value = null
      bridgePort.value = null
      toast.error(settings.t('toast.bleDisconnected'))
      try {
        await pm3.disconnect()
      } catch {
        /* ignore */
      }
      await bridge?.close().catch(() => {})
      bridge = null
    } finally {
      bleDisconnectInFlight = false
    }
  }

  async function handleTcpDisconnect() {
    if (transport.value !== 'tcp' || tcpDisconnectInFlight) return
    tcpDisconnectInFlight = true
    try {
      lastError.value = settings.t('home.tcpLinkLost')
      status.value = 'error'
      session.value = null
      device.value = null
      battery.value = null
      connectedAt.value = null
      toast.error(settings.t('home.deviceLostToast'), settings.t('home.tcpLinkLostBody'))
      try {
        await pm3.disconnect()
      } catch {
        /* ignore */
      }
    } finally {
      tcpDisconnectInFlight = false
    }
  }

  async function disconnect(silent = false) {
    if (disconnecting.value) return
    activeConnectToken += 1
    const wasConnected = Boolean(session.value?.open)
    const bleBridge = bridge
    const native = androidTransport
    bridge = null
    androidTransport = null
    disconnecting.value = true
    try {
      if (wasConnected) await pm3.disconnect()
    } catch (error) {
      lastError.value = errorMessage(error)
    } finally {
      if (bleBridge) await bleBridge.close().catch(() => {})
      if (native) await native.close().catch(() => {})
      resetSession()
      disconnecting.value = false
      if (wasConnected && !silent) toast.info(settings.t('home.disconnectedToast'))
    }
  }

  async function reconnect() {
    if (lastBleDevice.value) return connectBle(lastBleDevice.value)
    if (lastTcp.value) return connectTcp(lastTcp.value.host, lastTcp.value.port)
    if (lastSerial.value) {
      return lastSerialTransport.value === 'spp' ? connectSpp(lastSerial.value) : connectUsb(lastSerial.value)
    }
    if (settings.lastDevice) {
      await attemptAutoReconnect()
      return session.value
    }
    return null
  }

  function clearError() {
    if (status.value === 'error') {
      status.value = session.value?.open ? 'connected' : 'idle'
      lastError.value = ''
    }
  }

  return {
    status,
    transport,
    portLabel,
    session,
    device,
    battery,
    clientVersion,
    connectedAt,
    lastError,
    probing,
    disconnecting,
    cancelling,
    autoReconnecting,
    quickConnectOpen,
    serialPorts,
    bluetoothDisabled,
    portScanError,
    loadingPorts,
    bridgePort,
    lastBleDevice,
    lastSerial,
    isConnected,
    isBusy,
    hasDeviceDetails,
    usbPorts,
    sppPorts,
    transportKey,
    init,
    refreshSession,
    refreshPorts,
    probeDevice,
    refreshBattery,
    cancelConnect,
    connectUsb,
    connectSpp,
    connectBle,
    connectTcp,
    disconnect,
    reconnect,
    clearError,
  }
})
