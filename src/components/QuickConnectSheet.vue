<script setup lang="ts">
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import {
  Bluetooth,
  Cable,
  Info,
  Plus,
  Radio,
  RefreshCw,
  Trash2,
  Unplug,
  Usb,
  Wifi,
  X,
} from 'lucide-vue-next'
import Modal from './Modal.vue'
import { useConnectionStore } from '@/stores/connection'
import { usePlatformStore } from '@/stores/platform'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { isAndroid, scanSppDevices, type SerialPortInfo } from '@/services/backend'
import {
  ensureBluetoothPermissions,
  scanForDevices,
  stopScanning,
  type BleDeviceInfo,
} from '@/services/ble'
import { errorMessage } from '@/utils/format'
import { formatTcpEndpoint, parseTcpEndpointInput } from '@/utils/tcp'

interface BleDeviceEntry extends BleDeviceInfo {
  lastSeen: number
}

interface UnifiedDevice {
  id: string
  kind: 'usb' | 'spp' | 'ble'
  name: string
  detail: string
  meta: string
  port?: SerialPortInfo
  ble?: BleDeviceEntry
}

const BLE_STALE_MS = 120_000

const connection = useConnectionStore()
const platform = usePlatformStore()
const settings = useSettingsStore()
const toast = useToastStore()

const bleDevices = ref<BleDeviceEntry[]>([])
const discoveredSpp = ref<SerialPortInfo[]>([])
const scanning = ref(false)
const refreshing = ref(false)
const now = ref(Date.now())
const addTcpOpen = ref(false)
const tcpDraft = reactive({
  host: settings.tcpHost || 'Proxmark5.local',
  port: String(settings.tcpPort || 18888),
})

let scanTimer: number | null = null
let clockTimer: number | null = null

const capabilities = computed(() => platform.info.capabilities)
const connecting = computed(() => connection.status === 'connecting' && !connection.isConnected)
const tcpEndpoint = computed(() => parseTcpEndpointInput(tcpDraft.host, tcpDraft.port))
const tcpInvalid = computed(() => Boolean(tcpDraft.host.trim()) && !tcpEndpoint.value)

function isPm3Name(name: string): boolean {
  return /pm5|pm3|proxmark/i.test(name)
}

const allSppPorts = computed<SerialPortInfo[]>(() => {
  const ports = new Map<string, SerialPortInfo>()
  for (const port of connection.sppPorts) ports.set(port.path, port)
  for (const port of discoveredSpp.value) {
    if (!ports.has(port.path)) ports.set(port.path, port)
  }
  return [...ports.values()]
})

const unifiedDevices = computed<UnifiedDevice[]>(() => {
  const devices: UnifiedDevice[] = []
  if (capabilities.value.usbSerial) {
    for (const port of connection.usbPorts) {
      devices.push({
        id: `usb:${port.path}`,
        kind: 'usb',
        name: port.product || port.path,
        detail: [port.path, port.manufacturer].filter(Boolean).join(' · '),
        meta: '',
        port,
      })
    }
  }
  if (capabilities.value.spp) {
    for (const port of allSppPorts.value) {
      devices.push({
        id: `spp:${port.path}`,
        kind: 'spp',
        name: port.product || port.path,
        detail: port.path,
        meta: port.paired === false ? settings.t('home.unpaired') : settings.t('home.paired'),
        port,
      })
    }
  }
  if (capabilities.value.ble) {
    for (const device of bleDevices.value) {
      const age = Math.max(0, Math.floor((now.value - device.lastSeen) / 1000))
      devices.push({
        id: `ble:${device.address}`,
        kind: 'ble',
        name: device.name,
        detail: device.address,
        meta:
          age > 12
            ? settings.t('home.bleLastSeen', { seconds: age })
            : settings.t('home.rssi', { rssi: device.rssi }),
        ble: device,
      })
    }
  }

  const unique = new Map<string, UnifiedDevice>()
  for (const device of devices) {
    const key =
      device.kind === 'usb'
        ? `usb:${device.port?.path ?? device.detail}`
        : `bt:${(device.detail || device.name).toUpperCase()}`
    const previous = unique.get(key)
    if (!previous || (device.kind === 'ble' && previous.kind === 'spp')) {
      unique.set(key, device)
    }
  }

  const order: Record<'usb' | 'spp' | 'ble', number> = { ble: 0, usb: 1, spp: 2 }
  return [...unique.values()].sort((a, b) => {
    const pmA = isPm3Name(a.name) ? 1 : 0
    const pmB = isPm3Name(b.name) ? 1 : 0
    if (pmA !== pmB) return pmB - pmA
    if (order[a.kind] !== order[b.kind]) return order[a.kind] - order[b.kind]
    return a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' })
  })
})

function signalBars(rssi: number) {
  if (rssi >= -55) return 4
  if (rssi >= -68) return 3
  if (rssi >= -80) return 2
  return 1
}

async function scanAll() {
  if (scanning.value) {
    await stopScanning()
    scanning.value = false
    if (scanTimer) window.clearTimeout(scanTimer)
    scanTimer = null
    return
  }

  refreshing.value = true
  try {
    if (isAndroid) await ensureBluetoothPermissions().catch(() => {})
    await connection.refreshPorts()
  } finally {
    refreshing.value = false
  }

  const sppPromise =
    isAndroid && capabilities.value.spp && !connection.bluetoothDisabled
      ? scanSppDevices().catch(() => [])
      : Promise.resolve([])

  if (capabilities.value.ble) {
    await startBleScan()
  } else if (capabilities.value.spp) {
    scanning.value = true
  }

  if (isAndroid && capabilities.value.spp) {
    const devices = await sppPromise
    discoveredSpp.value = devices.map((device) => ({
      path: device.address,
      kind: 'bluetooth' as const,
      manufacturer: null,
      product: device.name,
      serialNumber: null,
      vid: null,
      pid: null,
      paired: device.paired,
    }))
    if (!capabilities.value.ble) scanning.value = false
  }
}

async function startBleScan() {
  if (scanning.value) return
  scanning.value = true
  try {
    void scanForDevices((devices) => {
      const seenAt = Date.now()
      const observed = new Set(devices.map((d) => d.address))
      for (const device of devices) {
        const existing = bleDevices.value.find((entry) => entry.address === device.address)
        if (existing) {
          Object.assign(existing, device, { lastSeen: seenAt })
        } else {
          bleDevices.value.push({ ...device, lastSeen: seenAt })
        }
      }
      bleDevices.value = bleDevices.value.filter(
        (device) => observed.has(device.address) || seenAt - device.lastSeen <= BLE_STALE_MS,
      )
    }, 12000).catch((error) => {
      scanning.value = false
      const message = errorMessage(error)
      toast.error(
        settings.t('common.error'),
        message === 'BLE_PERMISSION_DENIED' ? settings.t('home.blePermission') : message,
      )
    })
    scanTimer = window.setTimeout(() => {
      scanning.value = false
      void stopScanning()
    }, 12200)
  } catch (error) {
    scanning.value = false
    toast.error(settings.t('common.error'), errorMessage(error))
  }
}

async function connectDevice(device: UnifiedDevice) {
  if (connecting.value || connection.disconnecting) return
  if (scanning.value) {
    await stopScanning()
    scanning.value = false
  }
  connection.clearError()
  try {
    if (device.kind === 'usb') {
      await connection.connectUsb(device.port?.path ?? device.detail)
    } else if (device.kind === 'ble' && device.ble) {
      await connection.connectBle(device.ble)
    } else {
      await connection.connectSpp(device.port?.path ?? device.detail)
    }
    connection.quickConnectOpen = false
  } catch {
    /* store sets lastError & toast */
  }
}

async function connectTcp(host: string, port: number) {
  if (connecting.value || connection.disconnecting) return
  connection.clearError()
  try {
    await connection.connectTcp(host, port)
    settings.setTcpEndpoint(host, port, true)
    addTcpOpen.value = false
    connection.quickConnectOpen = false
  } catch {
    /* store handles */
  }
}

async function saveAndConnectTcp() {
  if (!tcpEndpoint.value) return
  const { host, port } = tcpEndpoint.value
  tcpDraft.host = host
  tcpDraft.port = String(port)
  await connectTcp(host, port)
}

function closeSheet() {
  connection.quickConnectOpen = false
}

watch(
  () => connection.quickConnectOpen,
  (open) => {
    if (open) {
      now.value = Date.now()
      clockTimer = window.setInterval(() => {
        now.value = Date.now()
      }, 5000)
      if (!connection.isConnected && !connecting.value) {
        void scanAll()
      } else {
        void connection.refreshPorts()
      }
    } else {
      if (clockTimer) window.clearInterval(clockTimer)
      clockTimer = null
      if (scanTimer) window.clearTimeout(scanTimer)
      scanTimer = null
      if (scanning.value) {
        scanning.value = false
        void stopScanning()
      }
    }
  },
)

onUnmounted(() => {
  if (clockTimer) window.clearInterval(clockTimer)
  if (scanTimer) window.clearTimeout(scanTimer)
  if (scanning.value) void stopScanning()
})
</script>

<template>
  <Modal
    :open="connection.quickConnectOpen"
    :title="settings.t('connect.quickConnect')"
    :subtitle="connection.isConnected ? connection.portLabel : settings.t('home.devicesHint')"
    wide
    @close="closeSheet"
  >
    <div class="qc">
      <div v-if="connection.isConnected" class="qc-active">
        <div class="qc-active__meta">
          <span class="status-dot status-dot--online" />
          <div>
            <strong>{{ connection.portLabel }}</strong>
            <span>{{ settings.t(connection.transportKey) }}</span>
          </div>
        </div>
        <button
          class="btn btn--outline btn--sm"
          :disabled="connection.disconnecting"
          @click="connection.disconnect()"
        >
          <Unplug :size="14" />
          {{ settings.t('home.disconnect') }}
        </button>
      </div>

      <div v-if="connecting" class="qc-connecting">
        <span class="spinner" />
        <div class="qc-connecting__text">
          <strong>{{ settings.t('home.connectingTitle') }}</strong>
          <span class="mono truncate">{{ connection.portLabel }}</span>
        </div>
        <button class="btn btn--danger btn--sm" @click="connection.cancelConnect()">
          {{ settings.t('connect.cancelConnect') }}
        </button>
      </div>

      <div v-if="connection.status === 'error' && connection.lastError" class="qc-error">
        <Info :size="15" />
        <span>{{ connection.lastError }}</span>
        <button class="icon-btn" @click="connection.clearError()">
          <X :size="14" />
        </button>
      </div>

      <div v-if="connection.bluetoothDisabled" class="qc-bt-off">
        <Bluetooth :size="16" />
        <div>
          <strong>{{ settings.t('connect.btOffTitle') }}</strong>
          <p>{{ settings.t('connect.btOffBody') }}</p>
        </div>
      </div>

      <div class="qc-section-head">
        <span>{{ settings.t('home.devicesTitle') }}</span>
        <button class="btn btn--ghost btn--sm" :disabled="connecting" @click="scanAll">
          <RefreshCw :size="13" :class="{ spinning: refreshing || scanning }" />
          {{ scanning ? settings.t('home.stopScan') : settings.t('home.scanDevices') }}
        </button>
      </div>

      <div v-if="unifiedDevices.length" class="qc-list">
        <button
          v-for="device in unifiedDevices"
          :key="device.id"
          class="qc-row"
          :disabled="connecting || connection.disconnecting"
          @click="connectDevice(device)"
        >
          <span class="qc-row__icon">
            <Usb v-if="device.kind === 'usb'" :size="16" />
            <Bluetooth v-else-if="device.kind === 'spp'" :size="16" />
            <Radio v-else :size="16" />
          </span>
          <span class="qc-row__main">
            <strong>
              {{ device.name }}
              <span class="qc-badge">{{ device.kind.toUpperCase() }}</span>
            </strong>
            <span class="mono">{{ device.detail }}</span>
          </span>
          <span class="qc-row__meta">
            <span v-if="device.kind === 'ble' && device.ble" class="signal">
              <i
                v-for="bar in 4"
                :key="bar"
                class="signal__bar"
                :class="{ 'signal__bar--on': bar <= signalBars(device.ble.rssi) }"
                :style="{ height: `${4 + bar * 2}px` }"
              />
            </span>
            <span v-if="device.meta" class="mono">{{ device.meta }}</span>
          </span>
        </button>
      </div>

      <div v-else class="qc-empty">
        <Cable :size="18" />
        <div>
          <strong>{{ settings.t('home.noDevices') }}</strong>
          <p>{{ settings.t('home.noDevicesHint') }}</p>
        </div>
      </div>

      <div class="qc-section-head">
        <span>{{ settings.t('home.tcpTitle') }}</span>
        <button class="btn btn--ghost btn--sm" @click="addTcpOpen = !addTcpOpen">
          <Plus :size="14" />
          {{ settings.t('connect.addEndpoint') }}
        </button>
      </div>

      <div v-if="settings.savedTcpEndpoints.length" class="qc-list">
        <div
          v-for="ep in settings.savedTcpEndpoints"
          :key="`${ep.host}:${ep.port}`"
          class="qc-tcp-item"
        >
          <button
            class="qc-row qc-row--flex"
            :disabled="connecting || connection.disconnecting"
            @click="connectTcp(ep.host, ep.port)"
          >
            <span class="qc-row__icon"><Wifi :size="16" /></span>
            <span class="qc-row__main">
              <strong>
                {{ ep.label || formatTcpEndpoint(ep) }}
                <span class="qc-badge">TCP</span>
              </strong>
              <span class="mono">{{ formatTcpEndpoint(ep) }}</span>
            </span>
          </button>
          <button
            class="icon-btn icon-btn--danger"
            :aria-label="settings.t('common.delete')"
            @click="settings.removeSavedTcpEndpoint(ep.host, ep.port)"
          >
            <Trash2 :size="14" />
          </button>
        </div>
      </div>

      <div v-if="addTcpOpen || !settings.savedTcpEndpoints.length" class="qc-tcp-form">
        <div class="qc-tcp-grid">
          <input
            v-model="tcpDraft.host"
            class="input input--mono"
            placeholder="Proxmark5.local"
            spellcheck="false"
            autocomplete="off"
            @keyup.enter="saveAndConnectTcp"
          />
          <input
            v-model="tcpDraft.port"
            class="input input--mono"
            inputmode="numeric"
            placeholder="18888"
            @keyup.enter="saveAndConnectTcp"
          />
        </div>
        <p v-if="tcpInvalid" class="qc-tcp-err">{{ settings.t('home.tcpInvalid') }}</p>
        <button
          class="btn btn--outline btn--block"
          :disabled="!tcpEndpoint || connecting"
          @click="saveAndConnectTcp"
        >
          <Wifi :size="15" />
          {{ settings.t('home.tcpConnect') }}
        </button>
      </div>
    </div>
  </Modal>
</template>

<style scoped>
.qc {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.qc-active,
.qc-connecting {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.qc-active__meta,
.qc-connecting__text {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex: 1;
}

.qc-connecting__text {
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}

.qc-active__meta div {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.qc-active__meta strong,
.qc-connecting__text strong {
  font-size: 13px;
  color: var(--text);
}

.qc-active__meta span,
.qc-connecting__text span {
  font-size: 11.5px;
  color: var(--muted);
}

.qc-error,
.qc-bt-off {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  font-size: 12.5px;
}

.qc-error {
  border: 1px solid rgba(224, 108, 117, 0.35);
  background: var(--danger-dim);
  color: var(--danger);
}

.qc-error span {
  flex: 1;
}

.qc-bt-off {
  border: 1px solid var(--border-strong);
  background: var(--warning-dim);
  color: var(--warning);
}

.qc-bt-off p {
  margin-top: 2px;
  color: var(--text-soft);
  font-size: 12px;
}

.qc-section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  font-weight: 600;
  color: var(--muted);
}

.qc-list {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  overflow: hidden;
}

.qc-tcp-item {
  display: flex;
  align-items: center;
  border-bottom: 1px solid var(--border);
}

.qc-tcp-item:last-child {
  border-bottom: 0;
}

.qc-row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 52px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--border);
  text-align: left;
  transition: background var(--transition);
}

.qc-row--flex {
  border-bottom: 0;
  flex: 1;
  min-width: 0;
}

.qc-list > .qc-row:last-child {
  border-bottom: 0;
}

.qc-row:hover:not(:disabled) {
  background: var(--panel-hover);
}

.qc-row__icon {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  flex: none;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  color: var(--accent);
}

.qc-row__main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
}

.qc-row__main strong {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--text);
}

.qc-row__main .mono {
  font-size: 11px;
  color: var(--muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.qc-badge {
  padding: 0 5px;
  border: 1px solid var(--border);
  border-radius: var(--radius-xs);
  font-family: var(--font-mono);
  font-size: 10px;
  color: var(--muted);
}

.qc-row__meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: none;
  color: var(--muted);
  font-size: 11px;
}

.signal {
  display: flex;
  align-items: flex-end;
  gap: 2px;
  height: 12px;
}

.signal__bar {
  width: 2px;
  border-radius: 1px;
  background: var(--border-strong);
}

.signal__bar--on {
  background: var(--accent);
}

.qc-empty {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 14px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  color: var(--muted);
}

.qc-empty strong {
  display: block;
  font-size: 13px;
  color: var(--text-soft);
}

.qc-empty p {
  margin-top: 2px;
  font-size: 12px;
}

.qc-tcp-form {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.qc-tcp-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 96px;
  gap: 8px;
}

.qc-tcp-err {
  font-size: 12px;
  color: var(--danger);
}

.spinning {
  animation: spin 0.9s linear infinite;
}
</style>
