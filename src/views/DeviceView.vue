<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  ArrowUpRight,
  BatteryCharging,
  BatteryFull,
  BatteryLow,
  BatteryMedium,
  Bluetooth,
  Check,
  CircleAlert,
  Copy,
  Cpu,
  Download,
  ExternalLink,
  FileCog,
  FileText,
  Flame,
  Gauge,
  Github,
  HardDrive,
  HardDriveDownload,
  Info,
  Languages,
  Palette,
  PlugZap,
  Radio,
  RefreshCw,
  RotateCcw,
  Save,
  Settings2,
  ShieldAlert,
  SlidersHorizontal,
  Unplug,
  Usb,
  X,
} from 'lucide-vue-next'
import BrandMark from '@/components/BrandMark.vue'
import Modal from '@/components/Modal.vue'
import RawOutputDrawer from '@/components/RawOutputDrawer.vue'
import { APP_LICENSE, APP_REPOSITORY, PLUGIN_REPOSITORY, PROXMARK3_REPOSITORY } from '@/config/links'
import { parseHwTune, type ChargingState, type TuneInfo } from '@/parsers'
import { getDiagnostics, openExternal, revealPath } from '@/services/backend'
import * as pm3Runner from '@/services/pm3Runner'
import { useConnectionStore } from '@/stores/connection'
import { usePlatformStore } from '@/stores/platform'
import { useResourcesStore } from '@/stores/resources'
import { useRfSessionStore } from '@/stores/rfSession'
import { useSettingsStore, type ThemeName } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { copyText, errorMessage, formatBytes, formatDate, formatDuration, shortPath } from '@/utils/format'

const router = useRouter()
const settings = useSettingsStore()
const platform = usePlatformStore()
const resources = useResourcesStore()
const connection = useConnectionStore()
const rfSession = useRfSessionStore()
const toast = useToastStore()

const now = ref(Date.now())
let clockTimer: number | null = null

const batteryRefreshing = ref(false)
const tuneRunning = ref(false)
const tuneResult = ref<{ info: TuneInfo | null; raw: string } | null>(null)
const rawDrawerOpen = ref(false)

const diagnosticsBusy = ref(false)
const resetOpen = ref(false)
const bleDraft = reactive({
  service: settings.bleService,
  rx: settings.bleRx,
  tx: settings.bleTx,
})

// ------------------------------------------------------------------ Connection & Battery HUD
const isConnected = computed(() => connection.isConnected)
const connecting = computed(() => connection.status === 'connecting' && !connection.isConnected)

const uptime = computed(() => {
  if (!connection.connectedAt) return ''
  const seconds = Math.max(0, Math.floor((now.value - connection.connectedAt) / 1000))
  return formatDuration(seconds)
})

const battery = computed(() => connection.battery)

const batteryIcon = computed(() => {
  const b = battery.value
  if (!b) return BatteryMedium
  if (b.chargingState === 'charging' || b.chargingState === 'pre-charge') return BatteryCharging
  if ((b.percent ?? 100) < 20) return BatteryLow
  if ((b.percent ?? 0) >= 80) return BatteryFull
  return BatteryMedium
})

const batteryTone = computed<'success' | 'warning' | 'danger'>(() => {
  const b = battery.value
  if (!b) return 'success'
  if (b.chargingState === 'charging' || b.chargingState === 'pre-charge') return 'success'
  const pct = b.percent ?? 100
  if (pct < 15) return 'danger'
  if (pct < 35) return 'warning'
  return 'success'
})

function chargingLabel(state: ChargingState): string {
  switch (state) {
    case 'charging':
    case 'pre-charge':
      return settings.t('device.charging')
    case 'discharging':
      return settings.t('device.discharging')
    case 'charge done':
      return settings.t('device.chargeDone')
    case 'idle':
      return settings.t('device.idle')
    default:
      return settings.t('device.battery')
  }
}

async function refreshBattery() {
  if (!isConnected.value || batteryRefreshing.value || pm3Runner.isBusy.value) return
  batteryRefreshing.value = true
  try {
    await connection.refreshBattery()
  } finally {
    batteryRefreshing.value = false
  }
}

// ------------------------------------------------------------------ Hardware & Antenna
const clientVersion = computed(
  () =>
    connection.clientVersion ||
    connection.session?.version ||
    connection.device?.client ||
    resources.status?.version ||
    '—',
)

const hardwareRows = computed(() => {
  const d = connection.device
  if (!d) return []
  return [
    { label: settings.t('home.target'), value: d.target },
    { label: settings.t('home.firmware'), value: d.firmware },
    { label: settings.t('home.bootrom'), value: d.bootrom },
    { label: 'MCU', value: d.mcu },
    { label: settings.t('home.protocol'), value: d.protocol },
    { label: settings.t('home.clientVersion'), value: clientVersion.value, mono: true },
  ].filter((row) => Boolean(row.value))
})

function tuneBadgeClass(verdict: string): string {
  const lower = verdict.toLowerCase()
  if (lower === 'ok') return 'badge--success'
  if (lower === 'marginal') return 'badge--warning'
  return 'badge--danger'
}

function tuneVerdictLabel(verdict: string): string {
  const lower = verdict.toLowerCase()
  if (lower === 'ok') return 'OK'
  if (lower === 'marginal') return 'Marginal'
  if (lower === 'unusable') return 'Low'
  return verdict || '—'
}

async function runQuickTune() {
  if (!isConnected.value) {
    connection.quickConnectOpen = true
    toast.warning(settings.t('scan.connectFirst'))
    return
  }
  if (tuneRunning.value || pm3Runner.isBusy.value || rfSession.isRunning) return
  tuneRunning.value = true
  try {
    const res = await pm3Runner.runCommand('hw tune', 30000)
    const parsed = parseHwTune(res.output, 'hw tune')
    tuneResult.value = { info: parsed.ok ? parsed.data : null, raw: res.output }
    if (!parsed.ok) {
      toast.warning(settings.t('tools.tuneTitle'), parsed.warnings[0] || settings.t('common.error'))
    }
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    tuneRunning.value = false
  }
}

function openFlashPage() {
  const usbPort =
    connection.transport === 'usb' ? (connection.lastSerial || connection.portLabel).trim() : ''
  void router.push(usbPort ? { name: 'flash', query: { port: usbPort } } : { name: 'flash' })
}

// ------------------------------------------------------------------ Client Resources
const commit = computed(() => {
  const value = resources.status?.expectedCommit
  if (value) return value
  const match = clientVersion.value.match(/g([0-9a-f]{7,40})/i)
  return match?.[1] ?? '—'
})

const shortCommit = computed(() => (commit.value && commit.value !== '—' ? commit.value.slice(0, 12) : '—'))

const resourceStage = computed(() => {
  const progress = resources.progress
  switch (progress.stage) {
    case 'fetching':
      return settings.t('settings.progressFetching')
    case 'downloading':
      return settings.t('settings.progressDownloading', { size: formatBytes(progress.total) })
    case 'verifying':
      return settings.t('settings.progressVerifying')
    case 'extracting':
      return settings.t('settings.progressExtracting')
    default:
      return settings.t('settings.progressDone')
  }
})

function installResources() {
  void resources.install().catch(() => {})
}

function checkRelease() {
  void resources.checkForRelease()
}

function openReleases() {
  const url = resources.release?.htmlUrl ?? `${PLUGIN_REPOSITORY}/releases`
  void openExternal(url)
}

// ------------------------------------------------------------------ Appearance & Language
const themes = computed<Array<{ id: ThemeName; name: string }>>(() => [
  { id: 'abyss', name: settings.t('settings.themeAbyss') },
  { id: 'midnight', name: settings.t('settings.themeMidnight') },
  { id: 'carbon', name: settings.t('settings.themeCarbon') },
  { id: 'nebula', name: settings.t('settings.themeNebula') },
  { id: 'daylight', name: settings.t('settings.themeDaylight') },
])

const activeThemeName = computed(
  () => themes.value.find((theme) => theme.id === settings.theme)?.name ?? '',
)

const languages = computed(() => [
  { id: 'system' as const, name: settings.t('settings.followSystem'), detail: navigator.language || '—', glyph: 'AUTO' },
  { id: 'en' as const, name: settings.t('settings.english'), detail: 'English', glyph: 'EN' },
  { id: 'zh' as const, name: settings.t('settings.chinese'), detail: '简体中文', glyph: '中' },
])

const currentLanguage = computed(() =>
  settings.resolvedLocale === 'zh' ? settings.t('settings.chinese') : settings.t('settings.english'),
)

// ------------------------------------------------------------------ Connection & BLE UART Defaults
type PreferredTransport = 'usb' | 'ble' | 'spp'

const capabilities = computed(() => platform.info.capabilities)

function transportAvailable(transport: PreferredTransport): boolean {
  if (transport === 'usb') return capabilities.value.usbSerial
  if (transport === 'spp') return capabilities.value.spp
  return capabilities.value.ble
}

const effectiveTransport = computed<PreferredTransport>(() => {
  if (transportAvailable(settings.preferredTransport)) return settings.preferredTransport
  if (capabilities.value.ble) return 'ble'
  if (capabilities.value.usbSerial) return 'usb'
  if (capabilities.value.spp) return 'spp'
  return settings.preferredTransport
})

watch(
  () => [
    platform.ready,
    capabilities.value.usbSerial,
    capabilities.value.ble,
    capabilities.value.spp,
    settings.preferredTransport,
  ],
  () => {
    if (!platform.ready) return
    if (
      !transportAvailable(settings.preferredTransport) &&
      effectiveTransport.value !== settings.preferredTransport
    ) {
      settings.setPreferredTransport(effectiveTransport.value)
    }
  },
  { immediate: true },
)

function saveBleDefaults() {
  settings.setBleUuids(bleDraft.service, bleDraft.rx, bleDraft.tx)
  toast.success(settings.t('settings.saved'))
}

function restoreBleDefaults() {
  settings.resetBleUuids()
  bleDraft.service = settings.bleService
  bleDraft.rx = settings.bleRx
  bleDraft.tx = settings.bleTx
}

// ------------------------------------------------------------------ Diagnostics, Reset & About
async function copyDiagnostics() {
  diagnosticsBusy.value = true
  try {
    const text = await getDiagnostics()
    await copyText(text)
    toast.success(settings.t('settings.diagnosticsCopied'))
  } catch (error) {
    toast.error(settings.t('common.error'), errorMessage(error))
  } finally {
    diagnosticsBusy.value = false
  }
}

async function openWorkspace() {
  try {
    await revealPath('')
    toast.info(settings.t('toast.revealed'))
  } catch (error) {
    toast.error(settings.t('common.error'), errorMessage(error))
  }
}

function confirmReset() {
  settings.reset()
  bleDraft.service = settings.bleService
  bleDraft.rx = settings.bleRx
  bleDraft.tx = settings.bleTx
  resetOpen.value = false
  toast.success(settings.t('settings.resetDone'))
}

function openSource() {
  void openExternal(APP_REPOSITORY)
}

function openClientSource() {
  void openExternal(PROXMARK3_REPOSITORY)
}

function openAppLicense() {
  void openExternal(APP_LICENSE)
}

onMounted(async () => {
  clockTimer = window.setInterval(() => {
    now.value = Date.now()
  }, 1000)
  if (!platform.ready) await platform.init()
  await resources.init()
})

onUnmounted(() => {
  if (clockTimer !== null) window.clearInterval(clockTimer)
})
</script>

<template>
  <div class="page device-page">
    <header class="page-head">
      <div>
        <h1 class="page-title">{{ settings.t('device.title') }}</h1>
        <p class="page-subtitle">{{ settings.t('device.subtitle') }}</p>
      </div>
      <div class="head-actions">
        <button
          v-if="platform.isDesktop"
          class="btn btn--outline btn--sm"
          @click="openFlashPage"
        >
          <HardDriveDownload :size="14" />
          {{ settings.t('home.flashFirmware') }}
        </button>
      </div>
    </header>

    <div class="device-grid">
      <div class="device-col">
        <!-- 1. Connection & Battery HUD -->
        <section class="panel device-card">
          <div class="panel-head">
            <h2 class="panel-title">
              <Cpu :size="15" />
              {{ settings.t('home.session') }}
            </h2>
            <span v-if="isConnected" class="badge badge--success">
              <span class="status-dot status-dot--online" />
              {{ settings.t(connection.transportKey) }}
            </span>
            <span v-else class="badge">
              <span class="status-dot" />
              {{ settings.t('common.disconnected') }}
            </span>
          </div>

          <div class="panel-body">
            <div v-if="connection.status === 'error' && connection.lastError" class="error-banner">
              <Info :size="14" />
              <span>{{ connection.lastError }}</span>
              <button class="error-banner__close" @click="connection.clearError()">
                <X :size="13" />
              </button>
            </div>

            <template v-if="isConnected">
              <div class="hud-session">
                <div class="hud-session__info">
                  <strong class="hud-session__port mono">{{ connection.portLabel }}</strong>
                  <span v-if="uptime" class="hud-session__uptime">
                    {{ settings.t('home.uptime', { time: uptime }) }}
                  </span>
                </div>
                <div class="hud-actions">
                  <button
                    class="btn btn--outline btn--sm"
                    @click="connection.quickConnectOpen = true"
                  >
                    <PlugZap :size="14" />
                    {{ settings.t('connect.switchDevice') }}
                  </button>
                  <button
                    class="btn btn--outline btn--sm"
                    :disabled="connection.probing || pm3Runner.isBusy.value"
                    @click="connection.probeDevice()"
                  >
                    <RefreshCw :size="14" :class="{ spinning: connection.probing }" />
                    {{ settings.t('home.probeAgain') }}
                  </button>
                  <button
                    class="btn btn--danger btn--sm"
                    :disabled="connection.disconnecting"
                    @click="connection.disconnect()"
                  >
                    <Unplug :size="14" />
                    {{ settings.t('common.disconnect') }}
                  </button>
                </div>
              </div>

              <hr class="divider hud-divider" />

              <!-- PM5 Battery Telemetry -->
              <div class="battery-block">
                <div class="battery-block__head">
                  <div class="battery-block__title">
                    <component :is="batteryIcon" :size="16" />
                    <strong>{{ settings.t('device.battery') }}</strong>
                    <span v-if="battery" class="badge" :class="`badge--${batteryTone}`">
                      {{ chargingLabel(battery.chargingState) }}
                    </span>
                    <span v-if="battery?.thermalLimit" class="badge badge--danger">
                      <Flame :size="11" />
                      {{ settings.t('device.thermalLimit') }}
                    </span>
                  </div>
                  <button
                    class="btn btn--ghost btn--sm"
                    :disabled="batteryRefreshing || pm3Runner.isBusy.value"
                    @click="refreshBattery"
                  >
                    <RefreshCw :size="13" :class="{ spinning: batteryRefreshing }" />
                    {{ settings.t('common.refresh') }}
                  </button>
                </div>

                <template v-if="battery">
                  <div v-if="battery.percent !== null" class="soc-meter">
                    <div class="soc-meter__track">
                      <span
                        class="soc-meter__fill"
                        :class="`soc-meter__fill--${batteryTone}`"
                        :style="{ width: `${Math.min(100, Math.max(0, battery.percent))}%` }"
                      />
                    </div>
                    <strong class="soc-meter__pct mono">{{ battery.percent }}%</strong>
                  </div>

                  <div class="telemetry-grid">
                    <div class="telemetry-cell">
                      <span>{{ settings.t('device.voltage') }}</span>
                      <strong class="mono">
                        {{ battery.voltageMv !== null ? `${(battery.voltageMv / 1000).toFixed(2)} V` : '—' }}
                      </strong>
                    </div>
                    <div class="telemetry-cell">
                      <span>{{ settings.t('device.draw') }}</span>
                      <strong class="mono">
                        {{ battery.currentMa !== null ? `${battery.currentMa} mA` : '—' }}
                      </strong>
                    </div>
                    <div class="telemetry-cell">
                      <span>{{ settings.t('device.runtime') }}</span>
                      <strong class="mono">{{ battery.runtimeText || '—' }}</strong>
                    </div>
                    <div class="telemetry-cell">
                      <span>{{ settings.t('device.health') }}</span>
                      <strong class="mono">
                        {{ battery.healthPercent !== null ? `${battery.healthPercent}%` : '—' }}
                      </strong>
                    </div>
                  </div>
                </template>
                <p v-else class="quiet-note">{{ settings.t('device.noBattery') }}</p>
              </div>
            </template>

            <template v-else-if="connecting">
              <div class="offline-hud">
                <span class="spinner" />
                <div class="offline-hud__text">
                  <strong>{{ settings.t('home.connectingTitle') }}</strong>
                  <p>{{ settings.t('home.connectingHint') }}</p>
                </div>
                <button
                  class="btn btn--outline"
                  :disabled="connection.cancelling"
                  @click="connection.cancelConnect()"
                >
                  {{
                    connection.cancelling
                      ? settings.t('connect.cancelling')
                      : settings.t('connect.cancelConnect')
                  }}
                </button>
              </div>
            </template>

            <template v-else>
              <div class="offline-hud">
                <div class="offline-hud__text">
                  <strong>{{ settings.t('connect.tapToConnect') }}</strong>
                  <p>{{ settings.t('home.noSession') }}</p>
                </div>
                <button class="btn btn--primary" @click="connection.quickConnectOpen = true">
                  <PlugZap :size="15" />
                  {{ settings.t('common.connect') }}
                </button>
              </div>
            </template>
          </div>
        </section>

        <!-- 2. Hardware & Antenna Card -->
        <section class="panel device-card">
          <div class="panel-head">
            <h2 class="panel-title">
              <Gauge :size="15" />
              {{ settings.t('home.deviceInfo') }} &amp; {{ settings.t('device.antennaHealth') }}
            </h2>
            <button
              v-if="connection.device?.raw"
              class="btn btn--ghost btn--sm"
              @click="rawDrawerOpen = true"
            >
              <FileText :size="13" />
              RAW
            </button>
          </div>
          <div class="panel-body">
            <div v-if="isConnected && hardwareRows.length" class="summary-rows">
              <div v-for="row in hardwareRows" :key="row.label" class="summary-row">
                <span>{{ row.label }}</span>
                <strong :class="{ mono: row.mono }">{{ row.value }}</strong>
              </div>
            </div>
            <p v-else class="quiet-note">{{ settings.t('home.noDeviceInfo') }}</p>

            <div class="antenna-quick">
              <div class="antenna-quick__head">
                <span class="field-label">{{ settings.t('device.antennaHealth') }}</span>
                <button
                  class="btn btn--outline btn--sm"
                  :disabled="tuneRunning || pm3Runner.isBusy.value || rfSession.isRunning"
                  @click="runQuickTune"
                >
                  <span v-if="tuneRunning" class="spinner spinner--sm" />
                  <Gauge v-else :size="14" />
                  {{ settings.t('device.runTune') }}
                </button>
              </div>

              <div v-if="tuneResult?.info" class="antenna-chips">
                <div class="antenna-chip">
                  <span class="antenna-chip__label">{{ settings.t('tools.lfAntenna') }}</span>
                  <div class="antenna-chip__val">
                    <strong class="mono">
                      {{ tuneResult.info.lf125v !== null ? `${tuneResult.info.lf125v.toFixed(2)} V` : '—' }}
                    </strong>
                    <span class="badge" :class="tuneBadgeClass(tuneResult.info.lfVerdict)">
                      {{ tuneVerdictLabel(tuneResult.info.lfVerdict) }}
                    </span>
                  </div>
                </div>
                <div class="antenna-chip">
                  <span class="antenna-chip__label">{{ settings.t('tools.hfAntenna') }}</span>
                  <div class="antenna-chip__val">
                    <strong class="mono">
                      {{ tuneResult.info.hf1356v !== null ? `${tuneResult.info.hf1356v.toFixed(2)} V` : '—' }}
                    </strong>
                    <span class="badge" :class="tuneBadgeClass(tuneResult.info.hfVerdict)">
                      {{ tuneVerdictLabel(tuneResult.info.hfVerdict) }}
                    </span>
                  </div>
                </div>
              </div>
            </div>

            <div v-if="platform.isDesktop" class="flash-callout">
              <button class="btn btn--outline btn--block" @click="openFlashPage">
                <HardDriveDownload :size="15" />
                {{ settings.t('home.flashFirmware') }}
              </button>
            </div>
            <p v-else class="footnote">{{ settings.t('device.flashDesktopOnly') }}</p>
          </div>
        </section>

        <!-- 3. Client Resources Card -->
        <section id="resources" class="panel device-card">
          <div class="panel-head">
            <h2 class="panel-title">
              <FileCog :size="15" />
              {{ settings.t('settings.resources') }}
            </h2>
            <span v-if="resources.installed" class="badge badge--accent">
              <Check :size="10" />
              {{ settings.t('common.installed') }}
            </span>
            <span v-else class="badge badge--warning">
              {{ settings.t('settings.resourceStatusMissing') }}
            </span>
          </div>
          <div class="panel-body">
            <p class="card-hint">{{ settings.t('settings.resourcesHint') }}</p>

            <div class="summary-rows">
              <div class="summary-row">
                <span>{{ settings.t('settings.currentClient') }}</span>
                <strong class="mono">{{ clientVersion }}</strong>
              </div>
              <div class="summary-row">
                <span>{{ settings.t('settings.commit') }}</span>
                <strong class="mono">{{ shortCommit }}</strong>
              </div>
              <div class="summary-row">
                <span>{{ settings.t('settings.resourcesPath') }}</span>
                <strong class="mono" :title="resources.status?.path">
                  {{ shortPath(resources.status?.path ?? platform.paths.pm3Dir, 44) }}
                </strong>
              </div>
              <div v-if="resources.status?.installed" class="summary-row">
                <span>{{ settings.t('settings.installedAt') }}</span>
                <strong>{{ formatDate(resources.status.installedAt, settings.resolvedLocale) }}</strong>
              </div>
            </div>

            <div v-if="resources.release" class="release-card">
              <div class="release-card__top">
                <div>
                  <span class="release-card__eyebrow">{{ settings.t('settings.latestRelease') }}</span>
                  <strong class="release-card__tag">
                    {{ settings.t('settings.releaseTag', { tag: resources.release.tag }) }}
                  </strong>
                </div>
                <button
                  class="icon-btn icon-btn--bordered"
                  :title="settings.t('settings.releaseNotes')"
                  @click="openReleases"
                >
                  <ArrowUpRight :size="15" />
                </button>
              </div>
              <div class="release-card__meta">
                <span class="mono">{{ resources.release.assetName }}</span>
                <span>·</span>
                <span>{{ formatBytes(resources.release.assetSize) }}</span>
              </div>
            </div>

            <div v-else-if="resources.checking" class="release-card release-card--loading">
              <span class="spinner spinner--sm" />
              <span>{{ settings.t('settings.checking') }}</span>
            </div>

            <div v-else class="release-card release-card--empty">
              <Info :size="16" />
              <div>
                <strong>{{ settings.t('settings.noRelease') }}</strong>
                <p>{{ settings.t('settings.noReleaseBody') }}</p>
              </div>
            </div>

            <div v-if="resources.downloading" class="download-progress">
              <div class="download-progress__head">
                <span>{{ resourceStage }}</span>
                <span class="mono">{{ resources.progressPercent }}%</span>
              </div>
              <div class="progress-track">
                <span class="progress-fill" :style="{ width: `${resources.progressPercent}%` }" />
              </div>
            </div>

            <p v-if="resources.error" class="error-text">
              <CircleAlert :size="13" />
              {{ resources.error }}
            </p>

            <div class="resource-actions">
              <button
                class="btn btn--primary"
                :disabled="resources.downloading || resources.checking || !resources.release"
                @click="installResources"
              >
                <span v-if="resources.downloading" class="spinner spinner--sm" />
                <Download v-else :size="15" />
                {{
                  resources.downloading
                    ? settings.t('settings.downloading')
                    : resources.installed
                      ? settings.t('settings.redownloadResources')
                      : settings.t('settings.downloadResources')
                }}
              </button>
              <button
                class="btn btn--outline"
                :disabled="resources.checking || resources.downloading"
                @click="checkRelease"
              >
                <RefreshCw :size="14" :class="{ spinning: resources.checking }" />
                {{
                  resources.checking
                    ? settings.t('settings.checking')
                    : settings.t('settings.checkRelease')
                }}
              </button>
              <button class="btn btn--ghost" @click="openReleases">
                <ExternalLink :size="14" />
                {{ settings.t('settings.releaseNotes') }}
              </button>
            </div>
          </div>
        </section>

        <!-- 4. Connection Preferences & BLE UART Defaults Card -->
        <section class="panel device-card">
          <div class="panel-head">
            <h2 class="panel-title">
              <Settings2 :size="15" />
              {{ settings.t('settings.connection') }}
            </h2>
          </div>
          <div class="panel-body">
            <p class="card-hint">{{ settings.t('settings.connectionHint') }}</p>

            <div class="preference-row">
              <div>
                <strong>{{ settings.t('settings.preferredTransport') }}</strong>
              </div>
              <div class="segmented">
                <button
                  class="segmented__item"
                  :class="{ 'segmented__item--active': effectiveTransport === 'usb' }"
                  :disabled="!platform.info.capabilities.usbSerial"
                  @click="settings.setPreferredTransport('usb')"
                >
                  <Usb :size="14" />USB
                </button>
                <button
                  class="segmented__item"
                  :class="{ 'segmented__item--active': effectiveTransport === 'ble' }"
                  :disabled="!platform.info.capabilities.ble"
                  @click="settings.setPreferredTransport('ble')"
                >
                  <Bluetooth :size="14" />BLE
                </button>
                <button
                  class="segmented__item"
                  :class="{ 'segmented__item--active': effectiveTransport === 'spp' }"
                  :disabled="!platform.info.capabilities.spp"
                  @click="settings.setPreferredTransport('spp')"
                >
                  <Radio :size="14" />SPP
                </button>
              </div>
            </div>

            <div class="preference-row">
              <div>
                <strong>{{ settings.t('settings.autoReconnect') }}</strong>
                <span>{{ settings.t('settings.autoReconnectHint') }}</span>
              </div>
              <button
                class="switch"
                :class="{ 'switch--on': settings.autoReconnect }"
                role="switch"
                :aria-checked="settings.autoReconnect"
                :aria-label="settings.t('settings.autoReconnect')"
                @click="settings.setAutoReconnect(!settings.autoReconnect)"
              />
            </div>

            <div class="ble-defaults">
              <div class="ble-defaults__head">
                <SlidersHorizontal :size="14" />
                <strong>{{ settings.t('settings.bleService') }}</strong>
              </div>
              <p class="card-hint">{{ settings.t('settings.bleServiceHint') }}</p>
              <p class="preset-note">{{ settings.t('settings.blePreset') }}</p>
              <div class="uuid-fields">
                <label class="field">
                  <span class="field-label">{{ settings.t('settings.bleServiceUuid') }}</span>
                  <input v-model="bleDraft.service" class="input input--mono" spellcheck="false" />
                </label>
                <label class="field">
                  <span class="field-label">{{ settings.t('settings.bleRxUuid') }}</span>
                  <input v-model="bleDraft.rx" class="input input--mono" spellcheck="false" />
                </label>
                <label class="field">
                  <span class="field-label">{{ settings.t('settings.bleTxUuid') }}</span>
                  <input v-model="bleDraft.tx" class="input input--mono" spellcheck="false" />
                </label>
              </div>
              <div class="inline-actions">
                <button class="btn btn--sm" @click="saveBleDefaults">
                  <Save :size="13" />
                  {{ settings.t('common.save') }}
                </button>
                <button class="btn btn--ghost btn--sm" @click="restoreBleDefaults">
                  <RotateCcw :size="13" />
                  {{ settings.t('settings.restoreBleDefaults') }}
                </button>
              </div>
            </div>
          </div>
        </section>
      </div>

      <div class="device-col device-col--side">
        <!-- 5. Appearance & Language Card -->
        <section class="panel device-card">
          <div class="panel-head">
            <h2 class="panel-title">
              <Palette :size="15" />
              {{ settings.t('settings.appearance') }}
            </h2>
            <span class="badge">{{ activeThemeName }}</span>
          </div>
          <div class="panel-body">
            <p class="card-hint">{{ settings.t('settings.appearanceHint') }}</p>
            <div class="theme-grid">
              <button
                v-for="theme in themes"
                :key="theme.id"
                class="theme-option"
                :class="{ 'theme-option--active': settings.theme === theme.id }"
                @click="settings.setTheme(theme.id)"
              >
                <span class="theme-preview" :class="`theme-preview--${theme.id}`">
                  <span class="theme-preview__sidebar" />
                  <span class="theme-preview__body">
                    <i />
                    <i />
                    <i class="short" />
                  </span>
                  <span class="theme-preview__accent" />
                </span>
                <span class="theme-option__text">
                  <strong>{{ theme.name }}</strong>
                </span>
                <span v-if="settings.theme === theme.id" class="theme-option__check">
                  <Check :size="12" />
                </span>
              </button>
            </div>

            <hr class="divider section-divider" />

            <div class="sub-head">
              <h3 class="panel-title">
                <Languages :size="15" />
                {{ settings.t('settings.language') }}
              </h3>
              <span class="badge">{{ currentLanguage }}</span>
            </div>
            <p class="card-hint">{{ settings.t('settings.languageHint') }}</p>
            <div class="language-grid">
              <button
                v-for="language in languages"
                :key="language.id"
                class="language-option"
                :class="{ 'language-option--active': settings.localePreference === language.id }"
                @click="settings.setLocale(language.id)"
              >
                <span class="language-option__glyph">{{ language.glyph }}</span>
                <span class="language-option__text">
                  <strong>{{ language.name }}</strong>
                  <em>{{ language.detail }}</em>
                </span>
                <span v-if="settings.localePreference === language.id" class="language-option__dot" />
              </button>
            </div>
            <p class="footnote">
              {{ settings.t('settings.languageCurrent', { language: currentLanguage }) }}
            </p>
          </div>
        </section>

        <!-- 6. Diagnostics, Reset & About Card -->
        <section class="panel device-card">
          <div class="panel-head">
            <h2 class="panel-title">
              <Info :size="15" />
              {{ settings.t('settings.about') }}
            </h2>
          </div>
          <div class="panel-body">
            <div class="about-brand">
              <BrandMark :size="30" />
              <div>
                <strong>{{ settings.t('common.appName') }}</strong>
                <span>{{ settings.t('shell.tagline') }}</span>
              </div>
            </div>

            <div class="summary-rows">
              <div class="summary-row">
                <span>{{ settings.t('settings.appVersion') }}</span>
                <strong class="mono">{{ platform.info.version }}</strong>
              </div>
              <div class="summary-row">
                <span>{{ settings.t('settings.currentClient') }}</span>
                <strong class="mono">{{ clientVersion }}</strong>
              </div>
              <div class="summary-row">
                <span>{{ settings.t('settings.platform') }}</span>
                <strong>{{ platform.osLabel }} · {{ platform.info.arch }}</strong>
              </div>
              <div class="summary-row">
                <span>{{ settings.t('settings.build') }}</span>
                <strong class="mono">Tauri {{ platform.info.tauriVersion }}</strong>
              </div>
              <div class="summary-row">
                <span>{{ settings.t('settings.license') }}</span>
                <strong class="mono">{{ settings.t('settings.licenseValue') }}</strong>
              </div>
            </div>

            <div class="about-links">
              <button class="about-link" @click="openSource">
                <Github :size="14" />{{ settings.t('settings.viewSource') }}<ArrowUpRight :size="13" />
              </button>
              <button class="about-link" @click="openClientSource">
                <Github :size="14" />Proxmark3<ArrowUpRight :size="13" />
              </button>
            </div>

            <hr class="divider section-divider" />

            <div class="sub-head">
              <h3 class="panel-title">
                <HardDrive :size="15" />
                {{ settings.t('home.workdir') }}
              </h3>
            </div>
            <div class="path-box mono" :title="platform.paths.pm3Dir">
              {{ shortPath(platform.paths.pm3Dir || '—', 42) }}
            </div>
            <div class="stack-actions">
              <button class="btn btn--outline btn--sm btn--block" @click="openWorkspace">
                <HardDrive :size="14" />
                {{ settings.t('settings.openWorkdir') }}
              </button>
              <button
                class="btn btn--outline btn--sm btn--block"
                :disabled="diagnosticsBusy"
                @click="copyDiagnostics"
              >
                <span v-if="diagnosticsBusy" class="spinner spinner--sm" />
                <Copy v-else :size="14" />
                {{ settings.t('settings.copyDiagnostics') }}
              </button>
              <button class="btn btn--danger btn--sm btn--block" @click="resetOpen = true">
                <RotateCcw :size="14" />
                {{ settings.t('settings.reset') }}
              </button>
            </div>

            <hr class="divider section-divider" />

            <div class="gpl-notice">
              <div class="gpl-notice__head">
                <ShieldAlert :size="14" />
                <strong>{{ settings.t('settings.gplTitle') }}</strong>
              </div>
              <p>{{ settings.t('settings.gplBody') }}</p>
              <button class="license-link" @click="openAppLicense">
                {{ settings.t('settings.licenses') }}
                <ArrowUpRight :size="13" />
              </button>
            </div>
          </div>
        </section>
      </div>
    </div>

    <RawOutputDrawer
      :open="rawDrawerOpen"
      :title="settings.t('home.rawOutput')"
      command="hw version && hw status"
      :output="connection.device?.raw || ''"
      @close="rawDrawerOpen = false"
    />

    <Modal :open="resetOpen" :title="settings.t('settings.reset')" @close="resetOpen = false">
      <p class="reset-copy">{{ settings.t('settings.resetHint') }}</p>
      <template #foot>
        <button class="btn btn--outline" @click="resetOpen = false">
          {{ settings.t('common.cancel') }}
        </button>
        <button class="btn btn--danger" @click="confirmReset">
          <RotateCcw :size="14" />
          {{ settings.t('settings.reset') }}
        </button>
      </template>
    </Modal>
  </div>
</template>

<style scoped>
.device-page {
  padding-bottom: 48px;
}

.spinning {
  animation: spin 0.9s linear infinite;
}

.device-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(300px, 0.95fr);
  gap: 16px;
  align-items: start;
}

.device-col {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.device-card .panel-body {
  padding-top: 12px;
}

.card-hint {
  margin-bottom: 10px;
  font-size: 12px;
  line-height: 1.55;
  color: var(--muted);
}

.quiet-note {
  font-size: 12px;
  color: var(--muted);
}

.error-banner {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
  padding: 9px 12px;
  border: 1px solid var(--danger);
  border-radius: var(--radius-sm);
  background: var(--danger-dim);
  color: var(--danger);
  font-size: 12px;
}

.error-banner span {
  flex: 1;
}

.error-banner__close {
  color: var(--danger);
  min-width: 32px;
  min-height: 32px;
  display: grid;
  place-items: center;
}

@media (max-width: 860px) {
  .error-banner__close {
    min-width: 44px;
    min-height: 44px;
  }
}

/* ---------------------------------------------------------------- HUD */

.hud-session {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.hud-session__info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.hud-session__port {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
  word-break: break-word;
}

.hud-session__uptime {
  font-size: 12px;
  color: var(--muted);
}

.hud-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.hud-divider {
  margin: 14px 0;
}

.offline-hud {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.offline-hud__text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 180px;
}

.offline-hud__text strong {
  font-size: 13px;
  color: var(--text);
}

.offline-hud__text p {
  font-size: 12px;
  color: var(--muted);
}

/* ---------------------------------------------------------------- Battery */

.battery-block {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.battery-block__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.battery-block__title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12.5px;
  color: var(--text);
}

.soc-meter {
  display: flex;
  align-items: center;
  gap: 10px;
}

.soc-meter__track {
  flex: 1;
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--panel-strong);
  overflow: hidden;
}

.soc-meter__fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  transition: width 260ms var(--ease-out);
}

.soc-meter__fill--success {
  background: var(--success);
}

.soc-meter__fill--warning {
  background: var(--warning);
}

.soc-meter__fill--danger {
  background: var(--danger);
}

.soc-meter__pct {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text);
}

.telemetry-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.telemetry-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--panel-inset);
}

.telemetry-cell > span {
  font-size: 11px;
  color: var(--muted);
}

.telemetry-cell > strong {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text);
}

/* ---------------------------------------------------------------- Hardware & Antenna */

.summary-rows {
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  padding: 2px 12px;
  background: var(--panel-inset);
}

.summary-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 14px;
  padding: 7px 0;
  border-bottom: 1px solid var(--border);
}

.summary-row:last-child {
  border-bottom: 0;
}

.summary-row > span {
  font-size: 12px;
  color: var(--muted);
  flex: none;
}

.summary-row > strong {
  font-size: 11.5px;
  font-weight: 500;
  color: var(--text-soft);
  text-align: right;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.antenna-quick {
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.antenna-quick__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.antenna-chips {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 10px;
}

.antenna-chip {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--panel);
}

.antenna-chip__label {
  font-size: 11px;
  color: var(--muted);
}

.antenna-chip__val {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.antenna-chip__val strong {
  font-size: 12.5px;
  color: var(--text);
}

.flash-callout {
  margin-top: 12px;
}

/* ---------------------------------------------------------------- Resources */

.release-card {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.release-card__top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.release-card__eyebrow {
  display: block;
  font-size: 11px;
  color: var(--muted);
}

.release-card__tag {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  font-weight: 600;
  color: var(--text);
}

.release-card__meta {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-top: 6px;
  font-size: 11px;
  color: var(--muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.release-card--loading {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11.5px;
  color: var(--muted);
}

.release-card--empty {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  color: var(--warning);
}

.release-card--empty strong {
  display: block;
  font-size: 12px;
  color: var(--text-soft);
}

.release-card--empty p {
  margin-top: 2px;
  font-size: 11.5px;
  line-height: 1.45;
  color: var(--muted);
}

.download-progress {
  margin-top: 10px;
}

.download-progress__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11.5px;
  color: var(--muted);
}

.progress-track {
  height: 4px;
  margin-top: 6px;
  border-radius: 99px;
  background: var(--panel-strong);
  overflow: hidden;
}

.progress-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width 300ms var(--ease-out);
}

.error-text {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-top: 9px;
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--danger);
}

.resource-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 12px;
}

/* ---------------------------------------------------------------- Preferences & BLE */

.preference-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 10px 0;
  border-bottom: 1px solid var(--border);
}

.preference-row > div:first-child {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.preference-row strong {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-soft);
}

.preference-row span {
  font-size: 11.5px;
  line-height: 1.45;
  color: var(--muted);
}

.segmented__item:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.ble-defaults {
  padding-top: 12px;
}

.ble-defaults__head {
  display: flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 6px;
  font-size: 12.5px;
  color: var(--text);
}

.ble-defaults__head svg {
  color: var(--muted);
}

.preset-note {
  margin: -2px 0 10px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border);
  background: var(--panel-inset);
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--muted);
}

.uuid-fields {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.inline-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
}

/* ---------------------------------------------------------------- Themes & Language */

.theme-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px;
}

.theme-option {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: transparent;
  text-align: left;
  transition:
    border-color var(--transition),
    background var(--transition);
}

.theme-option:hover {
  border-color: var(--border-strong);
}

.theme-option--active {
  border-color: var(--border-accent);
  background: var(--accent-faint);
}

.theme-preview {
  position: relative;
  display: flex;
  height: 46px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--border);
  overflow: hidden;
}

.theme-preview--abyss {
  background: #0f1012;
}
.theme-preview--midnight {
  background: #0e0e14;
}
.theme-preview--carbon {
  background: #121110;
}
.theme-preview--nebula {
  background: #0e1211;
}
.theme-preview--daylight {
  background: #f4f6f8;
}

.theme-preview__sidebar {
  width: 24%;
  border-right: 1px solid rgba(128, 128, 128, 0.16);
}

.theme-preview--abyss .theme-preview__sidebar {
  background: #0a0b0d;
}
.theme-preview--midnight .theme-preview__sidebar {
  background: #09090e;
}
.theme-preview--carbon .theme-preview__sidebar {
  background: #0c0b0a;
}
.theme-preview--nebula .theme-preview__sidebar {
  background: #090c0b;
}
.theme-preview--daylight .theme-preview__sidebar {
  background: #ffffff;
}

.theme-preview__body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  flex: 1;
  padding: 8px 7px;
}

.theme-preview__body i {
  width: 74%;
  height: 2px;
  border-radius: 2px;
  background: rgba(255, 255, 255, 0.18);
}

.theme-preview--daylight .theme-preview__body i {
  background: rgba(15, 20, 25, 0.22);
}

.theme-preview__body i:nth-child(2) {
  width: 52%;
  height: 7px;
  border-radius: 2px;
  opacity: 0.6;
}

.theme-preview__body i.short {
  width: 32%;
}

.theme-preview__accent {
  position: absolute;
  right: 7px;
  bottom: 7px;
  width: 6px;
  height: 6px;
  border-radius: 2px;
}

.theme-preview--abyss .theme-preview__accent {
  background: #5f8deb;
}
.theme-preview--midnight .theme-preview__accent {
  background: #8980e8;
}
.theme-preview--carbon .theme-preview__accent {
  background: #c99a5e;
}
.theme-preview--nebula .theme-preview__accent {
  background: #55a892;
}
.theme-preview--daylight .theme-preview__accent {
  background: #1d5fd6;
}

.theme-option__text {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 0 2px 2px;
}

.theme-option__text strong {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-soft);
}

.theme-option__check {
  position: absolute;
  top: 10px;
  right: 10px;
  display: grid;
  place-items: center;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: var(--accent);
  color: var(--accent-contrast);
}

.section-divider {
  margin: 14px 0;
}

.sub-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.language-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}

.language-option {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px;
  border-radius: var(--radius-md);
  border: 1px solid var(--border);
  background: transparent;
  text-align: left;
  transition:
    border-color var(--transition),
    background var(--transition);
}

.language-option:hover {
  border-color: var(--border-strong);
}

.language-option--active {
  border-color: var(--border-accent);
  background: var(--accent-faint);
}

.language-option__glyph {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-sm);
  background: var(--panel-strong);
  color: var(--muted);
  font-family: var(--font-mono);
  font-size: 10.5px;
  font-weight: 500;
  flex: none;
}

.language-option--active .language-option__glyph {
  background: var(--accent-dim);
  color: var(--accent);
}

.language-option__text {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.language-option__text strong {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-soft);
  white-space: nowrap;
}

.language-option__text em {
  font-style: normal;
  font-size: 11px;
  color: var(--faint);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.language-option__dot {
  position: absolute;
  top: 8px;
  right: 8px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--accent);
}

.footnote {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-top: 10px;
  font-size: 11.5px;
  color: var(--faint);
}

/* ---------------------------------------------------------------- About & Diagnostics */

.about-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.about-brand strong {
  display: block;
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.about-brand span {
  font-size: 11.5px;
  color: var(--muted);
}

.about-links {
  display: flex;
  gap: 6px;
  margin-top: 10px;
}

.about-link {
  display: flex;
  flex: 1;
  align-items: center;
  justify-content: center;
  gap: 5px;
  min-height: 32px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  color: var(--muted);
  font-size: 11.5px;
  font-weight: 500;
}

.about-link:hover {
  color: var(--text);
  border-color: var(--border-strong);
}

.path-box {
  padding: 8px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--panel-inset);
  font-size: 11px;
  line-height: 1.5;
  color: var(--text-soft);
  word-break: break-all;
}

.stack-actions {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 10px;
}

.gpl-notice__head {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
  font-size: 12.5px;
  color: var(--text);
}

.gpl-notice__head svg {
  color: var(--muted);
}

.gpl-notice p {
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--muted);
}

.license-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-top: 6px;
  padding: 0;
  color: var(--accent);
  font-size: 12px;
  font-weight: 500;
}

.reset-copy {
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--muted);
}

@media (max-width: 980px) {
  .device-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 860px) {
  .hud-actions .btn,
  .resource-actions .btn,
  .inline-actions .btn,
  .stack-actions .btn,
  .about-link,
  .theme-option,
  .language-option,
  .license-link {
    min-height: 44px;
  }

  .theme-grid {
    grid-template-columns: 1fr;
  }

  .theme-option {
    flex-direction: row;
    align-items: center;
    gap: 10px;
  }

  .theme-preview {
    width: 88px;
    height: 46px;
    flex: none;
  }

  .theme-option__text {
    padding: 0;
  }

  .language-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .device-page {
    padding-bottom: calc(76px + env(safe-area-inset-bottom));
  }

  .antenna-chips {
    grid-template-columns: 1fr;
  }

  .resource-actions {
    flex-direction: column;
  }

  .resource-actions .btn {
    width: 100%;
  }

  .preference-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .preference-row .switch {
    align-self: flex-end;
  }

  .about-links {
    flex-direction: column;
  }
}
</style>
