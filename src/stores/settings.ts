import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { en, type TranslationKey } from '@/i18n/en'
import { zh } from '@/i18n/zh'
import { DEFAULT_TCP_PORT } from '@/utils/tcp'

export type ThemeName = 'abyss' | 'midnight' | 'carbon' | 'nebula' | 'daylight'
export type LocalePreference = 'system' | 'en' | 'zh'
export type SupportedLocale = 'en' | 'zh'

export interface LastDevice {
  transport: 'ble' | 'usb' | 'spp' | 'tcp'
  id: string
  name: string
  host?: string
  port?: number
}

export interface SavedTcpEndpoint {
  host: string
  port: number
  label?: string
}

const dictionaries: Record<SupportedLocale, Record<TranslationKey, string>> = { en, zh }

const THEME_KEY = 'pm3-studio.theme.v2'
const LEGACY_THEME_KEY = 'pm3-studio.theme'
const LOCALE_KEY = 'pm3-studio.locale'
const CONN_KEY = 'pm3-studio.connection'
const BLE_KEY = 'pm3-studio.ble'
const TCP_KEY = 'pm3-studio.tcp'
const TCP_LIST_KEY = 'pm3-field.tcp-endpoints'
const LAST_DEVICE_KEY = 'pm3-field.last-device'
const TERM_HISTORY_KEY = 'pm3-field.terminal-history'
const AUTH_ACK_KEY = 'pm3-field.auth-ack'
const ENGAGEMENT_KEY = 'pm3-field.active-engagement'

const MAX_TERMINAL_HISTORY = 200

function detectSystemLocale(): SupportedLocale {
  if (typeof navigator === 'undefined') return 'en'
  const languages = navigator.languages?.length ? navigator.languages : [navigator.language]
  for (const language of languages) {
    const normalized = (language || '').toLowerCase()
    if (normalized.startsWith('zh')) return 'zh'
    if (normalized.startsWith('en')) return 'en'
  }
  return 'en'
}

function readStorage(key: string): string | null {
  try {
    return localStorage.getItem(key)
  } catch {
    return null
  }
}

function writeStorage(key: string, value: string) {
  try {
    localStorage.setItem(key, value)
  } catch {
    /* localStorage can be unavailable in private webviews */
  }
}

function removeStorage(key: string) {
  try {
    localStorage.removeItem(key)
  } catch {
    /* localStorage can be unavailable in private webviews */
  }
}

// Proxmark5 BWM ESP32 uses one bidirectional SPP characteristic.
// See RfidResearchGroup/Proxmark5_BWM_esp32 DEV.md, section 5.2.
export const PM5_BLE_SERVICE = '0000AE86-0000-1000-8000-00805F9B34FB'
export const PM5_BLE_CHAR = '0000AE88-0000-1000-8000-00805F9B34FB'
export const NUS_BLE_SERVICE = '6E400001-B5A3-F393-E0A9-E50E24DCCA9E'
export const NUS_BLE_RX = '6E400002-B5A3-F393-E0A9-E50E24DCCA9E'
export const NUS_BLE_TX = '6E400003-B5A3-F393-E0A9-E50E24DCCA9E'
export const DEFAULT_BLE_SERVICE = PM5_BLE_SERVICE
export const DEFAULT_BLE_RX = PM5_BLE_CHAR
export const DEFAULT_BLE_TX = PM5_BLE_CHAR

export const useSettingsStore = defineStore('settings', () => {
  const systemLocale = ref<SupportedLocale>(detectSystemLocale())
  const localePreference = ref<LocalePreference>('system')
  const theme = ref<ThemeName>('abyss')
  const preferredTransport = ref<'usb' | 'ble' | 'spp'>('ble')
  const autoReconnect = ref(true)
  const bleService = ref(DEFAULT_BLE_SERVICE)
  const bleRx = ref(DEFAULT_BLE_RX)
  const bleTx = ref(DEFAULT_BLE_TX)
  const tcpHost = ref('')
  const tcpPort = ref(DEFAULT_TCP_PORT)
  const tcpRemember = ref(true)

  const lastDevice = ref<LastDevice | null>(null)
  const savedTcpEndpoints = ref<SavedTcpEndpoint[]>([])
  const terminalHistory = ref<string[]>([])
  const authorizationAcknowledged = ref(false)
  const activeEngagement = ref('')

  const resolvedLocale = computed<SupportedLocale>(() =>
    localePreference.value === 'system' ? systemLocale.value : localePreference.value,
  )
  const dictionary = computed(() => dictionaries[resolvedLocale.value])

  function hydrate() {
    const storedTheme = readStorage(THEME_KEY) as ThemeName | null
    if (
      storedTheme === 'abyss' ||
      storedTheme === 'midnight' ||
      storedTheme === 'carbon' ||
      storedTheme === 'nebula' ||
      storedTheme === 'daylight'
    ) {
      theme.value = storedTheme
    } else {
      const legacy = readStorage(LEGACY_THEME_KEY)
      theme.value = legacy === 'carbon' || legacy === 'nebula' ? legacy : 'abyss'
    }

    const storedLocale = readStorage(LOCALE_KEY) as LocalePreference | null
    if (storedLocale === 'system' || storedLocale === 'en' || storedLocale === 'zh') {
      localePreference.value = storedLocale
    }

    const storedConnection = readStorage(CONN_KEY)
    if (storedConnection) {
      try {
        const parsed = JSON.parse(storedConnection)
        if (parsed.preferredTransport === 'usb' || parsed.preferredTransport === 'ble' || parsed.preferredTransport === 'spp') {
          preferredTransport.value = parsed.preferredTransport
        }
        if (typeof parsed.autoReconnect === 'boolean') autoReconnect.value = parsed.autoReconnect
      } catch {
        /* ignore malformed preferences */
      }
    }

    const storedBle = readStorage(BLE_KEY)
    if (storedBle) {
      try {
        const parsed = JSON.parse(storedBle)
        if (typeof parsed.service === 'string') bleService.value = parsed.service
        if (typeof parsed.rx === 'string') bleRx.value = parsed.rx
        if (typeof parsed.tx === 'string') bleTx.value = parsed.tx
      } catch {
        /* ignore malformed preferences */
      }
    }

    const storedTcp = readStorage(TCP_KEY)
    if (storedTcp) {
      try {
        const parsed = JSON.parse(storedTcp)
        if (typeof parsed.host === 'string') tcpHost.value = parsed.host.trim()
        const port = typeof parsed.port === 'number' ? parsed.port : Number(parsed.port)
        if (Number.isInteger(port) && port >= 1 && port <= 65535) tcpPort.value = port
        if (typeof parsed.remember === 'boolean') tcpRemember.value = parsed.remember
      } catch {
        /* ignore malformed preferences */
      }
    }

    const storedTcpList = readStorage(TCP_LIST_KEY)
    if (storedTcpList) {
      try {
        const parsed = JSON.parse(storedTcpList)
        if (Array.isArray(parsed)) {
          savedTcpEndpoints.value = parsed.filter(
            (item): item is SavedTcpEndpoint =>
              Boolean(item && typeof item.host === 'string' && Number.isInteger(item.port)),
          )
        }
      } catch {
        /* ignore */
      }
    } else if (tcpHost.value) {
      savedTcpEndpoints.value = [{ host: tcpHost.value, port: tcpPort.value }]
    }

    const storedLastDevice = readStorage(LAST_DEVICE_KEY)
    if (storedLastDevice) {
      try {
        const parsed = JSON.parse(storedLastDevice)
        if (
          parsed &&
          (parsed.transport === 'ble' ||
            parsed.transport === 'usb' ||
            parsed.transport === 'spp' ||
            parsed.transport === 'tcp') &&
          typeof parsed.id === 'string' &&
          typeof parsed.name === 'string'
        ) {
          lastDevice.value = parsed
        }
      } catch {
        /* ignore */
      }
    }

    const storedHistory = readStorage(TERM_HISTORY_KEY)
    if (storedHistory) {
      try {
        const parsed = JSON.parse(storedHistory)
        if (Array.isArray(parsed)) {
          terminalHistory.value = parsed
            .filter((item): item is string => typeof item === 'string' && item.trim().length > 0)
            .slice(-MAX_TERMINAL_HISTORY)
        }
      } catch {
        /* ignore */
      }
    }

    authorizationAcknowledged.value = readStorage(AUTH_ACK_KEY) === 'true'
    activeEngagement.value = readStorage(ENGAGEMENT_KEY) ?? ''

    applyTheme()
    applyLanguage()
  }

  function applyTheme() {
    if (typeof document === 'undefined') return
    document.documentElement.dataset.theme = theme.value
    const isLight = theme.value === 'daylight'
    document.documentElement.classList.toggle('dark', !isLight)
    const colors: Record<ThemeName, string> = {
      abyss: '#0f1012',
      midnight: '#0e0e14',
      carbon: '#121110',
      nebula: '#0e1211',
      daylight: '#f4f6f8',
    }
    const meta = document.querySelector('meta[name="theme-color"]')
    if (meta) meta.setAttribute('content', colors[theme.value])
    const scheme = document.querySelector('meta[name="color-scheme"]')
    if (scheme) scheme.setAttribute('content', isLight ? 'light' : 'dark')
  }

  function applyLanguage() {
    if (typeof document === 'undefined') return
    document.documentElement.lang = resolvedLocale.value === 'zh' ? 'zh-CN' : 'en'
  }

  function setTheme(value: ThemeName) {
    theme.value = value
    writeStorage(THEME_KEY, value)
    applyTheme()
  }

  function setLocale(value: LocalePreference) {
    localePreference.value = value
    writeStorage(LOCALE_KEY, value)
    applyLanguage()
  }

  function setPreferredTransport(value: 'usb' | 'ble' | 'spp') {
    preferredTransport.value = value
    saveConnection()
  }

  function setAutoReconnect(value: boolean) {
    autoReconnect.value = value
    saveConnection()
  }

  function saveConnection() {
    writeStorage(
      CONN_KEY,
      JSON.stringify({ preferredTransport: preferredTransport.value, autoReconnect: autoReconnect.value }),
    )
  }

  function setBleUuids(service: string, rx: string, tx: string) {
    bleService.value = service.trim()
    bleRx.value = rx.trim()
    bleTx.value = tx.trim()
    writeStorage(BLE_KEY, JSON.stringify({ service: bleService.value, rx: bleRx.value, tx: bleTx.value }))
  }

  function resetBleUuids() {
    bleService.value = DEFAULT_BLE_SERVICE
    bleRx.value = DEFAULT_BLE_RX
    bleTx.value = DEFAULT_BLE_TX
    writeStorage(BLE_KEY, JSON.stringify({ service: bleService.value, rx: bleRx.value, tx: bleTx.value }))
  }

  function persistTcpEndpoint() {
    if (tcpRemember.value && tcpHost.value) {
      writeStorage(TCP_KEY, JSON.stringify({ host: tcpHost.value, port: tcpPort.value }))
    } else {
      removeStorage(TCP_KEY)
    }
  }

  function setTcpEndpoint(host: string, port: number, remember = tcpRemember.value, label?: string) {
    tcpHost.value = host.trim()
    tcpPort.value = port
    tcpRemember.value = remember
    persistTcpEndpoint()
    if (remember && tcpHost.value) {
      addSavedTcpEndpoint({ host: tcpHost.value, port, label })
    }
  }

  function addSavedTcpEndpoint(endpoint: SavedTcpEndpoint) {
    const cleanHost = endpoint.host.trim()
    if (!cleanHost) return
    const next = savedTcpEndpoints.value.filter(
      (item) => !(item.host.toLowerCase() === cleanHost.toLowerCase() && item.port === endpoint.port),
    )
    savedTcpEndpoints.value = [{ host: cleanHost, port: endpoint.port, label: endpoint.label?.trim() || undefined }, ...next].slice(0, 8)
    writeStorage(TCP_LIST_KEY, JSON.stringify(savedTcpEndpoints.value))
  }

  function removeSavedTcpEndpoint(host: string, port: number) {
    savedTcpEndpoints.value = savedTcpEndpoints.value.filter(
      (item) => !(item.host.toLowerCase() === host.toLowerCase() && item.port === port),
    )
    writeStorage(TCP_LIST_KEY, JSON.stringify(savedTcpEndpoints.value))
  }

  function setTcpRemember(value: boolean) {
    tcpRemember.value = value
    persistTcpEndpoint()
  }

  function forgetTcpEndpoint() {
    tcpHost.value = ''
    tcpPort.value = DEFAULT_TCP_PORT
    tcpRemember.value = true
    removeStorage(TCP_KEY)
  }

  function setLastDevice(device: LastDevice | null) {
    lastDevice.value = device
    if (device) writeStorage(LAST_DEVICE_KEY, JSON.stringify(device))
    else removeStorage(LAST_DEVICE_KEY)
  }

  function pushTerminalHistory(command: string) {
    const trimmed = command.trim()
    if (!trimmed) return
    terminalHistory.value = [
      ...terminalHistory.value.filter((entry) => entry !== trimmed),
      trimmed,
    ].slice(-MAX_TERMINAL_HISTORY)
    writeStorage(TERM_HISTORY_KEY, JSON.stringify(terminalHistory.value))
  }

  function setAuthorizationAcknowledged(value: boolean) {
    authorizationAcknowledged.value = value
    if (value) writeStorage(AUTH_ACK_KEY, 'true')
    else removeStorage(AUTH_ACK_KEY)
  }

  function setActiveEngagement(value: string) {
    activeEngagement.value = value.trim()
    if (activeEngagement.value) writeStorage(ENGAGEMENT_KEY, activeEngagement.value)
    else removeStorage(ENGAGEMENT_KEY)
  }

  function reset() {
    setTheme('abyss')
    setLocale('system')
    setPreferredTransport('ble')
    setAutoReconnect(true)
    resetBleUuids()
    forgetTcpEndpoint()
    savedTcpEndpoints.value = []
    removeStorage(TCP_LIST_KEY)
    setLastDevice(null)
    terminalHistory.value = []
    removeStorage(TERM_HISTORY_KEY)
    setAuthorizationAcknowledged(false)
    setActiveEngagement('')
  }

  function listenForSystemLocale() {
    if (typeof window === 'undefined') return () => {}
    const update = () => {
      systemLocale.value = detectSystemLocale()
      applyLanguage()
    }
    window.addEventListener('languagechange', update)
    const media = window.matchMedia?.('(prefers-color-scheme: dark)')
    media?.addEventListener?.('change', update)
    return () => {
      window.removeEventListener('languagechange', update)
      media?.removeEventListener?.('change', update)
    }
  }

  const t = (key: TranslationKey, params?: Record<string, string | number>) => {
    let value = dictionary.value[key] ?? en[key] ?? key
    if (params) {
      for (const [name, replacement] of Object.entries(params)) {
        value = value.replaceAll(`{${name}}`, String(replacement))
      }
    }
    return value
  }

  return {
    systemLocale,
    localePreference,
    resolvedLocale,
    theme,
    preferredTransport,
    autoReconnect,
    bleService,
    bleRx,
    bleTx,
    tcpHost,
    tcpPort,
    tcpRemember,
    lastDevice,
    savedTcpEndpoints,
    terminalHistory,
    authorizationAcknowledged,
    activeEngagement,
    hydrate,
    applyTheme,
    applyLanguage,
    setTheme,
    setLocale,
    setPreferredTransport,
    setAutoReconnect,
    setBleUuids,
    resetBleUuids,
    setTcpEndpoint,
    addSavedTcpEndpoint,
    removeSavedTcpEndpoint,
    setTcpRemember,
    forgetTcpEndpoint,
    setLastDevice,
    pushTerminalHistory,
    setAuthorizationAcknowledged,
    setActiveEngagement,
    reset,
    listenForSystemLocale,
    t,
  }
})

export type SettingsStore = ReturnType<typeof useSettingsStore>
